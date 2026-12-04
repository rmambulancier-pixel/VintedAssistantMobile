package fr.vintedassistant.mobile.data.ebay

import android.graphics.Bitmap
import fr.vintedassistant.mobile.data.ArticleRepository
import fr.vintedassistant.mobile.data.files.PhotoStore
import fr.vintedassistant.mobile.domain.Article
import fr.vintedassistant.mobile.domain.ArticleStatus
import fr.vintedassistant.mobile.domain.DAY_MS
import fr.vintedassistant.mobile.domain.Ebay
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

/**
 * eBay de bout en bout : publication d'une fiche (ou d'un groupe de fiches identiques en une annonce à quantité),
 * retrait, et synchronisation (ventes eBay enregistrées, quantité baissée ou annonce retirée quand une pièce se
 * vend ailleurs). Chaque action part d'un appui de l'utilisateur, sauf la synchronisation, qui ne publie jamais rien.
 */
class EbayService(
    val vault: EbayVault,
    val client: EbayClient,
    private val repository: ArticleRepository,
    private val photoStore: PhotoStore,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Annonce prête à publier, vérifiée par l'utilisateur. */
    data class Draft(
        val lead: Article,
        val group: List<Article>,
        val title: String,
        val descriptionHtml: String,
        val categoryId: String,
        val aspects: Map<String, String>,
        val priceCents: Long,
    )

    /** Publie ; renvoie l'adresse de l'annonce. [progress] décrit l'étape en cours. */
    suspend fun publish(d: Draft, progress: (String) -> Unit): String {
        check(vault.ready) { "eBay n'est pas prêt : Réglages › eBay (connexion, conditions de vente, lieu d'expédition)." }
        val sku = Ebay.sku(d.lead.id)
        val images = d.lead.photos.take(12).mapIndexed { i, name ->
            progress("Photo ${i + 1}/${d.lead.photos.size.coerceAtMost(12)} envoyée à eBay…")
            val original = photoStore.thumbnail(name, 1600) ?: return@mapIndexed null
            // Petite photo (souvent celle du fournisseur) : agrandie, sinon eBay refuse l'annonce à la publication.
            val bmp = Ebay.upscaleTo(original.width, original.height)?.let { (w, h) -> Bitmap.createScaledBitmap(original, w, h, true) } ?: original
            val out = java.io.ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 90, out)
            retrying { client.uploadImage(out.toByteArray(), "photo-${i + 1}.jpg") }
        }.filterNotNull()
        if (images.isEmpty()) throw EbayException("Aucune photo lisible sur la fiche : eBay en demande au moins une.")
        val qty = d.group.size + 1
        progress("Fiche produit…")
        val aspects = JSONObject().apply {
            d.aspects.mapValues { Ebay.aspectValue(it.value) }.filterValues { it.isNotBlank() }.forEach { (k, v) -> put(k, JSONArray().put(v)) }
        }
        val description = Ebay.clean(d.descriptionHtml)
        retrying { client.putItem(sku, JSONObject()
            .put("availability", JSONObject().put("shipToLocationAvailability", JSONObject().put("quantity", qty)))
            .put("condition", Ebay.condition(d.lead.condition))
            .put("product", JSONObject()
                .put("title", Ebay.clean(d.title).take(Ebay.TITLE_MAX))
                .put("description", description)
                .put("aspects", aspects)
                .put("imageUrls", JSONArray(images)))) }
        progress("Offre…")
        val offerId = retrying { client.upsertOffer(sku, JSONObject()
            .put("sku", sku)
            .put("marketplaceId", Ebay.MARKETPLACE)
            .put("format", "FIXED_PRICE")
            .put("availableQuantity", qty)
            .put("categoryId", d.categoryId)
            .put("listingDescription", description)
            .put("merchantLocationKey", EbayClient.LOCATION)
            .put("listingPolicies", JSONObject()
                .put("fulfillmentPolicyId", vault.fulfillmentPolicy)
                .put("paymentPolicyId", vault.paymentPolicy)
                .put("returnPolicyId", vault.returnPolicy))
            .put("pricingSummary", JSONObject().put("price", JSONObject().put("value", Ebay.price(d.priceCents)).put("currency", "EUR")))) }
        progress("Mise en ligne…")
        val listingId = retrying { client.publish(offerId) }
        val url = Ebay.listingUrl(listingId)
        repository.ebayPublished(listOf(d.lead.id) + d.group.map { it.id }, sku, offerId, url, d.priceCents)
        return url
    }

    /**
     * Ajoute [articles] (même modèle) à l'annonce eBay [sku] déjà en ligne : quantité relevée chez eBay, pièces
     * enregistrées dans cette annonce. Un modèle = une annonce : eBay refuse les annonces en double.
     */
    suspend fun addPieces(sku: String, articles: List<Article>): String {
        val live = repository.ebayRows().filter { it.live && it.sku == sku }
        val head = live.firstOrNull { it.externalId.isNotBlank() } ?: throw EbayException("Annonce eBay $sku introuvable dans Étal.")
        val newIds = articles.map { it.id }.filter { id -> live.none { it.articleId == id } }
        if (newIds.isEmpty()) return head.url
        retrying { client.setQuantity(sku, head.externalId, live.size + newIds.size) }
        repository.ebayPublished(newIds, sku, head.externalId, head.url, head.priceCents ?: articles.first().priceCents)
        return head.url
    }

    /**
     * Fond les annonces en double d'un même modèle dans la plus fournie : les autres sont d'abord retirées d'eBay
     * (jamais deux annonces pour les mêmes pièces), puis la quantité de celle gardée est relevée. Renvoie le nombre
     * de modèles fusionnés.
     */
    suspend fun mergeDuplicates(): Int {
        val merges = fr.vintedassistant.mobile.domain.EbayBulk.duplicates(repository.articles.first(), repository.ebayRows())
        for (m in merges) {
            val rows = repository.ebayRows().filter { it.live }
            val head = rows.firstOrNull { it.sku == m.keep && it.externalId.isNotBlank() } ?: continue
            val moved = rows.filter { it.sku in m.drop }
            moved.map { it.externalId }.filter { it.isNotBlank() }.distinct().forEach { retrying { client.withdraw(it) } }
            val total = rows.count { it.sku == m.keep } + moved.size
            retrying { client.setQuantity(m.keep, head.externalId, total) }
            repository.ebayPublished(moved.map { it.articleId }, m.keep, head.externalId, head.url, head.priceCents ?: 0)
        }
        return merges.size
    }

    /** Catégorie et caractéristiques trouvées pour une annonce à créer ; [missing] vide : publiable telle quelle. */
    data class Prepared(val category: Ebay.Category?, val values: Map<String, String>, val missing: List<String>)

    private val aspectCache = mutableMapOf<String, List<Ebay.Aspect>>()

    /** Catégorie proposée par eBay pour le titre, caractéristiques devinées d'après la fiche. */
    suspend fun prepare(lead: Article): Prepared {
        val query = lead.title.split(Regex("\\s+")).take(6).joinToString(" ")
        val category = retrying { client.categories(query) }.firstOrNull() ?: return Prepared(null, emptyMap(), listOf("catégorie"))
        val aspects = aspectCache[category.id] ?: retrying { client.aspects(category.id) }.also { aspectCache[category.id] = it }
        val values = aspects.mapNotNull { a -> Ebay.guess(a, lead)?.let { a.name to it } }.toMap()
        return Prepared(category, values, fr.vintedassistant.mobile.domain.EbayBulk.missing(aspects, values))
    }

    /** Publie une annonce prévue : ajout à l'annonce existante du modèle, ou nouvelle annonce préparée. */
    suspend fun publishGroup(group: fr.vintedassistant.mobile.domain.EbayBulk.Group, prepared: Prepared?, priceCents: Long = group.priceCents): String {
        group.existingSku?.let { return addPieces(it, group.pieces) }
        val p = prepared ?: prepare(group.lead)
        val category = p.category ?: throw EbayException("Aucune catégorie proposée par eBay pour ce titre.")
        if (p.missing.isNotEmpty()) throw EbayException("Caractéristiques à compléter : ${p.missing.joinToString(", ")}.")
        val lead = group.lead
        return publish(Draft(
            lead = lead, group = group.members, title = Ebay.title(lead),
            descriptionHtml = Ebay.description(lead, lead.description.trim()),
            categoryId = category.id, aspects = p.values, priceCents = priceCents,
        )) {}
    }

    /**
     * Passage des automatismes activés (dans cet ordre) : offres aux acheteurs intéressés, baisse des prix qui
     * stagnent, publication des fiches complètes. Chaque action est une fonction officielle d'eBay ; une erreur sur
     * une annonce n'arrête pas les autres, une limite de vente arrête la publication.
     */
    suspend fun autopilot(
        offers: Boolean, drops: Boolean, publish: Boolean,
        lastOffer: (String) -> Long, markOffer: (String, Long) -> Unit,
        staleSince: (fr.vintedassistant.mobile.domain.PlatformListing) -> Long, markDrop: (fr.vintedassistant.mobile.domain.PlatformListing, Long) -> Unit,
    ): fr.vintedassistant.mobile.domain.EbayAutopilot.Report {
        if (!vault.ready) return fr.vintedassistant.mobile.domain.EbayAutopilot.Report(errors = listOf("eBay n'est pas prêt (Réglages › eBay)."))
        val now = clock()
        val errors = mutableListOf<String>()
        var offerCount = 0
        var buyers = 0
        val dropped = mutableListOf<String>()
        var published = 0
        var added = 0
        var toComplete = 0
        var limit = false
        if (offers) {
            val articles = repository.articles.first()
            val plans = runCatching { client.eligibleListings() }
                .onFailure { errors += "Offres : ${it.message}" }.getOrDefault(emptyList())
                .let { fr.vintedassistant.mobile.domain.EbayAutopilot.offers(it, articles, repository.ebayRows(), lastOffer, now) }
            for (p in plans) {
                try {
                    buyers += client.sendOffer(p.listingId, p.offerCents, fr.vintedassistant.mobile.domain.EbayAutopilot.message(p.offerCents))
                    offerCount++
                    markOffer(p.listingId, now)
                } catch (e: EbayException) {
                    // Offre déjà en cours, plus d'acheteur intéressé… : on réessaiera dans une semaine.
                    markOffer(p.listingId, now)
                    if (!Regex("1500(1[1-9]|2[0-3])").containsMatchIn(e.message.orEmpty())) errors += "Offre « ${p.title.take(40)} » : ${e.message}"
                }
            }
        }
        if (drops) {
            val articles = repository.articles.first()
            for (item in fr.vintedassistant.mobile.domain.EbayAutopilot.drops(articles, repository.platformListings.first(), now, staleSince)) {
                val target = item.suggestedCents ?: continue
                try {
                    changePrice(item.article.id, target)
                    markDrop(item.listing, now)
                    dropped += "${item.article.title.take(30)} ${fr.vintedassistant.mobile.domain.Money.formatEuros(item.priceCents)} → ${fr.vintedassistant.mobile.domain.Money.formatEuros(target)}"
                } catch (e: Exception) {
                    errors += "Baisse « ${item.article.title.take(40)} » : ${e.message}"
                }
            }
        }
        if (publish) {
            val groups = fr.vintedassistant.mobile.domain.EbayBulk.plan(repository.articles.first(), repository.platformListings.first())
            for (g in groups) {
                if (limit) break
                try {
                    if (g.existingSku != null) {
                        addPieces(g.existingSku, g.pieces)
                        added += g.quantity
                        continue
                    }
                    val p = prepare(g.lead)
                    if (p.category == null || p.missing.isNotEmpty()) { toComplete++; continue }
                    publishGroup(g, p)
                    published++
                } catch (e: Exception) {
                    if (fr.vintedassistant.mobile.domain.EbayBulk.isLimit(e.message)) limit = true
                    else errors += "Publication « ${g.lead.title.take(40)} » : ${Ebay.explain(e.message) ?: e.message}"
                }
            }
        }
        return fr.vintedassistant.mobile.domain.EbayAutopilot.Report(offerCount, buyers, dropped, published, added, toComplete, errors, limit)
    }

    /** Erreur passagère d'eBay (500, erreur système 25001) : deux nouveaux essais, après 2 puis 6 secondes. */
    private suspend fun <T> retrying(block: suspend () -> T): T {
        var wait = 2_000L
        repeat(2) {
            try {
                return block()
            } catch (e: EbayException) {
                if (!Ebay.transient(e.code, e.message)) throw e
                kotlinx.coroutines.delay(wait)
                wait *= 3
            }
        }
        return block()
    }

    /** Retire l'annonce eBay de cette fiche (et de son groupe : toute l'annonce se termine). */
    suspend fun withdraw(articleId: Long) {
        val row = repository.ebayRows().firstOrNull { it.articleId == articleId && it.live } ?: return
        if (row.externalId.isNotBlank()) client.withdraw(row.externalId)
        repository.ebayRows().filter { it.live && it.sku == row.sku }.forEach { repository.removeFrom(it.articleId, "eBay") }
    }

    /** Nouveau prix de l'annonce eBay de cette fiche (et de tout son groupe). */
    suspend fun changePrice(articleId: Long, priceCents: Long) {
        val row = repository.ebayRows().firstOrNull { it.articleId == articleId && it.live } ?: throw EbayException("Pas d'annonce eBay en ligne pour cette fiche.")
        val group = repository.ebayRows().filter { it.live && it.sku == row.sku }
        client.setPrice(row.sku, row.externalId, group.size, priceCents)
        group.forEach { repository.setListingPrice(it.articleId, "eBay", priceCents) }
    }

    /**
     * Synchronisation : 1) ventes eBay des 30 derniers jours enregistrées (une fiche du groupe par pièce vendue) ;
     * 2) fiches vendues ailleurs : quantité eBay baissée, ou annonce retirée s'il n'en reste plus.
     * Renvoie un compte rendu court.
     */
    /** Fiches vendues sur eBay lors de la dernière synchronisation (pour prévenir où les retirer). */
    var lastNewSaleIds: List<Long> = emptyList()
        private set

    suspend fun sync(): String {
        lastNewSaleIds = emptyList()
        if (!vault.connected) return "eBay non connecté."
        val now = clock()
        val since = maxOf(vault.lastOrderSync - DAY_MS, now - 30 * DAY_MS)
        var newSales = 0
        val lines = client.orders(since).filter { !it.cancelled }
        val articles = repository.articles.first()
        val used = mutableSetOf<Long>()
        for (line in lines) {
            val rows = repository.ebayRows().filter { (line.sku.isNotBlank() && it.sku == line.sku) || it.url.endsWith("/" + line.listingId) }
            val byId = articles.associateBy { it.id }
            val candidates = rows.mapNotNull { byId[it.articleId] }.distinctBy { it.id }.filter { it.status != ArticleStatus.SOLD }
            for (unit in 1..line.quantity) {
                val target = candidates.firstOrNull { it.id !in used } ?: break
                if (repository.recordEbaySale(target.id, line.priceCents, line.buyer, line.marker(unit), line.createdAt)) {
                    newSales++
                    used += target.id
                    lastNewSaleIds = lastNewSaleIds + target.id
                }
            }
        }
        // Vendues ailleurs : l'annonce eBay ne doit plus proposer ces pièces.
        var adjusted = 0
        val fresh = repository.articles.first().associateBy { it.id }
        val live = repository.ebayRows().filter { it.live }
        for ((sku, group) in live.groupBy { it.sku }) {
            val sold = group.filter { fresh[it.articleId]?.status == ArticleStatus.SOLD || fresh[it.articleId] == null }
            if (sold.isEmpty()) continue
            val left = group.size - sold.size
            val offerId = group.first().externalId
            if (offerId.isNotBlank()) {
                if (left <= 0) client.withdraw(offerId) else client.setQuantity(sku, offerId, left)
            }
            sold.forEach { repository.removeFrom(it.articleId, "eBay") }
            adjusted++
        }
        vault.lastOrderSync = now
        val report = "eBay : $newSales vente(s) enregistrée(s)" + (if (adjusted > 0) ", $adjusted annonce(s) ajustée(s)" else "") + "."
        vault.lastSyncReport = report
        return report
    }
}

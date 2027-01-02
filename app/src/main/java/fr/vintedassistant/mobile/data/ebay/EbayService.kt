package fr.vintedassistant.mobile.data.ebay

import android.graphics.Bitmap
import fr.vintedassistant.mobile.data.ArticleRepository
import fr.vintedassistant.mobile.data.files.PhotoStore
import fr.vintedassistant.mobile.domain.Article
import fr.vintedassistant.mobile.domain.ArticleStatus
import fr.vintedassistant.mobile.domain.DAY_MS
import fr.vintedassistant.mobile.domain.Ebay
import fr.vintedassistant.mobile.domain.EbayBoost
import fr.vintedassistant.mobile.domain.EbayCheck
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    /** Mentions d'annonce déjà validées à la main (contrôle des annonces). */
    private val wordingChecked: () -> Set<String> = { emptySet() },
    /** Prix (centimes) et coût envoi compris : ce qui empêche de baisser seul, ou null. Par défaut : rien ne baisse seul. */
    private val marginProblem: suspend (Long, Long) -> String? = { _, _ -> "marge non vérifiée" },
    /** Coût moyen d'une étiquette eBay (Réglages), 0 si non renseigné. */
    private val labelCents: suspend () -> Long = { 0 },
    /** Tarif du port demandé à l'acheteur (Réglages). */
    private val chargedCents: suspend () -> Long = { 0 },
) {
    /** Dates de suivi (offres, baisses, remises en ligne) et remises en ligne en attente, gardées sur le téléphone. */
    interface Marks {
        fun lastOffer(listingId: String): Long
        fun markOffer(listingId: String, at: Long)
        fun lastDrop(l: fr.vintedassistant.mobile.domain.PlatformListing): Long
        fun markDrop(l: fr.vintedassistant.mobile.domain.PlatformListing, at: Long)
        fun lastRelist(sku: String): Long
        fun relists(): List<EbayBoost.Relist>
        fun markRelist(r: EbayBoost.Relist)
        fun pending(): List<EbayBoost.Pending>
        fun addPending(p: EbayBoost.Pending)
        fun clearPending(sku: String)
    }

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
                .put("returnPolicyId", vault.returnPolicy)
                .apply {
                    // Offre directe activée dans Republier : seuils calculés sur ce prix et ces pièces.
                    if (vault.bestOffer) EbayBoost.bestOffer(d.priceCents, forEbay(listOf(d.lead) + d.group), vault.bestOfferPct)
                        ?.let { put("bestOfferTerms", Ebay.bestOfferJson(it)) }
                })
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
        val merges = fr.vintedassistant.mobile.domain.EbayBulk.duplicates(repository.articles.first(), repository.ebayRows(), repository.renewals.first())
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
    suspend fun publishGroup(group: fr.vintedassistant.mobile.domain.EbayBulk.Group, prepared: Prepared?, priceCents: Long = ebayPrice(group.priceCents)): String {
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
     * Ce que le passage ferait, sans rien changer chez eBay : le passage quotidien s'arrête là et attend une validation.
     * Vide : rien à valider.
     */
    suspend fun preview(offers: Boolean, drops: Boolean, publish: Boolean, relist: Boolean, marks: Marks): List<String> {
        if (!vault.ready) return emptyList()
        val now = clock()
        val out = mutableListOf<String>()
        marks.pending().size.takeIf { it > 0 }?.let { out += "$it annonce(s) terminée(s) à remettre en ligne." }
        val eligible = if (offers || drops || relist) client.eligibleListings() else emptyList()
        if (offers) {
            val n = fr.vintedassistant.mobile.domain.EbayAutopilot.offers(eligible, forEbay(repository.articles.first()), repository.ebayRows(), marks::lastOffer, now).size
            if (n > 0) out += "$n offre(s) à envoyer aux acheteurs intéressés."
        }
        if (drops || relist) {
            val ins = insight(interested = eligible, withLimits = relist)
            EbayBoost.plan(advice(ins, now, marks), relistOn = relist && ins.interested != null, dropOn = drops, budget = budget(ins.limits, marks, now)).forEach { a ->
                val title = "« ${a.group.lead.title.take(40)} »"
                val held = a.action == EbayBoost.Action.RELIST && wordingHits(a.group.pieces).isNotEmpty()
                out += when {
                    held -> "$title : retenue, mention à vérifier (Stock, points à vérifier)."
                    a.action == EbayBoost.Action.RELIST -> "$title : remise en ligne, ${a.days} jours sans vente."
                    else -> "$title : ${fr.vintedassistant.mobile.domain.Money.formatEuros(a.group.priceCents)} → ${fr.vintedassistant.mobile.domain.Money.formatEuros(a.dropTo ?: a.group.priceCents)}, ${a.days} jours sans vente."
                }
            }
        }
        if (publish) {
            val n = fr.vintedassistant.mobile.domain.EbayBulk.plan(repository.articles.first(), repository.platformListings.first(), renewals = repository.renewals.first()).size
            if (n > 0) out += "$n annonce(s) à publier ou à compléter en quantité."
        }
        return out
    }

    private fun wordingHits(pieces: List<Article>) = wordingChecked().let { ok -> pieces.flatMap { fr.vintedassistant.mobile.domain.WordingCheck.open(it, ok) }.distinctBy { it.term } }

    /**
     * Passage des automatismes activés, validé à la main ou quotidien ([auto]), dans cet ordre : remises en ligne en attente (toujours), offres aux acheteurs
     * intéressés, relance des annonces qui stagnent (baisse et/ou remise en ligne, voir [EbayBoost]), publication des
     * fiches complètes. Rien que des fonctions officielles d'eBay ; une erreur sur une annonce n'arrête pas les autres,
     * une limite de vente arrête les publications et les remises en ligne. Sans personne pour relire ([auto]) : une offre
     * ou une baisse sous la marge plancher, et une fiche avec une mention à vérifier, restent à valider.
     */
    suspend fun autopilot(offers: Boolean, drops: Boolean, publish: Boolean, relist: Boolean = false, marks: Marks, auto: Boolean = false): fr.vintedassistant.mobile.domain.EbayAutopilot.Report {
        if (!vault.ready) return fr.vintedassistant.mobile.domain.EbayAutopilot.Report(errors = listOf("eBay n'est pas prêt (Réglages › eBay)."))
        val now = clock()
        val errors = mutableListOf<String>()
        val held = mutableListOf<String>()
        var published = 0
        var added = 0
        var toComplete = 0
        var limit = false
        val restored = if (marks.pending().isNotEmpty()) retryPending(marks).also { errors += it.second }.first else 0
        var eligible: List<String>? = null
        var offerCount = 0
        var buyers = 0
        if (offers) {
            eligible = runCatching { client.eligibleListings() }.onFailure { errors += "Offres : ${it.message}" }.getOrNull()
            eligible?.let { val r = sendOffers(it, marks, auto); offerCount = r.offers; buyers = r.buyers; errors += r.errors; held += r.held }
        }
        var boost = BoostResult()
        if (drops || relist) {
            if (eligible == null) eligible = runCatching { client.eligibleListings() }.onFailure { errors += "Acheteurs intéressés : ${it.message}" }.getOrNull()
            val ins = insight(interested = eligible, withLimits = relist)
            errors += ins.notes.filter { !it.startsWith("Acheteurs") }
            // Sans la liste des acheteurs intéressés ou sans la limite de vente, aucune remise en ligne (prudence).
            val advice = advice(ins, now, marks)
            val budget = budget(ins.limits, marks, now)
            val plan = EbayBoost.plan(advice, relistOn = relist && ins.interested != null, dropOn = drops, budget = budget)
            val (go, wait) = if (!auto) plan to emptyList() else plan.partition { a -> mayRunAlone(a) }
            held += wait.map { a -> "« ${a.group.lead.title.take(30)} » " + if (a.action == EbayBoost.Action.DROP) "baisse retenue : ${dropProblem(a)}" else "mention à vérifier" }
            boost = runBoost(go, marks)
            errors += boost.errors
            if (boost.limit) limit = true
        }
        if (publish && !limit) {
            val groups = fr.vintedassistant.mobile.domain.EbayBulk.plan(repository.articles.first(), repository.platformListings.first(), renewals = repository.renewals.first())
            for (g in groups) {
                if (limit) break
                try {
                    if (g.existingSku != null) {
                        addPieces(g.existingSku, g.pieces)
                        added += g.quantity
                        continue
                    }
                    if (auto && wordingHits(g.pieces).isNotEmpty()) { held += "« ${g.lead.title.take(30)} » mention à vérifier avant publication"; continue }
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
        return fr.vintedassistant.mobile.domain.EbayAutopilot.Report(
            offerCount, buyers, boost.dropped, published, added, toComplete, errors, limit,
            relisted = boost.relisted, restored = restored, pendingLeft = marks.pending().size, held = held,
        )
    }

    private suspend fun dropProblem(a: EbayBoost.Advice): String? =
        a.dropTo?.let { to -> marginProblem(to, a.group.pieces.maxOf { it.costCents }) ?: return null } ?: "prix à fixer"

    private suspend fun mayRunAlone(a: EbayBoost.Advice): Boolean = when (a.action) {
        EbayBoost.Action.DROP -> dropProblem(a) == null
        EbayBoost.Action.RELIST -> wordingHits(a.group.pieces).isEmpty()
        EbayBoost.Action.WAIT -> true
    }

    // ---------- Livraison offerte ----------

    /** Fiches vues par les règles eBay : avec la livraison offerte, l'envoi s'ajoute au coût (prix planchers). */
    fun forEbay(articles: List<Article>): List<Article> {
        val ship = vault.freeShippingCents
        return if (ship <= 0) articles else articles.map { it.copy(costCents = it.costCents + ship) }
    }

    /** Prix eBay proposé pour une fiche : son prix, ou, en livraison offerte, le palier « ,90 » port compris. */
    fun ebayPrice(ficheCents: Long): Long = fr.vintedassistant.mobile.domain.EbayPricing.withShipping(ficheCents, vault.freeShippingCents)

    /** Premier service d'envoi de la politique d'Étal : son code et le port qu'il facture aujourd'hui. */
    suspend fun currentShipping(): Pair<String, Long> {
        val e = Ebay.freeShippingPolicy(client.fulfillmentPolicy(vault.fulfillmentPolicy).toString(), free = false)
        return e.serviceCode to e.costBefore
    }

    /** Prix en livraison offerte de chaque annonce eBay en ligne ([shipCharged] : port facturé aujourd'hui). */
    suspend fun freeShippingPlan(shipCharged: Long, shipCost: Long): List<fr.vintedassistant.mobile.domain.EbayPricing.Line> {
        val byId = repository.articles.first().associateBy { it.id }
        val groups = repository.ebayRows().filter { it.live && it.sku.isNotBlank() && it.externalId.isNotBlank() }.groupBy { it.sku }
            .map { (sku, rows) ->
                val pieces = rows.mapNotNull { byId[it.articleId] }.filter { it.status != ArticleStatus.SOLD }
                Triple(sku, pieces, rows.firstNotNullOfOrNull { it.priceCents } ?: pieces.firstOrNull()?.priceCents ?: 0L)
            }
        return fr.vintedassistant.mobile.domain.EbayPricing.plan(groups, shipCharged, shipCost).sortedBy { it.lead.title }
    }

    /** Livraison gratuite dans la politique d'expédition d'Étal ([on]), ou retour au port d'avant. */
    suspend fun setFreeShipping(on: Boolean) {
        val id = vault.fulfillmentPolicy
        val json = client.fulfillmentPolicy(id).toString()
        val backup = vault.shippingBackup.split('|')
        // Sans port d'avant gardé (livraison déjà gratuite avant Étal), le coût d'un envoi sert de port.
        val edit = if (on) Ebay.freeShippingPolicy(json, free = true)
        else Ebay.freeShippingPolicy(
            json, free = false,
            restoreCost = backup.getOrNull(1)?.toLongOrNull() ?: vault.freeShippingCents.takeIf { it > 0 },
            restoreAdditional = backup.getOrNull(2)?.toLongOrNull(),
        )
        if (on && !vault.freeShippingPolicyOn && edit.costBefore > 0) {
            vault.shippingBackup = "${edit.serviceCode}|${edit.costBefore}|${edit.additionalBefore ?: ""}"
        }
        retrying { client.updateFulfillmentPolicy(id, edit.policy) }
        vault.freeShippingPolicyOn = on
    }

    /**
     * Passage en livraison offerte : prix d'avant gardés (pour revenir en arrière), nouveaux prix ([lines]) envoyés,
     * puis livraison gratuite activée. Les prix d'abord : jamais de livraison gratuite sur un ancien prix. Renvoie les
     * annonces changées et les erreurs.
     */
    suspend fun applyFreeShipping(lines: List<fr.vintedassistant.mobile.domain.EbayPricing.Line>, shipCost: Long, progress: (String) -> Unit = {}): Pair<Int, List<String>> {
        if (vault.freeShippingCents <= 0L) vault.priceBackup = lines.joinToString(";") { "${it.sku}=${it.itemCents}" }
        vault.freeShippingCents = shipCost
        var done = 0
        val errors = mutableListOf<String>()
        lines.forEachIndexed { i, l ->
            progress("Prix ${i + 1}/${lines.size} : ${l.lead.title.take(30)}…")
            try {
                if (l.newItemCents != l.itemCents) retrying { changePrice(l.lead.id, l.newItemCents) }
                done++
            } catch (e: Exception) {
                errors += "« ${l.lead.title.take(30)} » : ${Ebay.explain(e.message) ?: e.message}"
            }
        }
        if (!vault.freeShippingPolicyOn) {
            progress("Livraison gratuite chez eBay…")
            try { setFreeShipping(true) } catch (e: Exception) {
                errors += "Livraison gratuite pas encore activée chez eBay (${e.message}). Réessaie, ou coche-la toi-même dans tes conditions d'expédition."
            }
        }
        return done to errors
    }

    /**
     * Retour au port facturé : port d'avant rétabli chez eBay, puis prix d'avant remis (une annonce publiée pendant la
     * livraison offerte reprend le prix de sa fiche). Le port d'abord : jamais un ancien prix en livraison gratuite.
     * Renvoie les annonces remises à leur prix et les erreurs.
     */
    suspend fun revertFreeShipping(progress: (String) -> Unit = {}): Pair<Int, List<String>> {
        val errors = mutableListOf<String>()
        if (vault.freeShippingPolicyOn) {
            progress("Port facturé de nouveau chez eBay…")
            try { setFreeShipping(false) } catch (e: Exception) {
                return 0 to listOf("Port pas rétabli chez eBay (${e.message}) : rien n'a été changé.")
            }
        }
        vault.freeShippingCents = 0
        val old = vault.priceBackup.split(';').mapNotNull { e -> e.split('=').takeIf { it.size == 2 }?.let { it[0] to (it[1].toLongOrNull() ?: return@mapNotNull null) } }.toMap()
        val fiches = repository.articles.first().associateBy { it.id }
        val targets = repository.ebayRows().filter { it.live && it.sku.isNotBlank() }.groupBy { it.sku }.mapNotNull { (sku, g) ->
            val cents = old[sku] ?: g.firstNotNullOfOrNull { fiches[it.articleId]?.priceCents } ?: return@mapNotNull null
            Triple(g.first(), cents, g.firstNotNullOfOrNull { it.priceCents })
        }
        var done = 0
        targets.forEachIndexed { i, (lead, cents, now) ->
            progress("Prix ${i + 1}/${targets.size}…")
            if (cents == now) { done++; return@forEachIndexed }
            try { retrying { changePrice(lead.articleId, cents) }; done++ } catch (e: Exception) { errors += "${lead.sku} : ${e.message}" }
        }
        vault.priceBackup = ""
        return done to errors
    }

    // ---------- Relance des annonces (remise en ligne, baisse, offre directe) ----------

    /** Ce qu'eBay dit des annonces : acheteurs intéressés, statistiques sur 30 jours, limite de vente. */
    data class Insight(
        val interested: Set<String>?,
        val stats: Map<String, EbayBoost.Stats>,
        val limits: EbayBoost.Limits?,
        val notes: List<String>,
    )

    /**
     * Lecture chez eBay, sans rien changer. [interested] déjà lus : pas relus. Statistiques seulement si la lecture
     * des statistiques a été autorisée ; limite de vente si [withLimits].
     */
    suspend fun insight(interested: List<String>? = null, withLimits: Boolean = true): Insight {
        val notes = mutableListOf<String>()
        val watched = interested?.toSet() ?: runCatching { client.eligibleListings().toSet() }
            .onFailure { notes += "Acheteurs intéressés : ${it.message}" }.getOrNull()
        val limits = if (!withLimits) null else runCatching { client.sellingLimit() }
            .onFailure { notes += "Limite de vente inconnue (${it.message}) : pas de remise en ligne automatique." }.getOrNull()
        val stats = if (!vault.statsGranted) emptyMap() else runCatching { traffic30() }
            .onFailure { notes += "Statistiques : ${it.message}" }.getOrDefault(emptyMap())
        return Insight(watched, stats, limits, notes)
    }

    /** Statistiques des 30 derniers jours des annonces en ligne ; une annonce sans données n'empêche pas les autres. */
    private suspend fun traffic30(): Map<String, EbayBoost.Stats> {
        val ids = repository.ebayRows().filter { it.live }.mapNotNull { fr.vintedassistant.mobile.domain.EbayAutopilot.listingIdOf(it.url) }.distinct()
        if (ids.isEmpty()) return emptyMap()
        val to = java.time.LocalDate.now().minusDays(1)
        val from = to.minusDays(29)
        return try {
            client.traffic(ids, from, to)
        } catch (e: EbayException) {
            // Annonce trop récente (remise en ligne du jour) ou inconnue : une par une, les autres passent.
            if (ids.size == 1 || !Regex("500(2[89]|30)|50600").containsMatchIn(e.message.orEmpty())) throw e
            ids.take(40).flatMap { id -> runCatching { client.traffic(listOf(id), from, to).entries }.getOrDefault(emptySet()) }
                .associate { it.key to it.value }
        }
    }

    /** Conseil du jour pour chaque annonce eBay connue d'Étal. */
    suspend fun advice(ins: Insight, now: Long, marks: Marks): List<EbayBoost.Advice> {
        val groups = EbayBoost.groups(
            forEbay(repository.articles.first()), repository.platformListings.first(),
            lastRelist = marks::lastRelist, lastDrop = marks::lastDrop,
            interested = ins.interested.orEmpty(), stats = ins.stats,
        )
        val median = EbayBoost.medianImpressions(groups)
        return groups.map { EbayBoost.advise(it, now, median) }
    }

    /** Budget de remises en ligne du mois : limite de vente ([limits], null si inconnue) et annonces gratuites. */
    suspend fun budget(limits: EbayBoost.Limits?, marks: Marks, now: Long): EbayBoost.Budget {
        val relists = marks.relists()
        val usage = EbayBoost.usage(repository.platformListings.first(), repository.articles.first(), relists, now)
        return EbayBoost.budget(limits, usage, relists.count { it.at >= EbayBoost.monthStart(now) })
    }

    /** Estimation de l'usage du mois (objets, montant, annonces), pour l'afficher. */
    suspend fun usage(marks: Marks, now: Long): EbayBoost.Usage =
        EbayBoost.usage(repository.platformListings.first(), repository.articles.first(), marks.relists(), now)

    data class BoostResult(
        val dropped: List<String> = emptyList(),
        val relisted: List<String> = emptyList(),
        val errors: List<String> = emptyList(),
        val limit: Boolean = false,
    )

    /** Exécute un plan (baisses, remises en ligne) ; une limite de vente arrête les remises en ligne suivantes. */
    suspend fun runBoost(plan: List<EbayBoost.Advice>, marks: Marks, progress: (String) -> Unit = {}): BoostResult {
        val dropped = mutableListOf<String>()
        val relisted = mutableListOf<String>()
        val errors = mutableListOf<String>()
        var limit = false
        plan.forEachIndexed { i, a ->
            val g = a.group
            val title = g.lead.title.take(30)
            progress("${i + 1}/${plan.size} : $title…")
            try {
                when (a.action) {
                    EbayBoost.Action.DROP -> {
                        val to = a.dropTo ?: return@forEachIndexed
                        changePrice(g.lead.id, to)
                        marks.markDrop(g.rows.first(), clock())
                        dropped += "$title ${fr.vintedassistant.mobile.domain.Money.formatEuros(g.priceCents)} → ${fr.vintedassistant.mobile.domain.Money.formatEuros(to)}"
                    }
                    EbayBoost.Action.RELIST -> {
                        if (limit) return@forEachIndexed
                        relist(g.sku, marks)
                        relisted += title
                    }
                    EbayBoost.Action.WAIT -> Unit
                }
            } catch (e: Exception) {
                if (fr.vintedassistant.mobile.domain.EbayBulk.isLimit(e.message)) limit = true
                errors += "« $title » : ${Ebay.explain(e.message) ?: e.message}"
            }
        }
        return BoostResult(dropped, relisted, errors, limit)
    }

    /**
     * Remise en ligne de l'annonce [sku] : terminée puis republiée tout de suite (même offre, nouveau numéro
     * d'annonce). Si eBay refuse de la republier, Étal ne la montre plus en ligne et la note pour la republier au
     * prochain passage. Renvoie le lien de la nouvelle annonce.
     */
    suspend fun relist(sku: String, marks: Marks): String = listingLock.withLock {
        val rows = repository.ebayRows().filter { it.live && it.sku == sku }
        val head = rows.firstOrNull { it.externalId.isNotBlank() } ?: throw EbayException("Annonce eBay $sku introuvable dans Étal.")
        // Une annonce de moins de 7 jours, ou dont une mention reste à vérifier, n'est jamais terminée.
        val last = maxOf(rows.minOf { it.publishedAt }, marks.lastRelist(sku))
        if (last > 0 && clock() - last < fr.vintedassistant.mobile.domain.RepublishPlanner.MIN_AGE_DAYS * DAY_MS) throw EbayException("en ligne depuis moins de 7 jours : laissée telle quelle.")
        val ids = rows.map { it.articleId }.toSet()
        val hits = wordingHits(repository.articles.first().filter { it.id in ids })
        if (hits.isNotEmpty()) throw EbayException("mention à vérifier avant la remise en ligne. " + fr.vintedassistant.mobile.domain.WordingCheck.line(hits))
        val price = head.priceCents ?: repository.articles.first().firstOrNull { it.id == head.articleId }?.priceCents ?: 0L
        retrying { client.withdraw(head.externalId) }
        marks.markRelist(EbayBoost.Relist(sku, clock(), rows.size, price * rows.size))
        // Laisse à eBay le temps de clore l'annonce avant de republier l'offre.
        kotlinx.coroutines.delay(1_500)
        val listingId = try {
            retrying { client.publish(head.externalId) }
        } catch (e: EbayException) {
            marks.addPending(EbayBoost.Pending(sku, head.externalId, rows.map { it.articleId }, price))
            rows.forEach { repository.removeFrom(it.articleId, "eBay") }
            throw EbayException("annonce terminée, mais eBay a refusé de la remettre en ligne (${Ebay.explain(e.message) ?: e.message}). Elle reste en attente dans Republier › eBay.", e.code)
        }
        val url = Ebay.listingUrl(listingId)
        repository.ebayRelisted(sku, url)
        url
    }

    /**
     * Republie les annonces terminées dont la remise en ligne avait échoué. Une pièce vendue entre-temps est
     * retirée de la quantité ; une annonce dont les pièces sont déjà de nouveau sur eBay est abandonnée (pas de
     * doublon). Renvoie le nombre d'annonces republiées et les erreurs.
     */
    suspend fun retryPending(marks: Marks): Pair<Int, List<String>> {
        var ok = 0
        val errors = mutableListOf<String>()
        for (p in marks.pending()) {
            val onEbay = repository.ebayRows().filter { it.live }.map { it.articleId }.toSet()
            val byId = repository.articles.first().associateBy { it.id }
            val pieces = p.articleIds.mapNotNull { byId[it] }.filter { it.status != ArticleStatus.SOLD }
            if (pieces.isEmpty() || p.articleIds.any { it in onEbay }) { marks.clearPending(p.sku); continue }
            try {
                if (pieces.size != p.articleIds.size) retrying { client.setQuantity(p.sku, p.offerId, pieces.size) }
                val listingId = retrying { client.publish(p.offerId) }
                repository.ebayPublished(pieces.map { it.id }, p.sku, p.offerId, Ebay.listingUrl(listingId), p.priceCents)
                marks.clearPending(p.sku)
                ok++
            } catch (e: Exception) {
                errors += "Remise en ligne en attente « ${pieces.first().title.take(30)} » : ${Ebay.explain(e.message) ?: e.message}"
                if (fr.vintedassistant.mobile.domain.EbayBulk.isLimit(e.message)) break
            }
        }
        return ok to errors
    }

    data class OfferResult(val offers: Int = 0, val buyers: Int = 0, val errors: List<String> = emptyList(), val held: List<String> = emptyList())

    /** Offres aux acheteurs intéressés par ces annonces ([eligible]), une fois par semaine au plus par annonce ; [auto] : jamais sous la marge plancher. */
    suspend fun sendOffers(eligible: List<String>, marks: Marks, auto: Boolean = false): OfferResult {
        val now = clock()
        val plans = fr.vintedassistant.mobile.domain.EbayAutopilot.offers(eligible, forEbay(repository.articles.first()), repository.ebayRows(), marks::lastOffer, now)
        var offers = 0
        var buyers = 0
        val errors = mutableListOf<String>()
        val held = mutableListOf<String>()
        for (p in plans) {
            if (auto) marginProblem(p.offerCents, p.costCents)?.let { held += "« ${p.title.take(30)} » offre retenue : $it" }?.let { continue }
            try {
                buyers += client.sendOffer(p.listingId, p.offerCents, fr.vintedassistant.mobile.domain.EbayAutopilot.message(p.offerCents))
                offers++
                marks.markOffer(p.listingId, now)
            } catch (e: EbayException) {
                // Offre déjà en cours, plus d'acheteur intéressé… : on réessaiera dans une semaine.
                marks.markOffer(p.listingId, now)
                if (!Regex("1500(1[1-9]|2[0-3])").containsMatchIn(e.message.orEmpty())) errors += "Offre « ${p.title.take(40)} » : ${e.message}"
            }
        }
        return OfferResult(offers, buyers, errors, held)
    }

    /**
     * Offre directe (« Faire une offre ») sur toutes les annonces eBay d'Étal, avec réponse automatique : acceptée à
     * partir de [pct] % du prix, refusée sous le plancher. [on] faux : désactivée. Le réglage vaut aussi pour les
     * annonces publiées ensuite. Renvoie les annonces changées, celles laissées sans (prix trop près du plancher) et
     * les erreurs.
     */
    suspend fun applyBestOffer(on: Boolean, pct: Int, progress: (String) -> Unit = {}): Triple<Int, Int, List<String>> {
        vault.bestOffer = on
        vault.bestOfferPct = pct
        val byId = forEbay(repository.articles.first()).associateBy { it.id }
        val groups = repository.ebayRows().filter { it.live && it.sku.isNotBlank() && it.externalId.isNotBlank() }.groupBy { it.sku }
        var done = 0
        var skipped = 0
        val errors = mutableListOf<String>()
        groups.entries.forEachIndexed { i, (sku, rows) ->
            val pieces = rows.mapNotNull { byId[it.articleId] }.filter { it.status != ArticleStatus.SOLD }
            if (pieces.isEmpty()) return@forEachIndexed
            progress("${i + 1}/${groups.size} : ${pieces.first().title.take(30)}…")
            val price = rows.firstNotNullOfOrNull { it.priceCents } ?: pieces.first().priceCents
            val terms = if (on) EbayBoost.bestOffer(price, pieces, pct) else null
            if (on && terms == null) skipped++
            try {
                retrying {
                    client.reviseOffer(rows.first().externalId) { o ->
                        val lp = o.optJSONObject("listingPolicies") ?: JSONObject().also { o.put("listingPolicies", it) }
                        lp.put("bestOfferTerms", Ebay.bestOfferJson(terms))
                    }
                }
                if (terms != null || !on) done++
            } catch (e: Exception) {
                errors += "« ${pieces.first().title.take(30)} » ($sku) : ${e.message}"
            }
        }
        return Triple(done, skipped, errors)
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
        val byId = forEbay(repository.articles.first()).associateBy { it.id }
        val pieces = group.mapNotNull { byId[it.articleId] }.filter { it.status != ArticleStatus.SOLD }
        // Livraison offerte : jamais sous le coût + l'envoi + 1 €, d'où que vienne la baisse (automatisme, notification).
        if (vault.freeShippingCents > 0 && pieces.isNotEmpty()) {
            val minimum = pieces.maxOf { it.costCents } + 100
            if (priceCents < minimum) throw EbayException(
                "${fr.vintedassistant.mobile.domain.Money.formatEuros(priceCents)} est sous ton plancher eBay (coût + envoi + 1 € = " +
                    "${fr.vintedassistant.mobile.domain.Money.formatEuros(minimum)}) : prix laissé tel quel.",
            )
        }
        if (vault.bestOffer) {
            // Offre directe active : le prix seul change, les seuils d'eBay restent ceux que tu as validés.
            client.reviseOffer(row.externalId) { o ->
                val accept = o.optJSONObject("listingPolicies")?.optJSONObject("bestOfferTerms")?.optJSONObject("autoAcceptPrice")?.optString("value")?.toBigDecimalOrNull()
                if (accept != null && accept >= Ebay.price(priceCents).toBigDecimal()) throw EbayException(
                    "le seuil d'acceptation automatique (${fr.vintedassistant.mobile.domain.Money.formatEuros(accept.movePointRight(2).toLong())}) dépasse le nouveau prix. " +
                        "Prix laissé tel quel : revois d'abord le seuil dans Republier › eBay, « Offre directe ».",
                )
                val ps = o.optJSONObject("pricingSummary") ?: JSONObject().also { o.put("pricingSummary", it) }
                ps.put("price", JSONObject().put("value", Ebay.price(priceCents)).put("currency", "EUR"))
            }
        } else {
            client.setPrice(row.sku, row.externalId, group.size, priceCents)
        }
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

    suspend fun sync(check: Boolean = true): String {
        lastNewSaleIds = emptyList()
        if (!vault.connected) return "eBay non connecté."
        val now = clock()
        val since = maxOf(vault.lastOrderSync - DAY_MS, now - 30 * DAY_MS)
        var newSales = 0
        // Lecture plus large que les nouvelles ventes : les ventes déjà notées sont aussi corrigées (port, bordereau).
        val all = client.orders(minOf(since, now - REPAIR_DAYS * DAY_MS)).filter { !it.cancelled }
        val lines = all.filter { it.createdAt == 0L || it.createdAt >= since }
        val articles = repository.articles.first()
        val used = mutableSetOf<Long>()
        for (line in lines) {
            val rows = repository.ebayRows().filter { (line.sku.isNotBlank() && it.sku == line.sku) || it.url.endsWith("/" + line.listingId) }
            val byId = articles.associateBy { it.id }
            val candidates = rows.mapNotNull { byId[it.articleId] }.distinctBy { it.id }.filter { it.status != ArticleStatus.SOLD }
            val group = rows.map { it.articleId }.toSet()
            for (unit in 1..line.quantity) {
                // Déjà enregistrée (par une synchronisation, ou à la main pendant le « Paiement en attente »).
                if (repository.adoptEbaySale(group, line.marker(unit), line.createdAt, line.priceCents)) continue
                val target = candidates.firstOrNull { it.id !in used } ?: break
                if (repository.recordEbaySale(target.id, line.priceCents, line.buyer, line.marker(unit), line.createdAt, feesCents = vault.freeShippingCents)) {
                    newSales++
                    used += target.id
                    lastNewSaleIds = lastNewSaleIds + target.id
                }
            }
        }
        val label = labelCents()
        var corrected = 0
        val charged = chargedCents()
        for (line in all) for (unit in 1..line.quantity) {
            if (repository.fixEbaySale(line.marker(unit), line.priceCents, line.deliveryCents, label, vault.freeShippingCents, charged)) corrected++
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
        var report = "eBay : $newSales vente(s) enregistrée(s)" +
            (if (corrected > 0) ", $corrected corrigée(s) (port et bordereau)" else "") +
            (if (label <= 0 && vault.freeShippingCents <= 0 && all.any { it.deliveryCents > 0 }) ", coût du bordereau à renseigner dans Réglages" else "") + (if (adjusted > 0) ", $adjusted annonce(s) ajustée(s)" else "") + "."
        if (check && now - vault.lastListingCheck >= CHECK_EVERY_MS) {
            val check = runCatching { checkListings() }.getOrNull()
            if (check != null && lastReview.any { it.verdict != EbayCheck.Verdict.OK }) report += " " + check
        }
        vault.lastSyncReport = report
        return report
    }

    /** Une relance (retrait puis republication) et un contrôle ne doivent jamais se croiser. */
    private val listingLock = Mutex()

    /** Dernier contrôle des annonces, pour la comparaison eBay du stock. */
    var lastReview: List<EbayCheck.Review> = emptyList()
        private set

    /**
     * Contrôle des annonces : chaque offre qu'Étal croit en ligne est relue chez eBay. Terminée : ses fiches sortent
     * d'eBay dans Étal (elles restent en vente ailleurs, ou repassent en brouillon). Plus de pièces sur eBay que
     * dans Étal : quantité baissée. Moins : signalé, à aligner d'un appui ([align]). Ne publie jamais rien.
     */
    suspend fun checkListings(): String = listingLock.withLock {
        if (!vault.connected) return@withLock "eBay non connecté."
        val articles = repository.articles.first().associateBy { it.id }
        val live = repository.ebayRows().filter { it.live && it.externalId.isNotBlank() }
        val reviews = mutableListOf<EbayCheck.Review>()
        var errors = 0
        var repriced = 0
        for ((offerId, group) in live.groupBy { it.externalId }) {
            val pieces = group.count { articles[it.articleId]?.let { a -> a.status != ArticleStatus.SOLD } == true }
            val offer = try {
                retrying { client.offer(offerId) }
            } catch (e: EbayException) {
                if (e.code == 404) null else { errors++; continue }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                errors++
                continue
            }
            val state = EbayCheck.state(offer)
            val verdict = EbayCheck.verdict(state, pieces)
            // Prix changé sur eBay : Étal prend le prix d'eBay (sinon une baisse automatique partirait de l'ancien prix).
            state?.priceCents?.takeIf { p -> p > 0 && verdict != EbayCheck.Verdict.ENDED && group.any { it.priceCents != p } }?.let { p ->
                group.forEach { repository.setListingPrice(it.articleId, "eBay", p) }
                repriced++
            }
            val sku = group.first().sku
            when (verdict) {
                EbayCheck.Verdict.ENDED -> group.forEach { repository.removeFrom(it.articleId, "eBay") }
                EbayCheck.Verdict.TOO_MANY -> runCatching {
                    if (pieces > 0 && sku.isNotBlank()) client.setQuantity(sku, offerId, pieces)
                    else if (pieces <= 0) {
                        client.withdraw(offerId)
                        group.forEach { repository.removeFrom(it.articleId, "eBay") }
                    }
                }.onFailure { errors++ }
                else -> Unit
            }
            val title = group.firstNotNullOfOrNull { articles[it.articleId]?.takeIf { a -> a.status != ArticleStatus.SOLD } }?.title
                ?: articles[group.first().articleId]?.title.orEmpty()
            reviews += EbayCheck.Review(offerId, sku, title, pieces, state?.available, verdict)
        }
        lastReview = reviews
        vault.lastListingCheck = clock()
        EbayCheck.report(reviews, errors) + if (repriced > 0) " Prix changé sur eBay repris dans Étal : $repriced annonce(s)." else ""
    }

    /** Quantité eBay remontée au nombre de pièces qu'Étal a pour cette annonce (après « moins de pièces sur eBay »). */
    suspend fun align(offerId: String): String = listingLock.withLock {
        val articles = repository.articles.first().associateBy { it.id }
        val group = repository.ebayRows().filter { it.live && it.externalId == offerId }
        val pieces = group.count { articles[it.articleId]?.let { a -> a.status != ArticleStatus.SOLD } == true }
        val sku = group.firstOrNull()?.sku.orEmpty()
        if (pieces <= 0 || sku.isBlank()) throw EbayException("Plus aucune pièce à proposer pour cette annonce.")
        retrying { client.setQuantity(sku, offerId, pieces) }
        lastReview = lastReview.map { if (it.offerId == offerId) it.copy(available = pieces, pieces = pieces, verdict = EbayCheck.Verdict.OK) else it }
        if (pieces > 1) "Annonce eBay alignée : $pieces pièces proposées." else "Annonce eBay alignée : 1 pièce proposée."
    }

    companion object {
        /** Commandes relues pour corriger le net des ventes déjà notées. */
        const val REPAIR_DAYS = 90L
        /** Contrôle des annonces pendant la synchronisation : au plus toutes les deux heures. */
        const val CHECK_EVERY_MS = 2 * 60 * 60 * 1000L
    }
}

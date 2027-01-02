package fr.vintedassistant.mobile.domain

import org.json.JSONArray
import org.json.JSONObject

/**
 * eBay par son API officielle (Sell APIs) : ce qui se calcule sans réseau, testé à part.
 * Marketplace eBay France, prix fixe, une fiche = une pièce ; plusieurs fiches identiques peuvent former une
 * annonce à quantité (même SKU), chaque vente sortant une de ces fiches.
 */
object Ebay {
    const val MARKETPLACE = "EBAY_FR"
    const val LANGUAGE = "fr-FR"
    const val TITLE_MAX = 80
    const val API = "https://api.ebay.com"
    const val MEDIA = "https://apim.ebay.com/commerce/media/v1_beta"
    const val AUTH = "https://auth.ebay.com/oauth2/authorize"

    val SCOPES = listOf(
        "https://api.ebay.com/oauth/api_scope",
        "https://api.ebay.com/oauth/api_scope/sell.inventory",
        "https://api.ebay.com/oauth/api_scope/sell.account",
        "https://api.ebay.com/oauth/api_scope/sell.fulfillment",
        "https://api.ebay.com/oauth/api_scope/sell.finances",
        "https://api.ebay.com/oauth/api_scope/sell.marketing",
    )

    /** Lecture des statistiques (affichages, visites), demandée à part : une reconnexion l'ajoute. */
    const val STATS_SCOPE = "https://api.ebay.com/oauth/api_scope/sell.analytics.readonly"

    /** SKU d'une annonce : celui de la première fiche du groupe (« ETAL-93 »). */
    fun sku(articleId: Long) = "ETAL-$articleId"
    fun articleOfSku(sku: String): Long? = sku.removePrefix("ETAL-").toLongOrNull()?.takeIf { sku.startsWith("ETAL-") }

    fun listingUrl(listingId: String) = "https://www.ebay.fr/itm/$listingId"

    /** État eBay : « neuf avec étiquette » = NEW (1000), autre neuf = NEW_OTHER (1500), sinon occasion. */
    fun condition(fiche: String): String {
        val c = fiche.lowercase()
        return when {
            c.contains("neuf avec") -> "NEW"
            c.isBlank() || c.contains("neuf") -> "NEW_OTHER"
            c.contains("très bon") || c.contains("tres bon") -> "USED_EXCELLENT"
            c.contains("bon") -> "USED_VERY_GOOD"
            else -> "USED_GOOD"
        }
    }

    /**
     * Texte accepté sans risque par l'API : émojis et pictogrammes (hors plan de base Unicode), sélecteurs de
     * variante, liants invisibles et caractères de contrôle retirés ; espaces en trop réduits.
     */
    fun clean(text: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            val keep = when {
                cp == '\n'.code -> true
                cp > 0xFFFF -> false
                cp in 0xFE00..0xFE0F || cp == 0x200D || cp == 0x200B || cp == 0x2060 -> false
                cp in 0x2600..0x27BF -> false
                Character.isISOControl(cp) -> false
                else -> true
            }
            if (keep) out.appendCodePoint(cp)
        }
        return out.toString().replace(Regex("[ \t]{2,}"), " ").trim()
    }

    /** Valeur de caractéristique : 65 caractères au plus (limite d'eBay), nettoyée. */
    fun aspectValue(v: String): String = clean(v).take(65).trim()

    /**
     * Taille d'envoi d'une photo : eBay refuse un côté le plus long sous 500 pixels. Une petite photo est agrandie à
     * 800 pixels (proportions gardées) ; null si elle est déjà assez grande.
     */
    fun upscaleTo(width: Int, height: Int, min: Int = 800): Pair<Int, Int>? {
        val longest = maxOf(width, height)
        if (longest <= 0 || longest >= min) return null
        val f = min.toDouble() / longest
        return (width * f).toInt().coerceAtLeast(1) to (height * f).toInt().coerceAtLeast(1)
    }

    /** Erreur passagère d'eBay (5xx, « erreur système ») : un nouvel essai a des chances de passer. */
    fun transient(code: Int, message: String?): Boolean =
        code >= 500 || (message != null && message.contains("25001"))

    /** Explication en clair d'une erreur d'eBay courante, ou null. */
    fun explain(message: String?): String? = when {
        message == null -> null
        Regex("r[ée]solution", RegexOption.IGNORE_CASE).containsMatchIn(message) ->
            "Photo trop petite pour eBay (500 pixels au moins sur le grand côté). Étal agrandit maintenant les petites photos ; une photo plus nette reste préférable."
        message.contains("25001") ->
            "Erreur passagère du côté d'eBay. Touche « Réessayer » ; si elle revient, envoie le message."
        else -> null
    }

    fun price(cents: Long): String = (cents / 100).toString() + "." + (cents % 100).toString().padStart(2, '0')

    /** Prix pour l'API Negotiation : virgule décimale exigée en France. */
    fun priceComma(cents: Long): String = price(cents).replace('.', ',')

    /** Titre eBay (80 caractères au plus, coupé au mot). */
    fun title(a: Article): String = LeboncoinAd.shorten(a.title, TITLE_MAX)

    /** Description eBay : texte de la fiche sans hashtags, en paragraphes HTML simples. */
    fun description(a: Article, body: String): String {
        val text = LeboncoinAd.from(a.copy(description = body), platform = SalePlatform.EBAY).description
        return text.split(Regex("\n{2,}")).joinToString("") { p ->
            "<p>" + p.trim().replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\n", "<br>") + "</p>"
        }
    }

    /** Caractéristique demandée par la catégorie : nom, obligatoire ou non, valeurs proposées par eBay. */
    data class Aspect(val name: String, val required: Boolean, val values: List<String>, val freeText: Boolean)

    fun parseAspects(json: String): List<Aspect> {
        val arr = JSONObject(json).optJSONArray("aspects") ?: return emptyList()
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val c = o.optJSONObject("aspectConstraint") ?: JSONObject()
            val vals = o.optJSONArray("aspectValues")
            Aspect(
                name = o.optString("localizedAspectName"),
                required = c.optBoolean("aspectRequired"),
                values = (0 until (vals?.length() ?: 0)).map { vals!!.getJSONObject(it).optString("localizedValue") }.filter { it.isNotBlank() },
                freeText = c.optString("aspectMode") == "FREE_TEXT",
            )
        }
    }

    private fun norm(s: String) = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    /**
     * Valeur proposée pour une caractéristique d'après la fiche : marque (« Sans marque »), couleur, matière ou
     * métal, type de bijou, style… Une valeur de la liste eBay qui apparaît dans le titre est préférée.
     */
    fun guess(aspect: Aspect, a: Article): String? {
        val n = norm(aspect.name)
        val text = norm(a.title + " " + a.color + " " + a.category + " " + a.description.take(300))
        aspect.values.sortedByDescending { it.length }.firstOrNull { v -> norm(v).length >= 3 && Regex("(^|[^a-z])" + Regex.escape(norm(v)) + "($|[^a-z])").containsMatchIn(text) }
            ?.let { return it }
        return when {
            n.contains("marque") -> a.brand.takeIf { it.isNotBlank() && norm(it) != "sans marque" } ?: "Sans marque"
            n.contains("couleur") -> a.color.split(',').firstOrNull()?.trim()?.takeIf { it.isNotBlank() }
            n.contains("matiere") || n.contains("metal") -> when {
                text.contains("acier") -> "Acier inoxydable"
                text.contains("plaque or") -> "Plaqué or"
                text.contains("argent") && !text.contains("argente") -> "Argent"
                else -> null
            }
            n == "type" -> when {
                text.contains("bracelet") -> "Bracelet"
                text.contains("collier") || text.contains("chaine") -> "Collier"
                text.contains("pendentif") -> "Pendentif"
                text.contains("bague") -> "Bague"
                text.contains("boucle") -> "Boucles d'oreilles"
                else -> null
            }
            else -> null
        }?.let { g -> aspect.values.firstOrNull { norm(it) == norm(g) } ?: g.takeIf { aspect.freeText || aspect.values.isEmpty() } }
    }

    /** Catégorie suggérée par eBay (identifiant, nom, chemin). */
    data class Category(val id: String, val name: String, val path: String)

    fun parseSuggestions(json: String): List<Category> {
        val arr = JSONObject(json).optJSONArray("categorySuggestions") ?: return emptyList()
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val cat = o.getJSONObject("category")
            val anc = o.optJSONArray("categoryTreeNodeAncestors")
            val path = (0 until (anc?.length() ?: 0)).map { anc!!.getJSONObject(it).optString("categoryName") }.reversed()
            Category(cat.optString("categoryId"), cat.optString("categoryName"), (path + cat.optString("categoryName")).joinToString(" › "))
        }
    }

    /**
     * Rapport de trafic par annonce (API Analytics) : affichages, visites et ventes par numéro d'annonce. Les
     * métriques sont lues dans l'ordre donné par l'en-tête ; une valeur « non applicable » compte zéro.
     */
    fun parseTraffic(json: String): Map<String, EbayBoost.Stats> {
        val o = JSONObject(json)
        val keys = o.optJSONObject("header")?.optJSONArray("metrics")?.let { m -> (0 until m.length()).map { m.getJSONObject(it).optString("key") } }
            ?: return emptyMap()
        val records = o.optJSONArray("records") ?: return emptyMap()
        val out = mutableMapOf<String, EbayBoost.Stats>()
        for (i in 0 until records.length()) {
            val r = records.getJSONObject(i)
            val id = r.optJSONArray("dimensionValues")?.optJSONObject(0)?.optString("value").orEmpty()
            if (id.isBlank()) continue
            val values = r.optJSONArray("metricValues") ?: continue
            fun metric(key: String): Int {
                val idx = keys.indexOf(key).takeIf { it >= 0 && it < values.length() } ?: return 0
                val v = values.getJSONObject(idx)
                if (!v.optBoolean("applicable", true)) return 0
                return v.optDouble("value", 0.0).toInt()
            }
            out[id] = EbayBoost.Stats(metric("LISTING_IMPRESSION_TOTAL"), metric("LISTING_VIEWS_TOTAL"), metric("TRANSACTION"))
        }
        return out
    }

    /** Limite de vente mensuelle (Account API, « privilege ») ; sans « sellingLimit », pas de limite. */
    fun parseLimits(json: String): EbayBoost.Limits {
        val l = JSONObject(json).optJSONObject("sellingLimit") ?: return EbayBoost.Limits(null, null)
        val qty = if (l.has("quantity")) l.optInt("quantity") else null
        val amount = l.optJSONObject("amount")?.optString("value")?.takeIf { it.isNotBlank() }?.let { Money.parseEuros(it) }
        return EbayBoost.Limits(qty, amount)
    }

    /** Offre directe de l'offre eBay : activée avec ses seuils, ou désactivée ([terms] null). */
    fun bestOfferJson(terms: EbayBoost.Terms?): JSONObject =
        if (terms == null) JSONObject().put("bestOfferEnabled", false)
        else JSONObject().put("bestOfferEnabled", true)
            .put("autoAcceptPrice", JSONObject().put("value", price(terms.acceptCents)).put("currency", "EUR"))
            .put("autoDeclinePrice", JSONObject().put("value", price(terms.declineCents)).put("currency", "EUR"))

    /**
     * Offre relue (getOffer) prête à renvoyer (updateOffer) : sans les champs que la mise à jour n'accepte pas
     * (identifiants, statut, annonce, place de marché, format).
     */
    fun offerForUpdate(json: String): JSONObject = JSONObject(json).apply {
        listOf("offerId", "sku", "marketplaceId", "format", "status", "listing").forEach { remove(it) }
    }

    /** Politique d'expédition modifiée, prête à renvoyer, et ce que le premier service coûtait avant. */
    data class ShippingEdit(val policy: JSONObject, val serviceCode: String, val costBefore: Long, val additionalBefore: Long?)

    /**
     * Livraison offerte dans une politique d'expédition relue (getFulfillmentPolicy) : le premier service national
     * (sortOrder 1, sinon le premier de la liste) devient gratuit, ou reprend son coût d'avant ([restoreCost],
     * [restoreAdditional]). eBay n'accepte la gratuité que sur ce premier service.
     */
    fun freeShippingPolicy(json: String, free: Boolean, restoreCost: Long? = null, restoreAdditional: Long? = null): ShippingEdit {
        val p = JSONObject(json).apply { remove("fulfillmentPolicyId"); remove("warnings") }
        val options = p.optJSONArray("shippingOptions") ?: throw IllegalStateException("politique sans options d'expédition")
        val domestic = (0 until options.length()).map { options.getJSONObject(it) }.firstOrNull { it.optString("optionType") == "DOMESTIC" }
            ?: throw IllegalStateException("politique sans expédition en France")
        val services = domestic.optJSONArray("shippingServices") ?: throw IllegalStateException("politique sans service d'envoi")
        val list = (0 until services.length()).map { services.getJSONObject(it) }
        val first = list.filter { it.has("sortOrder") }.minByOrNull { it.optInt("sortOrder") } ?: list.firstOrNull()
            ?: throw IllegalStateException("politique sans service d'envoi")
        fun cents(key: String) = first.optJSONObject(key)?.optString("value")?.takeIf { it.isNotBlank() }?.let { Money.parseEuros(it) }
        val before = cents("shippingCost") ?: 0L
        val additional = cents("additionalShippingCost")
        fun amount(c: Long) = JSONObject().put("value", price(c)).put("currency", "EUR")
        if (free) {
            first.put("freeShipping", true)
            first.put("shippingCost", amount(0))
            if (first.has("additionalShippingCost")) first.put("additionalShippingCost", amount(0))
        } else {
            first.put("freeShipping", false)
            first.put("shippingCost", amount(restoreCost ?: before))
            val extra = restoreAdditional ?: additional?.takeIf { it > 0 }
            if (extra != null) first.put("additionalShippingCost", amount(extra)) else first.remove("additionalShippingCost")
        }
        return ShippingEdit(p, first.optString("shippingServiceCode"), before, additional)
    }

    /** Ligne de commande eBay (une pièce ou plusieurs du même SKU). */
    data class OrderLine(
        val orderId: String, val lineItemId: String, val listingId: String, val sku: String, val quantity: Int,
        val priceCents: Long, val buyer: String, val createdAt: Long, val cancelled: Boolean,
        /** Port payé par l'acheteur, par pièce ; 0 si eBay n'en indique pas. */
        val deliveryCents: Long = 0,
    ) {
        /** Repère noté dans la vente, pour ne jamais l'enregistrer deux fois. */
        fun marker(unit: Int) = "${EbayCheck.ORDER_MARK}$orderId/$lineItemId#$unit"
    }

    fun parseOrders(json: String): List<OrderLine> {
        val orders = JSONObject(json).optJSONArray("orders") ?: return emptyList()
        val out = mutableListOf<OrderLine>()
        for (i in 0 until orders.length()) {
            val o = orders.getJSONObject(i)
            val created = runCatching { java.time.Instant.parse(o.optString("creationDate")).toEpochMilli() }.getOrDefault(0L)
            val cancelled = o.optJSONObject("cancelStatus")?.optString("cancelState") == "CANCELED"
            val lines = o.optJSONArray("lineItems") ?: JSONArray()
            for (j in 0 until lines.length()) {
                val l = lines.getJSONObject(j)
                val qty = l.optInt("quantity", 1).coerceAtLeast(1)
                val total = l.optJSONObject("lineItemCost")?.optString("value")?.let { Money.parseEuros(it) } ?: 0L
                val delivery = (l.optJSONObject("deliveryCost")?.optJSONObject("shippingCost")
                    ?: o.optJSONObject("pricingSummary")?.optJSONObject("deliveryCost")?.takeIf { lines.length() == 1 })
                    ?.optString("value")?.let { Money.parseEuros(it) } ?: 0L
                out += OrderLine(
                    orderId = o.optString("orderId"), lineItemId = l.optString("lineItemId"),
                    listingId = l.optString("legacyItemId"), sku = l.optString("sku"), quantity = qty,
                    priceCents = total / qty, buyer = o.optJSONObject("buyer")?.optString("username").orEmpty(),
                    createdAt = created, cancelled = cancelled, deliveryCents = delivery / qty,
                )
            }
        }
        return out
    }

    /**
     * Fiches du même modèle (même titre) encore disponibles, pas réservées et pas déjà sur eBay ([onEbay]) :
     * candidates pour une annonce à quantité. Le prix de chaque fiche ailleurs n'entre pas en compte : un modèle =
     * une annonce eBay, à un seul prix.
     */
    fun twins(a: Article, all: List<Article>, onEbay: Set<Long> = emptySet()): List<Article> =
        all.filter {
            it.id != a.id && (it.status == ArticleStatus.DRAFT || it.status == ArticleStatus.ONLINE) &&
                it.id !in onEbay && norm(it.title) == norm(a.title)
        }
}

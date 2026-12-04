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

    fun price(cents: Long): String = (cents / 100).toString() + "." + (cents % 100).toString().padStart(2, '0')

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

    /** Ligne de commande eBay (une pièce ou plusieurs du même SKU). */
    data class OrderLine(
        val orderId: String, val lineItemId: String, val listingId: String, val sku: String, val quantity: Int,
        val priceCents: Long, val buyer: String, val createdAt: Long, val cancelled: Boolean,
    ) {
        /** Repère noté dans la vente, pour ne jamais l'enregistrer deux fois. */
        fun marker(unit: Int) = "eBay commande $orderId/$lineItemId#$unit"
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
                out += OrderLine(
                    orderId = o.optString("orderId"), lineItemId = l.optString("lineItemId"),
                    listingId = l.optString("legacyItemId"), sku = l.optString("sku"), quantity = qty,
                    priceCents = total / qty, buyer = o.optJSONObject("buyer")?.optString("username").orEmpty(),
                    createdAt = created, cancelled = cancelled,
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

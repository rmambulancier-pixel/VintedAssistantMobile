package fr.vintedassistant.mobile.domain

/** Modèle parent validé (issue #5, étape 3) : titre, description, catégorie et prix de référence communs. */
data class ParentModel(
    val id: Long,
    val title: String,
    val description: String = "",
    val category: String = "",
    val referencePriceCents: Long? = null,
    val groupKey: String = "",
)

/**
 * Règles du modèle parent : prix d'annonce par plateforme, écarts de prix, proposition de regroupement.
 * Rien n'est rattaché ni corrigé sans validation : ces fonctions ne font que calculer et signaler.
 */
object ParentModels {
    const val MAX_MARKUP = 200

    /** Prix d'annonce : prix de référence majoré de [percent] %, arrondi à l'euro supérieur. */
    fun listingPrice(referenceCents: Long, percent: Int): Long {
        val raw = referenceCents * (100 + percent.coerceIn(0, MAX_MARKUP))
        return (raw + 9_999) / 10_000 * 100
    }

    /** Majorations lues dans les réglages (« Vinted=0;eBay=12 ») ; une plateforme absente vaut 0 %. */
    fun parseMarkups(text: String): Map<SalePlatform, Int> = text.split(';').mapNotNull { part ->
        val (k, v) = part.split('=').takeIf { it.size == 2 } ?: return@mapNotNull null
        val p = MultiListing.PLATFORMS.firstOrNull { it.label.equals(k.trim(), ignoreCase = true) } ?: return@mapNotNull null
        v.trim().toIntOrNull()?.let { p to it.coerceIn(0, MAX_MARKUP) }
    }.toMap()

    fun formatMarkups(markups: Map<SalePlatform, Int>): String =
        MultiListing.PLATFORMS.joinToString(";") { "${it.label}=${(markups[it] ?: 0).coerceIn(0, MAX_MARKUP)}" }

    /** Modèle validé d'un regroupement : celui de la majorité de ses exemplaires rattachés, sinon null. */
    fun parentOf(pieces: List<Article>, parents: List<ParentModel>): ParentModel? {
        val id = pieces.mapNotNull { it.modelId }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: return null
        return parents.firstOrNull { it.id == id }
    }

    /** Prix de référence proposé : le prix d'annonce le plus fréquent des exemplaires en stock, sinon leur prix de fiche. */
    fun suggestedReference(pieces: List<Article>, live: List<PlatformListing>): Long? {
        val stock = pieces.filter { it.status.inStock }
        val ids = stock.map { it.id }.toSet()
        val prices = live.filter { it.live && it.articleId in ids }.mapNotNull { it.priceCents }.filter { it > 0 } +
            stock.map { it.priceCents }.filter { it > 0 }
        return prices.groupingBy { it }.eachCount().entries
            .sortedWith(compareByDescending<Map.Entry<Long, Int>> { it.value }.thenByDescending { it.key }).firstOrNull()?.key
    }

    /**
     * Annonces vivantes des exemplaires en stock de [parent] dont le prix diffère du prix attendu sur leur plateforme.
     * Une ligne par plateforme, jamais de correction automatique.
     */
    fun divergences(parent: ParentModel, pieces: List<Article>, live: List<PlatformListing>, markups: Map<SalePlatform, Int>): List<String> {
        val ref = parent.referencePriceCents ?: return emptyList()
        val byId = pieces.filter { it.modelId == parent.id && it.status.inStock }.associateBy { it.id }
        return live.filter { it.live && it.articleId in byId }.groupBy { SalePlatform.of(it.platform) }.mapNotNull { (p, rows) ->
            val expected = listingPrice(ref, markups[p] ?: 0)
            val off = rows.map { it.priceCents ?: byId.getValue(it.articleId).priceCents }.filter { it != expected }
            if (off.isEmpty()) null
            else "${p.label} : ${off.size} annonce(s) à " + off.distinct().sorted().joinToString(", ") { if (it <= 0) "sans prix" else Money.formatEuros(it) } +
                ", prix attendu ${Money.formatEuros(expected)}"
        }
    }
}

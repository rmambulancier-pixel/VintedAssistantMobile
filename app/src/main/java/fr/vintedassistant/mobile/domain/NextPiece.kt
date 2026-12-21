package fr.vintedassistant.mobile.domain

/**
 * Exemplaire suivant après une vente (1.76.4). Une pièce vendue d'un bijou qui a encore une pièce en réserve :
 * une nouvelle fiche, copie de la fiche vendue, prend la plus ancienne pièce libre.
 *
 * Vinted, Opla, Leboncoin, Depop : une annonce vaut un exemplaire ; l'exemplaire suivant est préparé pour chaque
 * plateforme où la pièce vendue était en ligne et où aucun autre exemplaire du bijou ne l'est déjà. La publication
 * reste à Mickael (pas d'interface de publication officielle sur ces plateformes).
 * eBay : annonce à quantité ; si une annonce du bijou est encore en ligne, la pièce y est ajoutée (API officielle).
 */
object NextPiece {
    data class Plan(
        val sold: Article,
        val lot: StockLot,
        val product: StockProduct,
        /** Plateformes où préparer l'annonce de l'exemplaire suivant (publication par Mickael). */
        val prepare: List<String>,
        /** Annonce eBay à quantité où ajouter la pièce, null sinon. */
        val ebaySku: String?,
    )

    private val ONE_PIECE = setOf("Vinted", "Opla", "Leboncoin", "Depop")

    /**
     * [listings] : toutes les lignes d'annonce connues (en ligne ou retirées). Une fiche brouillon du même bijou
     * existe déjà : elle est l'exemplaire suivant, rien n'est créé (pas de doublon à chaque vente).
     */
    fun plan(sold: Article, overview: StockOverview, listings: List<PlatformListing>): Plan? {
        if (sold.status != ArticleStatus.SOLD) return null
        val product = overview.productOf(sold) ?: return null
        val lot = product.nextLot ?: return null
        val others = product.articles.filter { it.id != sold.id }
        if (others.any { it.status == ArticleStatus.DRAFT }) return null
        val byArticle = listings.groupBy { it.articleId }
        fun platformsOf(a: Article, liveOnly: Boolean): Set<String> {
            val rows = byArticle[a.id].orEmpty().filter { !liveOnly || it.live }.map { SalePlatform.of(it.platform).label }
            val vinted = if (a.vintedUrl.isNotBlank() && (!liveOnly || a.status == ArticleStatus.ONLINE || a.status == ArticleStatus.RESERVED)) listOf("Vinted") else emptyList()
            return (rows + vinted).toSet()
        }
        val wasOn = platformsOf(sold, liveOnly = false)
        val busy = others.filter { it.status == ArticleStatus.ONLINE || it.status == ArticleStatus.RESERVED }
            .flatMap { platformsOf(it, liveOnly = true) }.toSet()
        // Pièce vendue encore comptée sur eBay (la synchronisation ne l'a pas encore retirée) : on n'ajoute rien,
        // sinon la quantité eBay compterait une pièce de trop le temps de la synchronisation.
        val soldStillOnEbay = byArticle[sold.id].orEmpty().any { it.live && SalePlatform.of(it.platform) == SalePlatform.EBAY }
        val ebaySku = if ("eBay" in wasOn && !soldStillOnEbay) {
            val soldSku = byArticle[sold.id].orEmpty().firstOrNull { SalePlatform.of(it.platform) == SalePlatform.EBAY }?.sku.orEmpty()
            val othersLive = others.flatMap { byArticle[it.id].orEmpty() }.filter { it.live && SalePlatform.of(it.platform) == SalePlatform.EBAY && it.sku.isNotBlank() }
            (othersLive.firstOrNull { it.sku == soldSku } ?: othersLive.firstOrNull())?.sku
        } else null
        val prepare = wasOn.filter { it in ONE_PIECE && it !in busy } +
            (if ("eBay" in wasOn && ebaySku == null && !soldStillOnEbay) listOf("eBay") else emptyList())
        if (prepare.isEmpty() && ebaySku == null) return null
        return Plan(sold, lot, product, prepare.sortedBy { listOf("Vinted", "Opla", "Leboncoin", "Depop", "eBay").indexOf(it) }, ebaySku)
    }
}

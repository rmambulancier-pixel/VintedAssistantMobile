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
        /** Pièce en réserve à prendre ; null quand [reuse] sert d'exemplaire suivant. */
        val lot: StockLot?,
        val product: StockProduct,
        /** Plateformes où préparer l'annonce de l'exemplaire suivant (publication par Mickael). */
        val prepare: List<String>,
        /** Annonce eBay à quantité où ajouter la pièce, null sinon. */
        val ebaySku: String?,
        /** Pièce déjà en ligne sur eBay seulement, à publier aussi ailleurs (pas de nouvelle fiche). */
        val reuse: Article? = null,
    )

    private val ONE_PIECE = setOf("Vinted", "Opla", "Leboncoin", "Depop")

    /**
     * [listings] : toutes les lignes d'annonce connues (en ligne ou retirées). Une fiche brouillon du même bijou
     * existe déjà : elle est l'exemplaire suivant, rien n'est créé (pas de doublon à chaque vente).
     * [soldOn] : plateforme de la vente, comptée même si aucune annonce n'y était notée.
     */
    fun plan(sold: Article, overview: StockOverview, listings: List<PlatformListing>, soldOn: String? = null): Plan? {
        if (sold.status != ArticleStatus.SOLD) return null
        val product = overview.productOf(sold) ?: parentProduct(sold, overview) ?: return null
        val lot = product.nextLot
        val others = product.articles.filter { it.id != sold.id }
        // Un brouillon complet (texte et prix) attend déjà, créé à la mise en vente de la commande (1.76.6) : c'est
        // l'exemplaire suivant, le plus ancien d'abord ; aucune nouvelle fiche.
        val waiting = others.filter { it.status == ArticleStatus.DRAFT && it.priceCents > 0 && it.description.isNotBlank() }
            .minWithOrNull(compareBy({ it.createdAt }, { it.id }))
        val byArticle = listings.groupBy { it.articleId }
        fun platformsOf(a: Article, liveOnly: Boolean): Set<String> {
            val rows = byArticle[a.id].orEmpty().filter { !liveOnly || it.live }.map { SalePlatform.of(it.platform).label }
            val vinted = if (a.vintedUrl.isNotBlank() && (!liveOnly || a.status == ArticleStatus.ONLINE || a.status == ArticleStatus.RESERVED)) listOf("Vinted") else emptyList()
            return (rows + vinted).toSet()
        }
        val wasOn = platformsOf(sold, liveOnly = false) + listOfNotNull(soldOn?.let { SalePlatform.of(it).label }?.takeIf { it in ONE_PIECE })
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
        if (waiting != null) return Plan(sold, null, product, prepare.filter { it != "eBay" }, ebaySku, reuse = waiting)
        if (lot == null) {
            // Plus de pièce en réserve : toutes sont sur l'annonce eBay du bijou (mise en vente d'une commande, 1.76.5).
            // La plus ancienne pièce présente sur eBay seulement est aussi publiée ailleurs ; eBay se met à jour à la vente.
            val onlyEbay = others.filter { a -> a.status == ArticleStatus.ONLINE && a.vintedUrl.isBlank() &&
                byArticle[a.id].orEmpty().filter { it.live }.let { rows -> rows.isNotEmpty() && rows.all { SalePlatform.of(it.platform) == SalePlatform.EBAY } } }
                .minWithOrNull(compareBy({ it.createdAt }, { it.id })) ?: return null
            val onePiece = prepare.filter { it != "eBay" }
            if (onePiece.isEmpty()) return null
            return Plan(sold, null, product, onePiece, null, reuse = onlyEbay)
        }
        return Plan(sold, lot, product, prepare.sortedBy { listOf("Vinted", "Opla", "Leboncoin", "Depop", "eBay").indexOf(it) }, ebaySku)
    }

    /** Fiche sans achat rattaché : ses exemplaires sont les fiches du même modèle parent validé, sans réserve cachée. */
    private fun parentProduct(sold: Article, overview: StockOverview): StockProduct? = sold.modelId?.let { id ->
        val pieces = (overview.unlinked + overview.products.flatMap { it.articles }).filter { it.modelId == id }
        StockProduct("model:$id", sold.title, null, emptyList(), pieces)
    }
}

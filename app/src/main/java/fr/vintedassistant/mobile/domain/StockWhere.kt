package fr.vintedassistant.mobile.domain

/**
 * Où sont en vente les pièces d'un bijou, et quelles pièces n'ont pas encore de fiche. Sert à la carte du stock
 * et au bilan : chaque nombre affiché doit pouvoir se lire « combien, et où ».
 */
object StockWhere {

    /**
     * [perPlatform] : pièces en ligne sur chaque plateforme (une pièce sur deux plateformes compte sur les deux),
     * dans l'ordre Vinted, Leboncoin, eBay. [multi] : pièces en ligne sur plusieurs plateformes à la fois.
     * [nowhere] : fiches « en ligne » sans aucune annonce connue. [ebaySku] : annonce eBay du modèle, s'il en a une.
     */
    data class Where(
        val onSale: Int,
        val perPlatform: List<Pair<SalePlatform, Int>>,
        val multi: Int,
        val nowhere: Int,
        val ebaySku: String?,
        val ebayPieces: Int,
        val ebayPriceCents: Long?,
    ) {
        /** « eBay 6 · Leboncoin 1 », vide si rien n'est en ligne. */
        val label: String get() = perPlatform.joinToString(" · ") { (p, n) -> "${p.label} $n" }
    }

    fun of(articles: List<Article>, live: List<PlatformListing>): Where {
        val selling = articles.filter { it.status == ArticleStatus.ONLINE || it.status == ArticleStatus.RESERVED }
        val ids = selling.map { it.id }.toSet()
        val rows = live.filter { it.live && it.articleId in ids }
        val platformsOf = rows.groupBy({ it.articleId }, { SalePlatform.of(it.platform) }).mapValues { it.value.toSet() }
        val per = MultiListing.PLATFORMS.mapNotNull { p ->
            platformsOf.values.count { p in it }.takeIf { it > 0 }?.let { p to it }
        }
        val ebay = rows.filter { SalePlatform.of(it.platform) == SalePlatform.EBAY && it.sku.isNotBlank() && it.externalId.isNotBlank() }
        val sku = ebay.groupingBy { it.sku }.eachCount().maxByOrNull { it.value }?.key
        val skuRows = ebay.filter { it.sku == sku }
        return Where(
            onSale = selling.size,
            perPlatform = per,
            multi = platformsOf.values.count { it.size > 1 },
            nowhere = selling.count { platformsOf[it.id].isNullOrEmpty() },
            ebaySku = sku,
            ebayPieces = skuRows.size,
            ebayPriceCents = skuRows.firstNotNullOfOrNull { it.priceCents },
        )
    }

    /**
     * Une ligne par commande qui a encore des pièces reçues sans fiche, de la plus ancienne à la plus récente.
     * Les pièces à vérifier ([StockLot.toCheck]) n'y sont pas : on ne propose pas de fiche pour une pièce peut-être vendue.
     */
    data class FreeLot(val lot: StockLot, val pieces: Int)

    fun freeLots(product: StockProduct): List<FreeLot> =
        product.lots.filter { it.received && it.free > 0 }.map { FreeLot(it, it.free) }

    /** Achats de chaque pièce sans fiche, dans l'ordre où les fiches les prendront (une entrée par pièce). */
    fun freePieces(product: StockProduct): List<Long> =
        freeLots(product).flatMap { f -> List(f.pieces) { f.lot.itemId } }

    /** Bilan du stock : pièces en ligne sur chaque plateforme, tous bijoux confondus (fiches sans achat comprises). */
    fun overall(articles: List<Article>, live: List<PlatformListing>): Where = of(articles, live)

    /** « 2 × Bracelet cordon rouge, 3 × Collier chapelet doré » : ce qui attend une fiche. */
    fun waiting(stock: StockOverview): List<Pair<String, Int>> =
        stock.products.filter { it.notListed > 0 }.map { (it.template?.title ?: it.name) to it.notListed }
}

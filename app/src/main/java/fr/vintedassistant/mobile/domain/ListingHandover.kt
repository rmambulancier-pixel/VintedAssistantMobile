package fr.vintedassistant.mobile.domain

/**
 * Annonce eBay hors annonce groupée d'une pièce vendue ailleurs : elle passe sur une pièce identique encore en stock.
 * Sur les autres plateformes, plus aucun transfert (Coffre#39, décision de Mickael) : l'annonce montre les photos de la
 * pièce vendue, elle est à retirer, puis la pièce suivante est publiée avec ses propres photos. Les annonces eBay
 * groupées (une quantité par SKU) ont leur propre règle : la quantité baisse.
 */
object ListingHandover {
    data class Move(val listing: PlatformListing, val fromId: Long, val toId: Long)

    /** Pièce identique : même titre (aux accents, casse et espaces près), en ligne ou en brouillon. */
    fun plan(articles: List<Article>, listings: List<PlatformListing>, onlyFrom: Long? = null): List<Move> {
        val byId = articles.associateBy { it.id }
        val live = listings.filter { it.live }
        val taken = live.map { it.articleId to SalePlatform.of(it.platform) }.toMutableSet()
        val moves = mutableListOf<Move>()
        for (row in live.sortedBy { it.id }) {
            val sold = byId[row.articleId]?.takeIf { it.status == ArticleStatus.SOLD } ?: continue
            if (onlyFrom != null && sold.id != onlyFrom) continue
            val p = SalePlatform.of(row.platform)
            if (p != SalePlatform.EBAY || row.sku.isNotBlank()) continue
            val key = StockLedger.normalize(sold.title)
            val target = articles.filter {
                it.id != sold.id && (it.status == ArticleStatus.ONLINE || it.status == ArticleStatus.DRAFT) &&
                    StockLedger.normalize(it.title) == key && (it.id to p) !in taken
            }.minWithOrNull(compareBy<Article> { if (it.status == ArticleStatus.ONLINE) 0 else 1 }.thenBy { it.id }) ?: continue
            taken += target.id to p
            moves += Move(row, sold.id, target.id)
        }
        return moves
    }
}

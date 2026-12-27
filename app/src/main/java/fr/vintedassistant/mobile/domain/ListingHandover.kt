package fr.vintedassistant.mobile.domain

/**
 * Pièce vendue dont l'annonce reste en ligne ailleurs (relevé du 6 décembre : collier tennis vendu sur eBay, Étal
 * demandait de retirer l'annonce Vinted alors que quatre colliers identiques restaient en stock). L'annonce décrit
 * le bijou, pas la pièce : elle passe sur une pièce identique encore en stock, qui n'est pas déjà sur cette
 * plateforme. Sans pièce identique, l'annonce reste à retirer. Les annonces eBay groupées (une quantité par SKU)
 * ont leur propre règle : la quantité baisse.
 */
object ListingHandover {
    data class Move(val listing: PlatformListing, val fromId: Long, val toId: Long)

    /** Pièce identique ([ListingRenewal.identity]) : même titre d'origine, aux accents, casse et espaces près, en ligne ou en brouillon. */
    fun plan(articles: List<Article>, listings: List<PlatformListing>, onlyFrom: Long? = null, renewals: List<Renewal> = emptyList()): List<Move> {
        val model = ListingRenewal.identity(articles, renewals)
        val byId = articles.associateBy { it.id }
        val live = listings.filter { it.live }
        val taken = live.map { it.articleId to SalePlatform.of(it.platform) }.toMutableSet()
        val moves = mutableListOf<Move>()
        for (row in live.sortedBy { it.id }) {
            val sold = byId[row.articleId]?.takeIf { it.status == ArticleStatus.SOLD } ?: continue
            if (onlyFrom != null && sold.id != onlyFrom) continue
            val p = SalePlatform.of(row.platform)
            if (p == SalePlatform.EBAY && row.sku.isNotBlank()) continue
            val key = model(sold)
            val target = articles.filter {
                it.id != sold.id && (it.status == ArticleStatus.ONLINE || it.status == ArticleStatus.DRAFT) &&
                    model(it) == key && (it.id to p) !in taken
            }.minWithOrNull(compareBy<Article> { if (it.status == ArticleStatus.ONLINE) 0 else 1 }.thenBy { it.id }) ?: continue
            taken += target.id to p
            moves += Move(row, sold.id, target.id)
        }
        return moves
    }
}

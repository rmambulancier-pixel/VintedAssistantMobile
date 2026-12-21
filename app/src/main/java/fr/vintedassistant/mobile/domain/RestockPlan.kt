package fr.vintedassistant.mobile.domain

/**
 * Réassort par référence (1.76.2). Un même bijou racheté (même code fournisseur et même variante) forme un seul
 * [StockProduct] aux lots successifs. Les fiches créées quand aucun lot n'avait de pièce libre (copie « quand même »,
 * commande pas encore marquée reçue) restent sans rattachement, ou en trop sur un lot épuisé : leur coût de revient
 * est alors celui de la fiche copiée, pas celui des pièces réellement vendues.
 *
 * Ce plan répartit ces fiches sur les pièces libres, le lot le plus ancien d'abord, la fiche la plus ancienne d'abord.
 * Les fiches déjà bien rattachées ne bougent pas ; les pièces restantes restent en réserve. Rien n'est appliqué ici.
 */
object RestockPlan {
    data class Move(val article: Article, val fromItemId: Long?, val lot: StockLot, val product: StockProduct)

    /**
     * Bijou d'une fiche sans rattachement, reconnu par son titre : identique (sans accents ni casse) au titre d'une
     * fiche rattachée à un seul bijou. Deux bijoux possibles (deux longueurs au même titre) : aucun.
     */
    fun productForTitle(overview: StockOverview, title: String): StockProduct? {
        val key = StockLedger.normalize(title)
        if (key.isBlank()) return null
        return overview.products.filter { p -> p.articles.any { StockLedger.normalize(it.title) == key } }.singleOrNull()
    }

    fun plan(overview: StockOverview, orderId: Long? = null): List<Move> {
        val orphans = overview.unlinked.groupBy { productForTitle(overview, it.title)?.key }
        return overview.products
            .filter { p -> orderId == null || p.lots.any { it.orderId == orderId } }
            .flatMap { p -> planProduct(p, orphans[p.key].orEmpty()) }
    }

    private fun planProduct(p: StockProduct, orphans: List<Article>): List<Move> {
        // Fiches en trop sur un lot (plus de fiches que de pièces) : les plus récentes de ce lot sont à déplacer.
        val extra = p.lots.flatMap { lot ->
            val linked = p.articles.filter { it.purchaseItemId == lot.itemId }.sortedWith(compareBy({ it.createdAt }, { it.id }))
            linked.drop(lot.quantity)
        }
        val candidates = (orphans + extra).distinctBy { it.id }.sortedWith(compareBy({ it.createdAt }, { it.id }))
        if (candidates.isEmpty()) return emptyList()
        val slots = p.lots.filter { it.received }.flatMap { lot -> List(lot.free) { lot } }.toMutableList()
        val moves = mutableListOf<Move>()
        for (a in candidates) {
            val lot = slots.removeFirstOrNull() ?: break
            if (lot.itemId == a.purchaseItemId) continue
            moves += Move(a, a.purchaseItemId, lot, p)
        }
        return moves
    }
}

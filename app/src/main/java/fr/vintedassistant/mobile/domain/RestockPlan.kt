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
    enum class Reason(val label: String) {
        NO_LINK("sans rattachement"),
        EXTRA("en trop sur un lot épuisé"),
        BEFORE_ORDER("créée avant cette commande"),
    }

    data class Move(val article: Article, val fromItemId: Long?, val lot: StockLot, val product: StockProduct,
                    val reason: Reason = Reason.NO_LINK)

    /** Bilan d'un bijou pour une commande, affiché même quand il n'y a rien à répartir. */
    data class Summary(val product: StockProduct, val orders: Int, val bought: Int, val fiches: Int, val reserve: Int, val reserveHere: Int)

    /** Bijous de [orderId] déjà achetés dans une autre commande (le bouton de réassort s'affiche pour eux). */
    fun summaries(overview: StockOverview, orderId: Long): List<Summary> = overview.products
        .filter { p -> p.lots.any { it.orderId == orderId } && p.lots.size > 1 }
        .map { p ->
            Summary(p, p.lots.map { it.orderId }.distinct().size, p.bought, p.articles.size,
                p.lots.filter { it.received }.sumOf { it.free }, p.lots.filter { it.orderId == orderId }.sumOf { it.free })
        }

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
        // Fiche rattachée à un lot commandé après sa création : la pièce ne peut pas venir de ce lot (constaté le
        // 21 déc. : fiches du 7 et du 11 nov. sur la commande du 4 déc.). Elle va au plus ancien lot antérieur à celui-ci qui a une pièce libre.
        val lotOf = p.lots.associateBy { it.itemId }
        val early = p.articles.filter { a -> lotOf[a.purchaseItemId]?.let { a.createdAt < it.orderedAt } == true }
        val reasons = HashMap<Long, Reason>()
        orphans.forEach { reasons[it.id] = Reason.NO_LINK }
        extra.forEach { reasons.putIfAbsent(it.id, Reason.EXTRA) }
        early.forEach { reasons.putIfAbsent(it.id, Reason.BEFORE_ORDER) }
        val candidates = reasons.keys.mapNotNull { id -> (orphans + p.articles).firstOrNull { it.id == id } }
            .sortedWith(compareBy({ it.createdAt }, { it.id }))
        if (candidates.isEmpty()) return emptyList()
        val slots = p.lots.filter { it.received }.flatMap { lot -> List(lot.free) { lot } }.toMutableList()
        val moves = mutableListOf<Move>()
        for (a in candidates) {
            val reason = reasons.getValue(a.id)
            // Fiche créée avant sa commande : un lot plus ancien que celui-ci, le plus ancien libre d'abord.
            val current = lotOf[a.purchaseItemId]
            val i = slots.indexOfFirst { reason != Reason.BEFORE_ORDER || (current != null && it.orderedAt < current.orderedAt) }
            if (i < 0) continue
            val lot = slots.removeAt(i)
            if (lot.itemId == a.purchaseItemId) continue
            moves += Move(a, a.purchaseItemId, lot, p, reason)
            // La pièce libérée sur le lot récent redevient disponible pour une fiche suivante.
            if (reason != Reason.NO_LINK) lotOf[a.purchaseItemId]?.let { slots += it; slots.sortBy { s -> s.orderedAt } }
        }
        return moves
    }
}

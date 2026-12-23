package fr.vintedassistant.mobile.domain

/**
 * Contrôle des chiffres avant affichage et avant export : les mêmes grandeurs, calculées par des chemins différents
 * (accueil, Ventes, Stock, audit de marge), doivent être égales. Un écart est annoncé, jamais corrigé en silence.
 */
object Figures {
    /** [blocking] : ventes ou argent ; le bénéfice n'est pas affiché et les exports sont refusés tant que l'écart dure. */
    data class Mismatch(val label: String, val values: String, val blocking: Boolean = false)

    data class State(val audit: MarginAudit.Report, val mismatches: List<Mismatch>) {
        val blocking: List<Mismatch> get() = mismatches.filter { it.blocking }

        /** Bénéfice projeté des pièces en stock qui ont un prix, toutes charges déduites ; les pièces manquantes n'y sont pas. */
        val upcomingCents: Long get() = audit.pieces.filter { !it.sold && it.state != PieceState.WITHDRAWN.label }.sumOf { it.result?.netCents ?: 0L }
        val unpriced: Int get() = audit.pieces.count { !it.sold && it.state != PieceState.WITHDRAWN.label && it.result == null }
    }

    fun compute(
        articles: List<Article>, sales: List<Sale>, listings: List<PlatformListing>, orders: List<PurchaseOrder>, supplies: List<Supply>,
        params: NetMargin.Params, now: Long, ebay: MarginAudit.EbayRules = MarginAudit.EbayRules(),
    ): State {
        val rate = params.effectiveContributionBp + params.effectiveTaxBp
        val stats = computeDashboard(articles, sales, DashboardSettings(rate, 21, 10), now, supplies = supplies, listings = listings)
        val board = StockBoard.build(StockLedger.build(orders, articles), sales)
        val audit = MarginAudit.build(articles, sales, listings, orders, supplies, params, now, ebay)
        val tallies = PlatformTally.of(articles, listings.filter { it.live }, always = MultiListing.PLATFORMS)
        return State(audit, check(stats, board, sales, audit, tallies, params))
    }

    fun check(stats: DashboardStats, board: StockBoard, sales: List<Sale>, audit: MarginAudit.Report, tallies: List<PlatformTally.Tally>, params: NetMargin.Params): List<Mismatch> {
        val out = mutableListOf<Mismatch>()
        fun same(label: String, vararg values: Pair<String, Long>, money: Boolean = false, blocking: Boolean = money) {
            if (values.map { it.second }.distinct().size > 1)
                out += Mismatch(label, values.joinToString(", ") { (who, v) -> "$who ${if (money) Money.formatEuros(v) else v}" }, blocking)
        }
        val period = NetMargin.ofPeriod(sales, params)
        val counted = sales.filter { it.counted }
        val rest = audit.pieces.filter { !it.sold && it.state != PieceState.WITHDRAWN.label }
        same("Ventes comptées", "accueil" to stats.totalSalesCount.toLong(), "Ventes" to counted.size.toLong(), "audit" to audit.global.soldCount.toLong(), blocking = true)
        same("Chiffre d'affaires", "accueil" to stats.totalRevenueCents, "Ventes" to period.revenueCents, "audit" to audit.global.receiptsCents, money = true)
        same("Bénéfice après charges", "accueil" to stats.totalNetCents, "Ventes" to period.netCents, "audit" to audit.global.consumed.netCents, money = true)
        same("Colis en route", "Ventes" to counted.count { it.onTheWay && it.articleId != null }.toLong(), "stock" to board.shipping.toLong())
        same("Pièces chez moi", "stock" to (board.inHand - board.toShip).toLong(), "audit" to rest.size.toLong())
        same("Pièces manquantes", "stock" to board.neverReceived.toLong(), "audit" to (audit.gap.missingPaid + audit.gap.missingFree).toLong())
        tallies.filter { it.pieces > board.inHand }.forEach { out += Mismatch("Pièces en annonce sur ${it.platform.label}", "${it.pieces} annoncées, ${board.inHand} chez moi") }
        return out
    }

    fun text(list: List<Mismatch>): String = list.joinToString("\n") { "${it.label} : ${it.values}." }
}

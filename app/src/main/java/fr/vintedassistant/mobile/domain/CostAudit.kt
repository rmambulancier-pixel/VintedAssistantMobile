package fr.vintedassistant.mobile.domain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Compare le coût déduit de chaque vente au coût réellement payé pour son lot. Ne modifie rien : il classe les écarts
 * en corrections, arrondis (moins de 20 centimes) et lignes bloquées, qui ne peuvent jamais être corrigées.
 */
object CostAudit {
    const val ROUNDING_LIMIT_CENTS = 20L

    enum class Kind { FIX, ROUNDING, BLOCKED }

    data class Line(
        val saleId: Long,
        val soldAt: Long,
        val title: String,
        val lotName: String,
        val lotOrderRef: String,
        val lotDate: Long,
        val currentCents: Long,
        val lotCents: Long,
        val kind: Kind,
        /** Raison du blocage, vide sinon. */
        val reason: String = "",
    ) {
        /** Effet sur le bénéfice : positif si trop de coût avait été déduit. */
        val gainCents: Long get() = currentCents - lotCents
        val selectable: Boolean get() = kind != Kind.BLOCKED
    }

    data class Report(val lines: List<Line>, val withoutLot: Int) {
        fun of(kind: Kind) = lines.filter { it.kind == kind }

        /** Somme des écarts cochés ; une ligne bloquée ne compte jamais, même désignée. */
        fun gain(checked: Set<Long>): Long = lines.filter { it.selectable && it.saleId in checked }.sumOf { it.gainCents }
    }

    fun build(sales: List<Sale>, articles: List<Article>, orders: List<PurchaseOrder>, zone: ZoneId = ZoneId.systemDefault()): Report {
        fun day(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
        val byArticle = articles.associateBy { it.id }
        val lots = orders.flatMap { o -> o.items.map { it.id to (o to it) } }.toMap()
        val attached = articles.mapNotNull { it.purchaseItemId }.groupingBy { it }.eachCount()
        var withoutLot = 0
        val lines = sales.filter { it.counted }.mapNotNull { s ->
            val lot = s.articleId?.let(byArticle::get)?.purchaseItemId?.let(lots::get)
            if (lot == null) { withoutLot++; return@mapNotNull null }
            val (order, item) = lot
            if (s.costCents == item.landedUnitCents) return@mapNotNull null
            val reason = when {
                !s.dateKnown -> "date de vente inconnue"
                day(order.orderedAt).isAfter(day(s.soldAt)) -> "lot postérieur à la vente"
                !order.received -> "lot pas encore reçu"
                (attached[item.id] ?: 0) > item.delivered -> "plus de fiches rattachées à ce lot que de pièces reçues"
                else -> ""
            }
            val kind = when {
                reason.isNotEmpty() -> Kind.BLOCKED
                kotlin.math.abs(s.costCents - item.landedUnitCents) < ROUNDING_LIMIT_CENTS -> Kind.ROUNDING
                else -> Kind.FIX
            }
            Line(s.id, s.soldAt, s.title, item.name, order.orderRef, order.orderedAt, s.costCents, item.landedUnitCents, kind, reason)
        }
        return Report(lines.sortedBy { it.soldAt }, withoutLot)
    }
}

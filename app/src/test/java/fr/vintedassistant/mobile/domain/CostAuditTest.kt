package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/** Données inventées. */
class CostAuditTest {
    private fun at(d: String) = LocalDate.parse(d).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() + 3_600_000
    private fun item(id: Long, order: Long, cost: Long, qty: Int = 10) = PurchaseItem(id, order, "Lot $id", null, cost, qty, cost, 0)
    private val orders = listOf(
        PurchaseOrder(1, "Fournisseur", "A", at("2025-01-10"), 0, 0, 0, listOf(item(1, 1, 50), item(3, 1, 50, qty = 1))),
        PurchaseOrder(2, "Fournisseur", "B", at("2025-03-01"), 0, 0, 0, listOf(item(2, 2, 200))),
    )
    private fun article(id: Long, lot: Long?) = Article(id = id, title = "Bijou $id", costCents = 0, priceCents = 900, status = ArticleStatus.SOLD, createdAt = 0, purchaseItemId = lot)
    private fun sale(id: Long, cost: Long, day: String = "2025-02-01") =
        Sale(id, id, "Bijou $id", "", 900, cost, 0, at(day), null)

    private val articles = listOf(article(1, 1), article(2, 1), article(3, 2), article(4, 1), article(5, null), article(6, 3), article(7, 3))
    private val sales = listOf(sale(1, 300), sale(2, 45), sale(3, 180), sale(4, 50), sale(5, 70), sale(6, 90), sale(7, 90))
    private val report = CostAudit.build(sales, articles, orders, ZoneOffset.UTC)

    @Test fun `correction, arrondi et blocage sont separes`() {
        assertEquals(listOf(1L), report.of(CostAudit.Kind.FIX).map { it.saleId })
        assertEquals(listOf(2L), report.of(CostAudit.Kind.ROUNDING).map { it.saleId })
        assertEquals(setOf(3L, 6L, 7L), report.of(CostAudit.Kind.BLOCKED).map { it.saleId }.toSet())
        assertEquals(1, report.withoutLot)
    }

    @Test fun `un lot posterieur a la vente est bloque et ne compte jamais`() {
        val line = report.lines.single { it.saleId == 3L }
        assertEquals("lot postérieur à la vente", line.reason)
        assertEquals(0L, report.gain(setOf(3L)))
    }

    @Test fun `un lot sur attribue est bloque`() {
        assertEquals("plus de fiches rattachées à ce lot que de pièces reçues", report.lines.single { it.saleId == 6L }.reason)
    }

    @Test fun `le total suit les cases cochees`() {
        assertEquals(0L, report.gain(emptySet()))
        assertEquals(250L, report.gain(setOf(1L)))
        assertEquals(245L, report.gain(setOf(1L, 2L)))
    }

    @Test fun `une ligne corrigee n'est plus proposee`() {
        val after = sales.map { if (it.id == 1L) it.copy(costCents = 50) else it }
        assertEquals(emptyList<CostAudit.Line>(), CostAudit.build(after, articles, orders, ZoneOffset.UTC).of(CostAudit.Kind.FIX))
    }
}

package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class AccountingBookTest {
    private fun ms(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    private fun sale(id: Long, cents: Long, sold: Long, platform: String = "Vinted", released: Long? = null, received: Long? = null,
        status: ShippingStatus = ShippingStatus.DELIVERED, refunded: Long? = null, buyer: String = "a") = Sale(
        id = id, articleId = null, title = "Collier", category = "", salePriceCents = cents, costCents = 0, feesCents = 0,
        soldAt = sold, listedAt = null, buyer = buyer, platform = platform, fundsReleasedAt = released, payoutReceivedAt = received,
        shippingStatus = status, refundedAt = refunded,
    )
    private fun book(sales: List<Sale>) = AccountingBook.build(2026, sales, emptyList(), emptyList(), ZoneOffset.UTC)

    @Test fun recetteDateeAuPremierDesDeuxVersements() {
        val b = book(listOf(sale(1, 900, ms(2025, 12, 30), released = ms(2026, 1, 3), received = ms(2026, 2, 1))))
        assertEquals(LocalDate.of(2026, 1, 3), b.receipts.single().date)
        assertEquals(900, b.receiptsCents)
    }

    @Test fun venteSansArgentConstateResteHorsDuLivre() {
        val b = book(listOf(sale(2, 700, ms(2026, 3, 1))))
        assertTrue(b.receipts.isEmpty())
        assertEquals(1, b.pending.size)
    }

    @Test fun venteDirecteEncaisseeLeJourMeme() =
        assertEquals(500, book(listOf(sale(3, 500, ms(2026, 4, 1), platform = "Vente directe"))).receiptsCents)

    @Test fun remboursementEnLigneNegativeEtAnnulationSimpleAbsente() {
        val refunded = sale(4, 800, ms(2026, 5, 1), received = ms(2026, 5, 9), status = ShippingStatus.CANCELLED, refunded = ms(2026, 6, 1))
        val cancelled = sale(5, 800, ms(2026, 5, 1), released = ms(2026, 5, 2), status = ShippingStatus.CANCELLED)
        val b = book(listOf(refunded, cancelled))
        assertEquals(listOf(800L, -800L), b.receipts.map { it.amountCents })
        assertEquals(0, b.receiptsCents)
    }

    @Test fun achatsDeLAnneeAvecFraisEtFournitures() {
        val order = PurchaseOrder(1, "Fournisseur", "R1", ms(2026, 2, 2), 1000, 200, 50, emptyList())
        val supply = Supply(7, ms(2026, 3, 3), "Pochettes", SupplyKind.PACKAGING, "Boutique", 10, 300, true)
        val b = AccountingBook.build(2026, emptyList(), listOf(order), listOf(supply), ZoneOffset.UTC)
        assertEquals(1550, b.purchasesCents)
        assertEquals(listOf("R1", "F7"), b.purchases.map { it.reference })
        assertTrue(AccountingBook.purchasesCsv(b).contains("\"Carte bancaire en ligne\""))
    }

    @Test fun celluleJamaisPriseePourUneFormule() {
        val b = book(listOf(sale(6, 100, ms(2026, 1, 1), received = ms(2026, 1, 2), buyer = "=1+1")))
        assertTrue(AccountingBook.receiptsCsv(b).contains("\"'=1+1\""))
        assertTrue(AccountingBook.receiptsCsv(b).contains(";1,00;"))
    }
}

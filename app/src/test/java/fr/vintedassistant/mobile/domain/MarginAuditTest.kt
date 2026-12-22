package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Données inventées. */
class MarginAuditTest {
    private val params = MarginAudit.prudent(NetMargin.Params(acre = true, taxRateBp = 500, floorBp = 6000, targetBp = 6200))

    private fun article(id: Long, status: ArticleStatus, price: Long) = Article(
        id = id, title = "Bague test", costCents = 100, priceCents = price, status = status, createdAt = 0, purchaseItemId = 1,
    )
    private fun sale(id: Long, article: Long?, status: ShippingStatus = ShippingStatus.DELIVERED) = Sale(
        id = id, articleId = article, title = "Bague test", category = "", salePriceCents = 1000, costCents = 100, feesCents = 0,
        soldAt = 0, listedAt = null, buyer = "personne_secrete", packagingCents = 50, shippingStatus = status,
    )
    private val item = PurchaseItem(1, 1, "Bague test", null, 80, 4, 100, 2)
    private val order = PurchaseOrder(1, "Fournisseur", "T1", 0, 320, 80, 0, listOf(item))

    private fun report(sales: List<Sale>) = MarginAudit.build(
        listOf(article(1, ArticleStatus.SOLD, 1000), article(2, ArticleStatus.ONLINE, 900)), sales, emptyList(), listOf(order),
        emptyList(), params, 0,
    )

    @Test fun cotisationsPrudentesEtImpotZero() {
        assertEquals(1240, params.effectiveContributionBp)
        assertEquals(0, params.effectiveTaxBp)
    }

    @Test fun chaqueExemplaireUneSeuleFois() {
        val r = report(listOf(sale(9, 1)))
        assertEquals(listOf("F2", "L1-1", "L1-2", "V9"), r.pieces.map { it.id }.sorted())
        val ref = r.references.single()
        assertEquals(listOf(4, 1, 3), listOf(ref.bought, ref.sold, ref.inStock))
        // 10,00 − 1,00 − 0,50 − 1,24
        assertEquals(726, ref.result.netCents)
        assertEquals(1000 - 320 - 80 - 124L, r.global.cashCents)
    }

    @Test fun venteAnnuleeExclueEtAucunAcheteurExporte() {
        val r = report(listOf(sale(9, 1), sale(10, 1, ShippingStatus.CANCELLED), sale(11, null)))
        assertEquals(2, r.global.soldCount)
        assertEquals(2000, r.references.sumOf { it.result.revenueCents })
        val all = MarginAudit.piecesCsv(r) + MarginAudit.referencesCsv(r) + MarginAudit.summary(r, params)
        assertFalse(all.contains("personne_secrete"))
        assertTrue(all.contains("non connu"))
    }
}

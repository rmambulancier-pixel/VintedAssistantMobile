package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SaleRulesTest {
    private val now = 400 * DAY_MS

    private fun sale(status: ShippingStatus, soldDaysAgo: Int, shippedDaysAgo: Int? = null, buyer: String = "lea", price: Long = 500, title: String = "Ange doré") =
        Sale(1, 1, title, "", price, 61, 0, now - soldDaysAgo * DAY_MS, null, buyer = buyer, shippingStatus = status,
            shippedAt = shippedDaysAgo?.let { now - it * DAY_MS })

    @Test fun `colis livre d'office dix jours apres le depot`() {
        assertTrue(SaleRules.presumedDelivered(sale(ShippingStatus.SHIPPED, 12, shippedDaysAgo = 10), now))
        assertFalse(SaleRules.presumedDelivered(sale(ShippingStatus.SHIPPED, 12, shippedDaysAgo = 9), now))
        // Date de dépôt inconnue : la date de vente.
        assertTrue(SaleRules.presumedDelivered(sale(ShippingStatus.SHIPPED, 11), now))
        assertFalse(SaleRules.presumedDelivered(sale(ShippingStatus.TO_SHIP, 30), now))
        assertFalse(SaleRules.presumedDelivered(sale(ShippingStatus.LOST, 30, 30), now))
    }

    @Test fun `doublon de vente`() {
        val a = sale(ShippingStatus.TO_SHIP, 0, buyer = "mushu42")
        val b = a.copy(id = 2, articleId = 2, title = "Bracelet Ange Gardien Doré Ajustable Neuf", buyer = " MUSHU42")
        assertTrue(SaleRules.lookDuplicate(a, b))
        assertFalse(SaleRules.lookDuplicate(a, b.copy(buyer = "zoe")))
        assertFalse(SaleRules.lookDuplicate(a, b.copy(platform = "eBay")))
        assertFalse(SaleRules.lookDuplicate(a, b.copy(soldAt = a.soldAt - 3 * DAY_MS)))
        assertFalse(SaleRules.lookDuplicate(a.copy(buyer = ""), b.copy(buyer = "")))
        assertFalse(SaleRules.lookDuplicate(a, b.copy(shippingStatus = ShippingStatus.CANCELLED)))
        // Prix différent et autre bijou : un vrai lot.
        assertFalse(SaleRules.lookDuplicate(a, b.copy(title = "Collier tennis 45 cm strass", salePriceCents = 700)))
        // Colis perdu : la vente compte toujours.
        assertTrue(a.copy(shippingStatus = ShippingStatus.LOST).counted)
    }

    @Test fun `colis perdu dans le registre et le tableau du stock`() {
        val sold = Article(7, "Ange doré", 61, 500, ArticleStatus.SOLD, 0)
        val lost = Sale(9, 7, "Ange doré", "", 0, 61, 0, now, null, shippingStatus = ShippingStatus.LOST)
        assertEquals(StockRegister.State.LOST_PARCEL, StockRegister.stateOf(sold, lost))
        assertEquals(StockRegister.Group.LOST, StockRegister.State.LOST_PARCEL.group)
        val board = StockBoard.build(StockOverview(emptyList(), listOf(sold)), listOf(lost))
        assertEquals(1, board.lostParcels)
        assertEquals(0, board.done)
        assertEquals(1, board.total)
        assertEquals(ShippingStatus.LOST, ShippingStatus.fromLabel("Colis perdu"))
    }
}

package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Parcours retour sur exemples inventés : cliente mécontente et colis non récupéré. */
class ReturnsTest {
    @Test
    fun disputeFlow() {
        assertEquals(ShippingStatus.RETURN_DISPUTE, ReturnFlow.reported(ReturnFlow.DISPUTE, ShippingStatus.DELIVERED))
        assertEquals(ShippingStatus.RETURN_TRANSIT, ReturnFlow.transit(ShippingStatus.RETURN_DISPUTE))
        assertEquals(ShippingStatus.CANCELLED, ReturnFlow.received(ShippingStatus.RETURN_TRANSIT))
    }

    @Test
    fun unclaimedFlow() {
        assertEquals(ShippingStatus.UNCLAIMED, ReturnFlow.reported(ReturnFlow.UNCLAIMED, ShippingStatus.SHIPPED))
        assertEquals(ShippingStatus.CANCELLED, ReturnFlow.received(ShippingStatus.UNCLAIMED))
    }

    @Test
    fun invalidTransitions() {
        assertNull(ReturnFlow.reported(ReturnFlow.DISPUTE, ShippingStatus.TO_SHIP))
        assertNull(ReturnFlow.reported(ReturnFlow.UNCLAIMED, ShippingStatus.DELIVERED))
        assertNull(ReturnFlow.received(ShippingStatus.DELIVERED))
        assertNull(ReturnFlow.transit(ShippingStatus.UNCLAIMED))
    }

    @Test
    fun disputeRejectedKeepsSale() {
        assertEquals(ShippingStatus.DELIVERED, ReturnFlow.disputeRejected(ShippingStatus.RETURN_DISPUTE))
    }

    @Test
    fun saleCountsUntilRefund() {
        val base = Sale(1, 1, "Collier exemple", "Bijoux", 1000, 100, 0, 0, null)
        assertEquals(true, base.copy(shippingStatus = ShippingStatus.UNCLAIMED).counted)
        assertEquals(false, base.copy(shippingStatus = ShippingStatus.CANCELLED).counted)
        assertEquals(true, base.copy(shippingStatus = ShippingStatus.RETURN_TRANSIT).inReturn)
    }
}

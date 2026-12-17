package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Suivi des virements (1.61.0) : exemples inventés, aucune donnée réelle. */
class PayoutsTest {

    private val day = DAY_MS
    private val now = 100 * day

    private fun sale(
        id: Long,
        platform: String = "Vinted",
        price: Long = 1000,
        fees: Long = 0,
        soldAt: Long = 90 * day,
        status: ShippingStatus = ShippingStatus.DELIVERED,
        deliveredAt: Long? = null,
        releasedAt: Long? = null,
        paidAt: Long? = null,
        dateKnown: Boolean = true,
    ) = Sale(
        id = id, articleId = id, title = "Article inventé $id", category = "",
        salePriceCents = price, costCents = 100, feesCents = fees, soldAt = soldAt,
        listedAt = null, shippingStatus = status, platform = platform, dateKnown = dateKnown,
        deliveredAt = deliveredAt, fundsReleasedAt = releasedAt, payoutReceivedAt = paidAt,
    )

    @Test
    fun netAttenduPrixMoinsFrais() {
        assertEquals(850L, Payouts.netExpectedCents(sale(1, price = 1000, fees = 150)))
        assertEquals(1000L, Payouts.netExpectedCents(sale(2)))
    }

    @Test
    fun statutsDerivesDesDatesConstatees() {
        assertEquals(Payouts.Status.WAITING, Payouts.status(sale(1)))
        assertEquals(Payouts.Status.RELEASED, Payouts.status(sale(2, releasedAt = 95 * day)))
        assertEquals(Payouts.Status.PAID, Payouts.status(sale(3, releasedAt = 95 * day, paidAt = 97 * day)))
        // Viré sans libération datée : le virement reçu prime.
        assertEquals(Payouts.Status.PAID, Payouts.status(sale(4, paidAt = 97 * day)))
        // Vente annulée : hors suivi.
        assertNull(Payouts.status(sale(5, status = ShippingStatus.CANCELLED)))
    }

    @Test
    fun joursAttenteDepuisLivraisonSinonVente() {
        assertEquals(5L, Payouts.waitingDays(sale(1, deliveredAt = 95 * day), now))
        assertEquals(10L, Payouts.waitingDays(sale(2), now))
        // Date de vente inconnue et pas de livraison datée : aucune base honnête.
        assertNull(Payouts.waitingDays(sale(3, dateKnown = false), now))
        // Déjà virée : plus d'attente.
        assertNull(Payouts.waitingDays(sale(4, paidAt = 99 * day), now))
    }

    @Test
    fun totauxParPlateforme() {
        val sales = listOf(
            sale(1, price = 1000, paidAt = 97 * day),
            sale(2, price = 500, fees = 50, releasedAt = 96 * day),
            sale(3, price = 800),
            sale(4, platform = "eBay", price = 2000, fees = 240),
            sale(5, platform = "Vente directe", price = 300),
            sale(6, price = 700, status = ShippingStatus.CANCELLED),
        )
        val totals = Payouts.totalsByPlatform(sales)
        assertEquals(listOf("Vinted", "eBay"), totals.map { it.platform })
        val vinted = totals.first { it.platform == "Vinted" }
        assertEquals(1000L, vinted.receivedCents)
        assertEquals(450L, vinted.releasedCents)
        assertEquals(800L, vinted.waitingCents)
        assertEquals(1250L, vinted.pendingCents)
        assertEquals(1, vinted.paidCount)
        val ebay = totals.first { it.platform == "eBay" }
        assertEquals(1760L, ebay.waitingCents)
        assertEquals(0L, ebay.receivedCents)
    }

    @Test
    fun enAttentePlusAnciennesDabord() {
        val sales = listOf(
            sale(1, soldAt = 95 * day),
            sale(2, soldAt = 80 * day, deliveredAt = 85 * day),
            sale(3, soldAt = 70 * day, paidAt = 75 * day),
            sale(4, soldAt = 60 * day, status = ShippingStatus.CANCELLED),
        )
        assertEquals(listOf(2L, 1L), Payouts.pending(sales).map { it.id })
    }

    @Test
    fun propositionFifoBorneeParExcedentBancaire() {
        val sales = listOf(
            sale(1, price = 1000, soldAt = 80 * day, paidAt = 85 * day),
            sale(2, price = 500, soldAt = 85 * day),
            sale(3, price = 800, soldAt = 90 * day),
            sale(4, price = 300, soldAt = 95 * day),
        )
        // Banque : 1 000 déjà marqués + 1 300 d'excédent : couvre 500 + 800, pas les 300 suivants.
        assertEquals(listOf(2L, 3L), Payouts.fifoProposal(sales, "Vinted", 2300).map { it.id })
        // Excédent insuffisant pour la plus ancienne : on saute à celle qui tient, sans inventer.
        assertEquals(listOf(4L), Payouts.fifoProposal(sales, "Vinted", 1400).map { it.id })
        // Aucun excédent : aucune proposition.
        assertTrue(Payouts.fifoProposal(sales, "Vinted", 1000).isEmpty())
        assertTrue(Payouts.fifoProposal(sales, "Vinted", 0).isEmpty())
        // Autre plateforme : rien.
        assertTrue(Payouts.fifoProposal(sales, "eBay", 99999).isEmpty())
    }

    @Test
    fun depopSuiviCommeLesAutresPlateformes() {
        // Vente Depop inventée : 10 € et 3 € d'envoi, frais Depop et PayPal estimés sur 13 €.
        val fees = DepopFees.estimateCents(1000, 300)
        val sales = listOf(
            sale(1, platform = "Depop", price = 1000, fees = fees),
            sale(2, platform = "Depop", price = 800, fees = 150, releasedAt = 96 * day),
            sale(3, platform = "Depop", price = 700, fees = 130, releasedAt = 96 * day, paidAt = 98 * day),
        )
        val depop = Payouts.totalsByPlatform(sales).single()
        assertEquals("Depop", depop.platform)
        assertEquals(1000L - fees, depop.waitingCents)
        assertEquals(650L, depop.releasedCents)
        assertEquals(570L, depop.receivedCents)
        assertEquals(listOf(1L, 2L), Payouts.pending(sales).map { it.id })
        assertEquals(Payouts.Status.RELEASED, Payouts.status(sales[1]))
        // Les virements Depop arrivent en banque au nom de PayPal : rien n'est apparié à Depop.
        assertTrue(Payouts.fifoProposal(sales, "Depop", 0).isEmpty())
        assertTrue(Payouts.stepsNote("Depop")!!.contains("PayPal"))
        assertNull(Payouts.stepsNote("Vinted"))
    }
}

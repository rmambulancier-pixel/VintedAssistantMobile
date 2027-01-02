package fr.vintedassistant.mobile.domain

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Montants et dates inventés. */
class EbayBalanceTest {
    private fun d(day: Int) = LocalDate.of(2026, 3, day)
    private fun sale(id: Long, day: Int, net: Long) = FundsTracking.FundsSale(id, "eBay", net, net, d(day))
    private fun out(day: Int, amount: Long) = FundsTracking.Transfer("t$day", d(day), amount, "eBay")

    private val sales = listOf(sale(1, 1, 500), sale(2, 5, 800), sale(3, 5, 900), sale(4, 12, 400))
    private val transfers = listOf(out(6, 500), out(10, 700), out(15, 750), out(20, 650))

    @Test fun `les retraits du solde soldent les ventes dans l'ordre`() {
        val r = FundsTracking.reconcile(sales, transfers, emptyList(), 0)
        assertEquals(listOf(1L), r.links["t6"])
        assertEquals(emptyList<Long>(), r.links["t10"])
        assertEquals(listOf(2L), r.links["t15"])
        assertEquals(listOf(3L, 4L), r.links["t20"])
        assertEquals(emptyList<FundsTracking.Review>(), r.reviews)
        // Deuxième lecture : rien de nouveau.
        val again = FundsTracking.reconcile(sales, transfers, r.newDecisions, 1)
        assertEquals(emptyList<FundsTracking.Decision>(), again.newDecisions)
    }

    @Test fun `un appariement par montant errone est remplace`() {
        val old = FundsTracking.record(emptyList(), FundsTracking.Kind.CONFIRMED, "t6", listOf(2L), 0)
        val r = FundsTracking.reconcile(sales, transfers, old, 1)
        assertEquals(listOf(1L), r.links["t6"])
        assertEquals(listOf(listOf(1L)), FundsTracking.shown(old + r.newDecisions).filter { it.transferId == "t6" }.map { it.saleIds })
    }

    @Test fun `un retrait ne paie jamais une vente future et le reste est signale`() {
        val r = FundsTracking.reconcile(listOf(sale(1, 1, 500), sale(2, 20, 300)), listOf(out(6, 800)), emptyList(), 0)
        assertEquals(listOf(1L), r.links["t6"])
        assertEquals(FundsTracking.Issue.NO_MATCH, r.reviews.single().issue)
    }

    @Test fun `une repartition annulee n'est pas refaite`() {
        val r = FundsTracking.reconcile(sales, transfers, emptyList(), 0)
        val journal = FundsTracking.undo(r.newDecisions, r.newDecisions.first { it.transferId == "t6" }.seq, 1)
        val again = FundsTracking.reconcile(sales, transfers, journal, 2)
        assertNull(again.links["t6"]?.takeIf { it.isNotEmpty() })
        assertEquals(emptyList<FundsTracking.Decision>(), again.newDecisions.filter { it.transferId == "t6" })
    }

    @Test fun `net eBay avec port acheteur et bordereau, une seule fois`() {
        val fix = EbayNet.fix(1000, 0, "Commande eBay X", 1000, 350, 280, 0)!!
        assertEquals(1350L, fix.priceCents)
        assertEquals(280L, fix.feesCents)
        assertNull(EbayNet.fix(fix.priceCents, fix.feesCents, fix.notes, 1000, 350, 280, 0))
    }

    @Test fun `prix retouche a la main conserve, bordereau ajoute plus tard`() {
        val first = EbayNet.fix(1200, 0, "n", 1000, 350, 0, 0)
        assertNull(first)
        assertEquals(280L, EbayNet.fix(1200, 0, "n", 1000, 350, 280, 0)!!.feesCents)
        assertEquals(1200L, EbayNet.fix(1200, 0, "n", 1000, 350, 280, 0)!!.priceCents)
    }

    @Test fun `la commande donne le port paye par l'acheteur`() {
        val json = """{"orders":[{"orderId":"A","creationDate":"2026-03-01T10:00:00Z","lineItems":[
            {"lineItemId":"1","quantity":1,"lineItemCost":{"value":"10.00"},"deliveryCost":{"shippingCost":{"value":"3.50"}}}]}]}"""
        assertEquals(350L, Ebay.parseOrders(json).single().deliveryCents)
    }
}

class EbayLabelTest {
    @Test fun `un frais egal au tarif du port devient le cout du bordereau`() {
        val fix = EbayNet.fix(1000, 350, "n", 1000, 0, 280, 350, 350)!!
        assertEquals(280L, fix.feesCents)
        assertEquals(1000L, fix.priceCents)
        assertNull(EbayNet.fix(1000, fix.feesCents, fix.notes, 1000, 0, 280, 350, 350))
        // Frais saisi à la main, différent du tarif : conservé.
        assertNull(EbayNet.fix(1000, 410, "n", 1000, 0, 280, 350, 350))
    }
}

package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarginFactsTest {
    private val params = NetMargin.Params(floorBp = 5_000, targetBp = 5_500)
    private fun sale(platform: String, cost: Long = 100, fees: Long = 0, pack: Long = 9) =
        Sale(1, 1, "Bague", "", 1_000, cost, fees, 0, null, platform = platform, packagingCents = pack)

    @Test fun `avant la vente, toujours une estimation`() {
        val b = NetMargin.compute(1_000, 100, 0, 9, params = params)
        assertEquals(listOf("frais réels"), MarginFacts.forecast(100, 40))
        assertTrue(MarginFacts.percent(b, MarginFacts.forecast(100, 40))!!.endsWith("% estimé"))
        assertEquals(listOf("poids emballé", "frais réels"), MarginFacts.forecast(100, 0))
        assertNull("sans coût d'achat, aucun pourcentage", MarginFacts.percent(b, MarginFacts.forecast(0, 40)))
    }

    @Test fun `vente enregistree, certaine seulement si tout est note`() {
        assertTrue(MarginFacts.ofSale(sale("Vinted")).isEmpty())
        assertEquals(1, MarginFacts.ofSale(sale("Vinted", pack = 0)).size)
        assertEquals(listOf("étiquette eBay"), MarginFacts.ofSale(sale("eBay")))
        assertTrue(MarginFacts.ofSale(sale("eBay", fees = 278)).isEmpty())
        assertEquals(listOf(MarginFacts.COST), MarginFacts.ofSale(sale("Vinted", cost = 0)))
    }

    @Test fun `alerte d'une fiche annoncee comme estimee`() {
        val b = NetMargin.compute(200, 100, 0, 9, params = params)
        val (alert, _) = NetMargin.decide("fiche:1", "Fiche", b, null, estimated = true)
        assertTrue(alert!!.title.startsWith("Bénéfice net estimé") && "toutes charges" !in alert.text)
        val (sure, _) = NetMargin.decide("vente:1", "Vente", b, null)
        assertTrue("toutes charges comprises" in sure!!.text)
    }

    @Test fun `ebay, port facture et etiquette sont deux montants`() {
        // 8,00 + 3,50 encaissés ; 1,00 d'achat, 0,09 d'emballage, 2,78 d'étiquette, 12,4 % de 11,50 = 1,43.
        val b = EbayShipping(0, 350, 278).net(800, 100, 9, NetMargin.Params())!!
        assertEquals(1_150L, b.revenueCents)
        assertEquals(1_150L - 100 - 9 - 278 - 143, b.netCents)
        assertNull(EbayShipping(0, 350, 0).net(800, 100, 9, params))
        // Livraison offerte : rien d'encaissé en plus ; l'étiquette renseignée remplace le montant du réglage eBay.
        assertEquals(800L, EbayShipping(278, 350, 0).net(800, 100, 9, params)!!.revenueCents)
        assertEquals(300L, EbayShipping(278, 350, 300).net(800, 100, 9, params)!!.shippingCents)
    }

    @Test fun `pilote ebay, rien ne baisse sans etiquette ni sous le plancher`() {
        assertTrue(EbayAutopilot.marginProblem(800, 100, 9, EbayShipping(0, 350, 0), params)!!.contains("étiquette"))
        assertNull(EbayAutopilot.marginProblem(800, 100, 9, EbayShipping(0, 350, 278), params))
        assertNotNull(EbayAutopilot.marginProblem(800, 100, 9, EbayShipping(0, 350, 278), params.copy(floorBp = 6_000)))
        assertNotNull(EbayAutopilot.marginProblem(800, 100, 9, EbayShipping(0, 350, 278), NetMargin.Params()))
        // Livraison offerte, étiquette non renseignée : même décision que l'ancien calcul, l'envoi n'est pas compté deux fois.
        for (price in 300L..2_500L step 7) assertEquals(
            "$price", EbayAutopilot.keepsMargin(price, 100 + 278, 9, params), EbayAutopilot.marginProblem(price, 100 + 278, 9, EbayShipping(278, 350, 0), params) == null,
        )
    }

    @Test fun `emballage prevu, la fourniture en stock passe avant la valeur par defaut`() {
        fun supply(q: Int, amount: Long) = Supply(1, 1, "Pochette", SupplyKind.entries.first(), "", q, amount, true, "")
        assertEquals(9L, Supplies.forecastCents(emptyList(), emptyList(), "Vinted", 9))
        assertEquals(12L, Supplies.forecastCents(listOf(supply(10, 120)), emptyList(), "Vinted", 9))
        assertEquals("offerte, donc zéro", 0L, Supplies.forecastCents(listOf(supply(10, 0)), emptyList(), "Vinted", 9))
        assertEquals(0L, Supplies.packagingCents(emptyList(), emptyList(), "Vinted"))
        assertFalse(NetMargin.compute(800, 100, 0, 9, params = params).netCents == NetMargin.compute(800, 100, 0, params = params).netCents)
    }
}

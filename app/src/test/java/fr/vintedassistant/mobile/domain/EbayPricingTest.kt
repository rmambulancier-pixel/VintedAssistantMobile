package fr.vintedassistant.mobile.domain

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EbayPricingTest {
    private fun piece(id: Long, cost: Long = 150, floor: Long? = null) =
        Article(id, "Trèfle $id", cost, 500, ArticleStatus.ONLINE, 0, floorPriceCents = floor)

    @Test
    fun buyerPriceMatchesTheShop() {
        // Prix affichés de la boutique le 5 décembre.
        assertEquals(384, EbayPricing.buyerPrice(350))
        assertEquals(438, EbayPricing.buyerPrice(400))
        assertEquals(545, EbayPricing.buyerPrice(500))
        assertEquals(866, EbayPricing.buyerPrice(800))
        assertEquals(919, EbayPricing.buyerPrice(850))
        assertEquals(1080, EbayPricing.buyerPrice(1000))
        // 7 % jusqu'à 20 €, 4 % au-delà : 0,10 + 1,40 + 0,20.
        assertEquals(170, EbayPricing.buyerFee(2500))
    }

    @Test
    fun itemPriceLandsOnTheTier() {
        assertEquals(729, EbayPricing.itemFor(790))
        assertEquals(823, EbayPricing.itemFor(890))
        assertEquals(916, EbayPricing.itemFor(990))
        assertEquals(1197, EbayPricing.itemFor(1290))
        assertEquals(1384, EbayPricing.itemFor(1490))
        for (total in listOf(790L, 890L, 990L, 1290L, 1490L, 2490L)) {
            val item = EbayPricing.itemFor(total)
            assertTrue(EbayPricing.buyerPrice(item) <= total)
            assertTrue(EbayPricing.buyerPrice(item + 1) > total)
        }
    }

    @Test
    fun tierIsTheNextNinety() {
        assertEquals(990, EbayPricing.tierAtOrAbove(895))
        assertEquals(790, EbayPricing.tierAtOrAbove(790))
        assertEquals(790, EbayPricing.tierAtOrAbove(734))
        assertEquals(1290, EbayPricing.tierAtOrAbove(1216))
        assertEquals(1490, EbayPricing.tierAtOrAbove(1430))
    }

    @Test
    fun trefoilPlanAndCheaperTier() {
        val line = EbayPricing.plan(listOf(Triple("ETAL-1", listOf(piece(1), piece(2)), 500L)), shipCharged = 350, shipCost = 350).single()
        assertEquals(895, line.totalNow) // 5,45 € + 3,50 € de port
        assertEquals(990, line.target)
        assertEquals(916, line.newItemCents)
        assertEquals(500, line.netNow)
        assertEquals(566, line.netAfter) // 0,66 € de plus par vente
        assertEquals(2, line.quantity)
        assertFalse(line.belowFloor)
        val cheaper = line.retarget(890, 350)
        assertEquals(823, cheaper.newItemCents)
        assertEquals(473, cheaper.netAfter) // 0,27 € de moins qu'aujourd'hui
    }

    @Test
    fun floorCountsTheShipping() {
        val line = EbayPricing.plan(listOf(Triple("ETAL-3", listOf(piece(3, cost = 450)), 350L)), shipCharged = 350, shipCost = 350).single()
        assertEquals(900, line.floorCents) // 4,50 € de coût + 3,50 € d'envoi + 1 €
        assertTrue(line.belowFloor) // 7,90 € port compris donne 7,29 € : sous le plancher
        assertFalse(line.retarget(1090, 350).belowFloor)
    }

    @Test
    fun ficheWithShipping() {
        assertEquals(500, EbayPricing.withShipping(500, 0))
        assertEquals(916, EbayPricing.withShipping(500, 350))
    }

    @Test
    fun freeShippingPolicyRoundTrip() {
        val json = """{"fulfillmentPolicyId":"6","name":"Étal","marketplaceId":"EBAY_FR","warnings":[],
            "shippingOptions":[{"optionType":"DOMESTIC","costType":"FLAT_RATE","shippingServices":[
              {"sortOrder":2,"shippingServiceCode":"FR_ColiposteColissimo","shippingCost":{"value":"6.00","currency":"EUR"}},
              {"sortOrder":1,"shippingServiceCode":"FR_LettreSuivie","shippingCost":{"value":"3.50","currency":"EUR"},
               "additionalShippingCost":{"value":"1.00","currency":"EUR"}}]}]}"""
        val free = Ebay.freeShippingPolicy(json, free = true)
        assertEquals("FR_LettreSuivie", free.serviceCode)
        assertEquals(350, free.costBefore)
        assertEquals(100L, free.additionalBefore)
        assertFalse(free.policy.has("fulfillmentPolicyId"))
        val first = free.policy.getJSONArray("shippingOptions").getJSONObject(0).getJSONArray("shippingServices")
            .let { s -> (0 until s.length()).map { s.getJSONObject(it) }.first { it.getInt("sortOrder") == 1 } }
        assertTrue(first.getBoolean("freeShipping"))
        assertEquals("0.00", first.getJSONObject("shippingCost").getString("value"))

        val back = Ebay.freeShippingPolicy(free.policy.toString(), free = false, restoreCost = 350, restoreAdditional = 100)
        val restored = back.policy.getJSONArray("shippingOptions").getJSONObject(0).getJSONArray("shippingServices")
            .let { s -> (0 until s.length()).map { s.getJSONObject(it) }.first { it.getInt("sortOrder") == 1 } }
        assertFalse(restored.getBoolean("freeShipping"))
        assertEquals("3.50", restored.getJSONObject("shippingCost").getString("value"))
        assertEquals("1.00", restored.getJSONObject("additionalShippingCost").getString("value"))
        // Le second service n'est pas touché.
        val other = JSONObject(back.policy.toString()).getJSONArray("shippingOptions").getJSONObject(0).getJSONArray("shippingServices").getJSONObject(0)
        assertEquals("6.00", other.getJSONObject("shippingCost").getString("value"))
        assertFalse(other.has("freeShipping"))
    }
}

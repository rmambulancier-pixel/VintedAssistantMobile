package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class EbayBoostTest {
    private val zone = ZoneId.of("Europe/Paris")
    private fun at(day: Int, month: Int = 12) = LocalDate.of(2026, month, day).atStartOfDay(zone).toInstant().toEpochMilli()
    private val now = at(20)

    private fun piece(id: Long, cost: Long = 150, floor: Long? = null, status: ArticleStatus = ArticleStatus.ONLINE) =
        Article(id, "Bracelet $id", cost, 1000, status, 0, floorPriceCents = floor)

    private fun row(articleId: Long, sku: String, publishedAt: Long, listingId: String = "1234567890$articleId", price: Long = 1000, removedAt: Long? = null) =
        PlatformListing(0, articleId, "eBay", "https://www.ebay.fr/itm/$listingId", price, publishedAt, removedAt, "offer-$sku", sku)

    @Test
    fun groupsBySkuWithLastAction() {
        val articles = listOf(piece(1), piece(2), piece(3, status = ArticleStatus.SOLD), piece(4))
        val rows = listOf(
            row(1, "ETAL-1", at(1), "111111111111"), row(2, "ETAL-1", at(1), "111111111111"), row(3, "ETAL-1", at(1), "111111111111"),
            row(4, "ETAL-4", at(5), "444444444444"),
            PlatformListing(0, 4, "Leboncoin", "", 1000, at(5)),
        )
        val groups = EbayBoost.groups(
            articles, rows,
            lastRelist = { if (it == "ETAL-4") at(10) else 0L },
            interested = setOf("111111111111"),
            stats = mapOf("444444444444" to EbayBoost.Stats(50, 4, 0)),
        )
        assertEquals(listOf("ETAL-1", "ETAL-4"), groups.map { it.sku })
        val g1 = groups[0]
        assertEquals(2, g1.quantity) // la pièce vendue ne compte pas
        assertEquals("offer-ETAL-1", g1.offerId)
        assertEquals("111111111111", g1.listingId)
        assertTrue(g1.interested)
        assertEquals(at(10), groups[1].since) // remise en ligne après la publication
        assertEquals(50, groups[1].stats?.impressions)
    }

    @Test
    fun addedPieceDoesNotMakeTheListingYounger() {
        // Ange gardien : annonce du 10 novembre, une pièce ajoutée le 4 décembre. Même annonce chez eBay.
        val rows = listOf(row(1, "ETAL-1", at(10, 11), "111111111111"), row(2, "ETAL-1", at(4), "111111111111"))
        val g = EbayBoost.groups(listOf(piece(1), piece(2)), rows).single()
        assertEquals(at(10, 11), g.since)
        assertEquals(EbayBoost.Action.RELIST, EbayBoost.advise(g, at(6)).action)
    }

    @Test
    fun adviceFollowsTheLadderWithoutStats() {
        val p = listOf(piece(1))
        fun g(since: Long, relist: Long = 0, drop: Long = 0, interested: Boolean = false, price: Long = 1000) =
            EbayBoost.Group("ETAL-1", "o", "1", p, emptyList(), price, since, relist, drop, interested, null)

        val early = EbayBoost.advise(g(at(10)), now)
        assertEquals(EbayBoost.Action.WAIT, early.action) // 10 jours seulement
        assertEquals("Relance dans 11 jours.", early.reason)
        val first = EbayBoost.advise(g(at(25, 11)), now)
        assertEquals(EbayBoost.Action.RELIST, first.action) // jamais relancée : remise en ligne d'abord
        assertEquals(25, first.days)
        // Remise en ligne il y a 22 jours, sans vente depuis : baisse.
        assertEquals(EbayBoost.Action.DROP, EbayBoost.advise(g(at(28, 11), relist = at(28, 11)), now).action)
        // Baisse plus récente que la remise en ligne : de nouveau remise en ligne.
        assertEquals(EbayBoost.Action.RELIST, EbayBoost.advise(g(at(28, 11), relist = at(1, 11), drop = at(28, 11)), now).action)
        // Suivie par des acheteurs : jamais remise en ligne, baisse.
        val watched = EbayBoost.advise(g(at(1, 11), interested = true), now)
        assertEquals(EbayBoost.Action.DROP, watched.action)
        assertFalse(watched.relistAllowed)
        // Suivie et déjà au plancher (coût 1,50 € + 1 € = 2,50 €) : rien d'automatique.
        assertEquals(EbayBoost.Action.WAIT, EbayBoost.advise(g(at(1, 11), interested = true, price = 260), now).action)
    }

    @Test
    fun adviceFollowsTheCauseWithStats() {
        val p = listOf(piece(1))
        fun g(stats: EbayBoost.Stats) = EbayBoost.Group("ETAL-1", "o", "1", p, emptyList(), 1000, at(1, 11), 0, 0, false, stats)
        assertEquals(EbayBoost.Action.RELIST, EbayBoost.advise(g(EbayBoost.Stats(20, 1, 0)), now, median = 200).action) // peu vue
        assertEquals(EbayBoost.Action.DROP, EbayBoost.advise(g(EbayBoost.Stats(300, 12, 0)), now, median = 200).action) // vue, pas achetée
        assertEquals(150, EbayBoost.medianImpressions(listOf(100, 150, 400).map { g(EbayBoost.Stats(it, 0, 0)) }))
        assertNull(EbayBoost.medianImpressions(listOf(g(EbayBoost.Stats(10, 0, 0)))))
    }

    @Test
    fun usageAndBudgetStayUnderTheLimits() {
        val articles = (1L..6L).map { piece(it) }
        val rows = listOf(
            row(1, "ETAL-1", at(1, 11)), row(2, "ETAL-1", at(1, 11)), row(3, "ETAL-3", at(2)),
            row(4, "ETAL-4", at(1, 11), removedAt = at(3)), // terminée ce mois-ci : compte
            row(5, "ETAL-5", at(1, 10), removedAt = at(20, 11)), // terminée le mois dernier : ne compte plus
        )
        val relists = listOf(EbayBoost.Relist("ETAL-1", at(5), 2, 2000), EbayBoost.Relist("ETAL-1", at(10, 11), 2, 2000))
        val usage = EbayBoost.usage(rows, articles, relists, now, zone)
        assertEquals(6, usage.pieces) // 3 en ligne + 1 terminée + 2 de la remise en ligne du mois
        assertEquals(6000L, usage.valueCents)
        assertEquals(4, usage.listings) // ETAL-1, ETAL-3, ETAL-4 + 1 remise en ligne

        val b = EbayBoost.budget(EbayBoost.Limits(10, 100_00), usage, relistsThisMonth = 1)
        assertEquals(2, b.pieces) // 10 - 6 - 2 de marge
        assertEquals(100_00L - 6000 - 500, b.valueCents) // 5 % gardés
        assertEquals(EbayBoost.MONTH_RELIST_CAP - 1, b.relists)
        assertNull(EbayBoost.budget(null, usage, 0).pieces) // limite inconnue : aucune remise en ligne automatique
        assertEquals(Int.MAX_VALUE, EbayBoost.budget(EbayBoost.Limits(null, null), usage, 0).pieces)
    }

    @Test
    fun planRespectsSwitchesAndBudget() {
        fun g(sku: String, qty: Int, interested: Boolean = false) =
            EbayBoost.Group(sku, "o", "1", (1..qty).map { piece(it.toLong()) }, emptyList(), 1000, at(1, 11), 0, 0, interested, null)
        val advice = listOf(
            EbayBoost.advise(g("A", 1), now), // remise en ligne due
            EbayBoost.advise(g("B", 3), now), // remise en ligne due, 3 pièces
            EbayBoost.advise(g("C", 1, interested = true), now), // baisse (suivie)
        )
        val budget = EbayBoost.Budget(relists = 5, pieces = 2, valueCents = null)
        val both = EbayBoost.plan(advice, relistOn = true, dropOn = true, budget = budget)
        assertEquals(listOf("A" to EbayBoost.Action.RELIST, "B" to EbayBoost.Action.DROP, "C" to EbayBoost.Action.DROP),
            both.map { it.group.sku to it.action }) // B ne tient pas dans la limite : baisse à la place
        val relistOnly = EbayBoost.plan(advice, relistOn = true, dropOn = false, budget = budget)
        assertEquals(listOf("A"), relistOnly.map { it.group.sku }) // C suivie : jamais remise en ligne
        val unknown = EbayBoost.plan(advice, relistOn = true, dropOn = false, budget = EbayBoost.Budget(5, null, null))
        assertTrue(unknown.isEmpty())
    }

    @Test
    fun bestOfferTermsStayAboveTheFloor() {
        val t = EbayBoost.bestOffer(1000, listOf(piece(1, cost = 150)), 90)!!
        assertEquals(900L, t.acceptCents)
        assertEquals(250L, t.declineCents) // coût 1,50 € + 1 €
        val tight = EbayBoost.bestOffer(500, listOf(piece(1, cost = 300, floor = 420)), 90)!!
        assertEquals(450L, tight.acceptCents)
        assertEquals(420L, tight.declineCents)
        assertNull(EbayBoost.bestOffer(420, listOf(piece(1, cost = 300, floor = 400)), 90)) // écart trop faible
        val json = Ebay.bestOfferJson(t)
        assertEquals("9.00", json.getJSONObject("autoAcceptPrice").getString("value"))
        assertFalse(Ebay.bestOfferJson(null).getBoolean("bestOfferEnabled"))
    }

    @Test
    fun reportTellsWhatWasRelisted() {
        val lines = EbayAutopilot.Report(relisted = listOf("Bracelet ange"), restored = 1, pendingLeft = 2).lines()
        assertEquals("1 annonce(s) remise(s) en ligne : Bracelet ange.", lines[0])
        assertEquals("1 annonce(s) en attente republiée(s).", lines[1])
        assertTrue(lines[2].startsWith("2 annonce(s) toujours en attente"))
        assertFalse(EbayAutopilot.Report(relisted = listOf("x")).isEmpty)
    }

    @Test
    fun parsesTrafficLimitsAndOffers() {
        val traffic = """{"header":{"metrics":[{"key":"LISTING_VIEWS_TOTAL"},{"key":"LISTING_IMPRESSION_TOTAL"},{"key":"TRANSACTION"}]},
            "records":[{"dimensionValues":[{"value":"111"}],"metricValues":[{"value":7,"applicable":true},{"value":250,"applicable":true},{"value":0,"applicable":false}]}]}"""
        assertEquals(EbayBoost.Stats(250, 7, 0), Ebay.parseTraffic(traffic)["111"])
        assertEquals(EbayBoost.Limits(50, 150_000L), Ebay.parseLimits("""{"sellingLimit":{"amount":{"currency":"EUR","value":"1500.0"},"quantity":50}}"""))
        assertEquals(EbayBoost.Limits(null, null), Ebay.parseLimits("""{"sellerRegistrationCompleted":true}"""))
        val offer = Ebay.offerForUpdate("""{"offerId":"9","sku":"ETAL-1","status":"PUBLISHED","listing":{"listingId":"1"},"availableQuantity":3,"pricingSummary":{"price":{"value":"8.00"}}}""")
        assertFalse(offer.has("offerId")); assertFalse(offer.has("listing")); assertFalse(offer.has("sku"))
        assertEquals(3, offer.getInt("availableQuantity"))
        val p = EbayBoost.Pending("ETAL-1", "77", listOf(1, 2), 800)
        assertEquals(p, EbayBoost.Pending.decode(p.encode()))
        assertNull(EbayBoost.Pending.decode("ETAL-1;;1;800"))
        val r = EbayBoost.Relist("ETAL-1", 5, 2, 1600)
        assertEquals(r, EbayBoost.decodeRelist(EbayBoost.encodeRelist(r)))
    }
}

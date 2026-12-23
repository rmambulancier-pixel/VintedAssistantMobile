package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EbayAutopilotTest {
    private fun art(id: Long, price: Long, cost: Long = 100, status: ArticleStatus = ArticleStatus.ONLINE, floor: Long? = null) =
        Article(id, "Bracelet $id", cost, price, status, 0, photos = listOf("p.jpg"), floorPriceCents = floor)

    private fun row(id: Long, article: Long, listing: String, price: Long, sku: String = "ETAL-$article", published: Long = 0) =
        PlatformListing(id, article, "eBay", "https://www.ebay.fr/itm/$listing", price, published, externalId = "o$article", sku = sku)

    private val day = DAY_MS

    @Test fun `identifiant d'annonce tire du lien`() {
        assertEquals("123456789012", EbayAutopilot.listingIdOf("https://www.ebay.fr/itm/123456789012"))
        assertEquals("123456789012", EbayAutopilot.listingIdOf("https://www.ebay.fr/itm/bracelet-ange/123456789012?hash=x"))
        assertEquals(null, EbayAutopilot.listingIdOf("https://www.ebay.fr/sch/i.html?_nkw=bracelet"))
    }

    @Test fun `offres aux acheteurs interesses, une fois par semaine, jamais sous le cout plus 1 euro`() {
        val articles = listOf(art(1, 1000), art(2, 1000), art(3, 500, cost = 450), art(4, 800, status = ArticleStatus.SOLD))
        val rows = listOf(
            row(1, 1, "111111111111", 1000), row(2, 2, "111111111111", 1000, sku = "ETAL-1"),
            row(3, 3, "333333333333", 500), row(4, 4, "444444444444", 800),
        )
        val now = 100 * day
        val plans = EbayAutopilot.offers(listOf("111111111111", "333333333333", "444444444444", "999999999999"), articles, rows, { 0L }, now)
        // Annonce groupée : une seule offre, 10 € → 9 €. Coût 4,50 € : 5 € ne peut pas baisser (plancher 5,50 €). Vendue : rien. Inconnue : rien.
        assertEquals(listOf("111111111111" to 900L), plans.map { it.listingId to it.offerCents })
        assertTrue(EbayAutopilot.offers(listOf("111111111111"), articles, rows, { now - 3 * day }, now).isEmpty())
        assertEquals(1, EbayAutopilot.offers(listOf("111111111111"), articles, rows, { now - 8 * day }, now).size)
        assertTrue(EbayAutopilot.message(900).contains("2 jours"))
        assertFalse(EbayAutopilot.message(900).contains("<"))
    }

    @Test fun `rien ne baisse seul sous la marge plancher`() {
        val p = NetMargin.Params(contributionRateBp = 1000, floorBp = 6000)
        // 9,00 € moins 0,90 de cotisations, 0,10 d'emballage : 60 % demande 5,40 € de net, donc 2,60 € de coût au plus.
        assertTrue(EbayAutopilot.keepsMargin(900, 260, 10, p))
        assertFalse(EbayAutopilot.keepsMargin(900, 261, 10, p))
        // Plancher non réglé, coût ou prix inconnu : validation à la main.
        assertFalse(EbayAutopilot.keepsMargin(900, 100, 0, NetMargin.Params()))
        assertFalse(EbayAutopilot.keepsMargin(900, 0, 0, p))
        assertFalse(EbayAutopilot.keepsMargin(0, 100, 0, p))
        // Annonce groupée : le coût le plus élevé compte.
        val plan = EbayAutopilot.offers(listOf("111111111111"), listOf(art(1, 1000, cost = 100), art(2, 1000, cost = 300)),
            listOf(row(1, 1, "111111111111", 1000), row(2, 2, "111111111111", 1000, sku = "ETAL-1")), { 0L }, 100 * day).single()
        assertEquals(300L, plan.costCents)
        // Ce qui est retenu est annoncé.
        val r = EbayAutopilot.Report(held = listOf("« Bague » baisse sous ta marge plancher"))
        assertFalse(r.isEmpty)
        assertTrue(r.lines().single().startsWith("À valider"))
    }

    @Test fun `baisses automatiques apres 21 jours, une annonce groupee compte une fois`() {
        val articles = listOf(art(1, 1000), art(2, 1000), art(5, 1200))
        val rows = listOf(row(1, 1, "111111111111", 1000), row(2, 2, "111111111111", 1000, sku = "ETAL-1"), row(5, 5, "555555555555", 1200, published = 90 * day))
        val now = 100 * day
        val drops = EbayAutopilot.drops(articles, rows, now) { it.publishedAt }
        assertEquals(listOf(900L), drops.map { it.suggestedCents })
        // Marquée hier (dernière baisse) : plus rien pendant 21 jours.
        assertTrue(EbayAutopilot.drops(articles, rows, now) { maxOf(it.publishedAt, now - day) }.isEmpty())
        assertEquals("eBay:ETAL-1", StaleListings.markKey(rows[1]))
        assertEquals("Leboncoin:7", StaleListings.markKey(PlatformListing(9, 7, "Leboncoin", publishedAt = 0)))
    }

    @Test fun `compte rendu lisible`() {
        assertTrue(EbayAutopilot.Report().isEmpty)
        val lines = EbayAutopilot.Report(offers = 2, offerBuyers = 3, drops = listOf("Bracelet 10 € → 9 €"), toComplete = 1, limitReached = true).lines()
        assertEquals(4, lines.size)
        assertTrue(lines[0].startsWith("2 offre(s) envoyée(s) à 3 acheteur(s)"))
    }
}

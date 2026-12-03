package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StaleListingsTest {
    @Test fun `baisse proposee`() {
        assertEquals(900L, StaleListings.suggest(1000, 81, null))
        assertEquals(400L, StaleListings.suggest(450, 81, null))
        assertNull(StaleListings.suggest(1000, 81, 1000))
        assertNull(StaleListings.suggest(200, 150, null))
        assertEquals(900L, StaleListings.suggest(1000, 81, 800))
        assertNull(StaleListings.suggest(1000, 81, 950))
    }

    @Test fun `annonces leboncoin et ebay qui stagnent`() {
        val now = 100 * DAY_MS
        val a = Article(1, "Bracelet ange", 50, 1000, ArticleStatus.ONLINE, 0)
        val b = Article(2, "Collier", 50, 1000, ArticleStatus.ONLINE, 0)
        val rows = listOf(
            PlatformListing(1, 1, "Leboncoin", priceCents = 1000, publishedAt = now - 20 * DAY_MS),
            PlatformListing(2, 2, "eBay", priceCents = 1000, publishedAt = now - 10 * DAY_MS),
            PlatformListing(3, 2, "Vinted", publishedAt = now - 60 * DAY_MS),
        )
        val items = StaleListings.find(listOf(a, b), rows, now)
        assertEquals(listOf(1L), items.map { it.article.id })
        assertEquals(20, items[0].days)
        assertEquals(900L, items[0].suggestedCents)
        assertTrue(StaleListings.find(listOf(a, b), rows, now) { now - DAY_MS }.isEmpty())
    }
}

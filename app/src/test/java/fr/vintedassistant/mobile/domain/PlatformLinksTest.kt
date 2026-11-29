package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlatformLinksTest {
    @Test fun `liens partages reconnus par plateforme`() {
        assertEquals(SalePlatform.LEBONCOIN to "https://www.leboncoin.fr/ad/accessoires_bagagerie/3089123456",
            PlatformLinks.extract("Regarde : https://www.leboncoin.fr/ad/accessoires_bagagerie/3089123456?utm_source=app."))
        assertEquals(SalePlatform.FACEBOOK, PlatformLinks.extract("https://www.facebook.com/marketplace/item/123456789/")!!.first)
        assertEquals(SalePlatform.VINTED, PlatformLinks.extract("https://www.vinted.fr/items/42-collier")!!.first)
        assertNull(PlatformLinks.extract("https://example.com/x"))
    }

    @Test fun `motifs d'annonce`() {
        assertTrue(PlatformLinks.adPattern(SalePlatform.LEBONCOIN)!!.containsMatchIn("https://www.leboncoin.fr/ad/bijoux/3089123456"))
        assertTrue(PlatformLinks.adPattern(SalePlatform.FACEBOOK)!!.containsMatchIn("https://www.facebook.com/marketplace/item/98765"))
    }

    @Test fun `annonces lues reliees aux fiches`() {
        val a = Article(1, "Collier tennis 45 cm rivière de strass argenté brillant Y2K", 81, 900, ArticleStatus.ONLINE, 0)
        val m = PlatformLinks.match(listOf(
            PlatformLinks.Found("u1", "Collier tennis 45 cm rivière de strass argenté brillant Y2K", 1000),
            PlatformLinks.Found("u2", "Lampe de chevet", 500),
        ), listOf(a))
        assertEquals(1L, m[0].article?.id)
        assertNull(m[1].article)
        assertEquals(1000L, PlatformLinks.parsePrice("10 €"))
        assertEquals(120000L, PlatformLinks.parsePrice("1 200 €"))
    }
}

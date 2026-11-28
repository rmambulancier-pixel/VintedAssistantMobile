package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LeboncoinListingTest {
    @Test fun `prix arrondi a l'euro`() {
        assertEquals(9L, LeboncoinAd.euros(850))
        assertEquals(8L, LeboncoinAd.euros(849))
        assertEquals(1L, LeboncoinAd.euros(10))
    }

    @Test fun `titre coupe au mot`() {
        val t = LeboncoinAd.shorten("Collier Chapelet Rosaire Acier Inoxydable 304 Doré Perlé Médaille Vierge Croix", 50)
        assertTrue(t.length <= 50)
        assertEquals("Collier Chapelet Rosaire Acier Inoxydable 304 Doré", t)
    }

    @Test fun `description sans hashtags avec etat et envoi`() {
        val a = Article(1, "Bracelet trèfle", 40, 850, ArticleStatus.DRAFT, 0, condition = "Neuf sans étiquette",
            description = "Joli bracelet trèfle doré.\n\n#bijoux #trefle #cadeau")
        val ad = LeboncoinAd.from(a)
        assertFalse(ad.description.contains("#"))
        assertTrue(ad.description.startsWith("Joli bracelet trèfle doré."))
        assertTrue(ad.description.contains("État : neuf sans étiquette."))
        assertEquals(9L, ad.priceEuros)
        assertEquals("Bracelet trèfle", ad.title)
    }
}

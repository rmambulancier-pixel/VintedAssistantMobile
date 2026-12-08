package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OplaSiteTest {
    @Test
    fun oplaAndLoginPagesStayInEtalStoresAndSocialLeave() {
        assertTrue(OplaSite.staysInApp("https", "www.opla.co"))
        assertTrue(OplaSite.staysInApp("https", "opla.co"))
        assertTrue(OplaSite.staysInApp("https", "accounts.google.com"))
        assertTrue(OplaSite.staysInApp("https", "appleid.apple.com"))
        assertFalse(OplaSite.staysInApp("https", "play.google.com"))
        assertFalse(OplaSite.staysInApp("https", "www.instagram.com"))
        assertFalse(OplaSite.staysInApp("http", "www.opla.co"))
        assertFalse(OplaSite.staysInApp("intent", "www.opla.co"))
        assertFalse(OplaSite.staysInApp("https", null))
        assertTrue(OplaSite.isOplaHost("www.opla.co"))
        assertFalse(OplaSite.isOplaHost("opla.co.evil.com"))
        assertFalse(OplaSite.isOplaHost("notopla.co"))
    }

    @Test
    fun productLinkAndCopiedLink() {
        assertEquals("https://www.opla.co/product/art_123abc", OplaSite.productUrl("https://www.opla.co/product/art_123abc?from=sell"))
        assertNull(OplaSite.productUrl("https://www.opla.co/account/listings"))
        assertTrue(OplaSite.isSellForm("https://www.opla.co/sell/create"))
        assertFalse(OplaSite.isSellForm("https://www.opla.co/recherche-photo"))
        assertFalse(OplaSite.isSellForm("https://www.opla.co/account/verify"))
        assertEquals(
            "https://www.opla.co/auth/verify?token=xyz",
            OplaSite.linkIn("Connecte-toi : https://www.opla.co/auth/verify?token=xyz."),
        )
        assertNull(OplaSite.linkIn("https://www.vinted.fr/items/1"))
        assertNull(OplaSite.linkIn(null))
    }

    @Test
    fun photosGoOneByOneWhenThePageTakesOneAtATime() {
        val h = PhotoHandout(7L, listOf("a", "b", "c"))
        assertEquals(1, h.nextRank)
        assertEquals(listOf("a"), h.take(multiple = false))
        assertEquals(2, h.nextRank)
        assertEquals(listOf("b", "c"), h.take(multiple = true))
        // Toutes parties : la série recommence.
        assertEquals(1, h.nextRank)
        assertEquals(listOf("a"), h.take(multiple = false))
        assertEquals(emptyList<String>(), PhotoHandout(1L, emptyList<String>()).take(multiple = true))
    }

    @Test
    fun fieldPriceUsesADotAndDropsZeroCents() {
        val base = Article(1, "Collier", 100, 990, ArticleStatus.DRAFT, 1)
        assertEquals("9.90", OplaAd.fieldPrice(base))
        assertEquals("12", OplaAd.fieldPrice(base.copy(priceCents = 1200)))
        assertEquals("0.05", OplaAd.fieldPrice(base.copy(priceCents = 5)))
    }
}

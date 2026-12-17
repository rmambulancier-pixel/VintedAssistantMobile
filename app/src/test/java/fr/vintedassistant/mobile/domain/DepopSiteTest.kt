package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DepopSiteTest {
    @Test
    fun productPagesAreRecognised() {
        assertEquals("https://www.depop.com/products/etalbijoux-collier-chapelet-1a2b/",
            DepopSite.productUrl("https://www.depop.com/products/etalbijoux-collier-chapelet-1a2b/?utm=x"))
        assertNull(DepopSite.productUrl("https://www.depop.com/products/create/"))
        assertNull(DepopSite.productUrl("https://www.depop.com/etalbijoux/"))
        assertTrue(DepopSite.isSellForm(DepopSite.SELL))
        assertFalse(DepopSite.isSellForm(DepopSite.HOME))
    }

    @Test
    fun navigationStaysInAppExceptStores() {
        assertTrue(DepopSite.staysInApp("https", "www.depop.com"))
        assertTrue(DepopSite.staysInApp("https", "geo.captcha-delivery.com"))
        assertFalse(DepopSite.staysInApp("https", "play.google.com"))
        assertFalse(DepopSite.staysInApp("intent", "www.depop.com"))
    }

    @Test
    fun desktopAgentKeepsChromeVersion() {
        val mobile = "Mozilla/5.0 (Linux; Android 17; Pixel 10 Pro XL Build/X; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/143.0.7499.40 Mobile Safari/537.36"
        val d = DepopSite.desktopAgent(mobile)
        assertTrue(d.contains("Chrome/143.0.7499.40"))
        assertFalse(d.contains("Mobile"))
        assertFalse(d.contains("Android"))
    }

    @Test
    fun descriptionStartsWithShortTitle() {
        val a = Article(1, "Collier Chapelet Rosaire Acier Inoxydable 304 Doré Perlé Médaille Vierge Croix", 203, 1000, ArticleStatus.ONLINE, 1,
            description = "Joli chapelet.\n#chapelet #or #croix #vierge #bijou #catho")
        val d = DepopSite.description(a)
        assertTrue(d.lines().first().length <= DepopAd.TITLE_MAX)
        assertEquals(5, Regex("#").findAll(d).count())
    }
}

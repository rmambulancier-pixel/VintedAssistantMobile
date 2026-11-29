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

    @Test fun `mots-cles colles transformes en phrase courte`() {
        val title = "Collier tennis 45 cm rivière de strass argenté brillant Y2K"
        val desc = "Superbe collier chaîne tennis argentée entièrement sertie de strass brillants. Style streetwear Y2K chic."
        val kw = "chainetennis collierstrass rivieredediamant strass brillant y2k chic blingbling collierfemme streetwear bijoux vintage aesthetic"
        val r = LeboncoinAd.related(kw, "$title $desc")
        assertEquals(listOf("collier strass", "rivière de diamant", "bling bling", "collier femme"), r)
        val a = Article(1, title, 81, 900, ArticleStatus.ONLINE, 0, description = desc, keywords = kw, condition = "Neuf sans étiquette")
        val ad = LeboncoinAd.from(a)
        assertTrue(ad.description.contains("Également recherché : collier strass, rivière de diamant, bling bling, collier femme."))
        assertFalse(ad.description.contains("chainetennis"))
    }

    @Test fun `saison des cadeaux ajoutee hors vinted`() {
        val a = Article(1, "Bracelet trèfle", 40, 850, ArticleStatus.DRAFT, 0, description = "Joli bracelet.")
        assertTrue(LeboncoinAd.from(a, today = java.time.LocalDate.of(2026, 12, 1)).description.contains(Growth.GIFT_LINE))
        assertFalse(LeboncoinAd.from(a, today = java.time.LocalDate.of(2026, 7, 1)).description.contains(Growth.GIFT_LINE))
    }

    @Test fun `livraison leboncoin uniquement`() {
        val a = Article(1, "Bracelet trèfle", 40, 850, ArticleStatus.DRAFT, 0, description = "Joli bracelet.")
        assertTrue(LeboncoinAd.from(a).description.endsWith("Envoi uniquement via la livraison Leboncoin, pas de remise en main propre."))
        assertFalse(LeboncoinAd.from(a, platform = SalePlatform.FACEBOOK).description.contains("livraison Leboncoin"))
    }
}

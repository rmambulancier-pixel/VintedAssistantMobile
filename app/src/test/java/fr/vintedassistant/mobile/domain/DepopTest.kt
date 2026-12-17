package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Depop, plateforme de vente au même titre que Vinted, eBay, Leboncoin et Opla. Exemples inventés. */
class DepopTest {
    @Test fun `frais Depop et PayPal sur le prix et l'envoi`() {
        // 12 € sans envoi : 1,20 € de commission, PayPal 0,348 arrondi à 0,35 € plus 0,35 €.
        assertEquals(190L, DepopFees.estimateCents(1200))
        // 12 € et 3 € d'envoi : 15 € payés, 1,50 € de commission, PayPal 0,435 arrondi à 0,44 € plus 0,35 €.
        assertEquals(150L, DepopFees.depopCents(1500))
        assertEquals(79L, DepopFees.paypalCents(1500))
        assertEquals(229L, DepopFees.estimateCents(1200, 300))
        assertEquals(1271L, DepopFees.netCents(1200, 300))
        assertEquals(0L, DepopFees.estimateCents(0))
    }

    @Test fun `plateforme reconnue par son libelle, son lien et son appli`() {
        assertEquals(SalePlatform.DEPOP, SalePlatform.of("depop"))
        assertEquals("Depop (PayPal)", SalePlatform.DEPOP.payment)
        assertTrue("PayPal" in SalePlatform.payments(SalePlatform.DEPOP))
        assertEquals(SalePlatform.DEPOP to "https://www.depop.com/products/vendeuse-test-bracelet-perles-bleues/",
            PlatformLinks.extract("Regarde : https://www.depop.com/products/vendeuse-test-bracelet-perles-bleues/?utm_source=app"))
        assertTrue(PlatformLinks.adPattern(SalePlatform.DEPOP)!!.containsMatchIn("https://www.depop.com/products/vendeuse-test-bague-fine/"))
        assertFalse(PlatformLinks.adPattern(SalePlatform.DEPOP)!!.containsMatchIn("https://www.depop.com/vendeuse-test/"))
        assertEquals(SalePlatform.DEPOP.label, SellerApps.platformOf(SellerApps.DEPOP))
        assertEquals(SellerApps.DEPOP, SellerApps.packageOf("Depop"))
        assertFalse(SellerApps.autoSale("Depop"))
    }

    @Test fun `annonce Depop proposee comme les autres plateformes`() {
        val a = Article(4, "Bracelet perles bleues fermoir doré réglable femme cadeau fête des mères", 150, 900, ArticleStatus.ONLINE, 0)
        assertTrue(SalePlatform.DEPOP in MultiListing.PLATFORMS)
        assertEquals(900L, MultiListing.suggestedPriceCents(SalePlatform.DEPOP, a))
        assertTrue(DepopAd.title(a).length <= DepopAd.TITLE_MAX && a.title.startsWith(DepopAd.title(a)))
        val text = "Joli bracelet.\n\n#bijoux #bracelet #perles #bleu #femme #cadeau #fete"
        val d = MultiListing.description(SalePlatform.DEPOP, a, text)
        assertEquals("Joli bracelet.\n\n#bijoux #bracelet #perles #bleu #femme", d)
        assertTrue(DepopAd.description("mot ".repeat(400)).length <= DepopAd.DESCRIPTION_MAX)
        assertTrue(PlatformFormats.checks(a, emptyList()).any { it.platform == SalePlatform.DEPOP })
    }

    @Test fun `ventes Depop comptees a part pour DAC7`() {
        val s = Sale(1, 4, "Bracelet", "Bracelets", 900, 150, 190, java.time.LocalDate.of(2026, 12, 20).atStartOfDay(java.time.ZoneId.of("Europe/Paris")).toInstant().toEpochMilli(),
            null, platform = "Depop")
        assertTrue("Depop" in Fiscal.platformsOf(listOf(s), 2026))
        assertEquals(1, Fiscal.year(listOf(s), 2026, "Depop").sales)
        assertEquals(0, Fiscal.year(listOf(s), 2026, "Vinted").sales)
    }
}

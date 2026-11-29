package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SellerAppsTest {
    private val stock = listOf(Article(1, "Collier Chapelet Rosaire Doré", 50, 900, ArticleStatus.ONLINE, 0))

    @Test fun `plateforme de chaque application`() {
        assertEquals("Vinted", SellerApps.platformOf("fr.vinted"))
        assertEquals("Leboncoin", SellerApps.platformOf("fr.leboncoin"))
        assertEquals("Facebook Marketplace", SellerApps.platformOf("com.facebook.orca"))
        assertNull(SellerApps.platformOf("com.whatsapp"))
        assertEquals("fr.leboncoin", SellerApps.packageOf("Leboncoin"))
    }

    @Test fun `messenger filtre la vie privee`() {
        assertFalse(SellerApps.keep("com.facebook.orca", "Maman", "Tu viens dimanche ?", stock))
        assertTrue(SellerApps.keep("com.facebook.orca", "Julie", "Marketplace : est-ce toujours disponible ?", stock))
        assertTrue(SellerApps.keep("com.facebook.katana", "Julie", "Bonjour, le Collier Chapelet Rosaire Doré est dispo ?", stock))
        assertTrue(SellerApps.keep("fr.leboncoin", "Nouveau message", "Bonjour", stock))
    }

    @Test fun `vente automatique seulement avec paiement par la plateforme`() {
        assertTrue(SellerApps.autoSale("Leboncoin"))
        assertFalse(SellerApps.autoSale("Facebook Marketplace"))
    }

    @Test fun `notifications leboncoin du 29 novembre`() {
        val t = "Collier tennis 45 cm rivière de strass argenté brillant Y2K : Messagerie"
        assertEquals(VintedEventKind.SALE, VintedNotificationClassifier.classify(t,
            "Recevez 10,00 € en confirmant la disponibilité et en envoyant votre commande.\nAvec Mondial Relay, pas besoin d'imprimer votre bon d'envoi : utilisez votre QR code."))
        assertEquals(VintedEventKind.SHIPPING, VintedNotificationClassifier.classify(t,
            "Vous avez 3 jours pour déposer le colis. Plus besoin d'imprimer le bon d'envoi, présentez juste votre QR code en Point Relais® ou Locker."))
        val a = Article(1, "Collier tennis 45 cm rivière de strass argenté brillant Y2K", 81, 900, ArticleStatus.ONLINE, 0)
        // Annonce Leboncoin à 10 € (fiche à 9 €) : le prix lu est celui de la plateforme.
        assertEquals(1000L, VintedNotificationClassifier.plausiblePrice("$t Recevez 10,00 € en confirmant la disponibilité", 1000))
        assertEquals(null, VintedNotificationClassifier.plausiblePrice("$t Recevez 10,00 €", a.priceCents))
    }
}

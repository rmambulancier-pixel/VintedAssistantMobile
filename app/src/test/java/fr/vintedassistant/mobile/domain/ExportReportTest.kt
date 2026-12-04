package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportReportTest {
    @Test fun `rapport d'export, fiches en vente ailleurs reconnues, plateformes resumees`() {
        val onEbay = Article(1, "Collier tennis", 100, 1000, ArticleStatus.ONLINE, 0, photos = listOf("a.jpg"))
        val nowhere = Article(2, "Bracelet ange", 100, 800, ArticleStatus.ONLINE, 0, photos = listOf("b.jpg"))
        val listings = listOf(
            PlatformListing(1, 1, "eBay", priceCents = 1000, publishedAt = 0, sku = "ETAL-1"),
            PlatformListing(2, 1, "Leboncoin", publishedAt = 0),
        )
        val sale = Sale(1, 3, "Pendentif", "Colliers", 1000, 50, 0, 10, null, platform = "Leboncoin", packagingCents = 60)
        val report = DataAudit.report("1.31.3", 0, listOf(onEbay, nowhere), listOf(sale), null, listings = listings)
        assertTrue(report.contains("#2 « Bracelet ange »"))
        assertFalse(report.contains("#1 « Collier tennis »"))
        assertTrue(report.contains("- eBay : 1 pièce(s) dans 1 annonce(s)"))
        assertTrue(report.contains("- Leboncoin : 1 vente(s), " + Money.formatEuros(1000)))
        assertTrue(report.contains("emballages comptés dans les ventes : " + Money.formatEuros(60)))
        assertTrue(report.contains("pièces en ligne sur plusieurs plateformes : 1"))
    }
}

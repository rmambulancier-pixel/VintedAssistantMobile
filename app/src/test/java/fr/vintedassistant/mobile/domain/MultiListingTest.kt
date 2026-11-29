package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MultiListingTest {
    private val onVinted = Article(1, "Collier tennis", 81, 900, ArticleStatus.ONLINE, 0, firstPublishedAt = 10, vintedUrl = "https://www.vinted.fr/items/1")
    private val lbcOnly = Article(2, "Bracelet", 50, 850, ArticleStatus.ONLINE, 0)
    private val draft = Article(3, "Pendentif", 50, 700, ArticleStatus.DRAFT, 0, firstPublishedAt = 5)

    @Test fun `vinted deduit des fiches publiees avant le suivi`() {
        val rows = listOf(PlatformListing(1, 2, "Leboncoin", publishedAt = 20))
        val all = MultiListing.withVinted(rows, listOf(onVinted, lbcOnly, draft))
        assertEquals(listOf("Vinted"), MultiListing.liveOn(all, 1))
        assertEquals(listOf("Leboncoin"), MultiListing.liveOn(all, 2))
        assertTrue(MultiListing.liveOn(all, 3).isEmpty())
    }

    @Test fun `une ligne vinted enregistree remplace la deduction`() {
        val rows = listOf(PlatformListing(1, 1, "Vinted", publishedAt = 10, removedAt = 30))
        assertTrue(MultiListing.liveOn(MultiListing.withVinted(rows, listOf(onVinted)), 1).isEmpty())
    }

    @Test fun `apres une vente sur leboncoin il reste vinted a retirer`() {
        val rows = listOf(
            PlatformListing(1, 1, "Vinted", publishedAt = 10),
            PlatformListing(2, 1, "Leboncoin", publishedAt = 20),
        )
        assertEquals(listOf("Vinted"), MultiListing.toRemove(rows, 1, "Leboncoin").map { it.platform })
        assertFalse(MultiListing.toRemove(rows, 1, "Vinted").any { it.platform == "Vinted" })
    }

    @Test fun `texte et prix adaptes hors vinted`() {
        val a = lbcOnly.copy(description = "Joli bracelet")
        assertEquals("Joli bracelet\n\n#bijoux", MultiListing.description(SalePlatform.VINTED, a, "Joli bracelet\n\n#bijoux"))
        assertFalse(MultiListing.description(SalePlatform.LEBONCOIN, a, "Joli bracelet\n\n#bijoux").contains("#"))
        assertEquals(900L, MultiListing.suggestedPriceCents(SalePlatform.LEBONCOIN, a))
        assertEquals(850L, MultiListing.suggestedPriceCents(SalePlatform.VINTED, a))
    }

    @Test fun `pas d'alerte pour une fiche en vente sur leboncoin`() {
        val a = Article(5, "Bracelet ange", 50, 1000, ArticleStatus.ONLINE, 0, firstPublishedAt = 5)
        val b = a.copy(id = 6)
        val rows = listOf(PlatformListing(1, 5, "Leboncoin", publishedAt = 20))
        val f = DataAudit.findings(listOf(a, b), emptyList(), null, rows).first { it.title == DataAudit.ONLINE_UNKNOWN }
        assertEquals(listOf("#6 « Bracelet ange »"), f.lines)
    }
}

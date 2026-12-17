package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Test

/** Depop au même niveau que les autres plateformes dans les encadrés du bilan (Accueil, Stock). */
class DepopTallyTest {
    private val chapelet = Article(1, "Collier Chapelet Rosaire Doré", 203, 1000, ArticleStatus.ONLINE, 1)
    private val cordon = Article(2, "Bracelet Cordon Rouge Protection Croix", 175, 1000, ArticleStatus.ONLINE, 2)
    private val ange = Article(3, "Pendentif Ange Gardien Argenté", 150, 900, ArticleStatus.ONLINE, 3)
    private val vendu = Article(4, "Bague", 100, 500, ArticleStatus.SOLD, 4)

    private fun depop(id: Long, a: Article, removed: Long? = null) =
        PlatformListing(id, a.id, "Depop", "https://www.depop.com/products/etal-${a.id}", publishedAt = 10 + id, removedAt = removed)

    @Test
    fun theThreeDepopListingsAreCounted() {
        val rows = listOf(depop(1, chapelet), depop(2, cordon), depop(3, ange), PlatformListing(9, 1, "Vinted", "https://www.vinted.fr/items/1", publishedAt = 5))
        val t = PlatformTally.of(listOf(chapelet, cordon, ange), rows, always = MultiListing.PLATFORMS)
        assertEquals(listOf("Vinted", "Leboncoin", "eBay", "Opla", "Depop"), t.map { it.platform.label })
        val d = t.single { it.platform == SalePlatform.DEPOP }
        assertEquals(3, d.listings)
        assertEquals(3, d.pieces)
        assertEquals(0, d.toRemove)
    }

    @Test
    fun soldPieceStillOnDepopIsToRemoveAndRemovedListingIsNotCounted() {
        val rows = listOf(depop(1, chapelet), depop(2, cordon, removed = 50), depop(4, vendu))
        val d = PlatformTally.of(listOf(chapelet, cordon, vendu), rows, always = MultiListing.PLATFORMS).single { it.platform == SalePlatform.DEPOP }
        assertEquals(2, d.listings)
        assertEquals(1, d.pieces)
        assertEquals(1, d.toRemove)
    }

    @Test
    fun depopBoxShownAtZeroOnlyWhenAsked() {
        val t = PlatformTally.of(listOf(chapelet), emptyList(), always = MultiListing.PLATFORMS)
        assertEquals(0, t.single { it.platform == SalePlatform.DEPOP }.listings)
        assertEquals(emptyList<PlatformTally.Tally>(), PlatformTally.of(listOf(chapelet), emptyList()))
    }

    @Test
    fun platformLabelIsReadWhateverItsCase() {
        val rows = listOf(PlatformListing(1, 1, "DEPOP", "https://www.depop.com/products/x", publishedAt = 1))
        assertEquals(1, PlatformTally.of(listOf(chapelet), rows).single().listings)
    }

    @Test
    fun soldListingIsPausedOnLeboncoinAndDraftedOnOpla() {
        assertEquals("à mettre en pause", PlatformTally.withdraw(SalePlatform.LEBONCOIN).tile)
        assertEquals("Vendue : à mettre en pause sur Leboncoin (réassort prévu)", PlatformTally.withdraw(SalePlatform.LEBONCOIN, restockPlanned = true).line)
        assertEquals("à passer en brouillon", PlatformTally.withdraw(SalePlatform.OPLA).tile)
        assertEquals("à retirer", PlatformTally.withdraw(SalePlatform.DEPOP).tile)
        assertEquals("Retire-la de eBay, mets-la en pause sur Leboncoin et repasse-la en brouillon sur Opla.",
            PlatformTally.reminder(listOf("eBay", "Leboncoin", "Opla")))
        assertEquals("Mets-la en pause sur Leboncoin.", PlatformTally.reminder(listOf("Leboncoin")))
        assertEquals(null, PlatformTally.reminder(emptyList()))
    }
}

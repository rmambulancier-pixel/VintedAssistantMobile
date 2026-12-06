package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlatformTallyTest {
    private fun article(id: Long, status: ArticleStatus = ArticleStatus.ONLINE, vinted: String = "") =
        Article(id, "Collier tennis $id", 150, 1000, status, id, vintedUrl = vinted, photos = listOf("p$id.jpg"))

    private fun row(articleId: Long, platform: String, url: String = "", offer: String = "", sku: String = "", at: Long = articleId, removed: Long? = null) =
        PlatformListing(0, articleId, platform, url, null, at, removed, offer, sku)

    @Test
    fun countsListingsTheWayEachPlatformDoes() {
        // Relevé du 6 décembre : Étal disait « eBay 30 » (pièces) quand eBay affichait 10 annonces « En cours ».
        val articles = (1L..6L).map { article(it) } + article(7, vinted = "https://www.vinted.fr/items/111-collier")
        val rows = listOf(
            // Une annonce eBay à 3 pièces, une à 1 pièce.
            row(1, "eBay", offer = "O1", sku = "ETAL-1"), row(2, "eBay", offer = "O1", sku = "ETAL-1"), row(3, "eBay", offer = "O1", sku = "ETAL-1"),
            row(4, "eBay", offer = "O4", sku = "ETAL-4"),
            // Leboncoin sans lien : une annonce par fiche.
            row(1, "Leboncoin"), row(5, "Leboncoin"),
            // Vinted : la fiche 7 garde son lien, la 6 a été retirée.
            row(7, "Vinted", url = "https://www.vinted.fr/items/99"), row(6, "Vinted", removed = 50),
        )
        val tallies = PlatformTally.of(articles, rows)
        assertEquals(listOf(SalePlatform.VINTED, SalePlatform.LEBONCOIN, SalePlatform.EBAY), tallies.map { it.platform })
        assertEquals("Vinted 1 · Leboncoin 2 · eBay 2", PlatformTally.label(tallies))
        val ebay = tallies.last()
        assertEquals(4, ebay.pieces)
        assertEquals(listOf(3, 1), ebay.entries.sortedByDescending { it.pieces }.map { it.pieces })
        // Le lien de la fiche (mis à jour à chaque republication) prime sur celui de la ligne.
        assertEquals("https://www.vinted.fr/items/111-collier", tallies.first().entries.single().url)
    }

    @Test
    fun soldPiecesStillListedComeFirstAndWithdrawnOnesAreLeftOut() {
        val articles = listOf(article(1, ArticleStatus.SOLD), article(2), article(3, ArticleStatus.WITHDRAWN))
        val rows = listOf(row(1, "Leboncoin", at = 1), row(2, "Leboncoin", at = 9), row(3, "Leboncoin", at = 5))
        val lbc = PlatformTally.of(articles, rows).single()
        assertEquals(2, lbc.listings)
        assertEquals(1, lbc.toRemove)
        assertEquals(listOf(1L), lbc.entries.first().soldIds)
        assertEquals(0, lbc.entries.first().pieces)
        assertTrue(lbc.entries.none { 3L in it.articleIds })
    }

    @Test
    fun twoFichesOnTheSameVintedListingCountOnce() {
        val url = "https://www.vinted.fr/items/555-bracelet"
        val articles = listOf(article(1, vinted = url), article(2, vinted = url))
        val tally = PlatformTally.of(articles, listOf(row(1, "Vinted", url), row(2, "Vinted", url))).single()
        assertEquals(1, tally.listings)
        assertEquals(listOf(1L, 2L), tally.entries.single().articleIds)
    }
}

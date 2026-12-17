package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Modèle parent (issue #5, étape 3) : prix d'annonce, majorations, écarts de prix. Données inventées. */
class ParentModelsTest {
    private fun article(id: Long, price: Long, status: ArticleStatus = ArticleStatus.ONLINE, modelId: Long? = 7) =
        Article(id, "Bague test", 150, price, status, id, modelId = modelId)
    private fun row(articleId: Long, platform: String, price: Long?, removed: Long? = null) =
        PlatformListing(articleId * 10, articleId, platform, "", price, 0, removed)

    @Test
    fun listingPriceIsRoundedUpToTheEuro() {
        assertEquals(1500L, ParentModels.listingPrice(1500, 0))
        assertEquals(1600L, ParentModels.listingPrice(1550, 0))
        assertEquals(1700L, ParentModels.listingPrice(1500, 10)) // 16,50 € → 17 €
        assertEquals(1800L, ParentModels.listingPrice(1500, 20)) // exactement 18 €
        assertEquals(1500L, ParentModels.listingPrice(1500, -5)) // majoration négative ignorée
    }

    @Test
    fun markupsRoundTripAndDefaultToZero() {
        val m = ParentModels.parseMarkups("Vinted=0;ebay=12;Inconnu=5;Opla=abc;Leboncoin=999")
        assertEquals(mapOf(SalePlatform.VINTED to 0, SalePlatform.EBAY to 12, SalePlatform.LEBONCOIN to ParentModels.MAX_MARKUP), m)
        assertEquals("Vinted=0;Leboncoin=0;eBay=12;Opla=0;Depop=0", ParentModels.formatMarkups(mapOf(SalePlatform.EBAY to 12)))
        assertTrue(ParentModels.parseMarkups("").isEmpty())
    }

    @Test
    fun divergencesAreReportedPerPlatformAndNeverForRemovedListings() {
        val parent = ParentModel(7, "Bague test", referencePriceCents = 1500)
        val pieces = listOf(article(1, 1500), article(2, 1500), article(3, 1500), article(4, 900, status = ArticleStatus.SOLD))
        val live = listOf(
            row(1, "Vinted", null), // prix de la fiche, conforme
            row(2, "eBay", 1700), // 15 € + 10 % = 17 €, conforme
            row(3, "eBay", 1500), // écart
            row(1, "Leboncoin", 1200, removed = 5), // retirée : ignorée
            row(4, "Vinted", 900), // vendu : ignoré
        )
        val out = ParentModels.divergences(parent, pieces, live, mapOf(SalePlatform.EBAY to 10))
        assertEquals(listOf("eBay : 1 annonce(s) à ${Money.formatEuros(1500)}, prix attendu ${Money.formatEuros(1700)}"), out)
        assertTrue(ParentModels.divergences(parent.copy(referencePriceCents = null), pieces, live, emptyMap()).isEmpty())
    }

    @Test
    fun parentAndSuggestedReference() {
        val parents = listOf(ParentModel(7, "Bague test"), ParentModel(8, "Autre"))
        assertEquals(7L, ParentModels.parentOf(listOf(article(1, 1500), article(2, 1500, modelId = null)), parents)?.id)
        assertNull(ParentModels.parentOf(listOf(article(1, 1500, modelId = null)), parents))
        val pieces = listOf(article(1, 1500, modelId = null), article(2, 1500, modelId = null), article(3, 1200, modelId = null))
        assertEquals(1500L, ParentModels.suggestedReference(pieces, listOf(row(3, "Vinted", 1200))))
        assertNull(ParentModels.suggestedReference(listOf(article(1, 0, modelId = null)), emptyList()))
    }
}

package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DepopLinksTest {
    private val chapelet = Article(1, "Collier Chapelet Rosaire Acier Inoxydable 304 Doré Perlé Médaille Vierge Croix", 203, 1000, ArticleStatus.ONLINE, 1)
    private val chapelet2 = chapelet.copy(id = 2, createdAt = 2)
    private val cordon = Article(3, "Bracelet Cordon Rouge Protection Croix Dorée Plaqué Or 14K Ajustable", 175, 1000, ArticleStatus.ONLINE, 3)
    private val ange = Article(4, "Bracelet Ange Gardien Acier Inoxydable 304 Argenté Ajustable", 150, 600, ArticleStatus.ONLINE, 4)
    private val vendu = Article(5, "Bracelet Ange Gardien Acier Inoxydable 304 Argenté Ajustable", 150, 600, ArticleStatus.SOLD, 5)

    @Test
    fun museListingsAreMatchedToFreeFiches() {
        val text = """
            https://www.depop.com/products/etalbijoux-collier-chapelet-rosaire-dore-medaille-a1b2/ 10 €
            Cordon : https://www.depop.com/products/etalbijoux-bracelet-cordon-rouge-protection-croix-9f3c/
            https://www.depop.com/products/etalbijoux-bracelet-ange-gardien-argente-c4d5/?utm_source=x, 6,00 €
            https://www.depop.com/products/etalbijoux-collier-chapelet-rosaire-dore-medaille-a1b2/
        """.trimIndent()
        val rows = DepopLinks.plan(text, listOf(chapelet, chapelet2, cordon, ange, vendu), emptyList())
        assertEquals(3, rows.size) // doublon de lien ignoré
        assertEquals(1L, rows[0].articleId)
        assertEquals(1000L, rows[0].priceCents)
        assertEquals(3L, rows[1].articleId)
        assertEquals(4L, rows[2].articleId) // jamais la pièce vendue
        assertEquals(600L, rows[2].priceCents)
    }

    @Test
    fun alreadyRecordedAndUnknownLinks() {
        val known = PlatformListing(1, 2, "Depop", "https://www.depop.com/products/etalbijoux-collier-chapelet-rosaire-dore-medaille-a1b2/", publishedAt = 1)
        val rows = DepopLinks.plan(
            "https://www.depop.com/products/etalbijoux-collier-chapelet-rosaire-dore-medaille-a1b2/\nhttps://www.depop.com/products/etalbijoux-montre-sport-noire-77aa/",
            listOf(chapelet, chapelet2), listOf(known),
        )
        assertEquals(1, rows.size)
        assertNull(rows[0].articleId) // montre : aucune fiche proche
    }
}

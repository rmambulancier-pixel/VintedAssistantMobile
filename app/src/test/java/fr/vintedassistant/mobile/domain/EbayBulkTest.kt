package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EbayBulkTest {
    private fun art(id: Long, title: String, price: Long = 1000, status: ArticleStatus = ArticleStatus.ONLINE, photos: Int = 1) =
        Article(id, title, 100, price, status, id, photos = List(photos) { "p$id-$it.jpg" })

    @Test fun `fiches publiables et regroupement des pieces identiques`() {
        val list = listOf(
            art(1, "Bracelet ange"), art(2, "Bracelet  Ange ", photos = 3), art(3, "Bracelet ange", price = 900),
            art(4, "Collier", status = ArticleStatus.DRAFT), art(5, "Bague", status = ArticleStatus.RESERVED),
            art(6, "Chaîne", status = ArticleStatus.SOLD), art(7, "Sans photo", photos = 0), art(8, "Déjà sur eBay"),
            art(9, "Sans prix", price = 0),
        )
        val rows = listOf(
            PlatformListing(1, 8, "eBay", publishedAt = 0, sku = "ETAL-8"),
            PlatformListing(2, 1, "Leboncoin", publishedAt = 0),
        )
        val groups = EbayBulk.plan(list, rows)
        // Un modèle = une annonce, même si les fiches n'ont pas toutes le même prix ailleurs.
        assertEquals(setOf(listOf(2L, 1L, 3L), listOf(4L)), groups.map { it.ids }.toSet())
        val angel = groups.first { it.lead.id == 2L }
        assertEquals(3, angel.quantity)
        assertEquals(1000L, angel.priceCents)
        assertEquals(900L..1000L, angel.priceRange)
        assertEquals(listOf(listOf(4L)), EbayBulk.plan(list, rows, only = setOf(4L, 5L)).map { it.ids })
        assertEquals(emptyList<String>(), EbayBulk.elsewhere(angel, rows))
        assertEquals(listOf("Leboncoin"), EbayBulk.elsewhere(EbayBulk.Group(list[0], emptyList()), rows))
    }

    @Test fun `prix commun du modele`() {
        val p = { c: Long -> art(c, "Collier", price = c) }
        assertEquals(1000L, EbayBulk.defaultPrice(listOf(p(1000), p(1000), p(900))))
        assertEquals(1000L, EbayBulk.defaultPrice(listOf(p(700), p(1000), p(850))))
        assertEquals(850L, EbayBulk.defaultPrice(listOf(p(850), p(850), p(1000), p(700))))
    }

    @Test fun `jumelles du meme modele quel que soit le prix`() {
        val a = art(1, "Bracelet ange", price = 1000)
        val all = listOf(a, art(2, "bracelet ange", price = 850), art(3, "Bracelet ange", status = ArticleStatus.RESERVED),
            art(4, "Bracelet ange", status = ArticleStatus.SOLD), art(5, "Bracelet ange"), art(6, "Collier"))
        assertEquals(listOf(2L, 5L), Ebay.twins(a, all).map { it.id })
        assertEquals(listOf(2L), Ebay.twins(a, all, onEbay = setOf(5L)).map { it.id })
    }

    @Test fun `limite de vente et caracteristiques manquantes`() {
        assertTrue(EbayBulk.isLimit("eBay (25002) : You have reached your selling limit"))
        assertTrue(EbayBulk.isLimit("Limite de vente mensuelle atteinte"))
        assertFalse(EbayBulk.isLimit("Photo refusée"))
        val aspects = listOf(Ebay.Aspect("Marque", true, emptyList(), true), Ebay.Aspect("Type", true, emptyList(), true), Ebay.Aspect("Style", false, emptyList(), true))
        assertEquals(listOf("Type"), EbayBulk.missing(aspects, mapOf("Marque" to "Sans marque", "Type" to " ".trim())))
    }

    @Test fun `pieces vendues encore en ligne ailleurs`() {
        val sold = art(1, "Bracelet", status = ArticleStatus.SOLD)
        val live = art(2, "Collier")
        val rows = listOf(
            PlatformListing(1, 1, "Leboncoin", publishedAt = 0),
            PlatformListing(2, 1, "eBay", publishedAt = 0, sku = "ETAL-1"),
            PlatformListing(3, 1, "Vinted", publishedAt = 0, removedAt = 5),
            PlatformListing(4, 2, "Leboncoin", publishedAt = 0),
        )
        assertEquals(listOf("Leboncoin"), EbayBulk.removals(listOf(sold, live), rows, ebayAutomatic = true).map { it.listing.platform })
        assertEquals(listOf("Leboncoin", "eBay"), EbayBulk.removals(listOf(sold, live), rows, ebayAutomatic = false).map { it.listing.platform })
    }

    @Test fun `texte nettoye, photos agrandies, erreurs expliquees`() {
        assertEquals("Bracelet ange gardien protection", Ebay.clean("Bracelet 👼 ange  gardien\u200D ✨ protection\uFE0F"))
        assertEquals("Ligne 1\nLigne 2 à l'œil", Ebay.clean("Ligne 1\nLigne 2 à l'œil"))
        assertEquals(65, Ebay.aspectValue("x".repeat(80)).length)
        assertEquals(800 to 600, Ebay.upscaleTo(400, 300))
        assertEquals(null, Ebay.upscaleTo(1200, 900))
        assertTrue(Ebay.transient(500, null))
        assertTrue(Ebay.transient(400, "Erreur interne (25001)"))
        assertFalse(Ebay.transient(400, "Prix invalide"))
        assertTrue(Ebay.explain("La résolution des photos fournies ne respecte pas les exigences")!!.contains("500 pixels"))
        assertEquals(null, Ebay.explain("Autre chose"))
    }
}

package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EbayTest {
    private val a = Article(93, "Collier Chapelet Rosaire Acier Inoxydable 304 Argenté Perlé Médaille Vierge Croix", 50, 1000,
        ArticleStatus.ONLINE, 0, condition = "Neuf sans étiquette", color = "Argenté", category = "Colliers", description = "Joli chapelet.\n\n#chapelet")

    @Test fun `titre etat prix sku`() {
        assertTrue(Ebay.title(a).length <= 80)
        assertEquals("NEW_OTHER", Ebay.condition(a.condition))
        assertEquals("NEW", Ebay.condition("Neuf avec étiquette"))
        assertEquals("10.00", Ebay.price(1000))
        assertEquals("8.50", Ebay.price(850))
        assertEquals("ETAL-93", Ebay.sku(93))
        assertEquals(93L, Ebay.articleOfSku("ETAL-93"))
        assertNull(Ebay.articleOfSku("XYZ-93"))
    }

    @Test fun `description html sans hashtags`() {
        val d = Ebay.description(a, a.description)
        assertTrue(d.startsWith("<p>Joli chapelet.</p>"))
        assertTrue(!d.contains("#"))
        assertTrue(d.contains("Envoi soigné sous pochette à bulles."))
    }

    @Test fun `caracteristiques devinees`() {
        val json = """{"aspects":[
          {"localizedAspectName":"Marque","aspectConstraint":{"aspectRequired":true,"aspectMode":"FREE_TEXT"},"aspectValues":[{"localizedValue":"Sans marque"},{"localizedValue":"Pandora"}]},
          {"localizedAspectName":"Type","aspectConstraint":{"aspectRequired":true,"aspectMode":"SELECTION_ONLY"},"aspectValues":[{"localizedValue":"Bracelet"},{"localizedValue":"Collier"}]},
          {"localizedAspectName":"Métal","aspectConstraint":{"aspectRequired":false,"aspectMode":"SELECTION_ONLY"},"aspectValues":[{"localizedValue":"Acier inoxydable"},{"localizedValue":"Or"}]}
        ]}"""
        val aspects = Ebay.parseAspects(json)
        assertEquals(3, aspects.size)
        assertEquals("Sans marque", Ebay.guess(aspects[0], a))
        assertEquals("Collier", Ebay.guess(aspects[1], a))
        assertEquals("Acier inoxydable", Ebay.guess(aspects[2], a))
    }

    @Test fun `commandes lues`() {
        val json = """{"orders":[{"orderId":"12-34","creationDate":"2026-11-29T10:00:00.000Z","buyer":{"username":"ewa"},
          "lineItems":[{"lineItemId":"99","legacyItemId":"123456789012","sku":"ETAL-93","quantity":2,"lineItemCost":{"value":"20.00","currency":"EUR"}}]}]}"""
        val l = Ebay.parseOrders(json).single()
        assertEquals(2, l.quantity)
        assertEquals(1000L, l.priceCents)
        assertEquals("ewa", l.buyer)
        assertEquals("eBay commande 12-34/99#1", l.marker(1))
    }

    @Test fun `suggestions de categorie`() {
        val json = """{"categorySuggestions":[{"category":{"categoryId":"155101","categoryName":"Colliers, pendentifs"},
          "categoryTreeNodeAncestors":[{"categoryName":"Bijoux fantaisie"},{"categoryName":"Bijoux, montres"}]}]}"""
        val c = Ebay.parseSuggestions(json).single()
        assertEquals("155101", c.id)
        assertEquals("Bijoux, montres › Bijoux fantaisie › Colliers, pendentifs", c.path)
    }

    @Test fun `liens ebay reconnus`() {
        assertEquals(SalePlatform.EBAY, PlatformLinks.extract("Mon annonce https://www.ebay.fr/itm/123456789012?mkcid=16")!!.first)
    }
}

package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OptimizerTest {
    private val collier = Article(1, "Collier tennis zircon argenté 45 cm", 150, 900, ArticleStatus.ONLINE, 1,
        category = "Colliers", color = "Argent", condition = "Neuf sans étiquette",
        description = "Superbe collier tennis.\nFermoir solide.\n#collier #tennis")

    private fun sale(id: Long, title: String, cents: Long, cat: String = "Colliers") =
        Sale(id, null, title, cat, cents, 100, 0, id, null)

    @Test
    fun priceRangeFromCloseSalesThenSameType() {
        val close = listOf(sale(1, "Collier tennis zircon", 800), sale(2, "Collier tennis zircon doré", 900),
            sale(3, "Collier tennis zircon 40 cm", 1000), sale(4, "Bague fine", 500, "Bagues"))
        val r = Optimizer.priceRange(collier, close)!!
        assertEquals(3, r.count)
        assertEquals(900L, r.medianCents)
        assertEquals(850L, r.lowCents)
        assertEquals(950L, r.highCents)
        assertTrue(r.basis.contains("modèles proches"))
        val type = listOf(sale(1, "Collier perles", 600), sale(2, "Collier coeur", 700), sale(3, "Sautoir long", 1100))
        assertTrue(Optimizer.priceRange(collier, type)!!.basis.contains("colliers"))
        assertNull(Optimizer.priceRange(collier, listOf(sale(4, "Bague fine", 500, "Bagues"))))
    }

    @Test
    fun threeDistinctTitlesUsingRelevantKeywords() {
        val kw = Optimizer.parseKeywords("collier tennis\nras de cou, cadeau femme\nCollier Tennis")
        assertEquals(listOf("collier tennis", "ras de cou", "cadeau femme"), kw)
        assertEquals(listOf("collier tennis"), Optimizer.relevant(collier, kw))
        val t = Optimizer.titles(collier, kw)
        assertEquals(3, t.size)
        assertEquals(3, t.distinct().size)
        assertTrue(t.any { it.length <= 50 })
        assertTrue(t.all { it.isNotBlank() && it.length <= Article.TITLE_MAX_LENGTH })
    }

    @Test
    fun descriptionsPerPlatform() {
        val opla = Optimizer.description(collier, SalePlatform.OPLA)
        assertFalse(opla.contains("#"))
        assertTrue(opla.contains("État : Neuf sans étiquette"))
        val vinted = Optimizer.description(collier, SalePlatform.VINTED)
        assertTrue(vinted.contains("#collier"))
        assertTrue(vinted.count { it == '•' } >= 1)
        assertTrue(Optimizer.description(collier, SalePlatform.EBAY).startsWith("État"))
    }

    @Test
    fun photoToneAgainstShop() {
        val shop = List(10) { Optimizer.Tone(150.0, 10.0) }
        assertTrue(Optimizer.toneAdvice(Optimizer.Tone(150.0, 12.0), shop).isEmpty())
        val dark = Optimizer.toneAdvice(Optimizer.Tone(100.0, 45.0), shop)
        assertEquals(2, dark.size)
        assertTrue(dark[0].startsWith("Plus sombre"))
        assertTrue(Optimizer.toneAdvice(Optimizer.Tone(10.0, 0.0), shop.take(3)).isEmpty())
    }
}

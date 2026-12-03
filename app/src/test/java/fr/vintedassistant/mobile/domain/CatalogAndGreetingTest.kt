package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class CatalogAndGreetingTest {
    private fun art(id: Long, price: Long, status: ArticleStatus = ArticleStatus.ONLINE, photos: List<String> = listOf("p.jpg"), at: Long = id) =
        Article(id, "Bijou $id", 100, price, status, at, photos = photos)

    @Test fun `seules les pieces en vente avec photo, dans l'ordre choisi`() {
        val list = listOf(
            art(1, 1500), art(2, 900), art(3, 2000, ArticleStatus.SOLD), art(4, 1200, ArticleStatus.DRAFT),
            art(5, 700, photos = emptyList()), art(6, 1100, ArticleStatus.RESERVED),
        )
        assertEquals(listOf(6L, 2L, 1L), Catalog.select(list, Catalog.Options()).map { it.id })
        assertEquals(listOf(2L, 6L, 1L), Catalog.select(list, Catalog.Options(sort = Catalog.Sort.PRICE_UP)).map { it.id })
        assertEquals(listOf(1L, 6L, 5L, 2L).sorted(), Catalog.select(list, Catalog.Options(onlyWithPhoto = false)).map { it.id }.sorted())
    }

    @Test fun `pages de six et legendes`() {
        assertEquals(listOf(6, 6, 1), Catalog.pages((1..13).toList()).map { it.size })
        assertTrue(Catalog.pages(emptyList<Int>()).isEmpty())
        assertEquals("Réservé", Catalog.caption(art(1, 900, ArticleStatus.RESERVED), true).second)
        assertNull(Catalog.caption(art(1, 900), false).second)
        val long = art(1, 900).copy(title = "Bracelet jonc doré à l'or fin avec pierres de lune et breloque ange")
        assertTrue(Catalog.caption(long, true).first.endsWith("…"))
        assertTrue(Catalog.caption(long, true).first.length <= 42)
    }

    @Test fun `salutation, date et colis`() {
        assertEquals("Bonjour", Greeting.hello(LocalDateTime.of(2026, 12, 3, 8, 0)))
        assertEquals("Bon après-midi", Greeting.hello(LocalDateTime.of(2026, 12, 3, 14, 0)))
        assertEquals("Bonsoir", Greeting.hello(LocalDateTime.of(2026, 12, 3, 22, 0)))
        assertEquals("Jeudi 3 décembre", Greeting.date(LocalDateTime.of(2026, 12, 3, 8, 0)))
        assertEquals("Mardi 1er décembre", Greeting.date(LocalDateTime.of(2026, 12, 1, 8, 0)))
        assertEquals("1 colis à expédier", Greeting.parcels(1))
        assertEquals("Aucun colis en attente", Greeting.parcels(0))
    }
}

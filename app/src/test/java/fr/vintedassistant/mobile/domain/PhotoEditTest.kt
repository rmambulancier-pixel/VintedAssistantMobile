package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoEditTest {
    private fun same(a: CropRect, b: CropRect) = listOf(a.left to b.left, a.top to b.top, a.right to b.right, a.bottom to b.bottom).forEach { (x, y) -> assertEquals(x, y, 0.001f) }

    @Test fun `le cadre reste dans l'image et garde une taille minimale`() {
        val full = CropRect()
        same(CropRect(0.9f, 0.9f, 1f, 1f), full.drag(CropRect.Handle.TOP_LEFT, 5f, 5f))
        same(CropRect(0f, 0f, 0.1f, 0.1f), full.drag(CropRect.Handle.BOTTOM_RIGHT, -5f, -5f))
        same(full, full.drag(CropRect.Handle.MOVE, 0.3f, -0.2f))
        same(CropRect(0.5f, 0f, 1f, 0.5f), CropRect(0.2f, 0.2f, 0.7f, 0.7f).drag(CropRect.Handle.MOVE, 2f, -2f))
    }

    @Test fun `cadre carre centre et pixels`() {
        assertEquals(PhotoLayout.Box(200, 0, 1000, 800), CropRect.centered(1200, 800, 1f).pixels(1200, 800))
        assertEquals(PhotoLayout.Box(0, 200, 800, 1000), CropRect.centered(800, 1200, 1f).pixels(800, 1200))
        val tiny = CropRect(0.99f, 0.99f, 1f, 1f).pixels(3, 3)
        assertTrue(tiny.width >= 1 && tiny.height >= 1 && tiny.right <= 3 && tiny.bottom <= 3)
    }

    @Test fun `quatre quarts de tour rendent la retouche de depart`() {
        val edit = PhotoEdit(crop = CropRect(0.1f, 0.2f, 0.6f, 0.9f), light = 5)
        same(CropRect(0.1f, 0.1f, 0.8f, 0.6f), edit.turned().crop)
        val back = edit.turned().turned().turned().turned()
        assertEquals(0, back.turns)
        same(edit.crop, back.crop)
        assertTrue(PhotoEdit().isNone)
        assertEquals(1, edit.matrices().size)
    }

    @Test fun `heure de rappel hors plage`() {
        val windows = HumanScheduler.Window.parseList("08:00-13:30, 22:00-02:00")!!
        assertEquals(listOf(true, false, true, true), listOf(8, 14, 23, 1).map { HumanScheduler.covers(windows, it) })
    }

    @Test fun `le plafond du jour regle change le plan et ses compteurs`() {
        val now = 100 * DAY_MS
        val articles = (1L..5L).map { Article(it, "A$it", 0, 900, ArticleStatus.ONLINE, 1, lastPublishedAt = now - (5 + it) * DAY_MS) }
        fun plan(age: Int, max: Int) = RepublishPlanner.plan(articles, listOf(now), RepublishSettings(age, max), now, java.time.ZoneId.of("UTC"))
        assertEquals(listOf(4, 1, 3, 1), plan(7, 10).let { listOf(it.today.size, it.doneToday, it.remainingQuota - 6, it.waiting) })
        assertEquals(listOf(1, 1, 1, 3), plan(9, 2).let { listOf(it.today.size, it.doneToday, it.remainingQuota, it.waiting) })
    }
}

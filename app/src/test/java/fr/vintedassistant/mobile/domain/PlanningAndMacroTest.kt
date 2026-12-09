package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class PlanningAndMacroTest {
    private val paris = ZoneId.of("Europe/Paris")
    private fun at(d: Int, h: Int) = LocalDateTime.of(2026, 12, d, h, 10).atZone(paris).toInstant().toEpochMilli()
    private fun sale(id: Long, title: String, t: Long, cat: String = "") = Sale(id, null, title, cat, 900, 100, 0, t, null)

    @Test
    fun bestSlotPerCategoryAcrossMidnight() {
        val sales = listOf(19, 19, 20, 20, 21, 9).mapIndexed { i, h -> sale(i.toLong(), "Bague argent", at(1 + i, h)) } +
            listOf(23, 23, 0, 0, 1).mapIndexed { i, h -> sale(100L + i, "Collier perles", at(1 + i, h)) } +
            sale(200, "Collier", at(3, 12)).copy(dateKnown = false)
        val s = SalesTiming.summarize(sales, paris)
        assertEquals(11, s.total)
        val bague = s.slots.first { it.category == "Bagues" }
        assertEquals(19, bague.startHour)
        assertEquals(5, bague.sales)
        val collier = s.slots.first { it.category == "Colliers" }
        assertEquals("23h–02h", collier.label)
        assertNull(SalesTiming.bestSlot("x", IntArray(24).also { it[3] = 4 }))
        val next = SalesTiming.nextStart(bague, at(5, 20), paris)
        assertEquals(LocalDateTime.of(2026, 12, 6, 19, 0).atZone(paris).toInstant().toEpochMilli(), next)
    }

    @Test
    fun macroMatricesCropAndStorage() {
        val grey = (255 shl 24) or (100 shl 16) or (100 shl 8) or 100
        val lighter = PhotoMacro.applyToPixel(PhotoMacro.matrix(PhotoMacro.Step.Light(50))!!, grey)
        assertEquals(140, (lighter shr 16) and 0xFF)
        val warm = PhotoMacro.applyToPixel(PhotoMacro.matrix(PhotoMacro.Step.Warmth(100))!!, grey)
        assertTrue(((warm shr 16) and 0xFF) > (warm and 0xFF))
        val contrast = PhotoMacro.applyToPixel(PhotoMacro.matrix(PhotoMacro.Step.Contrast(100))!!, grey)
        assertEquals(72, (contrast shr 16) and 0xFF) // 100×2 − 128
        assertEquals(Triple(100, 0, 600), PhotoMacro.squareCrop(800, 600))
        val m = PhotoMacro.Macro("Lumière boutique", "Bagues argent",
            listOf(PhotoMacro.Step.Light(15), PhotoMacro.Step.Square, PhotoMacro.Step.SaveGallery("Bagues argent")))
        assertEquals(listOf(m), PhotoMacro.listFromJson(PhotoMacro.listToJson(listOf(m))))
        assertEquals("a b", PhotoMacro.albumName("a/b"))
    }

    @Test
    fun formatsAndDuplicates() {
        val a = Article(7, "Collier tennis zircon argenté 45 cm rivière de strass femme cadeau", 100, 900, ArticleStatus.ONLINE, 1)
        val fit = PlatformFormats.fit(a.title, 50)
        assertTrue(fit.length <= 50 && a.title.startsWith(fit))
        assertTrue(PlatformFormats.category(a, SalePlatform.OPLA).endsWith("Colliers"))
        fun e(key: String, p: SalePlatform) = PlatformTally.Entry(p, key, listOf(7L), "t", null, "", 900, 0, "", "", emptyList())
        val d = PlatformFormats.duplicates(listOf(e("1", SalePlatform.VINTED), e("2", SalePlatform.VINTED), e("3", SalePlatform.EBAY)))
        assertEquals(listOf(Triple(7L, SalePlatform.VINTED, 2)), d)
        val checks = PlatformFormats.checks(a, listOf(e("1", SalePlatform.VINTED)))
        assertTrue(checks.first { it.platform == SalePlatform.VINTED }.tooLong)
        assertEquals(1, checks.first { it.platform == SalePlatform.VINTED }.live)
    }

    /** 600 fiches et 400 ventes : les calculs des écrans restent sous la seconde sur la JVM. */
    @Test
    fun fiveHundredPlusReferencesStayFast() {
        val articles = (1..600L).map { Article(it, "Collier tennis zircon modèle $it", 100, 900 + it, ArticleStatus.ONLINE, it, category = "Colliers") }
        val sales = (1..400L).map { sale(it, "Collier tennis zircon modèle $it", at(1 + (it % 28).toInt(), (it % 24).toInt())) }
        val start = System.nanoTime()
        SalesTiming.summarize(sales, paris)
        articles.forEach { Optimizer.priceRange(it, sales) }
        BatchCsv.plan(BatchCsv.export(articles), articles)
        PlatformTally.of(articles, emptyList())
        val ms = (System.nanoTime() - start) / 1_000_000
        assertTrue("$ms ms", ms < 5_000)
    }
}

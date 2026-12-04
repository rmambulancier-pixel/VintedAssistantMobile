package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoQualityAndPicksTest {
    private val w = 256
    private val h = 256

    /** Damier net au centre sur fond uni (fiche produit typique) ; flou : même image moyennée ; sombre : tout à 20. */
    private fun sharp() = IntArray(w * h) { i -> val x = i % w; val y = i / w
        if (x in 96..160 && y in 96..160) (if ((x / 4 + y / 4) % 2 == 0) 230 else 30) else 245 }
    private fun blurred(src: IntArray): IntArray { var a = src
        repeat(25) { val b = a.copyOf(); for (y in 1 until h - 1) for (x in 1 until w - 1) { val i = y * w + x
            b[i] = (a[i] * 4 + a[i - 1] + a[i + 1] + a[i - w] + a[i + w]) / 8 }; a = b }; return a }

    @Test fun `photo nette sur fond uni, floue, sombre, trop petite`() {
        val ok = PhotoQuality.assess(1600, 1200, sharp(), w, h)
        assertTrue(ok.sharpness.toString(), ok.ok && ok.sharpness > 300)
        val soft = PhotoQuality.assess(1600, 1200, blurred(sharp()), w, h)
        assertTrue(soft.sharpness.toString(), soft.blurry)
        val dark = PhotoQuality.assess(1600, 1200, IntArray(w * h) { 20 }, w, h)
        assertTrue(dark.dark)
        assertEquals(listOf("trop petite pour eBay"), PhotoQuality.assess(400, 300, sharp(), w, h).labels())
        assertEquals(listOf("petite"), PhotoQuality.assess(700, 500, sharp(), w, h).labels())
    }

    private fun item(id: Long, platform: String, suggested: Long?, sku: String = "") = StaleListings.Item(
        Article(id, "Bracelet $id", 100, 1000, ArticleStatus.ONLINE, 0),
        PlatformListing(id, id, platform, publishedAt = 0, sku = sku), 25, 1000, suggested, "",
    )

    @Test fun `annonces qui stagnent a signaler et rythme des notifications`() {
        val items = listOf(item(1, "eBay", 900, "ETAL-1"), item(2, "Leboncoin", 900), item(3, "Leboncoin", null))
        assertEquals(listOf(1L, 2L), QuickPicks.stale(items, ebayAuto = false).map { it.article.id })
        assertEquals(listOf(2L), QuickPicks.stale(items, ebayAuto = true).map { it.article.id })
        val sig = QuickPicks.signature(QuickPicks.stale(items, false))
        assertEquals("Leboncoin:2,eBay:ETAL-1", sig)
        val now = 100 * DAY_MS
        assertTrue(QuickPicks.shouldNotify(sig, null, 0, now))
        assertFalse(QuickPicks.shouldNotify(sig, sig, now - DAY_MS, now))
        assertTrue(QuickPicks.shouldNotify(sig, sig, now - 3 * DAY_MS, now))
        assertTrue(QuickPicks.shouldNotify(sig, "autre", now - DAY_MS, now))
        assertFalse(QuickPicks.shouldNotify("", null, 0, now))
        assertTrue(QuickPicks.line(items[0]).startsWith("eBay · Bracelet 1 : "))
    }

    @Test fun `reassort, un modele a la fois, pas repousse ni deja signale cette semaine`() {
        fun adv(key: String) = Restock.Advice(key, key, null, 5, 1, 0, 900, 100, 2.0)
        val list = listOf(adv("a"), adv("b"), adv("c"))
        val now = 100 * DAY_MS
        val snoozed = mapOf("a" to now + DAY_MS)
        val notified = mapOf("b" to now - 2 * DAY_MS)
        assertEquals("c", QuickPicks.restock(list, { snoozed[it] ?: 0L }, { notified[it] ?: 0L }, now)?.key)
        assertEquals("b", QuickPicks.restock(list, { snoozed[it] ?: 0L }, { if (it == "b") now - 8 * DAY_MS else 0L }, now)?.key)
    }
}

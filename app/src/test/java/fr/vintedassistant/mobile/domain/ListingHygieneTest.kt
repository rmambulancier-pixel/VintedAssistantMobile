package fr.vintedassistant.mobile.domain

import fr.vintedassistant.mobile.domain.ListingEvent.Kind
import fr.vintedassistant.mobile.domain.ListingHygiene.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Données inventées. */
class ListingHygieneTest {
    private val now = 200 * DAY_MS
    private val good = "Description assez longue pour ne pas être signalée : matière, dimensions, état et envoi y figurent."
    private fun ago(days: Int) = now - days * DAY_MS
    private fun article(id: Long, days: Int?, photos: Int = 4, text: String = good, floor: Long? = null, model: Long? = null, title: String = "Bague $id") =
        Article(id, title, 0, 1000, ArticleStatus.ONLINE, 1, floorPriceCents = floor, description = text, photos = List(photos) { "$id-$it" }, lastPublishedAt = days?.let(::ago), modelId = model)
    private fun event(id: Long, kind: Kind, days: Int) = ListingEvent(id, kind, ago(days))
    private val empty = StockLedger.build(emptyList(), emptyList())
    private fun keys(vararg a: Article) = ListingHygiene.keys(a.toList(), empty, emptyList())
    private fun advise(a: Article, events: List<ListingEvent> = emptyList(), keys: Map<Long, String> = keys(a)) = ListingHygiene.advise(a, keys, events, 7, 21, 10, now)

    @Test fun `ameliorer sur place, attendre, puis republier`() {
        assertEquals(Route.REPUBLISH, advise(article(1, 10)).route)
        assertEquals(1, advise(article(1, 10, photos = 1)).reasons.size)
        assertEquals(3, advise(article(1, 25, photos = 1, text = "Court")).reasons.size)
        val old = article(1, 25)
        assertEquals(Route.UPDATE, advise(old).route)
        assertEquals(Route.WAIT, advise(old, listOf(event(1, Kind.UPDATED, 3))).route)
        assertEquals(Route.REPUBLISH, advise(old, listOf(event(1, Kind.UPDATED, 8))).route)
        // Une mise à jour d'avant la dernière mise en ligne ne compte plus.
        assertEquals(Route.UPDATE, advise(old, listOf(event(1, Kind.UPDATED, 40))).route)
        // Prix déjà au plancher : plus rien à baisser.
        assertEquals(Route.REPUBLISH, advise(article(1, 25, floor = 1000)).route)
        assertEquals(Route.REPUBLISH, advise(article(1, null)).route)
    }

    @Test fun `rotation rapprochee sur le meme modele parent`() {
        val a = article(1, 12, model = 4); val b = article(2, 3, model = 4); val c = article(3, 3, model = 5)
        val all = keys(a, b, c)
        val events = listOf(event(2, Kind.PUBLISHED, 3), event(1, Kind.PUBLISHED, 12), event(3, Kind.PUBLISHED, 1), event(1, Kind.UPDATED, 1), event(1, Kind.PUBLISHED, 90))
        assertEquals(ListingHygiene.Close(2, ago(3), 2), ListingHygiene.close(all[1], all, events, now))
        assertNull(ListingHygiene.close(all[1], all, listOf(event(3, Kind.PUBLISHED, 1)), now))
        val renamed = ListingHygiene.keys(listOf(article(1, 9), article(2, 9, title = "Autre")), empty, listOf(Renewal(2, 1, "k", null, emptyList(), 1)))
        assertEquals(renamed[1], renamed[2])
        assertNull(ListingHygiene.mostRepeated(all, events, now))
        assertEquals(3, ListingHygiene.mostRepeated(all, events + event(1, Kind.REPUBLISHED, 5), now)!!.count)
    }

    @Test fun `le plan separe les deux listes et le plafond ne compte que les republications`() {
        val articles = listOf(article(1, 30, photos = 1), article(2, 15), article(3, 14), article(4, 13), article(5, 2))
        val events = listOf(event(3, Kind.PUBLISHED, 14))
        val all = keys(*articles.toTypedArray())
        val plan = RepublishPlanner.plan(articles, emptyList(), RepublishSettings(7, 2), now, java.time.ZoneId.of("UTC"), advise = { ListingHygiene.advise(it, all, events, 7, 60, 10, now) })
        assertEquals(listOf(2L, 3L), plan.today.map { it.id })
        assertEquals(listOf(1L), plan.updates.map { it.article.id })
        assertEquals(setOf(3L), plan.close.keys)
        assertEquals(1, plan.waiting)
        val waiting = RepublishPlanner.plan(articles, emptyList(), RepublishSettings(7, 9), now, java.time.ZoneId.of("UTC"), advise = { ListingHygiene.advise(it, all, listOf(event(1, Kind.UPDATED, 1)), 7, 60, 10, now) })
        assertEquals(2, waiting.waiting)
    }

    @Test fun `ratios sur 7 et 30 jours, bornes comprises`() {
        val events = listOf(event(1, Kind.PUBLISHED, 0), event(1, Kind.UPDATED, 6), event(1, Kind.REPUBLISHED, 7), event(1, Kind.UPDATED, 29), event(1, Kind.PUBLISHED, 30), ListingEvent(1, Kind.PUBLISHED, now + 1))
        val week = ListingHygiene.cadence(events, 7, now); val month = ListingHygiene.cadence(events, 30, now)
        assertEquals(ListingHygiene.Cadence(7, 1, 0, 1), week)
        assertEquals(ListingHygiene.Cadence(30, 1, 1, 2), month)
        assertEquals(listOf(50, 50), listOf(week.updatePercent, month.updatePercent))
        assertNull(ListingHygiene.cadence(emptyList(), 7, now).updatePercent)
        assertEquals(0, ListingHygiene.Cadence(7, 3, 0, 0).updatePercent)
    }

    @Test fun `semaine au-dessus de l'habitude`() {
        fun above(week: Int, month: Int) = ListingHygiene.aboveHabit(ListingHygiene.Cadence(7, week, 0, 0), ListingHygiene.Cadence(30, month, 0, 0))
        assertTrue(above(10, 20))
        assertFalse(above(7, 30))
        assertFalse(above(4, 4))
        assertTrue(above(5, 5))
    }

    @Test fun `rappel du compte vendeur`() {
        assertNull(ListingHygiene.accountNote(ListingHygiene.Account.UNKNOWN, 0))
        ListingHygiene.Account.entries.forEach { assertTrue("achetés en gros" in ListingHygiene.accountNote(it, 3)!!) }
    }

    @Test fun `empreintes, photos unies jamais comparees`() {
        val plain = PhotoPrint.of(IntArray(100 * 100) { 200 }, 100, 100)!!
        assertTrue(plain.isPlain)
        assertNull(plain.similarity(plain))
        val ramp = PhotoPrint.of(IntArray(100 * 100) { it % 100 * 2 }, 100, 100)!!
        assertEquals(1.0, ramp.similarity(ramp)!!, 0.0)
        assertEquals(0.0, ramp.similarity(PhotoPrint.of(IntArray(100 * 100) { 200 - it % 100 * 2 }, 100, 100)!!)!!, 0.0)
        assertEquals(ramp, PhotoPrint.parse(ramp.hex))
        assertNull(PhotoPrint.parse(""))
        assertNull(PhotoPrint.of(IntArray(4), 2, 2))
    }
}

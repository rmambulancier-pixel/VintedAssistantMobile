package fr.vintedassistant.mobile.domain

import fr.vintedassistant.mobile.domain.HumanScheduler.Action
import fr.vintedassistant.mobile.domain.HumanScheduler.Config
import fr.vintedassistant.mobile.domain.HumanScheduler.Decision
import fr.vintedassistant.mobile.domain.HumanScheduler.Reason
import fr.vintedassistant.mobile.domain.HumanScheduler.State
import fr.vintedassistant.mobile.domain.HumanScheduler.Window
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlin.random.Random

class HumanSchedulerTest {
    private val paris = ZoneId.of("Europe/Paris")
    private val config = Config()
    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int = 0) = LocalDateTime.of(y, mo, d, h, mi).atZone(paris).toInstant().toEpochMilli()
    private fun fresh(a: Action, now: Long) = State(a, HumanScheduler.dayKey(now, paris))

    @Test
    fun windowsIncludingMidnight() {
        assertTrue(HumanScheduler.inWindow(config, at(2026, 12, 9, 8, 0)))
        assertFalse(HumanScheduler.inWindow(config, at(2026, 12, 9, 13, 30)))
        assertFalse(HumanScheduler.inWindow(config, at(2026, 12, 9, 14, 0)))
        assertTrue(HumanScheduler.inWindow(config, at(2026, 12, 9, 22, 29)))
        assertFalse(HumanScheduler.inWindow(config, at(2026, 12, 9, 23, 0)))
        val night = Window(LocalTime.of(22, 0), LocalTime.of(2, 0))
        assertTrue(night.contains(LocalTime.of(23, 30)))
        assertTrue(night.contains(LocalTime.of(1, 59)))
        assertFalse(night.contains(LocalTime.of(2, 0)))
        assertFalse(night.contains(LocalTime.of(12, 0)))
        assertEquals(listOf(Window(LocalTime.of(8, 0), LocalTime.of(13, 30)), Window(LocalTime.of(15, 0), LocalTime.of(22, 30))),
            Window.parseList("08:00-13:30, 15h-22h30"))
        assertNull(Window.parseList("8-"))
    }

    @Test
    fun outsideWindowWaitsForNextStartAcrossMidnight() {
        val d = HumanScheduler.decide(config, fresh(Action.REPUBLISH, at(2026, 12, 9, 23, 10)), at(2026, 12, 9, 23, 10), Random(1))
        assertEquals(Decision.Wait(at(2026, 12, 10, 8, 0), Reason.OUTSIDE_WINDOW), d)
        val lunch = HumanScheduler.decide(config, fresh(Action.OFFER, at(2026, 12, 9, 14, 0)), at(2026, 12, 9, 14, 0), Random(1))
        assertEquals(Decision.Wait(at(2026, 12, 9, 15, 0), Reason.OUTSIDE_WINDOW), lunch)
    }

    @Test
    fun dailyCapAndResetAtDateChange() {
        val now = at(2026, 12, 9, 10)
        val capped = State(Action.REPUBLISH, "2026-12-09", executedCount = config.cap(Action.REPUBLISH))
        val d = HumanScheduler.decide(config, capped, now, Random(1))
        assertEquals(Decision.Wait(at(2026, 12, 10, 8, 0), Reason.CAP_REACHED), d)
        val next = at(2026, 12, 10, 9)
        assertEquals(0, HumanScheduler.roll(capped, next, paris).executedCount)
        assertTrue(HumanScheduler.decide(config, capped, next, Random(1)) is Decision.Go)
        assertEquals(1, HumanScheduler.onSuccess(capped, next, paris).executedCount)
    }

    @Test
    fun backoffGrowsIsCappedAndResets() {
        val noJitter = config.copy(backoffJitterPct = 0)
        val now = at(2026, 12, 9, 10)
        var s = fresh(Action.PRICE_WATCH, now)
        val waits = (1..8).map { s = HumanScheduler.onFailure(noJitter, s, now, null, Random(1)); (s.backoffUntil - now) / 1000 }
        assertEquals(listOf(15L, 30L, 60L, 120L, 240L, 480L, 900L, 900L), waits)
        assertTrue(HumanScheduler.decide(noJitter, s, now + 1000, Random(1)) is Decision.Wait)
        val ok = HumanScheduler.onSuccess(s, now + 901_000, paris)
        assertEquals(0, ok.consecutiveFailures)
        assertEquals(0L, ok.backoffUntil)
        // Retry-After plus long que la pause calculée : respecté.
        val ra = HumanScheduler.onFailure(noJitter, fresh(Action.REFRESH, now), now, 120, Random(1))
        assertEquals(120_000L, ra.backoffUntil - now)
        // Gigue de ± 25 % autour de 15 s.
        repeat(200) { i ->
            val w = HumanScheduler.backoffMs(config, 1, Random(i))
            assertTrue("$w", w in 11_250..18_750)
        }
    }

    @Test
    fun delayJitterAndLongPauses() {
        val r = Random(7)
        val draws = (1..5000).map { HumanScheduler.delay(config, Action.OFFER, r) }
        val short = draws.filter { !it.second }.map { it.first }
        assertTrue(short.all { it in 39_000..81_000 }) // 60 s ± 35 %
        val longShare = draws.count { it.second } * 100.0 / draws.size
        assertTrue("$longShare", longShare in 5.5..8.5) // 7 % demandé
        assertTrue(draws.filter { it.second }.all { it.first >= 39_000 + 45_000 })
        val disp = HumanScheduler.dispersion(config, Action.OFFER)
        assertTrue(disp.getValue("min") >= 39.0 && disp.getValue("max") <= 81.0 + 360.0)
    }

    @Test
    fun spacingSinceLastExecution() {
        val now = at(2026, 12, 9, 10)
        val just = fresh(Action.MESSAGE, now).copy(lastExecution = now - 5_000)
        val d = HumanScheduler.decide(config.copy(longPausePct = 0), just, now, Random(3)) as Decision.Go
        assertTrue(d.delayMs in 24_250L..55_750L) // 45 s ± 35 % moins 5 s déjà passées
        val first = HumanScheduler.decide(config, fresh(Action.MESSAGE, now), now, Random(3)) as Decision.Go
        assertEquals(0L, first.delayMs)
    }
}

package fr.vintedassistant.mobile.domain

import java.time.Instant
import java.time.ZoneId

/**
 * Quand ça vend : ventes par jour de la semaine, par heure et par catégorie, et meilleur créneau de 3 heures par
 * catégorie, tirés des ventes réelles (date de vente connue, non annulées). Un créneau n'est proposé qu'à partir de
 * 5 ventes : en dessous, c'est du hasard.
 */
object SalesTiming {
    const val MIN_SALES = 5
    const val SLOT_HOURS = 3

    data class Slot(val category: String, val startHour: Int, val sales: Int, val total: Int) {
        val label get() = "%02dh–%02dh".format(startHour, (startHour + SLOT_HOURS) % 24)
        val sharePct get() = if (total == 0) 0 else sales * 100 / total
    }

    data class Summary(
        val total: Int,
        /** Lundi en premier. */
        val byWeekday: IntArray,
        val byHour: IntArray,
        val byCategory: List<Pair<String, Int>>,
        val slots: List<Slot>,
        val overall: Slot?,
    )

    private fun usable(sales: List<Sale>) = sales.filter { it.counted && it.dateKnown && it.soldAt > 0 }

    /** Meilleure fenêtre de [SLOT_HOURS] heures (tournant sur minuit) ; null sous [MIN_SALES] ventes. */
    fun bestSlot(category: String, hours: IntArray): Slot? {
        val total = hours.sum()
        if (total < MIN_SALES) return null
        val best = (0 until 24).maxByOrNull { h -> (0 until SLOT_HOURS).sumOf { hours[(h + it) % 24] } } ?: return null
        return Slot(category, best, (0 until SLOT_HOURS).sumOf { hours[(best + it) % 24] }, total)
    }

    fun summarize(sales: List<Sale>, zone: ZoneId = ZoneId.of("Europe/Paris")): Summary {
        val list = usable(sales)
        val weekday = IntArray(7); val hour = IntArray(24)
        val perCat = mutableMapOf<String, IntArray>()
        list.forEach { s ->
            val t = Instant.ofEpochMilli(s.soldAt).atZone(zone)
            weekday[t.dayOfWeek.value - 1]++
            hour[t.hour]++
            perCat.getOrPut(JewelryCategory.of(s.category, s.title)) { IntArray(24) }[t.hour]++
        }
        val byCategory = perCat.map { it.key to it.value.sum() }.sortedByDescending { it.second }
        val slots = perCat.mapNotNull { (c, h) -> bestSlot(c, h) }.sortedByDescending { it.total }
        return Summary(list.size, weekday, hour, byCategory, slots, bestSlot("Toutes", hour))
    }

    /** Prochain début de créneau après [now]. */
    fun nextStart(slot: Slot, now: Long, zone: ZoneId = ZoneId.of("Europe/Paris")): Long {
        val z = Instant.ofEpochMilli(now).atZone(zone)
        var t = z.toLocalDate().atTime(slot.startHour, 0).atZone(zone)
        if (!t.toInstant().isAfter(z.toInstant())) t = t.plusDays(1)
        return t.toInstant().toEpochMilli()
    }
}

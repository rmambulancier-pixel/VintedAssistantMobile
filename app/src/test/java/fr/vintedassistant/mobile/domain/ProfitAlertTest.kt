package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Valeurs d'exemple, sans lien avec des données réelles. */
class ProfitAlertTest {
    private val now = 1_765_000_000_000L
    private fun sale(id: Long, price: Long, cost: Long, fees: Long = 0) =
        Sale(id, id, "Bijou $id", "", price, cost, fees, now - 3600_000, null)

    @Test fun levels() {
        assertEquals(ProfitAlert.Level.OK, ProfitAlert.level(7000, 5500, 7000))
        assertEquals(ProfitAlert.Level.ORANGE, ProfitAlert.level(6999, 5500, 7000))
        assertEquals(ProfitAlert.Level.RED, ProfitAlert.level(5499, 5500, 7000))
    }

    @Test fun saleRateIncludesContributions() {
        // 20 € vendu, 3 € d'achat, 1 € de frais, cotisations 10 % (2 €) : 14 € net, 70 %.
        assertEquals(7000, ProfitAlert.saleRateBp(sale(1, 2000, 300, 100), 1000))
    }

    @Test fun pendingOncePerLevelAndOffWhenUnset() {
        val sales = listOf(sale(1, 2000, 400, 100), sale(2, 2000, 1200), sale(3, 2000, 100))
        assertTrue(ProfitAlert.pending(sales, 1000, 0, 0, emptyMap(), now).isEmpty())
        val first = ProfitAlert.pending(sales, 1000, 5500, 7000, emptyMap(), now)
        assertEquals(setOf("vente:1", "vente:2", "mois:" + java.time.YearMonth.from(java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneId.of("Europe/Paris")))), first.map { it.key }.toSet())
        assertEquals(ProfitAlert.Level.RED, first.first { it.key == "vente:2" }.level)
        val again = ProfitAlert.pending(sales, 1000, 5500, 7000, first.associate { it.key to it.level }, now)
        assertTrue(again.isEmpty())
        // La vente 1 passe de l'orange au rouge : nouvelle alerte.
        val worse = ProfitAlert.pending(listOf(sale(1, 2000, 900, 100)), 1000, 5500, 7000, mapOf("vente:1" to ProfitAlert.Level.ORANGE, "mois:x" to ProfitAlert.Level.RED), now)
        assertTrue(worse.any { it.key == "vente:1" && it.level == ProfitAlert.Level.RED })
    }
}

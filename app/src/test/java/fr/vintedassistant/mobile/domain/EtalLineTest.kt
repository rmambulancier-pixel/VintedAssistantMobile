package fr.vintedassistant.mobile.domain

import fr.vintedassistant.mobile.domain.EtalLine.Reading
import fr.vintedassistant.mobile.domain.EtalLine.Tone
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ligne d'Étal (widgets et publication pour Centre). Exemples inventés. */
class EtalLineTest {
    private fun summary(parcels: Int) = WidgetSummary(
        monthLabel = "Ventes de décembre", revenue = "120,00 €", goalPercent = null, goalText = "",
        monthDetail = "3 ventes • 95,00 € net", parcels = "", parcelsUrgent = false, parcelsCount = parcels, stock = "",
    )

    @Test fun `colis en rouge seulement s'il y en a`() {
        val some = EtalLine.etal(summary(2))
        assertEquals("Ventes du mois : 95,00 € net", some.main)
        assertEquals("2 colis à déposer · CA 120,00 €", some.status)
        assertEquals(Tone.RED, some.tone)
        val none = EtalLine.etal(summary(0))
        assertEquals("Aucun colis à déposer · CA 120,00 €", none.status)
        assertEquals(Tone.GREEN, none.tone)
    }

    @Test fun `etal compact, titre court`() {
        val some = EtalLine.etalCompact(summary(0))
        assertEquals("Net du mois : 95,00 €", some.main)
        assertEquals("Aucun colis à déposer · CA 120,00 €", some.status)
    }

    @Test fun `a suivre, colis et pieces, pastilles`() {
        val (a0, b0) = EtalLine.followUp(summary(0))
        assertEquals("0" to Tone.GREEN, a0.count to a0.tone)
        assertEquals("✓", a0.glyph)
        assertEquals("0" to Tone.GREEN, b0.count to b0.tone)
        val (a2, b2) = EtalLine.followUp(summary(2).copy(toListCount = 5))
        assertEquals("2", a2.count)
        assertTrue(a2.tone == Tone.ORANGE || a2.tone == Tone.RED)
        assertEquals("5" to "pièces", b2.count to b2.unit)
        assertEquals(Tone.ORANGE, b2.tone)
    }

    @Test fun `benefice net, couleurs selon les seuils regles (exemple 55 et 57)`() {
        fun at(net: Long) = EtalLine.netProfit(NetMargin.compute(10_000, 10_000 - net - 1240, 0, params = NetMargin.Params(floorBp = 5_500, targetBp = 5_700)))
        assertEquals(Tone.GREEN, at(5_750)!!.second)
        assertEquals("Bénéfice net du mois 57,5 %", at(5_750)!!.first)
        assertEquals(Tone.ORANGE, at(5_700)!!.second)
        assertEquals(Tone.RED, at(5_499)!!.second)
        assertNull(EtalLine.netProfit(NetMargin.compute(10_000, 1_000, 0)))
    }

    @Test fun `document publie pour Centre, contrat version 1`() {
        val d = EtalLine.document(Reading("Ventes du mois : 95,00 € net", "Aucun colis à déposer · CA 120,00 €", Tone.GREEN),
            "Bénéfice net du mois 57,5 %" to Tone.ORANGE, "2026-12-18T19:00:00+01:00")
        val o = JSONObject(d.toString())
        assertEquals(1, o.getInt("version"))
        assertEquals("Ventes du mois : 95,00 € net", o.getString("principal"))
        assertEquals("vert", o.getString("ton"))
        assertEquals(0, o.getJSONArray("barres").length())
        assertEquals("orange", o.getJSONObject("benefice").getString("ton"))
        assertFalse(EtalLine.document(Reading("x"), null, "t").has("benefice"))
    }

    @Test fun `derniere vente, anciennete`() {
        val zone = java.time.ZoneId.of("Europe/Paris")
        val today = java.time.LocalDate.of(2026, 12, 18)
        fun at(day: java.time.LocalDate) = Sale(1, 1, "Bague", "", 4_200, 0, 0, day.atTime(15, 0).atZone(zone).toInstant().toEpochMilli(), null)
        assertTrue(WidgetSummary.lastSaleText(at(today), today, zone).endsWith("· aujourd'hui"))
        assertTrue(WidgetSummary.lastSaleText(at(today.minusDays(1)), today, zone).endsWith("· hier"))
        assertTrue(WidgetSummary.lastSaleText(at(today.minusDays(2)), today, zone).endsWith("· il y a 2 j"))
        assertEquals("", WidgetSummary.lastSaleText(null, today, zone))
    }

    @Test fun `empreinte de Centre bien formee`() {
        val c = fr.vintedassistant.mobile.exchange.CentreExchange.CENTRE_CERT_SHA256
        assertTrue(Regex("[0-9A-F]{64}").matches(c))
    }
}

package fr.vintedassistant.mobile.domain

import fr.vintedassistant.mobile.domain.CommandCenter.App
import fr.vintedassistant.mobile.domain.CommandCenter.Reading
import fr.vintedassistant.mobile.domain.CommandCenter.Source
import fr.vintedassistant.mobile.domain.CommandCenter.Tone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Centre de commandement (Coffre#26). Exemples inventés. */
class CommandCenterTest {
    private fun summary(parcels: Int) = WidgetSummary(
        monthLabel = "Ventes de décembre", revenue = "120,00 €", goalPercent = null, goalText = "",
        monthDetail = "3 ventes • 95,00 € net", parcels = "", parcelsUrgent = false, parcelsCount = parcels, stock = "",
    )

    @Test fun `colis en rouge seulement s'il y en a`() {
        val some = CommandCenter.etal(summary(2))
        assertEquals("Ventes du mois : 95,00 € net", some.main)
        assertEquals("2 colis à déposer · CA 120,00 €", some.status)
        assertEquals(Tone.RED, some.tone)
        val none = CommandCenter.etal(summary(0))
        assertEquals("Aucun colis à déposer · CA 120,00 €", none.status)
        assertEquals(Tone.GREEN, none.tone)
    }

    @Test fun `ordre fixe et quatre lignes au plus`() {
        val r = Reading("x", "y", Tone.ORANGE)
        val lines = CommandCenter.lines(r, Source(true, r), Source(true, r), Source(true, r))
        assertEquals(listOf(App.MESHEURES, App.ETAL, App.MONEYPILOT, App.COFFRE), lines.map { it.app })
    }

    @Test fun `application absente, pas de ligne, aucun chiffre invente`() {
        val lines = CommandCenter.lines(CommandCenter.etal(summary(0)), Source(false), Source(false), Source(false))
        assertEquals(listOf(App.ETAL), lines.map { it.app })
    }

    @Test fun `source illisible, ligne grise sans chiffre`() {
        val lines = CommandCenter.lines(CommandCenter.etal(summary(0)), Source(true), Source(true), Source(true))
        assertEquals(listOf(App.MESHEURES, App.ETAL, App.MONEYPILOT), lines.map { it.app })
        lines.filter { it.app != App.ETAL }.forEach { l ->
            assertEquals(Tone.DIM, l.tone)
            assertTrue(l.main.none { it.isDigit() } && l.status.isEmpty() && l.bars.isEmpty())
        }
    }

    @Test fun `Coffre sans alerte ou illisible, page calme`() {
        val calm = CommandCenter.parse("""{"version":1,"principal":"","statut":"","ton":"normal"}""")
        assertEquals(listOf(App.ETAL), CommandCenter.lines(null, Source(false), Source(false), Source(true, calm)).map { it.app })
        val lines = CommandCenter.lines(null, Source(false), Source(false), Source(true, null))
        assertEquals(listOf(App.ETAL), lines.map { it.app })
        assertEquals(Tone.DIM, lines.single().tone)
    }

    @Test fun `Coffre, une alerte unique`() {
        val alert = CommandCenter.parse("""{"version":1,"principal":"Audience demain","statut":"demain","ton":"orange"}""")
        val line = CommandCenter.lines(null, Source(false), Source(false), Source(true, alert)).last()
        assertEquals(App.COFFRE, line.app)
        assertEquals("Audience demain", line.main)
        assertEquals(Tone.ORANGE, line.tone)
    }

    @Test fun `ligne MesHeures avec ses barres semaine et quatorzaine`() {
        val r = CommandCenter.parse(
            """{"version":1,"principal":"Service · 7h00 → 19h00","statut":"Demain · 7h00 → 19h00","ton":"orange",
               "barres":[{"libelle":"Sem.","valeur":"44h00 / 48h00","pourcent":92,"ton":"orange"},
                         {"libelle":"Quat.","valeur":"52h00 / 70h00","pourcent":74,"ton":"vert"}]}""",
        )!!
        val line = CommandCenter.lines(null, Source(true, r), Source(false), Source(false)).first()
        assertEquals(App.MESHEURES, line.app)
        assertEquals("Demain · 7h00 → 19h00", line.status)
        assertEquals(2, line.bars.size)
        assertEquals(92, line.bars[0].percent)
        assertEquals(Tone.ORANGE, line.bars[0].tone)
        assertEquals("52h00 / 70h00", line.bars[1].value)
    }

    @Test fun `document inconnu ou casse, illisible`() {
        assertNull(CommandCenter.parse("""{"version":2,"principal":"x"}"""))
        assertNull(CommandCenter.parse("pas du json"))
        assertNull(CommandCenter.parse(null))
    }

    @Test fun `benefice net, couleurs selon les seuils regles (exemple 55 et 57)`() {
        fun at(net: Long) = CommandCenter.netProfit(NetMargin.compute(10_000, 10_000 - net - 1240, 0, params = NetMargin.Params(floorBp = 5_500, targetBp = 5_700)))
        // Chiffre d'affaires 100 € ; cotisations 12,40 € au taux normal ; coût ajusté pour viser le bénéfice voulu.
        assertEquals(Tone.GREEN, at(5_750)!!.second)
        assertEquals("Bénéfice net du mois 57,5 %", at(5_750)!!.first)
        assertEquals(Tone.ORANGE, at(5_700)!!.second)
        assertEquals(Tone.ORANGE, at(5_500)!!.second)
        assertEquals(Tone.RED, at(5_499)!!.second)
        // Seuils non réglés : rien d'affiché.
        assertNull(CommandCenter.netProfit(NetMargin.compute(10_000, 1_000, 0)))
        assertNull(CommandCenter.netProfit(NetMargin.ofPeriod(emptyList())))
    }

    @Test fun `MoneyPilot, budget publie et benefice d'Etal`() {
        val published = CommandCenter.parse("""{"version":1,"principal":"18 €/j sûr · 420 € dispo","statut":"","ton":"normal"}""")
        val line = CommandCenter.lines(null, Source(false), Source(true, published), Source(false), "Bénéfice 63,0 %" to Tone.GREEN)
            .first { it.app == App.MONEYPILOT }
        assertEquals("18 €/j sûr · 420 € dispo", line.main)
        assertEquals("Bénéfice 63,0 %", line.status)
        assertEquals(Tone.GREEN, line.tone)
    }

    @Test fun `MoneyPilot sans budget publie, gris, benefice garde sa couleur`() {
        val line = CommandCenter.lines(null, Source(false), Source(true, null), Source(false), "Bénéfice 59,0 %" to Tone.RED)
            .first { it.app == App.MONEYPILOT }
        assertTrue(line.main.none { it.isDigit() })
        assertEquals("Bénéfice 59,0 %", line.status)
        assertEquals(Tone.RED, line.tone)
        val none = CommandCenter.lines(null, Source(false), Source(true, null), Source(false)).first { it.app == App.MONEYPILOT }
        assertEquals(Tone.DIM, none.tone)
        assertEquals("", none.status)
    }

    @Test fun `barre courte`() {
        assertEquals("Semaine 23h / 48h", CommandCenter.barText(CommandCenter.Bar("Semaine", "23h00 / 48h00", 48, Tone.NORMAL)))
        assertEquals("Quat. 58h30 / 70h", CommandCenter.barText(CommandCenter.Bar("Quat.", "58h30 / 70h00", 83, Tone.NORMAL)))
    }

    @Test fun `etal compact, titre court`() {
        val some = CommandCenter.etalCompact(summary(0))
        assertEquals("Net du mois : 95,00 €", some.main)
        assertEquals("Aucun colis à déposer · CA 120,00 €", some.status)
    }

    @Test fun `a suivre, colis et pieces, pastilles`() {
        val (a0, b0) = CommandCenter.followUp(summary(0))
        assertEquals("0" to Tone.GREEN, a0.count to a0.tone)
        assertEquals("✓", a0.glyph)
        assertEquals("0" to Tone.GREEN, b0.count to b0.tone)
        val (a2, b2) = CommandCenter.followUp(summary(2).copy(toListCount = 5))
        assertEquals("2", a2.count)
        assertTrue(a2.tone == Tone.ORANGE || a2.tone == Tone.RED)
        assertEquals("!", a2.glyph)
        assertEquals("5" to "pièces", b2.count to b2.unit)
        assertEquals(Tone.ORANGE, b2.tone)
    }

    @Test fun `derniere vente, anciennete`() {
        val zone = java.time.ZoneId.of("Europe/Paris")
        val today = java.time.LocalDate.of(2026, 12, 18)
        fun at(day: java.time.LocalDate) = Sale(1, 1, "Bague", "", 4_200, 0, 0, day.atTime(15, 0).atZone(zone).toInstant().toEpochMilli(), null)
        assertTrue(WidgetSummary.lastSaleText(at(today), today, zone).endsWith("· aujourd'hui"))
        assertTrue(WidgetSummary.lastSaleText(at(today.minusDays(1)), today, zone).endsWith("· hier"))
        assertTrue(WidgetSummary.lastSaleText(at(today.minusDays(2)), today, zone).let { it.startsWith("Dernière vente : 42") && it.endsWith("· il y a 2 j") })
        assertEquals("", WidgetSummary.lastSaleText(null, today, zone))
    }
}

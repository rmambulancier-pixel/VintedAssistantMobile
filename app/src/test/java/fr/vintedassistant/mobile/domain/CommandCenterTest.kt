package fr.vintedassistant.mobile.domain

import fr.vintedassistant.mobile.domain.CommandCenter.App
import fr.vintedassistant.mobile.domain.CommandCenter.Reading
import fr.vintedassistant.mobile.domain.CommandCenter.Source
import fr.vintedassistant.mobile.domain.CommandCenter.Tone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandCenterTest {
    private fun summary(parcels: Int) = WidgetSummary(
        monthLabel = "Ventes de décembre", revenue = "120,00 €", goalPercent = null, goalText = "",
        monthDetail = "3 ventes • 95,00 € net", parcels = "", parcelsUrgent = false, parcelsCount = parcels, stock = "",
    )

    @Test fun `colis en rouge seulement s'il y en a`() {
        val some = CommandCenter.etal(summary(2))
        assertEquals("120,00 € • 95,00 € net", some.main)
        assertEquals("2 colis à déposer", some.status)
        assertEquals(Tone.RED, some.tone)
        val none = CommandCenter.etal(summary(0))
        assertEquals("Aucun colis à déposer", none.status)
        assertEquals(Tone.GREEN, none.tone)
    }

    @Test fun `ordre fixe et quatre lignes au plus`() {
        val r = Reading("x", "y", Tone.ORANGE)
        val lines = CommandCenter.lines(r, Source(true, r), Source(true, r), Source(true, r))
        assertEquals(listOf(App.MESHEURES, App.ETAL, App.MONEYPILOT, App.COFFRE), lines.map { it.app })
    }

    @Test fun `application absente : pas de ligne, aucun chiffre invente`() {
        val lines = CommandCenter.lines(CommandCenter.etal(summary(0)), Source(false), Source(false), Source(false))
        assertEquals(listOf(App.ETAL), lines.map { it.app })
    }

    @Test fun `lecture pas encore reliee : ligne grise sans chiffre`() {
        val lines = CommandCenter.lines(CommandCenter.etal(summary(0)), Source(true), Source(true), Source(true))
        assertEquals(listOf(App.MESHEURES, App.ETAL, App.MONEYPILOT), lines.map { it.app })
        val mh = lines.first()
        assertEquals(Tone.DIM, mh.tone)
        assertTrue(mh.main.none { it.isDigit() } && mh.status.isEmpty())
    }

    @Test fun `Coffre sans alerte : page calme`() {
        val lines = CommandCenter.lines(null, Source(false), Source(false), Source(true, null))
        assertEquals(listOf(App.ETAL), lines.map { it.app })
        assertEquals(Tone.DIM, lines.single().tone)
    }
}

package fr.vintedassistant.mobile.domain

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ErrorLogTest {
    @Test
    fun headlineFollowsCauses() {
        val e = IllegalStateException("base fermée", java.io.IOException("disque plein"))
        assertEquals("IllegalStateException : base fermée ← IOException : disque plein", ErrorLog.headline(e))
        assertTrue(ErrorLog.stack(e).lines().size <= 40)
    }

    @Test
    fun entryRoundTripsAndSummaryCountsBySource() {
        val now = 1_000L * 24 * 3600 * 1000
        val a = ErrorLog.Entry(now - 1000, ErrorLog.Source.CRASH, "1.47.0", "NullPointerException", "pile", "fil main")
        assertEquals(a, ErrorLog.Entry.fromJson(JSONObject(a.toJson().toString())))
        val b = a.copy(at = now - 2000)
        val old = a.copy(at = now - 40L * 24 * 3600 * 1000, source = ErrorLog.Source.EBAY)
        val text = ErrorLog.summary(listOf(a, b, old), now, "1.47.0", "Appareil : test")
        assertTrue(text, text.contains("Sur 7 jours : 2 ; sur 30 jours : 2 ; en tout : 3."))
        assertTrue(text, text.contains("- Plantage : 2 sur 7 jours, 2 sur 30 jours"))
        assertTrue(text, text.contains("- 2 × Plantage : NullPointerException"))
    }
}

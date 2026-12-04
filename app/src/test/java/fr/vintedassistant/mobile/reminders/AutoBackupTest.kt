package fr.vintedassistant.mobile.reminders

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoBackupTest {
    private val day = 24 * 60 * 60 * 1000L

    @Test fun `sauvegarde du jour seulement si quelque chose a change, et au moins une fois par semaine`() {
        val now = 100 * day
        assertTrue(AutoBackup.due(null, "a", 0L, now))            // jamais sauvegardé
        assertTrue(AutoBackup.due("a", "b", now - day, now))       // données changées
        assertFalse(AutoBackup.due("a", "a", now - day, now))      // rien de neuf depuis hier
        assertFalse(AutoBackup.due("a", "a", now - 6 * day, now))
        assertTrue(AutoBackup.due("a", "a", now - 7 * day, now))   // une semaine : on refait quand même
    }
}

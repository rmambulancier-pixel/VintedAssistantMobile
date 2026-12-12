package fr.vintedassistant.mobile.domain

import fr.vintedassistant.mobile.domain.StockJournal.Action
import fr.vintedassistant.mobile.domain.StockJournal.Current
import fr.vintedassistant.mobile.domain.StockJournal.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Journal du stock : annulation seulement si l'état n'a pas bougé, et pas de doublon à la réception. */
class StockJournalTest {
    private val received = Action(
        1, Kind.RECEIVED, "Bague étoile finalement reçue", 0, itemId = 10, articleId = 5,
        missingBefore = 2, missingAfter = 1, linkChanged = true, linkBefore = null, linkAfter = 10, costBefore = 300,
    )
    private val untouched = Current(itemExists = true, missing = 1, articleExists = true, status = "Brouillon", link = 10, linkBeforeExists = false)

    @Test
    fun undoAllowedWhenStateIsTheOneLeftByTheAction() {
        assertNull(StockJournal.undoBlocker(received, untouched))
    }

    @Test
    fun undoRefusedWhenStateMovedSince() {
        assertNotNull(StockJournal.undoBlocker(received, untouched.copy(missing = 0)))
        assertNotNull(StockJournal.undoBlocker(received, untouched.copy(link = 11)))
        assertNotNull(StockJournal.undoBlocker(received, untouched.copy(itemExists = false)))
        assertNotNull(StockJournal.undoBlocker(received, untouched.copy(articleExists = false)))
        assertNotNull(StockJournal.undoBlocker(received.copy(undoneAt = 5), untouched))
    }

    @Test
    fun statusUndoChecksCurrentStatus() {
        val absent = Action(2, Kind.ABSENT, "Fiche retirée", 0, articleId = 5, statusBefore = "En vente", statusAfter = "Retiré")
        val now = Current(false, null, true, "Retiré", null, false)
        assertNull(StockJournal.undoBlocker(absent, now))
        assertNotNull(StockJournal.undoBlocker(absent, now.copy(status = "Vendu")))
    }

    @Test
    fun linkUndoNeedsOriginalLine() {
        val moved = Action(3, Kind.LINK, "Fiche déplacée", 0, articleId = 5, linkChanged = true, linkBefore = 7, linkAfter = 10)
        val now = Current(false, null, true, "Brouillon", 10, linkBeforeExists = true)
        assertNull(StockJournal.undoBlocker(moved, now))
        assertNotNull(StockJournal.undoBlocker(moved, now.copy(linkBeforeExists = false)))
    }

    @Test
    fun noOpActionsAreNotJournaled() {
        assertFalse(Action(4, Kind.MISSING, "", 0, itemId = 1, missingBefore = 1, missingAfter = 1).changesSomething)
        assertFalse(Action(5, Kind.LINK, "", 0, articleId = 1, linkChanged = true, linkBefore = 3, linkAfter = 3).changesSomething)
        assertTrue(received.changesSomething)
    }

    @Test
    fun receiveRefusesDuplicates() {
        // Fiche sans ligne : reprise.
        assertNull(StockJournal.receiveBlocker(1, true, null, 10, 0, 0))
        // Fiche « en trop » sur cette ligne (toutes les pièces manquantes) : reprise.
        assertNull(StockJournal.receiveBlocker(2, true, 10, 10, linkedOnCurrent = 1, deliveredOnCurrent = 0))
        // Fiche « en trop » sur une autre ligne : déplacée.
        assertNull(StockJournal.receiveBlocker(1, true, 11, 10, linkedOnCurrent = 3, deliveredOnCurrent = 2))
        // Fiche qui est la pièce reçue d'une autre ligne : doublon refusé.
        assertEquals(true, StockJournal.receiveBlocker(1, true, 11, 10, 2, 2)?.contains("doublon"))
        // Fiche déjà comptée sur cette ligne : « Sans fiche » suffit.
        assertNotNull(StockJournal.receiveBlocker(1, true, 10, 10, 1, 1))
        assertNotNull(StockJournal.receiveBlocker(0, true, null, 10, 0, 0))
        assertNotNull(StockJournal.receiveBlocker(1, false, null, 10, 0, 0))
    }
}

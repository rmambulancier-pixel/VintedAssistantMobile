package fr.vintedassistant.mobile.domain

import java.time.LocalDateTime
import java.time.format.TextStyle
import java.util.Locale

/** En-tête de l'accueil : salutation selon l'heure, date du jour, colis en attente. */
object Greeting {
    fun hello(at: LocalDateTime): String = when (at.hour) {
        in 5..11 -> "Bonjour"
        in 12..17 -> "Bon après-midi"
        else -> "Bonsoir"
    }

    fun date(at: LocalDateTime): String {
        val day = at.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.FRANCE)
        val month = at.month.getDisplayName(TextStyle.FULL, Locale.FRANCE)
        val n = if (at.dayOfMonth == 1) "1er" else at.dayOfMonth.toString()
        return "${day.replaceFirstChar { it.uppercase() }} $n $month"
    }

    fun parcels(toShip: Int): String = when (toShip) {
        0 -> "Aucun colis en attente"
        1 -> "1 colis à expédier"
        else -> "$toShip colis à expédier"
    }
}

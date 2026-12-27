package fr.vintedassistant.mobile.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import fr.vintedassistant.mobile.data.AppSettings
import fr.vintedassistant.mobile.domain.HumanScheduler

/**
 * Rythme de la republication assistée, le même dans Republier et dans Réglages. Le plafond est celui du plan du jour ;
 * celui de l'action « Republication » du cadencement ne compte que les rappels envoyés.
 */
@Composable
fun RepublishRhythm(
    settings: AppSettings,
    windows: List<HumanScheduler.Window>,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
    onWindows: (List<HumanScheduler.Window>) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AutoField("Âge minimal (jours)", settings.republishMinAgeDays.toString(), "Entre 7 et 90.", Modifier.weight(1f)) { t ->
                intIn(t, 7..90)?.let { v -> onUpdate { it.copy(republishMinAgeDays = v) }; true } ?: false
            }
            AutoField("Maximum par jour", settings.republishMaxPerDay.toString(), "Entre 1 et 100.", Modifier.weight(1f)) { t ->
                intIn(t, 1..100)?.let { v -> onUpdate { it.copy(republishMaxPerDay = v) }; true } ?: false
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AutoField("Stagnant après (jours)", settings.stagnantDays.toString(), "Entre 1 et 365.", Modifier.weight(1f)) { t ->
                intIn(t, 1..365)?.let { v -> onUpdate { it.copy(stagnantDays = v) }; true } ?: false
            }
            AutoField("Baisse suggérée (%)", settings.priceDropPercent.toString(), "Entre 0 et 50.", Modifier.weight(1f)) { t ->
                intIn(t, 0..50)?.let { v -> onUpdate { it.copy(priceDropPercent = v) }; true } ?: false
            }
        }
        AutoField("Plages horaires", windows.joinToString(", "), "Exemple : 08:00-13:30, 15:00-22:30.", text = true) { t ->
            HumanScheduler.Window.parseList(t)?.let { onWindows(it); true } ?: false
        }
        Text(
            "Heure de Paris. Le rappel de republication et le pilote eBay n'agissent que dans ces plages. Publier toi-même reste possible à toute heure.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (settings.reminderEnabled && !HumanScheduler.covers(windows, settings.reminderHour)) Text(
            "Le rappel de ${settings.reminderHour} h tombe hors des plages : il attendra la plage suivante.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
        )
    }
}

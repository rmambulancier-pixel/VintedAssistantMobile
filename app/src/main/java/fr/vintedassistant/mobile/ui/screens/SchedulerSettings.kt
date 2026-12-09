package fr.vintedassistant.mobile.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import fr.vintedassistant.mobile.domain.HumanScheduler
import fr.vintedassistant.mobile.domain.HumanScheduler.Action
import fr.vintedassistant.mobile.ui.container
import fr.vintedassistant.mobile.ui.copyToClipboard
import org.json.JSONObject

/** Réglages > Cadencement : plages horaires, gigue, pauses longues, délais et plafonds par action, état du jour. */
@Composable
fun SchedulerDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val pacer = remember { context.container().pacer }
    val c = pacer.config
    var windows by remember { mutableStateOf(c.windows.joinToString(", ")) }
    var jitter by remember { mutableStateOf(c.jitterPct.toString()) }
    var longPct by remember { mutableStateOf(c.longPausePct.toString()) }
    val base = remember { mutableStateMapOf<Action, String>().apply { Action.entries.forEach { put(it, c.base(it).toString()) } } }
    val caps = remember { mutableStateMapOf<Action, String>().apply { Action.entries.forEach { put(it, c.cap(it).toString()) } } }
    var report by remember { mutableStateOf<JSONObject?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { report = runCatching { pacer.report() }.getOrNull() }

    fun num(s: String, lo: Int, hi: Int): Int? = s.trim().toIntOrNull()?.takeIf { it in lo..hi }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Cadencement") },
        text = {
            Column(Modifier.heightIn(max = 580.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "Règle le rythme des tâches automatiques d'Étal : rappels de republication, pilote eBay, synchronisation " +
                        "(pause après erreur seulement). Rien n'est envoyé hors de ces plages ni au-delà des plafonds.",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(windows, { windows = it }, Modifier.fillMaxWidth(), label = { Text("Plages horaires") },
                    supportingText = { Text("Ex. 08:00-13:30, 15:00-22:30 (heure de Paris)") })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(jitter, { jitter = it }, Modifier.weight(1f), label = { Text("Gigue ± %") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    OutlinedTextField(longPct, { longPct = it }, Modifier.weight(1f), label = { Text("Pauses longues %") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                }
                Text("Par action : délai de base (s) et plafond par jour", style = MaterialTheme.typography.titleSmall)
                val acts = report?.optJSONObject("actions")
                Action.entries.forEach { a ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(a.label, style = MaterialTheme.typography.bodyMedium)
                            acts?.optJSONObject(a.name)?.let { s ->
                                val pause = s.optLong("pauseJusqua")
                                Text(
                                    "Aujourd'hui ${s.optInt("aujourdhui")}/${s.optInt("plafond")}" +
                                        (if (s.isNull("tauxExecution")) "" else " · exécution ${s.optInt("tauxExecution")} %") +
                                        (if (pause > 0) " · pause ${pause / 60} min" else ""),
                                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        OutlinedTextField(base[a].orEmpty(), { base[a] = it }, Modifier.width(76.dp), singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                        OutlinedTextField(caps[a].orEmpty(), { caps[a] = it }, Modifier.width(76.dp), singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    }
                }
                Text(
                    "Après une erreur ou une limite de débit : pause de 15 s, doublée à chaque échec jusqu'à 15 min (± 25 %), " +
                        "ou le délai demandé par la plateforme. Un refus de la plateforme n'est jamais contourné.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                TextButton(onClick = { report?.let { copyToClipboard(context, "Cadencement", it.toString(2)) } }) { Text("Copier le diagnostic") }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val w = HumanScheduler.Window.parseList(windows)
                val j = num(jitter, 0, 90)
                val l = num(longPct, 0, 100)
                val b = Action.entries.associateWith { num(base[it].orEmpty(), 0, 3600) }
                val k = Action.entries.associateWith { num(caps[it].orEmpty(), 0, 10_000) }
                if (w == null || j == null || l == null || b.values.any { it == null } || k.values.any { it == null }) {
                    error = "Valeur non comprise : plages « 08:00-13:30, 15:00-22:30 », nombres entiers."
                } else {
                    pacer.save(c.copy(windows = w, jitterPct = j, longPausePct = l,
                        baseDelaySec = b.mapValues { it.value!! }, dailyCap = k.mapValues { it.value!! }))
                    onDismiss()
                }
            }) { Text("Enregistrer") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Fermer") } },
    )
}

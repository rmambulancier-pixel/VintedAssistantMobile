package fr.vintedassistant.mobile.ui.screens

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import fr.vintedassistant.mobile.data.DeviceReport
import fr.vintedassistant.mobile.data.ErrorStore
import fr.vintedassistant.mobile.domain.ErrorLog
import fr.vintedassistant.mobile.domain.IncidentLog
import fr.vintedassistant.mobile.ui.container
import fr.vintedassistant.mobile.ui.copyToClipboard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val DAY = 24L * 3600 * 1000

/** État de l'appli joint au rapport : réglages utiles au diagnostic, jamais de clé ni de compte. */
private suspend fun appState(context: android.content.Context): List<String> {
    val out = mutableListOf<String>()
    runCatching {
        val c = context.container()
        val s = c.settingsStore.settings.value
        out.add("Bêtas : Vinted intégré ${if (s.betaVintedAccepted) "active" else "inactive"}, Opla « Remplir » ${if (s.betaOplaAccepted) "active" else "inactive"}, Depop « Remplir » ${if (s.betaDepopAccepted) "active" else "inactive"}")
        out.add("eBay connecté : ${c.ebay.vault.connected}")
        out.add("Fiches : ${c.articleRepository.articles.first().size}, ventes : ${c.articleRepository.sales.first().size}")
        val stamp = java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale.FRANCE)
        out.add(fr.vintedassistant.mobile.data.FundsSync.lastStatus(context)?.line { stamp.format(java.util.Date(it)) } ?: "Rapprochement des virements : pas encore lancé")
    }
    return out
}

/** Réglages > Suivi des erreurs : ce qui a échoué, signalement libre, rapport complet à envoyer. */
@Composable
fun ErrorJournalDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val store = remember { ErrorStore.get(context) }
    val entries by store.entries.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf<ErrorLog.Entry?>(null) }
    val now = System.currentTimeMillis()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Suivi des erreurs") },
        text = {
            Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val week = entries.count { now - it.at < 7 * DAY }
                Text("$week sur 7 jours, ${entries.size} gardées (500 au plus).", style = MaterialTheme.typography.bodyMedium)
                ErrorLog.Source.entries.forEach { s ->
                    val n = entries.count { it.source == s && now - it.at < 30 * DAY }
                    if (n > 0) Text("${s.label} : $n sur 30 jours", style = MaterialTheme.typography.bodySmall)
                }
                Text(
                    "Le rapport contient ces entrées (plantages, gels, actions échouées, tâches de fond, eBay, relevés des pages " +
                        "intégrées), l'appareil et le journal de Vinted intégré. Pas de mot de passe, de clé ni de message d'acheteur.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    note, { note = it }, Modifier.fillMaxWidth(),
                    label = { Text("Décris le problème (facultatif)") }, minLines = 2,
                )
                if (entries.isNotEmpty()) Text("Dernières entrées (touche pour le détail)", style = MaterialTheme.typography.titleSmall)
                entries.sortedByDescending { it.at }.take(40).forEach { e ->
                    Text(
                        "${IncidentLog.stamp(e.at)} · ${e.source.label}" + (if (e.where.isNotBlank()) " · ${e.where}" else "") + "\n" + e.message.take(140),
                        Modifier.fillMaxWidth().clickable { open = e }.padding(vertical = 4.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (e.source == ErrorLog.Source.CRASH || e.source == ErrorLog.Source.EXIT) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        },
        confirmButton = {
            Button(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    try {
                        val c = context.container()
                        val file = withContext(Dispatchers.IO) {
                            if (note.isNotBlank()) {
                                store.recordNow(ErrorLog.Entry(System.currentTimeMillis(), ErrorLog.Source.REPORT, store.version, "Signalé : " + note.trim().take(400)))
                            }
                            store.export(
                                DeviceReport.describe(context, appState(context)), runCatching { c.incidents.json() }.getOrNull(),
                                extras = runCatching { mapOf("cadencement.json" to c.pacer.report().toString(2)) }.getOrDefault(emptyMap()),
                            )
                        }
                        note = ""
                        context.startActivity(c.dataExport.shareIntent(file))
                    } catch (e: Exception) {
                        store.record(ErrorLog.Source.ACTION, "Rapport d'erreurs non créé", e)
                    } finally { busy = false }
                }
            }) { Text("Envoyer le rapport") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { confirmClear = true }, enabled = entries.isNotEmpty()) { Text("Effacer") }
                TextButton(onClick = onDismiss) { Text("Fermer") }
            }
        },
    )

    open?.let { e ->
        val text = "${IncidentLog.stamp(e.at)} · ${e.source.label} · ${e.version}\n${e.where}\n${e.message}\n\n${e.detail}"
        AlertDialog(
            onDismissRequest = { open = null },
            title = { Text(e.source.label) },
            text = { Text(text.take(6000), Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodySmall) },
            confirmButton = { TextButton(onClick = { copyToClipboard(context, "Erreur", text); open = null }) { Text("Copier") } },
            dismissButton = { TextButton(onClick = { open = null }) { Text("Fermer") } },
        )
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Effacer le suivi ?") },
            text = { Text("Les ${entries.size} entrées seront supprimées. Le journal de Vinted intégré n'est pas touché.") },
            confirmButton = { TextButton(onClick = { confirmClear = false; scope.launch { store.clear() } }) { Text("Effacer") } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Annuler") } },
        )
    }
}

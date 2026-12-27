package fr.vintedassistant.mobile.ui.screens

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import fr.vintedassistant.mobile.domain.StockJournal
import fr.vintedassistant.mobile.ui.container
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Journal du stock : dernières corrections, chacune annulable si rien n'a bougé depuis. */
@Composable
fun StockJournalDialog(onDismiss: () -> Unit) {
    val purchases = LocalContext.current.container().purchaseRepository
    val actions by purchases.journal.collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()
    var info by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<StockJournal.Action?>(null) }
    val format = remember { SimpleDateFormat("d MMM HH:mm", Locale.FRANCE) }
    confirm?.let { a ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Annuler cette action ?") },
            text = { Text("« ${a.text} » : l'état d'avant est rétabli si rien n'a changé depuis.") },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    scope.launch {
                        info = try { purchases.undo(a.id); "Action annulée." } catch (e: CancellationException) { throw e } catch (e: Exception) { e.message ?: "Annulation impossible." }
                    }
                }) { Text("Annuler l'action") }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Garder") } },
        )
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Journal du stock") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                info?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary) }
                if (actions.isEmpty()) Text("Aucune correction enregistrée.")
                LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(actions, key = { it.id }) { a ->
                        Column {
                            Text("${format.format(Date(a.at))} • ${a.kind.label}", style = MaterialTheme.typography.labelMedium)
                            Text(a.text, style = MaterialTheme.typography.bodySmall)
                            if (a.undoneAt != null) Text("Annulée", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                            else TextButton(onClick = { confirm = a }) { Text("Annuler") }
                            HorizontalDivider()
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fermer") } },
    )
}

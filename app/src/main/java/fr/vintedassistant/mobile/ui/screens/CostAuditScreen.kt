package fr.vintedassistant.mobile.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import fr.vintedassistant.mobile.BuildConfig
import fr.vintedassistant.mobile.data.CostCorrections
import fr.vintedassistant.mobile.domain.CostAudit
import fr.vintedassistant.mobile.domain.Money
import fr.vintedassistant.mobile.ui.SectionTitle
import fr.vintedassistant.mobile.ui.container
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy")
private val MOMENT = DateTimeFormatter.ofPattern("dd/MM/yyyy 'à' HH:mm")
private fun date(ms: Long, f: DateTimeFormatter = DATE) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(f)
private fun signed(cents: Long) = (if (cents > 0) "+" else "") + Money.formatEuros(cents)

private data class Loaded(val report: CostAudit.Report, val totalCents: Long, val journal: List<CostCorrections.Batch>)

@Composable
fun CostAuditDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val c = context.container()
    val scope = rememberCoroutineScope()
    var reload by remember { mutableIntStateOf(0) }
    var loaded by remember { mutableStateOf<Loaded?>(null) }
    var checked by rememberSaveable { mutableStateOf(longArrayOf()) }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var undoing by remember { mutableStateOf<CostCorrections.Batch?>(null) }

    LaunchedEffect(reload) {
        runCatching {
            val figures = loadFigures(context)
            withContext(Dispatchers.IO) {
                Loaded(
                    CostAudit.build(c.articleRepository.sales.first(), c.articleRepository.articles.first(), c.purchaseRepository.orders.first()),
                    figures.audit.global.consumed.netCents, c.costCorrections.journal(),
                )
            }
        }.onSuccess { loaded = it }.onFailure { message = "Audit impossible : ${it.message ?: it.javaClass.simpleName}" }
    }

    fun run(block: suspend () -> String) {
        busy = true
        scope.launch {
            message = runCatching { withContext(Dispatchers.IO) { block() } }.getOrElse { it.message ?: it.javaClass.simpleName }
            checked = longArrayOf()
            reload++
            busy = false
        }
    }

    Dialog(onDismissRequest = { if (!busy) onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            val data = loaded
            if (data == null) {
                Column(Modifier.systemBarsPadding().padding(16.dp)) {
                    Text(message.ifEmpty { "Calcul en cours…" })
                    TextButton(onClick = onDismiss) { Text("Fermer") }
                }
            } else {
                CostAuditContent(
                    data.report, data.totalCents, checked.toSet(), data.journal, message, busy,
                    onCheck = { ids, on -> checked = (if (on) checked.toSet() + ids else checked.toSet() - ids).toLongArray() },
                    onCorrect = { confirm = true }, onUndo = { undoing = it }, onClose = onDismiss,
                )
            }
        }
    }

    val data = loaded
    if (confirm && data != null) {
        val lines = data.report.lines.filter { it.selectable && it.saleId in checked.toSet() }
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Corriger ${lines.size} ligne(s) ?") },
            text = { Text("Écart de bénéfice : ${signed(lines.sumOf { it.gainCents })}. Une sauvegarde complète est faite d'abord. Seul le coût de ces ventes change.") },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    run {
                        // La sauvegarde d'abord : si elle échoue, rien n'est corrigé.
                        val file = c.backup.saveToDownloads(BuildConfig.VERSION_NAME, prefix = "avant-correction-couts")
                        val batch = c.costCorrections.apply(lines.map { CostCorrections.Change(it.saleId, it.currentCents, it.lotCents, it.title) })
                        "${batch.changes.size} ligne(s) corrigée(s), ${signed(batch.gainCents)}. Sauvegarde : $file"
                    }
                }) { Text("Sauvegarder et corriger") }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Annuler") } },
        )
    }
    undoing?.let { batch ->
        AlertDialog(
            onDismissRequest = { undoing = null },
            title = { Text("Annuler la correction du ${date(batch.at, MOMENT)} ?") },
            text = { Text("${batch.changes.size} vente(s) reprennent leur ancien coût, soit ${signed(-batch.gainCents)} de bénéfice.") },
            confirmButton = {
                TextButton(onClick = { undoing = null; run { c.costCorrections.undo(batch.at); "Correction annulée." } }) { Text("Annuler la correction") }
            },
            dismissButton = { TextButton(onClick = { undoing = null }) { Text("Garder") } },
        )
    }
}

@Composable
internal fun CostAuditContent(
    report: CostAudit.Report, totalCents: Long, checked: Set<Long>, journal: List<CostCorrections.Batch>, message: String, busy: Boolean,
    onCheck: (List<Long>, Boolean) -> Unit, onCorrect: () -> Unit, onUndo: (CostCorrections.Batch) -> Unit, onClose: () -> Unit,
) {
    val fixes = report.of(CostAudit.Kind.FIX)
    val blocked = report.of(CostAudit.Kind.BLOCKED)
    val rounding = report.of(CostAudit.Kind.ROUNDING)
    val selected = report.lines.count { it.selectable && it.saleId in checked }
    val gain = report.gain(checked)
    Column(Modifier.fillMaxSize().systemBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Audit des coûts", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            TextButton(enabled = !busy, onClick = onClose) { Text("Fermer") }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (message.isNotEmpty()) item { Text(message, color = MaterialTheme.colorScheme.primary) }
            item {
                SectionTitle("Corrections de coût (${fixes.size})")
                if (fixes.isEmpty()) Text("Aucune correction à proposer.", style = MaterialTheme.typography.bodySmall)
                else TextButton(enabled = !busy, onClick = { onCheck(fixes.map { it.saleId }, !fixes.all { it.saleId in checked }) }) {
                    Text(if (fixes.all { it.saleId in checked }) "Tout décocher" else "Tout cocher (${fixes.size})")
                }
            }
            items(fixes, key = { it.saleId }) { CostLine(it, it.saleId in checked, !busy, onCheck) }
            if (blocked.isNotEmpty()) item { SectionTitle("Bloquées, à vérifier (${blocked.size})") }
            items(blocked, key = { it.saleId }) { CostLine(it, false, false, onCheck) }
            if (rounding.isNotEmpty()) item {
                SectionTitle("Arrondis (${rounding.size})")
                Text("Écarts de moins de 0,20 €, total ${signed(rounding.sumOf { it.gainCents })}. À cocher un par un.", style = MaterialTheme.typography.bodySmall)
            }
            items(rounding, key = { it.saleId }) { CostLine(it, it.saleId in checked, !busy, onCheck) }
            if (report.withoutLot > 0) item { Text("${report.withoutLot} vente(s) sans lot rattaché : non vérifiables.", style = MaterialTheme.typography.bodySmall) }
            if (journal.isNotEmpty()) item { SectionTitle("Journal") }
            items(journal.reversed(), key = { "j${it.at}" }) { b ->
                Column {
                    Text("${date(b.at, MOMENT)} : ${b.changes.size} ligne(s), ${signed(b.gainCents)}" +
                        (b.undoneAt?.let { " (annulée le ${date(it, MOMENT)})" } ?: ""), style = MaterialTheme.typography.bodyMedium)
                    b.changes.forEach {
                        Text("${it.title} : ${Money.formatEuros(it.oldCents)} → ${Money.formatEuros(it.newCents)}",
                            style = MaterialTheme.typography.bodySmall, maxLines = 2)
                    }
                    if (b.undoneAt == null) OutlinedButton(enabled = !busy, onClick = { onUndo(b) }) { Text("Annuler cette correction") }
                }
            }
        }
        HorizontalDivider()
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Bénéfice avant : ${Money.formatEuros(totalCents)}")
            Text("Après : ${Money.formatEuros(totalCents + gain)} (${signed(gain)})", style = MaterialTheme.typography.titleMedium)
            Button(enabled = !busy && selected > 0, onClick = onCorrect, modifier = Modifier.fillMaxWidth()) { Text("Corriger $selected ligne(s)") }
        }
    }
}

@Composable
private fun CostLine(l: CostAudit.Line, checked: Boolean, enabled: Boolean, onCheck: (List<Long>, Boolean) -> Unit) {
    val active = enabled && l.selectable
    Row(Modifier.fillMaxWidth().clickable(enabled = active) { onCheck(listOf(l.saleId), !checked) }.padding(vertical = 6.dp)) {
        Checkbox(checked = checked, enabled = active, onCheckedChange = null, modifier = Modifier.padding(end = 12.dp, top = 2.dp))
        Column {
            Text("${date(l.soldAt)} · ${l.title}", style = MaterialTheme.typography.bodyMedium, maxLines = 2)
            Text("Lot ${l.lotOrderRef} du ${date(l.lotDate)} · ${l.lotName}", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
            Text("Déduit ${Money.formatEuros(l.currentCents)} · payé ${Money.formatEuros(l.lotCents)} · bénéfice ${signed(l.gainCents)}",
                style = MaterialTheme.typography.bodySmall)
            if (!l.selectable) Text("Bloquée : ${l.reason}.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

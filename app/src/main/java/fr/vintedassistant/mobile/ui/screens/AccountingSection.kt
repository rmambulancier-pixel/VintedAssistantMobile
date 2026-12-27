package fr.vintedassistant.mobile.ui.screens

import android.content.Context
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import fr.vintedassistant.mobile.domain.AccountingBook
import fr.vintedassistant.mobile.domain.Figures
import fr.vintedassistant.mobile.domain.MarginAudit
import fr.vintedassistant.mobile.ui.SectionTitle
import fr.vintedassistant.mobile.ui.container
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Réglages › Données : livre des recettes et registre des achats d'une année, en un fichier à partager. */
@Composable
fun AccountingSection(onMessage: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val thisYear = remember { java.time.LocalDate.now().year }
    SectionTitle("Livres comptables")
    Text("Recettes encaissées et achats de l'année, en tableur. À relire avant tout usage officiel.", style = MaterialTheme.typography.bodySmall)
    listOf(thisYear, thisYear - 1).forEach { year ->
        OutlinedButton(
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                busy = true
                scope.launch {
                    runCatching { exportBooks(context, year) }
                        .onSuccess { context.startActivity(context.container().dataExport.shareIntent(it)) }
                        .onFailure { onMessage("Export impossible : ${it.message ?: it.javaClass.simpleName}") }
                    busy = false
                }
            },
        ) { Text("Recettes et achats $year") }
    }
    var auditingCosts by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    Text("Coût déduit de chaque vente comparé au lot payé. Rien n'est corrigé sans ta validation.", style = MaterialTheme.typography.bodySmall)
    OutlinedButton(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = { auditingCosts = true }) { Text("Audit des coûts") }
    if (auditingCosts) CostAuditDialog(onDismiss = { auditingCosts = false })
    Text("Marge par bijou, par référence et par canal, écarts d'achat et prix cible. Lecture seule, aucun nom d'acheteur.", style = MaterialTheme.typography.bodySmall)
    OutlinedButton(
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
        onClick = {
            busy = true
            scope.launch {
                runCatching { exportMarginAudit(context) }
                    .onSuccess { context.startActivity(context.container().dataExport.shareIntent(it)) }
                    .onFailure { onMessage("Export impossible : ${it.message ?: it.javaClass.simpleName}") }
                busy = false
            }
        },
    ) { Text("Audit de marge") }
}

private suspend fun exportBooks(context: Context, year: Int): File = withContext(Dispatchers.IO) {
    val c = context.container()
    refuseIfWrong(loadFigures(context))
    val book = AccountingBook.build(
        year, c.articleRepository.sales.first(), c.purchaseRepository.orders.first(), c.supplies.items.first(),
    )
    zipExport(
        context, "etal-livres-$year.zip",
        listOf(
            "livre-des-recettes-$year.csv" to AccountingBook.receiptsCsv(book),
            "registre-des-achats-$year.csv" to AccountingBook.purchasesCsv(book),
            "a-lire.txt" to AccountingBook.notes(book),
        ),
    )
}

private suspend fun exportMarginAudit(context: Context): File = withContext(Dispatchers.IO) {
    val c = context.container()
    val params = c.settingsStore.current().netMargin
    val ebay = c.ebay.vault.let { MarginAudit.EbayRules(it.freeShippingCents, it.bestOffer, it.bestOfferPct) }
    val figures = loadFigures(context)
    refuseIfWrong(figures)
    val report = figures.audit
    val control = if (figures.mismatches.isEmpty()) "Accueil, Ventes, Stock et audit donnent les mêmes chiffres." else Figures.text(figures.mismatches)
    zipExport(
        context, "etal-audit-marge.zip",
        listOf(
            "audit-marge.md" to MarginAudit.summary(report, params, ebay) + "\n## Contrôle des chiffres\n\n$control\n",
            "exemplaires.csv" to MarginAudit.piecesCsv(report),
            "references.csv" to MarginAudit.referencesCsv(report),
        ),
    )
}

/** Un écart sur les ventes ou l'argent : rien ne sort, le message dit lequel. */
private fun refuseIfWrong(figures: Figures.State) {
    if (figures.blocking.isNotEmpty()) throw IllegalStateException("chiffres incohérents. " + Figures.text(figures.blocking))
}

private fun zipExport(context: Context, name: String, entries: List<Pair<String, String>>): File {
    val dir = File(context.cacheDir, "exports").apply { mkdirs() }
    dir.listFiles()?.forEach { it.delete() }
    val file = File(dir, name)
    ZipOutputStream(file.outputStream().buffered()).use { zip ->
        entries.forEach { (entry, text) ->
            zip.putNextEntry(ZipEntry(entry)); zip.write(text.toByteArray(Charsets.UTF_8)); zip.closeEntry()
        }
    }
    return file
}

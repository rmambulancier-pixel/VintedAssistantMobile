package fr.vintedassistant.mobile.ui.screens

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.vintedassistant.mobile.domain.GuidedInventory
import fr.vintedassistant.mobile.domain.Sale
import fr.vintedassistant.mobile.domain.StockOverview
import fr.vintedassistant.mobile.domain.StockRegister
import fr.vintedassistant.mobile.ui.PhotoThumb
import fr.vintedassistant.mobile.ui.container

/**
 * Inventaire guidé (Coffre#21, étape 3), en lecture seule : un modèle à la fois, une ligne par finition, on compte ce
 * qu'on a en main. L'avancement est gardé pour reprendre plus tard. Les écarts renvoient vers la fiche stock ou la
 * fiche, où chaque correction se confirme à part.
 */
@Composable
fun GuidedInventoryScreen(
    stock: StockOverview?,
    sales: List<Sale>,
    modifier: Modifier,
    onOpenSheet: (String) -> Unit,
    onOpenArticle: (Long) -> Unit,
) {
    val context = LocalContext.current
    val parents by context.container().articleRepository.parentModels.collectAsStateWithLifecycle(initialValue = emptyList())
    val notHere = rememberNotHere()
    val models = remember(stock, sales, parents, notHere) {
        stock?.let { GuidedInventory.models(StockRegister.build(it, sales, notHere), it.unlinked, sales, parents) }.orEmpty()
    }
    val prefs = remember { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    val counted = remember { mutableStateMapOf<String, Int>().apply { putAll(GuidedInventory.decode(prefs.getString(K_COUNTS, null))) } }
    fun save() = prefs.edit().putString(K_COUNTS, GuidedInventory.encode(counted)).apply()
    fun set(key: String, n: Int) { counted[key] = n.coerceAtLeast(0); save() }
    var index by rememberSaveable { mutableStateOf(0) }
    var showGaps by rememberSaveable { mutableStateOf(false) }
    var reset by remember { mutableStateOf(false) }
    val rows = models.flatMap { it.rows }
    val done = rows.count { it.key in counted }
    val gaps = remember(models, counted.toMap()) { GuidedInventory.gaps(models, counted) }

    if (reset) AlertDialog(
        onDismissRequest = { reset = false },
        title = { Text("Recommencer l'inventaire ?") },
        text = { Text("Les $done finition(s) déjà comptée(s) sont oubliées. Rien d'autre ne change.") },
        confirmButton = { TextButton(onClick = { counted.clear(); save(); index = 0; showGaps = false; reset = false }) { Text("Recommencer") } },
        dismissButton = { TextButton(onClick = { reset = false }) { Text("Annuler") } },
    )

    LazyColumn(modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text(
                "Modèle par modèle, compte les pièces que tu as en main pour chaque finition, colis pas encore partis compris. " +
                    "Rien n'est modifié : les écarts se corrigent ensuite un par un, depuis la fiche.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        item {
            Column {
                Text("$done / ${rows.size} finition(s) comptée(s) • ${gaps.size} écart(s)", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { showGaps = !showGaps }) { Text(if (showGaps) "Compter" else "Écarts (${gaps.size})") }
                    TextButton(onClick = { reset = true }, enabled = done > 0) { Text("Recommencer") }
                }
            }
        }
        if (models.isEmpty()) {
            item { Text("Aucun bijou dans le stock.", style = MaterialTheme.typography.bodyMedium) }
        } else if (!showGaps) {
            val i = index.coerceIn(0, models.lastIndex)
            val m = models[i]
            item {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { index = i - 1 }, enabled = i > 0) { Text("Précédent") }
                        Text("Modèle ${i + 1} / ${models.size}", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                        TextButton(onClick = { index = (i + 1).coerceAtMost(models.lastIndex) }, enabled = i < models.lastIndex) { Text("Suivant") }
                    }
                    Text(m.title, style = MaterialTheme.typography.titleMedium)
                }
            }
            items(m.rows, key = { it.key }) { r -> CountRow(r, counted[r.key]) { set(r.key, it) } }
            item {
                OutlinedButton(
                    onClick = { m.rows.filter { it.key !in counted }.forEach { set(it.key, it.expected) }; if (i < models.lastIndex) index = i + 1 else showGaps = true },
                    modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp),
                ) { Text(if (m.rows.all { it.key in counted }) "Modèle suivant" else "Le reste est juste, modèle suivant") }
            }
        } else {
            if (gaps.isEmpty()) item { Text(if (done == 0) "Rien n'est encore compté." else "Aucun écart sur ce qui est compté.") }
            listOf(
                "Écarts de finition" to gaps.filterIsInstance<GuidedInventory.Gap.Finish>(),
                "Fiches sans pièce" to gaps.filterIsInstance<GuidedInventory.Gap.NoPiece>(),
                "Pièces sans fiche" to gaps.filterIsInstance<GuidedInventory.Gap.NoListing>(),
                "À vérifier (jumelles)" to gaps.filterIsInstance<GuidedInventory.Gap.Twin>(),
            ).filter { it.second.isNotEmpty() }.forEach { (title, list) ->
                item { Text("$title (${list.size})", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp)) }
                items(list) { g -> GapCard(g, onOpenSheet, onOpenArticle) }
            }
            item { Text("", Modifier.padding(bottom = 24.dp)) }
        }
    }
}

@Composable
private fun CountRow(r: GuidedInventory.Row, count: Int?, onCount: (Int) -> Unit) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            PhotoThumb(r.image, size = 56.dp)
            Column(Modifier.weight(1f)) {
                Text(r.label, style = MaterialTheme.typography.bodyMedium, maxLines = 2)
                Text(
                    listOfNotNull(
                        "attendu ${r.expected}",
                        r.listings.size.takeIf { it > 0 }?.let { "$it fiche(s) en stock" },
                        r.toCheck.takeIf { it > 0 }?.let { "$it à vérifier" },
                    ).joinToString(" • "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val c = count ?: r.expected
            FilledTonalIconButton(onClick = { onCount(c - 1) }) { Text("−") }
            Text(
                if (count == null) "?" else "$c",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = if (count != null && c != r.expected) FontWeight.Bold else FontWeight.Normal,
                color = when {
                    count == null -> MaterialTheme.colorScheme.onSurfaceVariant
                    c < r.expected -> MaterialTheme.colorScheme.error
                    c > r.expected -> MaterialTheme.colorScheme.tertiary
                    else -> MaterialTheme.colorScheme.onSurface
                },
            )
            FilledTonalIconButton(onClick = { onCount(if (count == null) c else c + 1) }) { Text("+") }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GapCard(g: GuidedInventory.Gap, onOpenSheet: (String) -> Unit, onOpenArticle: (Long) -> Unit) {
    val rows = when (g) {
        is GuidedInventory.Gap.Finish -> listOf(g.listed, g.inHand)
        is GuidedInventory.Gap.NoPiece -> listOf(g.row)
        is GuidedInventory.Gap.NoListing -> listOf(g.row)
        is GuidedInventory.Gap.Twin -> listOf(g.row)
    }
    val fiches = if (g is GuidedInventory.Gap.NoListing || g is GuidedInventory.Gap.Twin) emptyList() else rows.flatMap { it.listings }.take(4)
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(g.model.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, maxLines = 2)
            Text(g.text, style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                rows.flatMap { it.sheets }.distinctBy { it.product.key }.take(2).forEach { s ->
                    TextButton(onClick = { onOpenSheet(s.product.key) }) { Text("Fiche stock" + if (s.variant.isNotBlank()) " ${s.variant.take(14)}" else "") }
                }
                fiches.forEach { a -> TextButton(onClick = { onOpenArticle(a.id) }) { Text("Fiche n° ${a.id}") } }
            }
        }
    }
}

private const val PREFS = "guided_inventory"
private const val K_COUNTS = "counts"

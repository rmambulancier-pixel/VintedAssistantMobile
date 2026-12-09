package fr.vintedassistant.mobile.ui.batch

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import fr.vintedassistant.mobile.data.PublishPackage
import fr.vintedassistant.mobile.domain.Article
import fr.vintedassistant.mobile.domain.ArticleFields
import fr.vintedassistant.mobile.domain.ArticleStatus
import fr.vintedassistant.mobile.domain.BatchCsv
import fr.vintedassistant.mobile.ui.PhotoThumb
import fr.vintedassistant.mobile.ui.container
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Colonne du tableau : clé CSV, libellé, largeur, lecture de la valeur. */
private class Col(val key: String, val label: String, val width: Dp, val money: Boolean = false, val get: (ArticleFields) -> String)

private val COLS = listOf(
    Col("titre", "Titre", 220.dp) { it.title },
    Col("prix", "Prix", 76.dp, money = true) { BatchCsv.money(it.priceCents) },
    Col("prix_plancher", "Plancher", 80.dp, money = true) { BatchCsv.money(it.floorPriceCents) },
    Col("categorie", "Catégorie", 150.dp) { it.category },
    Col("etat", "État", 130.dp) { it.condition },
    Col("marque", "Marque", 110.dp) { it.brand },
    Col("taille", "Taille", 70.dp) { it.size },
    Col("couleur", "Couleur", 90.dp) { it.color },
    Col("mots_cles", "Mots-clés", 150.dp) { it.keywords },
    Col("description", "Description", 260.dp) { it.description },
)

private val PendingSaver = androidx.compose.runtime.saveable.Saver<androidx.compose.runtime.snapshots.SnapshotStateMap<Long, ArticleFields>, String>(
    save = { map ->
        org.json.JSONObject().apply {
            map.forEach { (id, f) ->
                put(id.toString(), org.json.JSONObject().put("t", f.title).put("c", f.costCents).put("p", f.priceCents)
                    .put("fl", f.floorPriceCents ?: -1).put("b", f.brand).put("s", f.size).put("cat", f.category).put("cd", f.condition)
                    .put("col", f.color).put("d", f.description).put("k", f.keywords).put("u", f.vintedUrl))
            }
        }.toString()
    },
    restore = { text ->
        mutableStateMapOf<Long, ArticleFields>().apply {
            runCatching {
                val o = org.json.JSONObject(text)
                o.keys().forEach { k ->
                    val f = o.getJSONObject(k)
                    put(k.toLong(), ArticleFields(f.getString("t"), f.getLong("c"), f.getLong("p"), f.getLong("fl").takeIf { it >= 0 },
                        f.getString("b"), f.getString("s"), f.getString("cat"), f.getString("cd"), f.getString("col"), f.getString("d"),
                        f.getString("k"), f.optString("u")))
                }
            }
        }
    },
)

private enum class Filter(val label: String) { STOCK("En stock"), DRAFTS("Brouillons"), ONLINE("En vente"), ALL("Toutes") }

/**
 * Préparation en lot : tableau des fiches (une ligne par fiche, colonnes défilant ensemble), modification d'une case,
 * modifications groupées sur la sélection, enregistrement en une fois, import et export CSV, paquets de publication.
 * Fluide avec des centaines de fiches : liste paresseuse, modifications gardées à part jusqu'à l'enregistrement.
 */
@Composable
fun BatchScreen(articles: List<Article>?, modifier: Modifier, onOpenArticle: (Long) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repo = remember { context.container().articleRepository }
    var filter by rememberSaveable { mutableStateOf(Filter.STOCK) }
    // Gardées si Android recrée l'écran (rotation, mémoire) : rien n'est perdu avant « Enregistrer ».
    val pending = rememberSaveable(saver = PendingSaver) { mutableStateMapOf<Long, ArticleFields>() }
    val selected = remember { mutableStateMapOf<Long, Boolean>() }
    var editing by remember { mutableStateOf<Pair<Long, Col>?>(null) }
    var bulk by remember { mutableStateOf(false) }
    var plan by remember { mutableStateOf<BatchCsv.Plan?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val hScroll = rememberScrollState()

    val shown = remember(articles, filter) {
        articles.orEmpty().filter {
            when (filter) {
                Filter.STOCK -> it.status.inStock
                Filter.DRAFTS -> it.status == ArticleStatus.DRAFT
                Filter.ONLINE -> it.status == ArticleStatus.ONLINE
                Filter.ALL -> true
            }
        }.sortedWith(compareBy<Article> { it.status.ordinal }.thenByDescending { it.createdAt })
    }
    val chosen = shown.filter { selected[it.id] == true }
    fun fields(a: Article) = pending[a.id] ?: BatchCsv.fieldsOf(a)

    fun share(file: File, mime: String) {
        runCatching { context.startActivity(context.container().dataExport.shareIntent(file, mime)) }
            .onFailure { status = "Partage impossible : ${it.message}" }
    }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } }.getOrNull()
            }
            plan = text?.let { BatchCsv.plan(it, articles.orEmpty()) }
            if (text == null) status = "Fichier illisible."
        }
    }

    Column(modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Filter.entries.forEach { f ->
                    FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(f.label) })
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = {
                    val all = shown.all { selected[it.id] == true }
                    shown.forEach { selected[it.id] = !all }
                }) { Text(if (shown.isNotEmpty() && shown.all { selected[it.id] == true }) "Tout désélectionner" else "Tout sélectionner") }
                Button(enabled = chosen.isNotEmpty(), onClick = { bulk = true }) { Text("Modifier ${chosen.size}") }
                OutlinedButton(enabled = !busy, onClick = {
                    val list = chosen.ifEmpty { shown }
                    scope.launch {
                        busy = true
                        val file = withContext(Dispatchers.IO) {
                            val dir = File(context.cacheDir, "exports").apply { mkdirs() }
                            File(dir, "etal-fiches-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.FRANCE).format(Date()) + ".csv")
                                .apply { writeText(BatchCsv.export(list)) }
                        }
                        busy = false
                        status = "${list.size} fiches exportées en CSV."
                        share(file, "text/csv")
                    }
                }) { Text("Exporter CSV") }
                OutlinedButton(enabled = !busy, onClick = {
                    importer.launch(arrayOf("text/*", "text/csv", "text/comma-separated-values", "application/csv", "application/vnd.ms-excel"))
                }) { Text("Importer CSV") }
                OutlinedButton(enabled = !busy && (chosen.isNotEmpty() || shown.isNotEmpty()), onClick = {
                    val list = chosen.ifEmpty { shown }
                    scope.launch {
                        busy = true
                        status = "Paquets en préparation (${list.size} fiches)…"
                        val file = runCatching { PublishPackage.build(context, list, context.container().photoStore) }
                        busy = false
                        file.onSuccess { status = "${list.size} paquets prêts : photos sans métadonnées, texte, données, check-list."; share(it, "application/zip") }
                            .onFailure { status = "Paquets non créés : ${it.message}" }
                    }
                }) { Text("Paquets de publication") }
            }
            Text(
                "${shown.size} fiches" + (if (chosen.isNotEmpty()) " · ${chosen.size} sélectionnées" else "") +
                    " · touche une case pour la modifier. Export, import et paquets : la sélection, sinon toute la liste.",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            status?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
        }
        HeaderRow(hScroll)
        HorizontalDivider()
        if (articles == null) {
            Text("Chargement…", Modifier.padding(16.dp))
        } else {
            LazyColumn(Modifier.weight(1f)) {
                items(shown, key = { it.id }) { a ->
                    val f = fields(a)
                    val original = remember(a) { BatchCsv.fieldsOf(a) }
                    Row(Modifier.horizontalScroll(hScroll).height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = selected[a.id] == true, onCheckedChange = { selected[a.id] = it })
                        Box(Modifier.clickable { onOpenArticle(a.id) }) { PhotoThumb(a.photos.firstOrNull(), size = 44.dp) }
                        COLS.forEach { c ->
                            val changed = c.get(f) != c.get(original)
                            Box(
                                Modifier.width(c.width).height(56.dp)
                                    .background(if (changed) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surface)
                                    .clickable { editing = a.id to c }.padding(horizontal = 6.dp),
                                contentAlignment = Alignment.CenterStart,
                            ) { Text(c.get(f), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                        }
                    }
                    HorizontalDivider()
                }
            }
        }
        if (pending.isNotEmpty()) {
            Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${pending.size} fiches modifiées", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { pending.clear() }) { Text("Annuler") }
                    Button(enabled = !busy, onClick = {
                        scope.launch {
                            busy = true
                            val todo = pending.toMap()
                            val failed = todo.count { (id, f) -> runCatching { repo.update(id, f) }.isFailure }
                            pending.clear()
                            busy = false
                            status = "${todo.size - failed} fiches enregistrées" + (if (failed > 0) ", $failed en échec." else ".")
                        }
                    }) { Text("Enregistrer") }
                }
            }
        }
    }

    editing?.let { (id, c) ->
        val a = articles?.firstOrNull { it.id == id } ?: return@let
        CellDialog(a.title, c, c.get(fields(a)), onDismiss = { editing = null }) { value ->
            val f = fields(a)
            val next = if (c.money) {
                val cents = BatchCsv.parseMoney(value)
                when {
                    c.key == "prix_plancher" && value.isBlank() -> f.copy(floorPriceCents = null)
                    cents == null -> return@CellDialog "Montant illisible."
                    c.key == "prix" -> f.copy(priceCents = cents, floorPriceCents = f.floorPriceCents?.takeIf { it <= cents })
                    cents > f.priceCents -> return@CellDialog "Le plancher dépasse le prix."
                    else -> f.copy(floorPriceCents = cents)
                }
            } else BatchCsv.apply(f, BatchCsv.Bulk.Text(c.key, value.trim()))
            if (c.key == "titre" && next.title.isBlank()) return@CellDialog "Titre vide."
            if (next == BatchCsv.fieldsOf(a)) pending.remove(id) else pending[id] = next
            editing = null
            null
        }
    }

    if (bulk) BulkDialog(chosen.size, onDismiss = { bulk = false }) { op ->
        chosen.forEach { a ->
            val next = BatchCsv.apply(fields(a), op)
            if (next == BatchCsv.fieldsOf(a)) pending.remove(a.id) else pending[a.id] = next
        }
        bulk = false
        status = "Modification appliquée à ${chosen.size} fiches : vérifie puis « Enregistrer »."
    }

    plan?.let { p ->
        AlertDialog(
            onDismissRequest = { plan = null },
            title = { Text("Import CSV") },
            text = {
                Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("${p.changes.size} fiches modifiées, ${p.creations.size} brouillons créés, ${p.unchanged} sans changement, ${p.problems.size} lignes ignorées.")
                    p.changes.take(15).forEach { c ->
                        val t = articles?.firstOrNull { it.id == c.articleId }?.title.orEmpty()
                        Text("• ${t.take(40)} : ${c.columns.joinToString(", ")}", style = MaterialTheme.typography.bodySmall)
                    }
                    if (p.changes.size > 15) Text("… et ${p.changes.size - 15} autres.", style = MaterialTheme.typography.bodySmall)
                    p.creations.take(10).forEach { Text("+ ligne ${it.line} : ${it.fields.title.take(40)}", style = MaterialTheme.typography.bodySmall) }
                    p.problems.take(15).forEach {
                        Text("ligne ${it.line} : ${it.message}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = !p.isEmpty && !busy, onClick = {
                    plan = null
                    scope.launch {
                        busy = true
                        val bad = p.changes.count { c -> runCatching { repo.update(c.articleId, c.fields) }.isFailure } +
                            p.creations.count { c -> runCatching { repo.create(c.fields) }.isFailure }
                        busy = false
                        status = "Import : ${p.changes.size} modifiées, ${p.creations.size} brouillons créés" + (if (bad > 0) ", $bad en échec." else ".")
                    }
                }) { Text("Appliquer") }
            },
            dismissButton = { TextButton(onClick = { plan = null }) { Text("Annuler") } },
        )
    }
}

@Composable
private fun HeaderRow(hScroll: ScrollState) {
    Row(Modifier.horizontalScroll(hScroll).background(MaterialTheme.colorScheme.surfaceVariant).height(36.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(48.dp + 44.dp))
        COLS.forEach { c ->
            Text(c.label, Modifier.width(c.width).padding(horizontal = 6.dp), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        }
    }
}

/** Modification d'une case ; [onSave] renvoie un message d'erreur, ou null si c'est bon. */
@Composable
private fun CellDialog(title: String, col: Col, initial: String, onDismiss: () -> Unit, onSave: (String) -> String?) {
    var value by remember { mutableStateOf(initial) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(col.label) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                OutlinedTextField(value, { value = it; error = null }, Modifier.fillMaxWidth(),
                    minLines = if (col.key == "description") 5 else 1, maxLines = if (col.key == "description") 10 else 3,
                    isError = error != null, supportingText = error?.let { { Text(it) } })
            }
        },
        confirmButton = { TextButton(onClick = { error = onSave(value) }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } },
    )
}

/** Modification groupée de la sélection : prix en pourcentage ou fixe, ou une colonne de texte. */
@Composable
private fun BulkDialog(count: Int, onDismiss: () -> Unit, onApply: (BatchCsv.Bulk) -> Unit) {
    val options = listOf("Prix ± %", "Prix fixe") + COLS.filter { !it.money }.map { it.label }
    var option by remember { mutableStateOf(options.first()) }
    var value by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Modifier $count fiches") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    options.forEach { o -> FilterChip(selected = option == o, onClick = { option = o; error = null }, label = { Text(o) }) }
                }
                OutlinedTextField(value, { value = it; error = null }, Modifier.fillMaxWidth(),
                    label = { Text(when (option) { "Prix ± %" -> "Ex. -10 ou 15"; "Prix fixe" -> "Ex. 9,90"; else -> "Nouvelle valeur pour toutes" }) },
                    isError = error != null, supportingText = error?.let { { Text(it) } })
                Text("Rien n'est enregistré avant « Enregistrer ». Le prix en % est arrondi aux 10 centimes.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val op = when (option) {
                    "Prix ± %" -> value.trim().removeSuffix("%").trim().toIntOrNull()?.takeIf { it in -90..500 }?.let { BatchCsv.Bulk.PricePercent(it) }
                    "Prix fixe" -> BatchCsv.parseMoney(value)?.takeIf { it > 0 }?.let { BatchCsv.Bulk.PriceSet(it) }
                    else -> COLS.firstOrNull { it.label == option }?.let { BatchCsv.Bulk.Text(it.key, value.trim()) }
                }
                if (op == null || (option == "Titre" && value.isBlank())) error = "Valeur non comprise." else onApply(op)
            }) { Text("Appliquer") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } },
    )
}

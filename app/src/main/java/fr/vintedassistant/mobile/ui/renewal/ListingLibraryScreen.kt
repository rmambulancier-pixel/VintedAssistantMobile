package fr.vintedassistant.mobile.ui.renewal

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.vintedassistant.mobile.ai.AssistantResult
import fr.vintedassistant.mobile.data.files.PhotoEditing
import fr.vintedassistant.mobile.domain.Article
import fr.vintedassistant.mobile.domain.LibraryCounts
import fr.vintedassistant.mobile.domain.ListingDraft
import fr.vintedassistant.mobile.domain.ListingRenewal
import fr.vintedassistant.mobile.domain.ListingTemplate
import fr.vintedassistant.mobile.domain.PhotoLot
import fr.vintedassistant.mobile.domain.StockLedger
import fr.vintedassistant.mobile.domain.TextProposals
import fr.vintedassistant.mobile.domain.TextStructure
import fr.vintedassistant.mobile.domain.WordingCheck
import fr.vintedassistant.mobile.ui.Field
import fr.vintedassistant.mobile.ui.SectionTitle
import fr.vintedassistant.mobile.ui.container
import kotlinx.coroutines.launch

private const val MAX_PHOTOS = 20

/** Textes d'annonce et lots de photos d'un bijou, repris l'un après l'autre à chaque vente. */
@Composable
fun ListingLibraryScreen(refKey: String, aiEnabled: Boolean, modifier: Modifier, onOpenArticle: (Long) -> Unit) {
    val c = LocalContext.current.container()
    val library = c.listingLibrary
    val scope = rememberCoroutineScope()
    val templates by library.templates.collectAsStateWithLifecycle(emptyList())
    val lots by library.lots.collectAsStateWithLifecycle(emptyList())
    val articles by c.articleRepository.articles.collectAsStateWithLifecycle(emptyList())
    val orders by c.purchaseRepository.orders.collectAsStateWithLifecycle(emptyList())
    // Texte de départ proposé : celui de la fiche la plus récente du bijou.
    val stock = remember(articles, orders) { StockLedger.build(orders, articles) }
    val current = remember(articles, stock, refKey) {
        articles.filter { ListingRenewal.refKey(it, stock) == refKey }.let { l -> l.firstOrNull { it.description.isNotBlank() } ?: l.firstOrNull() }
    }
    val counts = remember(templates, lots, stock, refKey) { LibraryCounts.of(refKey, templates, lots, stock) }
    var message by remember { mutableStateOf<String?>(null) }
    // Lot qui reçoit les photos choisies : -1 pour un nouveau lot.
    var target by rememberSaveable { mutableStateOf(-1L) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_PHOTOS)) { uris: List<Uri> ->
        if (uris.isNotEmpty()) scope.launch {
            val failed = if (target < 0) library.addLot(refKey, uris) else library.addToLot(target, uris)
            message = if (failed > 0) "$failed photo(s) illisible(s), non importée(s)." else null
        }
    }
    ListingLibraryContent(
        templates = templates.filter { it.refKey == refKey },
        lots = lots.filter { it.refKey == refKey },
        current = current,
        counts = counts,
        message = message,
        modifier = modifier,
        onSave = { id, title, description -> scope.launch { library.saveTemplate(refKey, id, title, description) } },
        onUp = { id -> scope.launch { library.moveTemplateUp(id) } },
        onDelete = { id -> scope.launch { library.deleteTemplate(id) } },
        onPick = { lotId ->
            target = lotId ?: -1L
            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        },
        onDeleteLot = { id -> scope.launch { library.deleteLot(id) } },
        ai = if (!aiEnabled) null else { a, known ->
            // Trois structures par demande, d'abord celles dont la forme manque à la rotation.
            val missing = TextProposals.local(a, templates.filter { it.refKey == refKey }).mapNotNull { it.structure }
            c.assistant.proposeTexts(a, known, (missing + TextStructure.entries).distinct().take(3))
        },
        reuse = { lot -> ReuseNotice(lot.photos, refKey, except = lot.articleId) },
        onOpenArticle = onOpenArticle,
        photoActions = { lotId ->
            PhotoActions(
                move = { name, by -> library.movePhoto(lotId, name, by) },
                remove = { name -> library.removePhoto(lotId, name) },
                edit = { name, edit -> library.replacePhoto(lotId, name, PhotoEditing.render(c.photoStore, name, edit)) },
            )
        },
    )
}

private class Editing(val id: Long?, val title: String, val description: String)

@Composable
fun ListingLibraryContent(
    templates: List<ListingTemplate>,
    lots: List<PhotoLot>,
    current: Article?,
    counts: LibraryCounts,
    message: String?,
    modifier: Modifier,
    onSave: (Long?, String, String) -> Unit,
    onUp: (Long) -> Unit,
    onDelete: (Long) -> Unit,
    onPick: (Long?) -> Unit,
    onDeleteLot: (Long) -> Unit,
    ai: (suspend (Article, List<String>) -> AssistantResult<List<ListingDraft>>)?,
    onOpenArticle: (Long) -> Unit,
    photoActions: (Long) -> PhotoActions,
    reuse: @Composable (PhotoLot) -> Unit = {},
) {
    var editing by remember { mutableStateOf<Editing?>(null) }
    var removing by remember { mutableStateOf<PhotoLot?>(null) }
    editing?.let { e -> TemplateDialog(e, onDismiss = { editing = null }) { t, d -> onSave(e.id, t, d); editing = null } }
    removing?.let { l ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Supprimer le lot ${l.position + 1} ?") },
            text = { Text("Ses ${l.photos.size} photo(s) sont effacées d'Étal. Les fiches qui l'ont déjà utilisé gardent les leurs.") },
            confirmButton = { TextButton(onClick = { onDeleteLot(l.id); removing = null }) { Text("Supprimer") } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Annuler") } },
        )
    }
    Column(modifier.imePadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            "Exemplaires encore à publier : ${counts.toCome} • lots libres : ${counts.freeLots}" +
                (if (counts.emptyLots > 0) " • lots vides : ${counts.emptyLots}" else "") +
                (if (counts.withoutLot > 0) "\n${counts.withoutLot} exemplaire(s) sans lot : photos de la pièce vendue reprises." else ""),
            style = MaterialTheme.typography.bodySmall,
        )
        SectionTitle("Textes (${counts.templates})")
        Text(
            if (templates.isEmpty()) "Aucun texte : chaque nouvelle fiche reprend celui de la pièce vendue."
            else "Utilisés l'un après l'autre à chaque vente, dans cet ordre, puis on recommence.",
            style = MaterialTheme.typography.bodySmall,
        )
        templates.forEachIndexed { i, t ->
            key(t.id) {
                ElevatedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${i + 1}. " + t.title.ifBlank { "Titre de la fiche" }, style = MaterialTheme.typography.titleSmall)
                        Text(t.description.ifBlank { "Description de la fiche" }, style = MaterialTheme.typography.bodySmall, maxLines = 3)
                        Row {
                            TextButton(onClick = { editing = Editing(t.id, t.title, t.description) }) { Text("Modifier") }
                            if (i > 0) TextButton(onClick = { onUp(t.id) }) { Text("Monter") }
                            TextButton(onClick = { onDelete(t.id) }) { Text("Supprimer") }
                        }
                    }
                }
            }
        }
        OutlinedButton(onClick = { editing = Editing(null, current?.title.orEmpty(), current?.description.orEmpty()) }, modifier = Modifier.fillMaxWidth()) { Text("Écrire un texte") }
        TextProposalsSection(current, templates, ai, onKeep = { t, d -> onSave(null, t, d) }, onOpenArticle = onOpenArticle)

        SectionTitle("Lots de photos (${lots.size})")
        Text(
            "Un lot par exemplaire, facultatif : sans lot libre, la fiche reprend les photos de la pièce vendue. Les photos partent dans l'ordre affiché, sans lieu ni données de l'appareil. Un lot donné à une fiche se retouche dans son aperçu.",
            style = MaterialTheme.typography.bodySmall,
        )
        lots.forEach { l ->
            key(l.id) {
                ElevatedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Lot ${l.position + 1} • " + (l.articleId?.let { "fiche n° $it" } ?: if (l.photos.isEmpty()) "vide, ignoré" else "libre"), style = MaterialTheme.typography.titleSmall)
                        if (l.photos.isNotEmpty() && l.articleId == null) reuse(l)
                        if (l.photos.isNotEmpty()) PhotoStrip(l.photos, if (l.articleId == null) photoActions(l.id) else null)
                        Row {
                            if (l.articleId == null) TextButton(onClick = { onPick(l.id) }) { Text("Ajouter des photos") }
                            TextButton(onClick = { removing = l }) { Text("Supprimer") }
                        }
                    }
                }
            }
        }
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        OutlinedButton(onClick = { onPick(null) }, modifier = Modifier.fillMaxWidth()) { Text("Nouveau lot de photos") }
    }
}

@Composable
private fun TemplateDialog(start: Editing, onDismiss: () -> Unit, onSave: (String, String) -> Unit) {
    var title by rememberSaveable(start.id) { mutableStateOf(start.title) }
    var description by rememberSaveable(start.id) { mutableStateOf(start.description) }
    val problem = ListingRenewal.problem(title, description)
    val hits = WordingCheck.hits("$title\n$description")
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (start.id == null) "Nouveau texte" else "Modifier le texte") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Field("Titre", title, { title = it }, singleLine = false)
                Field("Description", description, { description = it }, singleLine = false, minLines = 4)
                problem?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                if (hits.isNotEmpty()) Text(WordingCheck.line(hits), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton(onClick = { onSave(title, description) }, enabled = problem == null) { Text("Enregistrer") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } },
    )
}

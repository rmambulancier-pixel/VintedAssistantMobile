package fr.vintedassistant.mobile.ui.macro

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.vintedassistant.mobile.data.files.Gallery
import fr.vintedassistant.mobile.domain.Article
import fr.vintedassistant.mobile.domain.PhotoMacro
import fr.vintedassistant.mobile.domain.PhotoMacro.Step
import fr.vintedassistant.mobile.ui.PhotoThumb
import fr.vintedassistant.mobile.ui.container
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

/** Retouche d'une étape sur une copie de l'image (matrice de couleur ou recadrage carré). */
private fun applyStep(src: Bitmap, step: Step): Bitmap {
    PhotoMacro.matrix(step)?.let { m ->
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(src, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(ColorMatrix(m)) })
        return out
    }
    if (step == Step.Square) {
        val (x, y, s) = PhotoMacro.squareCrop(src.width, src.height)
        return Bitmap.createBitmap(src, x, y, s, s)
    }
    return src
}

private fun jpeg(b: Bitmap): ByteArray = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 92, it) }.toByteArray()

/**
 * Macros photo : bibliothèque (nom, catégorie), enregistreur (chaque réglage appliqué sur l'aperçu devient une
 * étape), exécution pas à pas sur les photos d'une fiche avec validation obligatoire de chaque étape.
 */
@Composable
fun MacroScreen(articles: List<Article>?, modifier: Modifier) {
    val context = LocalContext.current
    val file = remember { File(context.filesDir, "macros.json") }
    val macros = remember { mutableStateListOf<PhotoMacro.Macro>() }
    var loaded by remember { mutableStateOf(false) }
    LaunchedEffect(file) {
        val read = withContext(Dispatchers.IO) { PhotoMacro.listFromJson(runCatching { file.readText() }.getOrDefault("[]")) }
        macros.clear(); macros.addAll(read); loaded = true
    }
    var recording by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf<PhotoMacro.Macro?>(null) }
    val stock = remember(articles) { articles.orEmpty().filter { it.status.inStock && it.photos.isNotEmpty() } }

    fun persist() {
        val json = PhotoMacro.listToJson(macros)
        fr.vintedassistant.mobile.data.files.SmallFiles.write(file, json)
    }

    LazyColumn(modifier.fillMaxSize().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${macros.size} macros", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                Button(enabled = loaded && stock.isNotEmpty(), onClick = { recording = true }) { Text("Enregistrer une macro") }
            }
        }
        val byCat = macros.groupBy { it.category.ifBlank { "Sans catégorie" } }
        byCat.forEach { (cat, list) ->
            item { Text(cat, style = MaterialTheme.typography.labelLarge) }
            items(list, key = { it.name + it.category }) { m ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(m.name, style = MaterialTheme.typography.titleSmall)
                        Text(m.steps.joinToString(" → ") { it.label }, style = MaterialTheme.typography.bodySmall)
                        Row {
                            TextButton(enabled = stock.isNotEmpty(), onClick = { running = m }) { Text("Lancer") }
                            TextButton(onClick = { macros.remove(m); persist() }) { Text("Supprimer", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            }
        }
        if (loaded && macros.isEmpty()) item {
            Text("Aucune macro. « Enregistrer une macro » : choisis une photo, applique tes réglages, chacun devient une étape.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    if (recording) Recorder(stock, onDismiss = { recording = false }) { m -> macros.add(m); persist(); recording = false }
    running?.let { m -> Runner(m, stock, onDismiss = { running = null }) }
}

@Composable
private fun ArticlePicker(stock: List<Article>, onPick: (Article) -> Unit) {
    LazyColumn(Modifier.fillMaxWidth().size(width = 400.dp, height = 320.dp)) {
        items(stock, key = { it.id }) { a ->
            Row(Modifier.fillMaxWidth().clickable { onPick(a) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PhotoThumb(a.photos.first(), size = 40.dp)
                Text(a.title, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            HorizontalDivider()
        }
    }
}

/** Enregistreur : chaque bouton appliqué à l'aperçu ajoute une étape ; « Annuler la dernière » la retire. */
@Composable
private fun Recorder(stock: List<Article>, onDismiss: () -> Unit, onSave: (PhotoMacro.Macro) -> Unit) {
    val context = LocalContext.current
    val c = remember { context.container() }
    var article by remember { mutableStateOf<Article?>(null) }
    val steps = remember { mutableStateListOf<Step>() }
    var source by remember { mutableStateOf<Bitmap?>(null) }
    var name by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("") }
    var album by remember { mutableStateOf("") }
    LaunchedEffect(article) { source = article?.let { c.photoStore.thumbnail(it.photos.first(), 600) } }
    val preview = remember(source, steps.toList()) { source?.let { s -> steps.fold(s) { b, st -> applyStep(b, st) } } }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Enregistrer une macro") },
        text = {
            if (article == null) {
                Column { Text("Photo de départ :", style = MaterialTheme.typography.bodySmall); ArticlePicker(stock) { article = it } }
            } else Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                preview?.let { Image(it.asImageBitmap(), null, Modifier.size(180.dp).align(Alignment.CenterHorizontally)) }
                Text(if (steps.isEmpty()) "Aucune étape" else steps.joinToString(" → ") { it.label }, style = MaterialTheme.typography.bodySmall)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(Step.Light(15), Step.Light(-15), Step.Warmth(15), Step.Warmth(-15), Step.Contrast(15), Step.Contrast(-15), Step.Square)
                        .forEach { s -> OutlinedButton(onClick = { steps.add(s) }) { Text(s.label) } }
                    TextButton(enabled = steps.isNotEmpty(), onClick = { steps.removeAt(steps.lastIndex) }) { Text("Annuler la dernière") }
                }
                OutlinedTextField(album, { album = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Album de rangement (vide : remplacer dans la fiche)") })
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Nom (ex. Lumière boutique)") })
                OutlinedTextField(category, { category = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Catégorie (ex. Bagues argent)") })
            }
        },
        confirmButton = {
            TextButton(enabled = article != null && steps.isNotEmpty() && name.isNotBlank(), onClick = {
                val finish = if (album.isBlank()) Step.ReplaceInFiche else Step.SaveGallery(PhotoMacro.albumName(album))
                onSave(PhotoMacro.Macro(name.trim(), category.trim(), steps.toList() + finish))
            }) { Text("Enregistrer") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } },
    )
}

/** Exécution pas à pas : chaque étape est montrée appliquée à toutes les photos de la fiche, puis validée ou passée. */
@Composable
private fun Runner(macro: PhotoMacro.Macro, stock: List<Article>, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val c = remember { context.container() }
    val scope = rememberCoroutineScope()
    var article by remember { mutableStateOf<Article?>(null) }
    var images by remember { mutableStateOf<List<Bitmap>>(emptyList()) }
    var index by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var log by remember { mutableStateOf(listOf<String>()) }
    LaunchedEffect(article) {
        images = article?.photos?.mapNotNull { c.photoStore.thumbnail(it, 1600) }.orEmpty()
        index = 0
    }
    val step = macro.steps.getOrNull(index)
    val preview = remember(images, index) { step?.let { s -> images.map { applyStep(it, s) } } ?: images }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(macro.name) },
        text = {
            if (article == null) {
                Column { Text("Fiche à traiter :", style = MaterialTheme.typography.bodySmall); ArticlePicker(stock) { article = it } }
            } else Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(if (step == null) "Terminé." else "Étape ${index + 1} sur ${macro.steps.size} : ${step.label}", style = MaterialTheme.typography.titleSmall)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    preview.forEach { Image(it.asImageBitmap(), null, Modifier.size(110.dp)) }
                }
                log.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            if (article != null && step != null) TextButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    val a = article!!
                    val msg = runCatching {
                        when (step) {
                            Step.ReplaceInFiche -> {
                                withContext(Dispatchers.IO) { a.photos.zip(preview).forEach { (name, b) -> c.articleRepository.replacePhoto(a.id, name, jpeg(b)) } }
                                "${preview.size} photos remplacées dans la fiche."
                            }
                            is Step.SaveGallery -> {
                                val files = withContext(Dispatchers.IO) {
                                    preview.mapIndexed { i, b -> File(context.cacheDir, "macro-$i.jpg").apply { writeBytes(jpeg(b)) } }
                                }
                                "${Gallery.save(context, files, step.album)} photos copiées dans l'album « ${step.album} »."
                            }
                            else -> { images = preview; "${step.label} : appliqué." }
                        }
                    }.getOrElse { "${step.label} : échec (${it.message})." }
                    log = log + msg
                    index++
                    busy = false
                }
            }) { Text("Valider l'étape") }
            else TextButton(onClick = onDismiss) { Text("Fermer") }
        },
        dismissButton = {
            if (article != null && step != null) TextButton(enabled = !busy, onClick = { log = log + "${step.label} : passée."; index++ }) { Text("Passer") }
        },
    )
}

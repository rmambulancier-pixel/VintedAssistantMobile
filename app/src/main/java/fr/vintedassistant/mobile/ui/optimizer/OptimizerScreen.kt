package fr.vintedassistant.mobile.ui.optimizer

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.vintedassistant.mobile.data.files.PhotoStore
import fr.vintedassistant.mobile.domain.Article
import fr.vintedassistant.mobile.domain.BatchCsv
import fr.vintedassistant.mobile.domain.Money
import fr.vintedassistant.mobile.domain.Optimizer
import fr.vintedassistant.mobile.domain.SalePlatform
import fr.vintedassistant.mobile.ui.PhotoThumb
import fr.vintedassistant.mobile.ui.container
import fr.vintedassistant.mobile.ui.copyToClipboard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Teinte d'une photo, mesurée sur une miniature de 160 px. */
private suspend fun toneOf(store: PhotoStore, name: String): Optimizer.Tone? = withContext(Dispatchers.IO) {
    val bmp: Bitmap = store.thumbnail(name, 160) ?: return@withContext null
    val px = IntArray(bmp.width * bmp.height).also { bmp.getPixels(it, 0, bmp.width, 0, 0, bmp.width, bmp.height) }
    if (px.isEmpty()) return@withContext null
    var lum = 0.0; var warm = 0.0
    px.forEach { p ->
        val r = (p shr 16) and 0xFF; val g = (p shr 8) and 0xFF; val b = p and 0xFF
        lum += 0.299 * r + 0.587 * g + 0.114 * b; warm += r - b
    }
    Optimizer.Tone(lum / px.size, warm / px.size)
}

/**
 * Optimiseur : mots-clés de recherche de l'utilisateur (gardés dans un fichier privé, importables depuis ses notes),
 * puis pour un bijou choisi : trois titres, fourchette de prix tirée de ses ventes, description par plateforme,
 * cohérence de ses photos avec le reste de la boutique.
 */
@Composable
fun OptimizerScreen(articles: List<Article>?, modifier: Modifier, onOpenArticle: (Long) -> Unit) {
    val context = LocalContext.current
    val c = remember { context.container() }
    val scope = rememberCoroutineScope()
    val sales by c.articleRepository.sales.collectAsStateWithLifecycle(initialValue = emptyList())
    val kwFile = remember { File(context.filesDir, "mots-cles.txt") }
    var keywords by remember { mutableStateOf("") }
    var loaded by remember { mutableStateOf(false) }
    LaunchedEffect(kwFile) {
        keywords = withContext(Dispatchers.IO) { runCatching { kwFile.readText() }.getOrDefault("") }
        loaded = true
    }
    var selectedId by rememberSaveable { mutableStateOf<Long?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    val stock = remember(articles) { articles.orEmpty().filter { it.status.inStock }.sortedByDescending { it.createdAt } }
    val article = stock.firstOrNull { it.id == selectedId }

    fun saveKeywords(text: String) {
        keywords = text
        fr.vintedassistant.mobile.data.files.SmallFiles.write(kwFile, text)
    }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val text = withContext(Dispatchers.IO) { runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } }.getOrNull() }
            if (text == null) { status = "Fichier illisible."; return@launch }
            val merged = Optimizer.parseKeywords(keywords + "\n" + text)
            saveKeywords(merged.joinToString("\n"))
            status = "${merged.size} mots-clés après import."
        }
    }

    // Teintes de la boutique : première photo de 60 fiches en stock au plus.
    val shopTones by produceState(initialValue = emptyList<Optimizer.Tone>(), stock.size) {
        value = stock.take(60).mapNotNull { a -> a.photos.firstOrNull()?.let { toneOf(c.photoStore, it) } }
    }

    LazyColumn(modifier.fillMaxSize().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Card(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Mes mots-clés de recherche", style = MaterialTheme.typography.titleSmall)
                    OutlinedTextField(keywords, { saveKeywords(it) }, Modifier.fillMaxWidth(), enabled = loaded, minLines = 2, maxLines = 5,
                        placeholder = { Text("Un par ligne : collier tennis, bracelet porte-bonheur, acier inoxydable…") })
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(enabled = loaded, onClick = { importer.launch(arrayOf("text/*")) }) { Text("Importer depuis mes notes") }
                        Text("${Optimizer.parseKeywords(keywords).size} mots-clés", style = MaterialTheme.typography.labelSmall)
                    }
                    status?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
                }
            }
        }
        if (article != null) item(key = "detail-${article.id}") {
            Detail(article, Optimizer.parseKeywords(keywords), sales, shopTones, onOpenArticle) { selectedId = null }
        }
        item { Text("Choisis un bijou (${stock.size} en stock)", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp)) }
        items(stock, key = { it.id }) { a ->
            Row(Modifier.fillMaxWidth().clickable { selectedId = a.id }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PhotoThumb(a.photos.firstOrNull(), size = 44.dp)
                Column(Modifier.weight(1f)) {
                    Text(a.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        fontWeight = if (a.id == selectedId) FontWeight.Bold else null)
                    Text(Money.formatEuros(a.priceCents), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun Detail(
    a: Article,
    keywords: List<String>,
    sales: List<fr.vintedassistant.mobile.domain.Sale>,
    shopTones: List<Optimizer.Tone>,
    onOpenArticle: (Long) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val c = remember { context.container() }
    val scope = rememberCoroutineScope()
    var note by remember(a.id) { mutableStateOf<String?>(null) }
    var platform by remember(a.id) { mutableStateOf(SalePlatform.VINTED) }
    val titles = remember(a, keywords) { Optimizer.titles(a, keywords) }
    val range = remember(a, sales) { Optimizer.priceRange(a, sales) }
    val tones by produceState(initialValue = emptyList<Optimizer.Tone?>(), a.id) {
        value = a.photos.map { toneOf(c.photoStore, it) }
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(a.title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                TextButton(onClick = { onOpenArticle(a.id) }) { Text("Fiche") }
                TextButton(onClick = onClose) { Text("Fermer") }
            }
            Text("Titres proposés", style = MaterialTheme.typography.labelLarge)
            if (Optimizer.relevant(a, keywords).isEmpty()) {
                Text("Aucun de tes mots-clés ne correspond à ce bijou : titres faits avec la fiche seule.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            titles.forEach { t ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("$t (${t.length})", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton(enabled = t != a.title, onClick = {
                        scope.launch {
                            runCatching { c.articleRepository.update(a.id, BatchCsv.fieldsOf(a).copy(title = t)) }
                                .onSuccess { note = "Titre appliqué." }.onFailure { note = "Titre non enregistré : ${it.message}" }
                        }
                    }) { Text("Utiliser") }
                }
            }
            HorizontalDivider()
            Text("Prix", style = MaterialTheme.typography.labelLarge)
            if (range == null) {
                Text("Pas assez de ventes de ce type de bijou pour une fourchette.", style = MaterialTheme.typography.bodySmall)
            } else {
                Text("${Money.formatEuros(range.lowCents)} à ${Money.formatEuros(range.highCents)}, médiane ${Money.formatEuros(range.medianCents)} " +
                    "(${range.basis}). Prix actuel : ${Money.formatEuros(a.priceCents)}.", style = MaterialTheme.typography.bodySmall)
                TextButton(enabled = range.medianCents != a.priceCents, onClick = {
                    scope.launch {
                        runCatching { c.articleRepository.setPrice(a.id, range.medianCents) }
                            .onSuccess { note = "Prix passé à ${Money.formatEuros(range.medianCents)}." }.onFailure { note = "Prix non enregistré." }
                    }
                }) { Text("Prendre la médiane") }
            }
            HorizontalDivider()
            Text("Description par plateforme", style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(SalePlatform.VINTED, SalePlatform.OPLA, SalePlatform.EBAY, SalePlatform.LEBONCOIN, SalePlatform.DEPOP).forEach { p ->
                    FilterChip(selected = platform == p, onClick = { platform = p }, label = { Text(p.label.substringBefore(' ')) })
                }
            }
            val text = remember(a, platform) { Optimizer.description(a, platform) }
            Text(text, style = MaterialTheme.typography.bodySmall, maxLines = 10, overflow = TextOverflow.Ellipsis)
            TextButton(onClick = { copyToClipboard(context, "Description", text); note = "Description ${platform.label.substringBefore(' ')} copiée." }) { Text("Copier") }
            HorizontalDivider()
            Text("Formats par plateforme", style = MaterialTheme.typography.labelLarge)
            val live = fr.vintedassistant.mobile.ui.screens.LocalLiveListings.current
            val tallies = remember(a, live) { fr.vintedassistant.mobile.domain.PlatformTally.of(listOf(a), live).flatMap { it.entries } }
            fr.vintedassistant.mobile.domain.PlatformFormats.checks(a, tallies).forEach { k ->
                Text(
                    "${k.platform.label.substringBefore(' ')} : " +
                        (if (k.tooLong) "titre trop long (${a.title.length} car.), proposé « ${k.title} » ; " else "titre OK ; ") +
                        "catégorie ${k.category}" + when {
                            k.live > 1 -> " · DOUBLON : ${k.live} annonces en ligne"
                            k.live == 1 -> " · déjà en ligne"
                            else -> ""
                        },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (k.live > 1) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                )
            }
            HorizontalDivider()
            Text("Photos", style = MaterialTheme.typography.labelLarge)
            val advice = tones.mapIndexedNotNull { i, t -> t?.let { i to Optimizer.toneAdvice(it, shopTones) } }.filter { it.second.isNotEmpty() }
            when {
                shopTones.size < 5 -> Text("Pas encore assez de photos dans la boutique pour comparer.", style = MaterialTheme.typography.bodySmall)
                tones.isEmpty() -> Text("Analyse en cours…", style = MaterialTheme.typography.bodySmall)
                advice.isEmpty() -> Text("Photos cohérentes avec le reste de ta boutique.", style = MaterialTheme.typography.bodySmall)
                else -> advice.forEach { (i, list) -> Text("Photo ${i + 1} : " + list.joinToString(" "), style = MaterialTheme.typography.bodySmall) }
            }
            note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
        }
    }
}

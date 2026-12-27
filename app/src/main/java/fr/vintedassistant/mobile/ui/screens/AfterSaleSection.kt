package fr.vintedassistant.mobile.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import fr.vintedassistant.mobile.domain.AfterSale
import fr.vintedassistant.mobile.domain.Article
import fr.vintedassistant.mobile.domain.ArticleFields
import fr.vintedassistant.mobile.domain.WordingCheck
import fr.vintedassistant.mobile.ui.SectionTitle
import fr.vintedassistant.mobile.ui.container
import fr.vintedassistant.mobile.ui.copyToClipboard
import fr.vintedassistant.mobile.ui.sharePhotos
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Bêta : après une vente Vinted, préparer l'annonce de l'exemplaire suivant avec ses propres photos et un texte relu. */
@Composable
fun AfterSaleSection(onPublished: (Long) -> Unit) {
    val c = LocalContext.current.container()
    val articles by c.articleRepository.articles.collectAsStateWithLifecycle(emptyList())
    val sales by c.articleRepository.sales.collectAsStateWithLifecycle(emptyList())
    val listings by c.articleRepository.platformListings.collectAsStateWithLifecycle(emptyList())
    val todos = remember(articles, sales, listings) { AfterSale.plan(articles, sales, listings, System.currentTimeMillis()) }
    if (todos.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle("Après une vente (bêta)")
        todos.forEach { todo -> key(todo.saleId) { NextCopyCard(todo.next, onPublished) } }
    }
}

@Composable
private fun NextCopyCard(article: Article, onPublished: (Long) -> Unit) {
    val context = LocalContext.current
    val c = context.container()
    val scope = rememberCoroutineScope()
    var title by rememberSaveable { mutableStateOf(article.title) }
    var description by rememberSaveable { mutableStateOf(article.description) }
    var fresh by rememberSaveable { mutableStateOf(arrayOf<String>()) }
    var message by remember { mutableStateOf("") }
    var shared by rememberSaveable { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(8)) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            suspend fun photos() = c.articleRepository.articles.first().firstOrNull { it.id == article.id }?.photos.orEmpty()
            val before = photos().toSet()
            val failures = c.articleRepository.addPhotos(article.id, uris)
            fresh = (fresh.toList() + photos().filterNot { it in before }).toTypedArray()
            message = if (failures > 0) "$failures photo(s) non importée(s)." else ""
        }
    }
    val hits = WordingCheck.hits("$title\n$description")
    val ready = title.isNotBlank() && description.isNotBlank() && fresh.isNotEmpty() && hits.isEmpty()
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Vendu : ${article.title}. Exemplaire suivant : fiche n° ${article.id}.", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(
                onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (fresh.isEmpty()) "1. Choisir les photos de cet exemplaire" else "${fresh.size} photo(s) choisie(s), en ajouter") }
            OutlinedTextField(title, { title = it }, label = { Text("2. Titre") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(description, { description = it }, label = { Text("3. Description") }, minLines = 3, modifier = Modifier.fillMaxWidth())
            if (hits.isNotEmpty()) Text(WordingCheck.line(hits), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            if (message.isNotEmpty()) Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            Button(
                enabled = ready,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    scope.launch {
                        c.articleRepository.update(
                            article.id,
                            with(article) {
                                ArticleFields(title.trim(), costCents, priceCents, floorPriceCents, brand, size, category, condition, color, description.trim(), keywords, vintedUrl)
                            },
                        )
                        copyToClipboard(context, "Titre et description", title.trim() + "\n\n" + description.trim())
                        sharePhotos(context, fresh.map { c.photoStore.shareUri(it) })
                        shared = true
                    }
                },
            ) { Text("4. Copier le texte et partager les photos") }
            if (shared) OutlinedButton(onClick = { onPublished(article.id) }, modifier = Modifier.fillMaxWidth()) { Text("5. C'est publié sur Vinted") }
        }
    }
}

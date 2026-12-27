package fr.vintedassistant.mobile.ui.renewal

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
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
import fr.vintedassistant.mobile.data.files.PhotoEditing
import fr.vintedassistant.mobile.domain.Article
import fr.vintedassistant.mobile.domain.FormValidation
import fr.vintedassistant.mobile.domain.ListingRenewal
import fr.vintedassistant.mobile.domain.ListingTemplate
import fr.vintedassistant.mobile.domain.PhotoLot
import fr.vintedassistant.mobile.domain.SalePlatform
import fr.vintedassistant.mobile.domain.StockLedger
import fr.vintedassistant.mobile.domain.WordingCheck
import fr.vintedassistant.mobile.domain.toForm
import fr.vintedassistant.mobile.domain.validateArticleForm
import fr.vintedassistant.mobile.ui.Field
import fr.vintedassistant.mobile.ui.container
import fr.vintedassistant.mobile.ui.copyToClipboard
import fr.vintedassistant.mobile.ui.sharePhotos
import kotlinx.coroutines.launch

/** Actions de l'aperçu ; [save] renvoie un message d'erreur, ou null si la fiche est enregistrée. */
class PreviewActions(
    val save: suspend (title: String, description: String, price: String) -> String?,
    val copy: (label: String, text: String) -> Unit,
    val share: (List<String>) -> Unit,
    val useTemplate: (Long) -> Unit,
    val useLot: (Long) -> Unit,
    val validateWording: (Article) -> Unit,
    val published: (String) -> Unit,
    /** Null pour une fiche préparée avant la 1.88.0 : il n'y a pas de liste de plateformes à raccourcir. */
    val skip: ((String) -> Unit)?,
    val keepText: (title: String, description: String) -> Unit,
    val photos: PhotoActions,
    val openLibrary: () -> Unit,
    val openArticle: () -> Unit,
)

/** Aperçu de la fiche à publier. Étal copie et partage ; l'utilisateur publie lui-même. */
@Composable
fun ListingPreviewScreen(
    articleId: Long,
    wordingChecked: Set<String>,
    modifier: Modifier,
    onWordingOk: (String) -> Unit,
    onPublished: (Long, String) -> Unit,
    onOpenLibrary: (String) -> Unit,
    onOpenArticle: (Long) -> Unit,
) {
    val context = LocalContext.current
    val c = context.container()
    val scope = rememberCoroutineScope()
    val articles by c.articleRepository.articles.collectAsStateWithLifecycle(null)
    val orders by c.purchaseRepository.orders.collectAsStateWithLifecycle(null)
    val listings by c.articleRepository.platformListings.collectAsStateWithLifecycle(emptyList())
    val renewals by c.articleRepository.renewals.collectAsStateWithLifecycle(emptyList())
    val templates by c.listingLibrary.templates.collectAsStateWithLifecycle(emptyList())
    val lots by c.listingLibrary.lots.collectAsStateWithLifecycle(emptyList())
    var problem by remember { mutableStateOf<String?>(null) }
    val all = articles ?: return
    val bought = orders ?: return
    val article = all.firstOrNull { it.id == articleId }
    if (article == null) {
        Text("Cette fiche n'existe plus.", modifier.padding(16.dp))
        return
    }
    val refKey = remember(all, bought, articleId) { ListingRenewal.refKey(article, StockLedger.build(bought, all)) }
    val renewal = renewals.firstOrNull { it.articleId == articleId }
    val live = listings.filter { it.live && it.articleId == articleId }.map { SalePlatform.of(it.platform).label }.toSet()

    ListingPreview(
        article = article,
        templates = templates.filter { it.refKey == refKey },
        usedTemplateId = renewal?.templateId,
        lots = lots.filter { it.refKey == refKey },
        platforms = (renewal?.platforms ?: listOf(SalePlatform.VINTED.label)).filter { it !in live },
        wordingChecked = wordingChecked,
        problem = problem,
        libraryAvailable = refKey != null,
        reuse = { if (refKey != null) ReuseNotice(article.photos, refKey, except = articleId) },
        modifier = modifier,
        actions = PreviewActions(
            save = { title, description, price ->
                // Relue en base : un prix ou un coût changé ailleurs entre-temps n'est pas écrasé.
                val current = c.articleRepository.getArticle(articleId) ?: article
                when (val v = validateArticleForm(current.toForm().copy(title = title, description = description, price = price))) {
                    is FormValidation.Invalid -> v.message
                    is FormValidation.Valid -> { c.articleRepository.update(articleId, v.fields); null }
                }
            },
            copy = { label, text -> copyToClipboard(context, label, text) },
            share = { names -> sharePhotos(context, names.map { c.photoStore.shareUri(it) }) },
            useTemplate = { id -> scope.launch { c.listingLibrary.noteTemplate(articleId, id) } },
            useLot = { id ->
                scope.launch {
                    problem = try { c.listingLibrary.assignLot(articleId, id); null }
                    catch (e: java.io.IOException) { "Photos du lot illisibles : ${e.message}" }
                    catch (e: IllegalStateException) { e.message }
                }
            },
            validateWording = { onWordingOk(WordingCheck.key(it)) },
            published = { onPublished(articleId, it) },
            skip = if (renewal == null) null else { p -> scope.launch { c.listingLibrary.skipPlatform(articleId, p) } },
            keepText = { t, d ->
                refKey?.let { key -> scope.launch { c.listingLibrary.noteTemplate(articleId, c.listingLibrary.saveTemplate(key, null, t, d)) } }
            },
            photos = PhotoActions(
                move = { name, by -> c.articleRepository.movePhoto(articleId, name, by) },
                remove = { name -> c.articleRepository.removePhoto(articleId, name) },
                edit = { name, edit -> c.articleRepository.replacePhoto(articleId, name, PhotoEditing.render(c.photoStore, name, edit)) },
            ),
            openLibrary = { refKey?.let(onOpenLibrary) },
            openArticle = { onOpenArticle(articleId) },
        ),
    )
}

@Composable
fun ListingPreview(
    article: Article,
    templates: List<ListingTemplate>,
    usedTemplateId: Long?,
    lots: List<PhotoLot>,
    platforms: List<String>,
    wordingChecked: Set<String>,
    problem: String?,
    libraryAvailable: Boolean,
    modifier: Modifier,
    actions: PreviewActions,
    reuse: @Composable () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var title by rememberSaveable(article.id) { mutableStateOf(article.title) }
    var description by rememberSaveable(article.id) { mutableStateOf(article.description) }
    var price by rememberSaveable(article.id) { mutableStateOf(article.toForm().price) }
    var error by remember { mutableStateOf<String?>(null) }
    val edited = article.copy(title = title.trim(), description = description.trim())
    val dirty = edited != article || price != article.toForm().price
    val hits = WordingCheck.open(edited, wordingChecked)
    // Chaque action enregistre d'abord : ce qui part est toujours ce qui est dans la fiche.
    fun afterSave(action: () -> Unit) {
        scope.launch {
            error = actions.save(title, description, price)
            if (error == null) action()
        }
    }

    Column(modifier.imePadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val lot = lots.firstOrNull { it.articleId == article.id }
        Text(
            when {
                article.photos.isEmpty() -> "Aucune photo"
                lot != null -> "Photos du lot ${lot.position + 1} (${article.photos.size})"
                else -> "Photos de la fiche (${article.photos.size})"
            },
            style = MaterialTheme.typography.titleSmall,
        )
        if (article.photos.isNotEmpty()) PhotoStrip(article.photos, actions.photos)
        reuse()
        val free = lots.filter { it.articleId == null && it.photos.isNotEmpty() }
        if (free.isNotEmpty()) {
            Text("Remplacer par un lot libre (les photos actuelles de la fiche seront effacées) :", style = MaterialTheme.typography.bodySmall)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(free, key = { it.id }) { l ->
                    FilterChip(selected = false, onClick = { actions.useLot(l.id) }, label = { Text("Lot ${l.position + 1} • ${l.photos.size} photo(s)") })
                }
            }
        }
        OutlinedButton(onClick = { afterSave { actions.share(article.photos) } }, enabled = article.photos.isNotEmpty() && hits.isEmpty(), modifier = Modifier.fillMaxWidth()) {
            Text("Partager les photos dans cet ordre")
        }

        if (templates.isNotEmpty()) {
            Text("Texte utilisé", style = MaterialTheme.typography.titleSmall)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(templates, key = { it.id }) { t ->
                    FilterChip(
                        selected = t.id == usedTemplateId,
                        onClick = {
                            val text = ListingRenewal.apply(article, t)
                            title = text.title
                            description = text.description
                            afterSave { actions.useTemplate(t.id) }
                        },
                        label = { Text("Modèle ${t.position + 1}") },
                    )
                }
            }
        }
        Field("Titre", title, { title = it }, singleLine = false)
        Field("Description", description, { description = it }, singleLine = false, minLines = 4)
        Field("Prix cible (€)", price, { price = it }, decimal = true)
        article.floorPriceCents?.let {
            Text("Prix plancher : ${fr.vintedassistant.mobile.domain.Money.formatEuros(it)}", style = MaterialTheme.typography.bodySmall)
        }
        if (hits.isNotEmpty()) {
            Text("Retenue, mention à vérifier.\n" + WordingCheck.line(hits), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            TextButton(onClick = { afterSave { actions.validateWording(edited) } }) { Text("J'ai la preuve, valider ces mentions") }
        }
        (error ?: problem)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { afterSave { actions.copy("Titre", title.trim()) } }, enabled = hits.isEmpty(), modifier = Modifier.weight(1f)) { Text("Copier le titre") }
            Button(onClick = { afterSave { actions.copy("Description", description.trim()) } }, enabled = hits.isEmpty(), modifier = Modifier.weight(1f)) { Text("Copier la description") }
        }
        val known = templates.any { ListingRenewal.apply(article, it).let { t -> t.title == edited.title && t.description == edited.description } }
        if (libraryAvailable && !known && ListingRenewal.problem(title, description) == null) TextButton(
            onClick = { afterSave { actions.keepText(edited.title, edited.description) } },
        ) { Text("Garder ce texte dans la rotation") }
        if (dirty) OutlinedButton(onClick = { afterSave {} }, modifier = Modifier.fillMaxWidth()) { Text("Enregistrer les modifications") }

        if (platforms.isNotEmpty()) Text("Une fois publiée par toi", style = MaterialTheme.typography.titleSmall)
        platforms.forEach { p ->
            key(p) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { afterSave { actions.published(p) } }, enabled = hits.isEmpty(), modifier = Modifier.weight(1f)) { Text("C'est publié sur $p") }
                    actions.skip?.let { skip -> TextButton(onClick = { skip(p) }) { Text("Pas sur $p") } }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (libraryAvailable) TextButton(onClick = { afterSave(actions.openLibrary) }) { Text("Textes et lots de photos") }
            TextButton(onClick = { afterSave(actions.openArticle) }) { Text("Fiche complète") }
        }
        if (!libraryAvailable) Text(
            "Rattache cette fiche à un achat ou à un modèle pour lui préparer des textes et des lots de photos.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

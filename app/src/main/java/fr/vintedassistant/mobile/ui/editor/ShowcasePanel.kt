package fr.vintedassistant.mobile.ui.editor

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import fr.vintedassistant.mobile.domain.Article
import fr.vintedassistant.mobile.domain.PlatformListing
import fr.vintedassistant.mobile.domain.Showcase
import fr.vintedassistant.mobile.ui.Field
import fr.vintedassistant.mobile.ui.SectionTitle
import fr.vintedassistant.mobile.ui.container
import fr.vintedassistant.mobile.ui.copyToClipboard
import java.text.DateFormat
import java.util.Date
import java.util.Locale

private fun open(context: Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/** Vitrine Facebook et Instagram d'une fiche en vente : légende prête, partage des photos, lien noté, retrait. */
@Composable
fun ShowcasePanel(article: Article, listings: List<PlatformListing>, dirty: Boolean) {
    val context = LocalContext.current
    val c = remember { context.container() }
    val posts by c.showcase.posts.collectAsStateWithLifecycle()
    val articles by remember { c.articleRepository.articles }.collectAsStateWithLifecycle(initialValue = emptyList())
    val all by remember { c.articleRepository.platformListings }.collectAsStateWithLifecycle(initialValue = emptyList())
    val checked = remember(article) { context.getSharedPreferences("coherence", Context.MODE_PRIVATE).getStringSet("ignored", emptySet()).orEmpty() }
    ShowcaseContent(
        article, listings, posts, checked, dirty, stateOf = { Showcase.stateOf(it, articles, all) },
        onShare = { channel, caption ->
            copyToClipboard(context, "Légende", caption)
            sharePhotosTo(context, channel.pkg, article.photos.take(Showcase.PHOTOS_MAX).map { c.photoStore.shareUri(it) })
        },
        onCopyLink = { copyToClipboard(context, "Lien", it) },
        onSave = c.showcase::add, onOpen = { open(context, it.url) }, onRemoved = c.showcase::remove,
        onFixed = { p -> Showcase.currentPrices(p, articles, all).firstOrNull()?.let { c.showcase.add(p.copy(priceCents = it)) } },
    )
}

@Composable
fun ShowcaseContent(
    article: Article, listings: List<PlatformListing>, posts: List<Showcase.Post>, checked: Set<String>, dirty: Boolean,
    stateOf: (Showcase.Post) -> Showcase.State, onShare: (Showcase.Channel, String) -> Unit, onCopyLink: (String) -> Unit,
    onSave: (Showcase.Post) -> Unit, onOpen: (Showcase.Post) -> Unit, onRemoved: (Showcase.Post) -> Unit, onFixed: (Showcase.Post) -> Unit,
) {
    var selected by rememberSaveable { mutableStateOf(Showcase.Channel.FACEBOOK.name) }
    var linkDialog by rememberSaveable { mutableStateOf(false) }
    val channel = Showcase.Channel.valueOf(selected)
    val sale = Showcase.saleListing(article, listings)
    // Même annonce qu'un exemplaire identique : une seule publication pour les deux.
    fun postOn(ch: Showcase.Channel) = posts.lastOrNull { it.channel == ch && (it.articleId == article.id || it.saleUrl == sale?.url) }

    SectionTitle("Vitrine Facebook et Instagram")
    Text("La publication montre le bijou et renvoie vers son annonce. Étal prépare tout, tu publies toi-même.", style = MaterialTheme.typography.bodySmall)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Showcase.Channel.entries.forEach { ch ->
            FilterChip(selected = ch == channel, onClick = { selected = ch.name }, label = { Text(ch.label + if (postOn(ch) != null) " ✓" else "") })
        }
    }
    val post = postOn(channel)
    if (post != null) {
        PostRow(post, stateOf(post), onOpen, onRemoved, onFixed)
        return
    }
    val problems = Showcase.problems(article, sale, checked)
    problems.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    if (sale == null || problems.isNotEmpty()) return
    if (dirty) Text("Enregistre d'abord la fiche : la légende reprend le texte enregistré.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    val caption = Showcase.caption(channel, article, sale)
    Card(Modifier.fillMaxWidth()) { Text(caption, Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall) }
    Button(onClick = { onShare(channel, caption) }, enabled = !dirty, modifier = Modifier.fillMaxWidth()) { Text("Copier la légende et partager les photos") }
    Text("Dans ${channel.label}, colle la légende puis publie.", style = MaterialTheme.typography.labelSmall)
    if (channel == Showcase.Channel.INSTAGRAM) OutlinedButton(onClick = { onCopyLink(sale.url) }, modifier = Modifier.fillMaxWidth()) {
        Text("Copier le lien pour la bio ou la story")
    }
    OutlinedButton(onClick = { linkDialog = true }, modifier = Modifier.fillMaxWidth()) { Text("C'est publié : noter le lien") }
    if (linkDialog) LinkDialog(channel, onDismiss = { linkDialog = false }) { url ->
        onSave(Showcase.Post(System.currentTimeMillis(), article.id, article.title, channel, url, sale.url, Showcase.priceOf(sale, article)))
        linkDialog = false
    }
}

/** Une publication notée : date, ce qu'il faut en faire, ouvrir, « C'est retiré ». */
@Composable
fun PostRow(post: Showcase.Post, state: Showcase.State, onOpen: (Showcase.Post) -> Unit, onRemoved: (Showcase.Post) -> Unit, onFixed: (Showcase.Post) -> Unit) {
    val date = remember { DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.FRANCE) }
    Text("Sur ${post.channel.label} depuis le ${date.format(Date(post.at))}.", style = MaterialTheme.typography.bodyMedium)
    Text(state.advice, style = MaterialTheme.typography.bodySmall,
        color = if (state == Showcase.State.OK) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { onOpen(post) }, modifier = Modifier.weight(1f)) { Text("Ouvrir") }
        OutlinedButton(onClick = { onRemoved(post) }, modifier = Modifier.weight(1f)) { Text("C'est retiré") }
    }
    if (state == Showcase.State.PRICE) TextButton(onClick = { onFixed(post) }) { Text("Prix corrigé dans la publication") }
}

/** Accueil : publications à retirer ou à corriger. */
@Composable
fun ShowcaseTodo() {
    val context = LocalContext.current
    val c = remember { context.container() }
    val posts by c.showcase.posts.collectAsStateWithLifecycle()
    val articles by remember { c.articleRepository.articles }.collectAsStateWithLifecycle(initialValue = null)
    val listings by remember { c.articleRepository.platformListings }.collectAsStateWithLifecycle(initialValue = null)
    val a = articles ?: return
    val l = listings ?: return
    val list = posts.map { it to Showcase.stateOf(it, a, l) }.filter { it.second != Showcase.State.OK }
    if (list.isEmpty()) Text("Plus rien à corriger : chaque publication renvoie vers une annonce en ligne.", style = MaterialTheme.typography.bodyMedium)
    list.forEachIndexed { i, (p, s) ->
        if (i > 0) HorizontalDivider()
        Text(p.title, style = MaterialTheme.typography.titleSmall, maxLines = 2)
        PostRow(p, s, onOpen = { open(context, it.url) }, onRemoved = c.showcase::remove,
            onFixed = { q -> Showcase.currentPrices(q, a, l).firstOrNull()?.let { c.showcase.add(q.copy(priceCents = it)) } })
    }
}

@Composable
private fun LinkDialog(channel: Showcase.Channel, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Publiée sur ${channel.label}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Field("Lien de la publication", text, { text = it; error = false })
                if (error) Text("Colle le lien de la publication ${channel.label}, pas celui d'une annonce Marketplace.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton(onClick = { Showcase.postUrl(channel, text)?.let(onSave) ?: run { error = true } }) { Text("Enregistrer") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } },
    )
}

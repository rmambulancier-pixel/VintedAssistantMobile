package fr.vintedassistant.mobile.ui.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import fr.vintedassistant.mobile.domain.Article
import fr.vintedassistant.mobile.domain.NetMargin
import fr.vintedassistant.mobile.domain.PlatformListing
import fr.vintedassistant.mobile.domain.Relist
import fr.vintedassistant.mobile.domain.RelistQueue
import fr.vintedassistant.mobile.domain.SalePlatform
import fr.vintedassistant.mobile.domain.Showcase
import fr.vintedassistant.mobile.domain.Supplies
import fr.vintedassistant.mobile.ui.Field
import fr.vintedassistant.mobile.ui.SectionTitle
import fr.vintedassistant.mobile.ui.container
import fr.vintedassistant.mobile.ui.copyToClipboard
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

/** Vitrine Facebook et Instagram d'un exemplaire : validation du paquet exact, partage, lien, retrait, arrêt et journal. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShowcasePanel(article: Article, description: String, margin: NetMargin.Params) {
    val context = LocalContext.current
    val c = remember { context.container() }
    val scope = rememberCoroutineScope()
    val state by c.showcase.state.collectAsState()
    val all by c.articleRepository.allListings.collectAsState(initial = emptyList())
    val supplies by c.supplies.items.collectAsState(initial = emptyList())
    val sales by c.articleRepository.sales.collectAsState(initial = emptyList())
    val rows = all.filter { it.articleId == article.id }
    val dates = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.FRANCE)
    var selected by rememberSaveable { mutableStateOf(SalePlatform.FACEBOOK.name) }
    var clasp by rememberSaveable(article.id) { mutableStateOf<String?>(null) }
    // Une photo ajoutée, retirée ou remplacée redemande la confirmation.
    var real by rememberSaveable(article.id, article.photos.joinToString()) { mutableStateOf(false) }
    var linkDialog by rememberSaveable { mutableStateOf(false) }
    var haltDialog by rememberSaveable { mutableStateOf(false) }
    var showJournal by rememberSaveable { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val channel = SalePlatform.valueOf(selected)
    val post = rows.firstOrNull { it.live && SalePlatform.of(it.platform) == channel }

    SectionTitle("Vitrine Facebook et Instagram")
    Text("La publication montre cet exemplaire et renvoie vers son annonce de vente. Étal prépare tout, tu publies toi-même.", style = MaterialTheme.typography.bodySmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Showcase.CHANNELS.forEach { p ->
            val on = rows.any { it.live && SalePlatform.of(it.platform) == p }
            FilterChip(selected = p == channel, onClick = { selected = p.name; error = null }, label = { Text((if (on) "● " else "") + p.label) })
        }
    }
    state.halt?.let { h ->
        Problem("File arrêtée le ${dates.format(Date(h.at))} : ${h.signal.label} sur ${h.platform.label}. Ne publie plus rien avant d'avoir vérifié tes comptes.")
        OutlinedButton(onClick = { c.showcase.update { RelistQueue.resumeConfirmed(it, System.currentTimeMillis()) } }, modifier = Modifier.fillMaxWidth()) {
            Text("J'ai vérifié mes comptes : reprendre")
        }
    }
    if (post != null) {
        Text("En vitrine sur ${channel.label} depuis le ${dates.format(Date(post.publishedAt))}.", style = MaterialTheme.typography.bodyMedium)
        if (Showcase.toRemove(post, article)) Problem("Cet exemplaire n'est plus en vente : retire la publication.")
        else if (Showcase.deadLink(post, rows)) Problem("L'annonce liée a changé d'adresse ou n'est plus en ligne : corrige le lien, ou retire la publication.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { openListing(context, channel, post.url) }, modifier = Modifier.weight(1f)) { Text("Ouvrir") }
            OutlinedButton(onClick = { scope.launch { runCatching { c.articleRepository.removeFrom(article.id, channel.label) } } }, modifier = Modifier.weight(1f)) {
                Text("C'est retiré")
            }
        }
    } else {
        val pack = remember(channel, article, description, rows) { Showcase.pack(channel, article, description, rows) }
        val draft = pack.draft
        val sale = pack.sale
        pack.problems.forEach { Problem(it) }
        if (draft != null && sale != null) {
            val on = SalePlatform.of(sale.platform)
            val alert = remember(draft.priceCents, on, supplies, sales, margin, article.costCents) {
                Relist.channelPrice(on, draft.priceCents, article.costCents, Supplies.packagingCents(supplies, sales, on.label), margin).alert
            }
            Card(Modifier.fillMaxWidth()) { Text(draft.description, Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall) }
            alert?.let { Problem(it) }
            Text("Photo du fermoir :", style = MaterialTheme.typography.bodyMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                article.photos.forEachIndexed { i, name ->
                    FilterChip(selected = name == clasp, onClick = { clasp = name }, label = { Text("Photo ${i + 1}") })
                }
            }
            FilterChip(selected = real, onClick = { real = !real }, label = { Text("Photos réelles de cet exemplaire") })
            val photoProblems = Showcase.photoProblems(article.photos, clasp, real)
            photoProblems.forEach { Problem(it) }

            val validated = state.items.any { it.articleId == article.id && it.platform == channel && it.draft == draft && it.textValidated }
            val item = RelistQueue.Item(article.id, channel, draft, draft.takeIf { validated }, photosReady = photoProblems.isEmpty())
            if (!validated) {
                Button(
                    enabled = pack.problems.isEmpty() && photoProblems.isEmpty() && state.halt == null,
                    onClick = {
                        c.showcase.update { s ->
                            val others = s.items.filterNot { it.articleId == article.id && it.platform == channel }
                            RelistQueue.validate(s.copy(items = others + item), article.id, channel, draft, System.currentTimeMillis())
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Je valide ce texte, ce prix et ces photos") }
            } else {
                val decision = RelistQueue.decide(state, item, Showcase.PACE, rows, System.currentTimeMillis())
                when (decision) {
                    is RelistQueue.Decision.Blocked -> if (state.halt == null && photoProblems.isEmpty()) Problem(decision.reason)
                    is RelistQueue.Decision.Wait -> Text("À publier à partir du ${dates.format(Date(decision.until))} : ${decision.reason}.", style = MaterialTheme.typography.bodyMedium)
                    RelistQueue.Decision.Ready -> Button(onClick = {
                        copyToClipboard(context, "Légende", draft.description)
                        sharePhotosTo(context, channel, article.photos.map { c.photoStore.shareUri(it) })
                    }, enabled = pack.problems.isEmpty(), modifier = Modifier.fillMaxWidth()) { Text("Copier la légende et partager les photos") }
                }
                if (channel == SalePlatform.INSTAGRAM) {
                    OutlinedButton(onClick = { copyToClipboard(context, "Lien", sale.url) }, modifier = Modifier.fillMaxWidth()) { Text("Copier le lien pour la bio ou la story") }
                }
                OutlinedButton(onClick = { error = null; linkDialog = true }, modifier = Modifier.fillMaxWidth()) { Text("C'est publié : noter le lien") }
            }
            if (linkDialog) {
                LinkDialog(channel, error, onDismiss = { linkDialog = false }) { text ->
                    val url = Showcase.postUrl(channel, text)
                    if (url == null) error = "Colle le lien de la publication ${channel.label} (pas une annonce Marketplace)."
                    else scope.launch {
                        try {
                            c.articleRepository.publishShowcase(article.id, channel, url, sale.url, draft.priceCents)
                            c.showcase.update { RelistQueue.published(it, item, url, System.currentTimeMillis()) }
                            linkDialog = false
                        } catch (e: IllegalStateException) {
                            error = e.message
                        }
                    }
                }
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.halt == null) TextButton(onClick = { haltDialog = true }) { Text("Signaler une restriction") }
        if (state.journal.isNotEmpty()) TextButton(onClick = { showJournal = !showJournal }) { Text(if (showJournal) "Masquer le journal" else "Journal") }
    }
    if (showJournal) {
        state.journal.takeLast(20).reversed().forEach { e ->
            Text(
                listOfNotNull(dates.format(Date(e.at)), e.step.label, e.platform?.label, e.articleId?.let { "fiche n° $it" }, e.detail.ifBlank { null }).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
    if (haltDialog) {
        AlertDialog(
            onDismissRequest = { haltDialog = false },
            title = { Text("Que signale ${channel.label} ?") },
            text = {
                Column {
                    Text("Toute la file s'arrête, Facebook et Instagram compris, jusqu'à ta reprise.")
                    RelistQueue.Signal.entries.forEach { signal ->
                        TextButton(onClick = {
                            c.showcase.update { RelistQueue.halt(it, channel, signal, System.currentTimeMillis()) }
                            haltDialog = false
                        }) { Text(signal.label.replaceFirstChar { it.uppercase() }) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { haltDialog = false }) { Text("Annuler") } },
        )
    }
}

@Composable
private fun Problem(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)

@Composable
private fun LinkDialog(channel: SalePlatform, error: String?, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var url by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Publiée sur ${channel.label}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Field("Lien de la publication", url, { url = it })
                error?.let { Problem(it) }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(url) }) { Text("Enregistrer") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } },
    )
}

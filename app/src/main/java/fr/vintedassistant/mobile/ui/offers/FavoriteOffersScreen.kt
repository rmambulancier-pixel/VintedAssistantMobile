package fr.vintedassistant.mobile.ui.offers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.vintedassistant.mobile.domain.Article
import fr.vintedassistant.mobile.domain.ArticleStatus
import fr.vintedassistant.mobile.domain.FavoriteOffer
import fr.vintedassistant.mobile.domain.FavoriteOffer.Status
import fr.vintedassistant.mobile.domain.HumanScheduler
import fr.vintedassistant.mobile.domain.MarginFacts
import fr.vintedassistant.mobile.domain.Money
import fr.vintedassistant.mobile.domain.NetMargin
import fr.vintedassistant.mobile.domain.OfferGuard
import fr.vintedassistant.mobile.domain.OfferTerms
import fr.vintedassistant.mobile.domain.ReplyTemplates
import fr.vintedassistant.mobile.domain.SalePlatform
import fr.vintedassistant.mobile.notifications.NoticeLinks
import fr.vintedassistant.mobile.reminders.OfferReminder
import fr.vintedassistant.mobile.ui.ArticlePickerDialog
import fr.vintedassistant.mobile.ui.Field
import fr.vintedassistant.mobile.ui.PhotoThumb
import fr.vintedassistant.mobile.ui.SectionTitle
import fr.vintedassistant.mobile.ui.container
import fr.vintedassistant.mobile.ui.copyToClipboard
import fr.vintedassistant.mobile.ui.screens.openSellerApp
import fr.vintedassistant.mobile.ui.screens.openVinted
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun moment(at: Long) = SimpleDateFormat("EEE d MMM 'à' HH:mm", Locale.FRANCE).format(Date(at))

/** File des offres sur favoris : montant borné par la marge, copie et ouverture en un geste, envoi confirmé à la main. */
@Composable
fun FavoriteOffersScreen(modifier: Modifier, onOpenArticle: (Long) -> Unit, onMessage: (String) -> Unit, onOpenVinted: () -> Unit = {}) {
    val context = LocalContext.current
    val c = context.container()
    val queue = c.favoriteOffers
    val scope = rememberCoroutineScope()
    val offers by queue.offers.collectAsStateWithLifecycle(emptyList())
    val articles by c.articleRepository.articles.collectAsStateWithLifecycle(emptyList())
    val journal by queue.journal.collectAsStateWithLifecycle(emptyList())
    val unknown by queue.unknown.collectAsStateWithLifecycle()
    var linking by rememberSaveable { mutableStateOf<String?>(null) }
    var showJournal by rememberSaveable { mutableStateOf(false) }
    val terms by queue.terms.collectAsStateWithLifecycle(null)
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    var wait by remember { mutableStateOf<HumanScheduler.Decision.Wait?>(null) }
    // Offre copiée, en attente de « C'est envoyé » : gardée au retour de l'application de vente.
    var copied by rememberSaveable { mutableStateOf(-1L) }
    LaunchedEffect(Unit) {
        queue.ingest()
        OfferReminder.schedule(context)
        while (true) { now = System.currentTimeMillis(); wait = queue.wait(); delay(15_000) }
    }
    val byId = articles.associateBy { it.id }
    val open = offers.filter { it.status == Status.PENDING }.sortedBy { it.plannedAt }
    val blocked = offers.filter { it.status == Status.BLOCKED_MARGIN }
    val done = offers.filter { it.status == Status.SENT_MANUAL || it.status == Status.SKIPPED }.take(20)
    linking?.let { title ->
        ArticlePickerDialog(articles.filter { it.status == ArticleStatus.ONLINE }, emptyMap(), onDismiss = { linking = null }) { a ->
            linking = null
            scope.launch {
                val added = queue.linkTitle(title, a.id)
                OfferReminder.schedule(context)
                onMessage("Titre mémorisé, $added offre(s) préparée(s).")
            }
        }
    }
    LazyColumn(modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { terms?.let { TermsText(it) } }
        item { OutlinedButton(onClick = onOpenVinted, modifier = Modifier.fillMaxWidth()) { Text("Ouvrir Vinted pour lire mes favoris") } }
        if (unknown.isNotEmpty()) item { SectionTitle("Titres à rattacher (${unknown.size})") }
        items(unknown.entries.toList(), key = { "titre-${it.key}" }) { (title, favorites) ->
            ElevatedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text(title, style = MaterialTheme.typography.titleSmall)
                    Text("${favorites.size} favori(s). Quelle fiche est cette annonce ?", style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { linking = title }) { Text("Choisir la fiche") }
                }
            }
        }
        item { SectionTitle("À envoyer (${open.size})") }
        if (open.isEmpty()) item { Text("Aucune offre en attente. Un favori annoncé par une notification arrive ici tout seul ; les autres se lisent dans Vinted avec « Lire mes favoris ».", style = MaterialTheme.typography.bodyMedium) }
        wait?.let { w -> if (open.isNotEmpty()) item { Text("Pause : ${w.reason.label}, reprise ${moment(w.untilMs)}.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) } }
        items(open, key = { it.id }) { o ->
            OfferCard(
                o, byId[o.articleId], terms, now, ready = wait == null && (o.plannedAt ?: Long.MAX_VALUE) <= now, copied = copied == o.id,
                conversation = NoticeLinks.has(o.platform, o.favoritedAt),
                onCopy = {
                    scope.launch {
                        val a = byId[o.articleId]
                        val fresh = queue.prepare(o.id)
                        if (fresh == null || a == null) onMessage("Offre recalculée ou pas encore permise : rien n'a été copié.")
                        else {
                            copyToClipboard(context, "Offre", ReplyTemplates.favoriteMessage(a, fresh.amountCents))
                            copied = o.id
                            // La notification de Vinted mène à la conversation avec le membre ; perdue, l'annonce.
                            if (NoticeLinks.open(context, o.platform, o.favoritedAt))
                                android.widget.Toast.makeText(context, "Faire une offre : ${Money.formatEuros(fresh.amountCents)}", android.widget.Toast.LENGTH_LONG).show()
                            else if (SalePlatform.of(o.platform) == SalePlatform.VINTED) openVinted(context, a.vintedUrl.ifBlank { null }) else openSellerApp(context, o.platform)
                        }
                    }
                },
                onSent = { scope.launch { queue.markSent(o.id); copied = -1L; wait = queue.wait(); now = System.currentTimeMillis(); OfferReminder.schedule(context) } },
                onSkip = { scope.launch { queue.skip(o.id) } },
                onAmount = { cents -> scope.launch { queue.setAmount(o.id, cents) } },
                onOpenArticle = { onOpenArticle(o.articleId) },
            )
        }
        if (blocked.isNotEmpty()) item { SectionTitle("Bloquées par la marge (${blocked.size})") }
        items(blocked, key = { it.id }) { o ->
            ElevatedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text(byId[o.articleId]?.title ?: "Fiche n° ${o.articleId}", style = MaterialTheme.typography.titleSmall)
                    Text("Affiché ${Money.formatEuros(o.listedCents)} • ${o.buyer.ifBlank { "pseudo non lu" }}", style = MaterialTheme.typography.bodySmall)
                    Text("Bloquée : ${o.reason}.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    Row {
                        TextButton(onClick = { onOpenArticle(o.articleId) }) { Text("Fiche") }
                        TextButton(onClick = { scope.launch { queue.skip(o.id) } }) { Text("Écarter") }
                    }
                }
            }
        }
        if (done.isNotEmpty()) item { SectionTitle("Traitées") }
        items(done, key = { it.id }) { o ->
            Text(
                "${o.status.label}${o.sentAt?.let { " ${moment(it)}" } ?: ""} • ${byId[o.articleId]?.title ?: "fiche n° ${o.articleId}"}" +
                    (if (o.status == Status.SENT_MANUAL) " • ${Money.formatEuros(o.amountCents)}" else " • ${o.reason}") + (if (o.buyer.isBlank()) "" else " • ${o.buyer}"),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        item { TextButton(onClick = { showJournal = !showJournal }) { Text(if (showJournal) "Masquer le journal" else "Journal des décisions (${journal.size})") } }
        if (showJournal) items(journal, key = { "journal-${it.id}" }) { Text("${moment(it.at)} • ${it.eventCode} • ${it.details}", style = MaterialTheme.typography.bodySmall) }
        item { Text(" ", Modifier.padding(bottom = 24.dp)) }
    }
}

@Composable
fun TermsText(t: OfferTerms) {
    Text(
        "Remise voulue ${t.discountPercent} %. " +
            (if (t.params.floorBp > 0) "Bénéfice net minimum ${NetMargin.formatPercent(t.params.floorBp)}" else "Bénéfice net plancher non réglé : les offres sont bloquées") +
            ", sauf réglage propre à la fiche. Se change dans Réglages › Argent. Étal n'envoie rien : tu colles, tu envoies, tu confirmes.",
        Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall,
    )
}

@Composable
fun OfferCard(
    o: FavoriteOffer, article: Article?, terms: OfferTerms?, now: Long, ready: Boolean, copied: Boolean, conversation: Boolean,
    onCopy: () -> Unit, onSent: () -> Unit, onSkip: () -> Unit, onAmount: (Long) -> Unit, onOpenArticle: () -> Unit,
) {
    var editing by rememberSaveable(o.id) { mutableStateOf(false) }
    var amount by rememberSaveable(o.id, o.amountCents) { mutableStateOf(Money.formatPlain(o.amountCents)) }
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PhotoThumb(article?.photos?.firstOrNull())
                Column(Modifier.weight(1f)) {
                    Text(article?.title ?: "Fiche n° ${o.articleId}", style = MaterialTheme.typography.titleSmall)
                    Text("${o.buyer.ifBlank { "Pseudo non lu" }} • ${o.platform}", style = MaterialTheme.typography.bodySmall)
                    Text("${Money.formatEuros(o.amountCents)} au lieu de ${Money.formatEuros(o.listedCents)}", style = MaterialTheme.typography.bodyLarge)
                }
            }
            if (article != null && terms != null) {
                val net = OfferGuard.net(o.amountCents, terms.costs(article, o.platform))
                val missing = MarginFacts.forecast(article.costCents, terms.packedWeightGrams)
                Text(
                    "Bénéfice net ${Money.formatEuros(net.netCents)} (${MarginFacts.percent(net, missing) ?: "?"}) • plancher ${o.floorCents?.let(Money::formatEuros) ?: "aucun"}" +
                        (if (o.capped) " • remise réduite pour tenir la marge" else "") + ". Emballage ${Money.formatEuros(terms.packagingCents)} compris, à confirmer : ${missing.joinToString(", ")}.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(ReplyTemplates.favoriteMessage(article, o.amountCents), style = MaterialTheme.typography.bodyMedium)
            }
            if (editing) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Field("Montant (€)", amount, { amount = it }, Modifier.weight(1f), decimal = true)
                TextButton(onClick = { Money.parseEuros(amount)?.takeIf { it > 0 }?.let { onAmount(it); editing = false } }) { Text("Appliquer") }
            }
            if (!ready && !copied) Text(
                "Tour prévu ${o.plannedAt?.let { if (it > now) moment(it) else "dès la reprise" } ?: "à calculer"}.", style = MaterialTheme.typography.bodySmall,
            )
            if (o.platform == "Vinted") Text(
                if (conversation) "Dans la conversation Vinted, touche « Faire une offre » et saisis ${Money.formatEuros(o.amountCents)}."
                else "Conversation non liée : l'annonce s'ouvre. Pour écrire à ce membre, touche son favori dans les notifications Vinted, puis « Faire une offre » à ${Money.formatEuros(o.amountCents)}.",
                style = MaterialTheme.typography.bodySmall,
            )
            if (copied) Button(onClick = onSent, modifier = Modifier.fillMaxWidth()) { Text("C'est envoyé") }
            if (copied) OutlinedButton(onClick = onCopy, enabled = ready, modifier = Modifier.fillMaxWidth()) { Text("Copier et ouvrir à nouveau") }
            else Button(onClick = onCopy, enabled = ready, modifier = Modifier.fillMaxWidth()) { Text(if (conversation) "Copier et ouvrir la conversation" else "Copier et ouvrir ${o.platform.substringBefore(' ')}") }
            Row {
                TextButton(onClick = { editing = !editing }) { Text("Montant") }
                TextButton(onClick = onOpenArticle) { Text("Fiche") }
                TextButton(onClick = onSkip) { Text("Écarter") }
            }
        }
    }
}

package fr.vintedassistant.mobile.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import fr.vintedassistant.mobile.data.AppSettings
import fr.vintedassistant.mobile.domain.Article
import fr.vintedassistant.mobile.domain.DAY_MS
import fr.vintedassistant.mobile.domain.ListingTemplates
import fr.vintedassistant.mobile.domain.Money
import fr.vintedassistant.mobile.domain.RepublishPlan
import fr.vintedassistant.mobile.domain.StagnantArticle
import fr.vintedassistant.mobile.domain.WordingCheck
import fr.vintedassistant.mobile.ui.PhotoThumb
import fr.vintedassistant.mobile.ui.SectionTitle
import fr.vintedassistant.mobile.ui.StatRow
import fr.vintedassistant.mobile.ui.container
import fr.vintedassistant.mobile.ui.copyToClipboard
import fr.vintedassistant.mobile.ui.daysLabel
import fr.vintedassistant.mobile.ui.sharePhotos

/** Republier : un onglet par plateforme. Vinted (republication assistée), eBay (relance par l'API officielle). */
@Composable
fun RepublishScreen(
    plan: RepublishPlan?,
    stagnant: List<StagnantArticle>,
    settings: AppSettings,
    modifier: Modifier,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onUpdated: (Long) -> Unit,
    onRepublished: (Long) -> Unit,
    onPrepare: (Long) -> Unit,
    onApplyPrice: (Long, Long) -> Unit,
    onOpenArticle: (Long) -> Unit,
    onOpenInVinted: (Long) -> Unit = {},
    onRepublishAll: (List<Long>) -> Unit = {},
    onApplyAllPrices: (List<Pair<Long, Long>>) -> Unit = {},
    /** Mentions déjà validées (contrôle des annonces) et validation d'une nouvelle. */
    wordingChecked: Set<String> = emptySet(),
    onWordingOk: (String) -> Unit = {},
) {
    var tab by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableIntStateOf(0) }
    Column(modifier) {
        androidx.compose.material3.SecondaryTabRow(selectedTabIndex = tab, modifier = Modifier.padding(horizontal = 16.dp)) {
            androidx.compose.material3.Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Vinted") })
            androidx.compose.material3.Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("eBay") })
        }
        if (tab == 0) {
            VintedRepublish(
                plan, stagnant, settings, Modifier.weight(1f).fillMaxWidth(), onUpdateSettings, onUpdated, onRepublished, onPrepare, onApplyPrice, onOpenArticle,
                onOpenInVinted, onRepublishAll, onApplyAllPrices, wordingChecked, onWordingOk,
            )
        } else {
            fr.vintedassistant.mobile.ui.ebay.EbayRepublishTab(Modifier.weight(1f).fillMaxWidth(), onOpenArticle)
        }
    }
}

@Composable
private fun VintedRepublish(
    plan: RepublishPlan?,
    stagnant: List<StagnantArticle>,
    settings: AppSettings,
    modifier: Modifier,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onUpdated: (Long) -> Unit,
    onRepublished: (Long) -> Unit,
    onPrepare: (Long) -> Unit,
    onApplyPrice: (Long, Long) -> Unit,
    onOpenArticle: (Long) -> Unit,
    onOpenInVinted: (Long) -> Unit,
    onRepublishAll: (List<Long>) -> Unit,
    onApplyAllPrices: (List<Pair<Long, Long>>) -> Unit,
    wordingChecked: Set<String>,
    onWordingOk: (String) -> Unit,
) {
    val context = LocalContext.current
    val livePlatforms = LocalLivePlatforms.current
    val toPublish = fr.vintedassistant.mobile.ui.renewal.rememberToPublish()
    LazyColumn(modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (plan == null) {
            item { CircularProgressIndicator(Modifier.padding(16.dp)) }
            return@LazyColumn
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            StatRow(
                "À publier" to toPublish.size.toString(),
                "À mettre à jour" to plan.updates.size.toString(),
                "À republier" to plan.today.size.toString(),
            )
            StatRow(
                "Republiées aujourd'hui" to "${plan.doneToday} / ${settings.republishMaxPerDay}",
                "En attente" to plan.waiting.toString(),
            )
            Text(
                "À publier : bijoux à mettre sur Vinted, sans annonce à remplacer. Les autres cases comptent tes annonces déjà en ligne.",
                style = MaterialTheme.typography.bodySmall,
            )
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Text(
                    "Republication assistée : l'application prépare, tu publies. Pour chaque article : " +
                        "1. « Préparer » copie le texte et ouvre le partage des photos (choisis Vinted). " +
                        "2. Dans Vinted, colle le texte, publie la nouvelle annonce, puis supprime l'ancienne. " +
                        "3. Reviens ici et appuie sur « C'est republié ». " +
                        "De la plus ancienne à la plus récente. Rien n'est publié sans ton appui.",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }
        item { RhythmCard(settings, onUpdateSettings) }
        if (toPublish.isNotEmpty()) item { fr.vintedassistant.mobile.ui.renewal.ToPublishList(toPublish, onPrepare) }
        if (plan.updates.isNotEmpty()) {
            item {
                SectionTitle("À mettre à jour sur place (${plan.updates.size})")
                Text(
                    "Modifie l'annonce dans Vinted, sans la recréer. Une fois confirmée, elle attend ${daysLabel(settings.republishMinAgeDays)} avant d'être proposée à la republication.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            items(plan.updates, key = { "update-${it.article.id}" }) { advice ->
                UpdateCard(advice, onUpdated = { onUpdated(advice.article.id) }, onOpen = { onOpenArticle(advice.article.id) })
            }
        }
        item { SectionTitle("À republier aujourd'hui") }
        if (settings.betaVintedAccepted && plan.today.isNotEmpty()) {
            item {
                // Sans lien vers l'ancienne annonce, elle ne pourrait pas être supprimée : doublon garanti. Écartée.
                val linked = plan.today.filter { it.vintedUrl.isNotBlank() }
                val checked = linked.filter { WordingCheck.open(it, wordingChecked).isEmpty() }
                val ready = checked.filter { it.id !in plan.close }
                Button(onClick = { onRepublishAll(ready.map { it.id }) }, enabled = ready.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
                    Text("Tout republier en série (${ready.size})")
                }
                if (ready.size < checked.size) Text(
                    "${checked.size - ready.size} annonce(s) hors série : rotation rapprochée, à traiter une par une ci-dessous.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                )
                if (checked.size < linked.size) Text(
                    "${linked.size - checked.size} annonce(s) retenue(s) : mention à vérifier, détail sur la carte ci-dessous.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                )
                (plan.today - linked.toSet()).forEach { a ->
                    Text(
                        "Écartée : « ${a.title.take(50)} ». Sa fiche n'a pas de lien vers l'annonce Vinted actuelle, l'ancienne resterait en double. " +
                            "Colle ce lien dans la fiche, ou ouvre l'annonce dans Vinted intégré et touche « Lier cette page ».",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                    )
                    androidx.compose.material3.TextButton(onClick = { onOpenArticle(a.id) }) { Text("Ouvrir la fiche") }
                }
                Text(
                    "L'application ouvre « Vendre » et remplit chaque annonce (photo principale changée). Tu touches « Ajouter », " +
                        "elle ouvre l'ancienne annonce, tu touches « Supprimer », puis elle passe à la suivante. Environ 30 secondes par annonce.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        if (plan.today.isEmpty()) {
            item {
                Text(
                    plan.emptyReason(settings.republishMinAgeDays),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        items(plan.today, key = { "plan-${it.id}" }) { article ->
            PlanCard(
                article = article,
                close = plan.close[article.id],
                hits = WordingCheck.open(article, wordingChecked),
                onWordingOk = { onWordingOk(WordingCheck.key(article)) },
                onPrepare = {
                    val draft = ListingTemplates.draft(article)
                    val description = article.description.ifBlank { draft.description }
                    val tags = article.keywords.ifBlank { draft.keywords }
                    val text = buildString {
                        append(article.title)
                        append("\n\n")
                        append(description)
                        if (tags.isNotBlank() && !description.contains(tags)) append("\n\n").append(tags)
                    }
                    copyToClipboard(context, "Titre et description", text)
                    val store = context.container().photoStore
                    sharePhotos(context, article.photos.map { store.shareUri(it) })
                },
                onDone = { onRepublished(article.id) },
                onOpen = { onOpenArticle(article.id) },
                onBeta = if (settings.betaVintedAccepted) ({ onOpenInVinted(article.id) }) else null,
            )
        }

        item { SectionTitle("Baisses de prix suggérées") }
        // Seules les fiches vraiment en ligne quelque part : une fiche « en ligne » sans annonce n'a pas de prix à baisser.
        // Une pièce en ligne seulement sur eBay est relancée dans l'onglet eBay.
        val candidates = stagnant.filter { it.suggestedPriceCents != null }
        val ebayOnly = { id: Long -> livePlatforms[id].orEmpty().all { fr.vintedassistant.mobile.domain.SalePlatform.of(it) == fr.vintedassistant.mobile.domain.SalePlatform.EBAY } }
        val drops = candidates.filter { !livePlatforms[it.article.id].isNullOrEmpty() && !ebayOnly(it.article.id) }
        val nowhere = candidates.filter { livePlatforms[it.article.id].isNullOrEmpty() }
        if (nowhere.isNotEmpty()) {
            item {
                Text(
                    "${nowhere.size} fiche(s) marquée(s) « En ligne » sans annonce sur aucune plateforme : pas de baisse proposée. " +
                        "Ouvre-la pour la publier ou la repasser en brouillon : " + nowhere.joinToString(", ") { "n° ${it.article.id}" } + ".",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        if (drops.isEmpty()) {
            item { Text("Aucune baisse suggérée pour le moment (les pièces seulement sur eBay sont dans l'onglet eBay).", style = MaterialTheme.typography.bodySmall) }
        } else {
            item {
                Text(
                    "Articles en ligne depuis plus de ${daysLabel(settings.stagnantDays)}. Prix conseillé : celui auquel tes modèles " +
                        "proches se sont vendus s'il est plus bas, sinon une baisse de ${settings.priceDropPercent} %, jamais sous ton prix plancher. " +
                        "Appliquer change le prix dans Étal et sur l'annonce eBay ; sur Vinted et Leboncoin, change-le toi-même dans l'annonce.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (drops.size > 1) {
                item {
                    Button(onClick = { onApplyAllPrices(drops.map { it.article.id to it.suggestedPriceCents!! }) }, modifier = Modifier.fillMaxWidth()) {
                        Text("Appliquer les ${drops.size} baisses")
                    }
                }
            }
            items(drops, key = { "drop-${it.article.id}" }) { s ->
                ArticleRow(s.article, trailing = {
                    OutlinedButton(onClick = { onApplyPrice(s.article.id, s.suggestedPriceCents!!) }) {
                        Text("→ ${Money.formatEuros(s.suggestedPriceCents!!)}")
                    }
                }) { onOpenArticle(s.article.id) }
                val elsewhere = livePlatforms[s.article.id].orEmpty().map { fr.vintedassistant.mobile.domain.SalePlatform.of(it) }
                    .filter { it != fr.vintedassistant.mobile.domain.SalePlatform.EBAY }.distinct()
                if (elsewhere.isNotEmpty()) {
                    Text(
                        "À changer aussi toi-même sur " + elsewhere.joinToString(" et ") { it.label } + ".",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                s.marketPriceCents?.let {
                    Text(
                        "Modèles proches vendus ${Money.formatEuros(it)} (prix médian, ${s.marketSales} ventes).",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
        item { Text(" ", Modifier.padding(bottom = 24.dp)) }
    }
}

/** Réglages du rythme, repliés sur leur résumé ; un changement recalcule aussitôt le plan du jour. */
@Composable
private fun RhythmCard(settings: AppSettings, onUpdate: ((AppSettings) -> AppSettings) -> Unit) {
    val pacer = LocalContext.current.container().pacer
    var windows by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(pacer.config.windows) }
    RhythmCardContent(settings, windows, onUpdate, cadence = { CadenceSection(settings, onUpdate) }) { windows = it; pacer.save(pacer.config.copy(windows = it)) }
}

@Composable
fun RhythmCardContent(
    settings: AppSettings, windows: List<fr.vintedassistant.mobile.domain.HumanScheduler.Window>,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit, startOpen: Boolean = false,
    cadence: @Composable () -> Unit = {},
    onWindows: (List<fr.vintedassistant.mobile.domain.HumanScheduler.Window>) -> Unit,
) {
    var open by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(startOpen) }
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Rythme", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Dès ${daysLabel(settings.republishMinAgeDays)} en ligne, ${settings.republishMaxPerDay} par jour au plus, ${windows.joinToString(", ")}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                androidx.compose.material3.TextButton(onClick = { open = !open }) { Text(if (open) "Fermer" else "Régler") }
            }
            if (open) {
                RepublishRhythm(settings, windows, onUpdate, onWindows)
                cadence()
            }
        }
    }
}

@Composable
private fun PlanCard(article: Article, close: fr.vintedassistant.mobile.domain.ListingHygiene.Close?, hits: List<WordingCheck.Hit>, onWordingOk: () -> Unit, onPrepare: () -> Unit, onDone: () -> Unit, onOpen: () -> Unit, onBeta: (() -> Unit)?) {
    val since = article.lastVisibleAt?.let { ((System.currentTimeMillis() - it) / DAY_MS).toInt() }
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PhotoThumb(article.photos.firstOrNull())
                Column(Modifier.weight(1f)) {
                    Text(article.title, style = MaterialTheme.typography.titleSmall)
                    Text(Money.formatEuros(article.priceCents), style = MaterialTheme.typography.bodyMedium)
                    since?.let { Text("Dernière mise en ligne il y a ${daysLabel(it)}", style = MaterialTheme.typography.bodySmall) }
                    if (article.photos.isEmpty()) {
                        Text("Pas de photo enregistrée ici.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            close?.let { CloseWarning(it, article.id) }
            if (hits.isNotEmpty()) {
                Text("Retenue, mention à vérifier.\n" + WordingCheck.line(hits), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                androidx.compose.material3.TextButton(onClick = onWordingOk) { Text("J'ai la preuve, valider ces mentions") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onOpen, modifier = Modifier.weight(1f)) { Text("Fiche") }
                OutlinedButton(onClick = onPrepare, enabled = hits.isEmpty(), modifier = Modifier.weight(1f)) { Text("Préparer") }
                Button(onClick = onDone, modifier = Modifier.weight(1.3f)) { Text("C'est republié") }
            }
            if (onBeta != null) {
                OutlinedButton(onClick = onBeta, enabled = hits.isEmpty(), modifier = Modifier.fillMaxWidth()) { Text("Republier dans Vinted intégré (bêta)") }
            }
        }
    }
}

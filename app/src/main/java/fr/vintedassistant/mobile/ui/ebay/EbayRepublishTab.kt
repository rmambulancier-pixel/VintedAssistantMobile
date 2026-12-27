package fr.vintedassistant.mobile.ui.ebay

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.vintedassistant.mobile.data.ebay.EbayAutopilotPrefs
import fr.vintedassistant.mobile.data.ebay.EbayService
import fr.vintedassistant.mobile.domain.DAY_MS
import fr.vintedassistant.mobile.domain.EbayAutopilot
import fr.vintedassistant.mobile.domain.EbayBoost
import fr.vintedassistant.mobile.domain.EbayPricing
import fr.vintedassistant.mobile.domain.Money
import fr.vintedassistant.mobile.domain.SalePlatform
import fr.vintedassistant.mobile.ui.PhotoThumb
import fr.vintedassistant.mobile.ui.SectionTitle
import fr.vintedassistant.mobile.ui.StatRow
import fr.vintedassistant.mobile.ui.SwitchRow
import fr.vintedassistant.mobile.ui.container
import fr.vintedassistant.mobile.ui.daysLabel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Republier › eBay. Tout passe par l'API officielle d'eBay : Étal agit lui-même (remise en ligne, baisse, offre aux
 * acheteurs intéressés, offre directe), sans rien à faire dans l'appli eBay. Les remises en ligne restent sous la
 * limite de vente du compte et sous les 150 annonces gratuites du mois.
 */
@Composable
fun EbayRepublishTab(modifier: Modifier, onOpenArticle: (Long) -> Unit) {
    val context = LocalContext.current
    val container = remember { context.container() }
    val service = remember { container.ebay }
    val vault = service.vault
    val marks = remember { EbayAutopilotPrefs.tracker(context) }
    val articles by container.articleRepository.articles.collectAsStateWithLifecycle(initialValue = null)
    val rows by container.articleRepository.platformListings.collectAsStateWithLifecycle(initialValue = null)
    val scope = rememberCoroutineScope()
    var insight by remember { mutableStateOf<EbayService.Insight?>(null) }
    var loading by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    var login by remember { mutableStateOf(false) }
    var confirmRelist by remember { mutableStateOf<EbayBoost.Group?>(null) }
    var confirmAll by remember { mutableStateOf<List<EbayBoost.Advice>?>(null) }
    var freeShipping by remember { mutableStateOf(false) }
    var confirmRevert by remember { mutableStateOf(false) }

    fun load() {
        if (!vault.ready) return
        loading = true
        scope.launch {
            try { insight = service.insight() } catch (e: CancellationException) { throw e } catch (e: Exception) {
                message = e.message
            } finally { loading = false }
        }
    }
    LaunchedEffect(Unit) { load() }

    fun run(label: String, reload: Boolean = true, block: suspend ((String) -> Unit) -> String) {
        busy = label
        scope.launch {
            message = try { block { busy = it } } catch (e: CancellationException) { throw e } catch (e: Exception) {
                e.message ?: "eBay : erreur inconnue."
            } finally { busy = null; tick++ }
            if (reload) load()
        }
    }

    if (login) {
        EbayLoginDialog(
            url = service.client.authorizeUrl(stats = true),
            onCode = { code ->
                login = false
                run("Connexion à eBay…") { service.client.exchangeCode(code, stats = true); "Statistiques eBay autorisées." }
            },
            onDismiss = { login = false },
        )
    }

    val all = articles
    val listings = rows
    @Suppress("UNUSED_EXPRESSION") tick
    val now = remember(tick, all, listings) { System.currentTimeMillis() }
    val groups = remember(all, listings, insight, tick) {
        if (all == null || listings == null) emptyList()
        else EbayBoost.groups(service.forEbay(all), listings, marks::lastRelist, marks::lastDrop, insight?.interested.orEmpty(), insight?.stats.orEmpty())
    }
    val median = remember(groups) { EbayBoost.medianImpressions(groups) }
    val advice = remember(groups, now) { groups.map { EbayBoost.advise(it, now, median) } }
    val relists = remember(tick) { marks.relists() }
    val usage = remember(all, listings, relists, now) {
        if (all == null || listings == null) null else EbayBoost.usage(listings, all, relists, now)
    }
    val budget = remember(usage, insight, relists) {
        usage?.let { EbayBoost.budget(insight?.limits, it, relists.count { r -> r.at >= EbayBoost.monthStart(now) }) }
    }
    val watchersKnown = insight?.interested != null
    val due = advice.filter { it.action != EbayBoost.Action.WAIT }.sortedByDescending { it.days }
    val waiting = advice.filter { it.action == EbayBoost.Action.WAIT }
    val pending = remember(tick) { marks.pending() }

    confirmRelist?.let { g ->
        val fits = budget?.fits(g) == true
        AlertDialog(
            onDismissRequest = { confirmRelist = null },
            title = { Text("Remettre en ligne ?") },
            text = {
                Text(
                    "« ${g.lead.title.take(60)} » est terminée puis republiée aussitôt : nouvelle annonce eBay, même prix " +
                        "(${Money.formatEuros(g.priceCents)}), ${g.quantity} pièce(s). " +
                        (if (g.interested) "Attention : des acheteurs la suivent, ils la perdront. " else "") +
                        "Elle compte de nouveau dans ta limite de vente du mois" +
                        (budget?.pieces?.takeIf { it != Int.MAX_VALUE }?.let { " (marge estimée : $it objet(s))" } ?: "") + "." +
                        (if (!fits) " La marge semble insuffisante : si eBay refuse la remise en ligne, l'annonce restera terminée et Étal te la rappellera chaque jour." else ""),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmRelist = null
                    run("Remise en ligne…") { service.relist(g.sku, marks); "« ${g.lead.title.take(40)} » remise en ligne." }
                }) { Text("Remettre en ligne") }
            },
            dismissButton = { TextButton(onClick = { confirmRelist = null }) { Text("Annuler") } },
        )
    }
    confirmAll?.let { plan ->
        val r = plan.count { it.action == EbayBoost.Action.RELIST }
        val d = plan.count { it.action == EbayBoost.Action.DROP }
        AlertDialog(
            onDismissRequest = { confirmAll = null },
            title = { Text("Relancer ${plan.size} annonce(s) ?") },
            text = {
                Text(
                    listOfNotNull(
                        r.takeIf { it > 0 }?.let { "$it remise(s) en ligne (annonce terminée puis republiée aussitôt)." },
                        d.takeIf { it > 0 }?.let { "$it baisse(s) de prix, appliquée(s) sur eBay." },
                        "Les annonces suivies par des acheteurs ne sont pas remises en ligne.",
                    ).joinToString("\n"),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmAll = null
                    run("Relance…") { progress ->
                        val res = service.runBoost(plan, marks, progress)
                        listOfNotNull(
                            res.relisted.takeIf { it.isNotEmpty() }?.let { "${it.size} remise(s) en ligne." },
                            res.dropped.takeIf { it.isNotEmpty() }?.let { "${it.size} prix baissé(s)." },
                            res.errors.takeIf { it.isNotEmpty() }?.joinToString("\n"),
                            if (res.limit) "Limite de vente eBay atteinte : la suite attend." else null,
                        ).joinToString("\n").ifBlank { "Rien n'a été fait." }
                    }
                }) { Text("Relancer") }
            },
            dismissButton = { TextButton(onClick = { confirmAll = null }) { Text("Annuler") } },
        )
    }

    if (freeShipping) {
        FreeShippingDialog(service, onDismiss = { freeShipping = false }) { lines, shipCost ->
            freeShipping = false
            run("Livraison offerte…") { progress ->
                val (done, errors) = service.applyFreeShipping(lines, shipCost, progress)
                (listOf(
                    "$done prix passé(s) en livraison offerte" + (if (vault.freeShippingPolicyOn) ", livraison gratuite activée chez eBay." else "."),
                ) + errors).joinToString("\n")
            }
        }
    }
    if (confirmRevert) {
        AlertDialog(
            onDismissRequest = { confirmRevert = false },
            title = { Text("Revenir au port payant ?") },
            text = { Text("Le port d'avant est rétabli chez eBay, puis chaque annonce reprend son prix d'avant la livraison offerte.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmRevert = false
                    run("Retour au port payant…") { progress ->
                        val (done, errors) = service.revertFreeShipping(progress)
                        (listOf("$done prix remis comme avant, port facturé de nouveau.") + errors).joinToString("\n")
                    }
                }) { Text("Revenir") }
            },
            dismissButton = { TextButton(onClick = { confirmRevert = false }) { Text("Annuler") } },
        )
    }

    LazyColumn(modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!vault.ready) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Text(
                        "eBay n'est pas encore prêt : Réglages › eBay (connexion, conditions de vente, lieu d'expédition).",
                        Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            return@LazyColumn
        }
        item { EbayPausedCard(service) }
        item {
            StatRow(
                "En ligne" to "${groups.size} (${groups.sumOf { it.quantity }} p.)",
                "À relancer" to due.size.toString(),
                "Remises ce mois" to "${relists.count { it.at >= EbayBoost.monthStart(now) }}",
            )
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Text(
                    "Sur eBay, Étal agit par l'API officielle, toujours après ta validation. Une annonce sans vente " +
                        "depuis ${EbayBoost.EVERY_DAYS} jours est proposée, la plus ancienne d'abord : remise en ligne d'abord (elle redevient « À peine mis en vente » " +
                        "et part dans les alertes des recherches sauvegardées), puis baisse d'environ 10 % si rien ne bouge. " +
                        "Une annonce suivie par des acheteurs n'est jamais remise en ligne : ils la perdraient. Elle reçoit une offre ou une baisse.",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }
        if (busy != null || loading) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(busy ?: "Lecture chez eBay (acheteurs intéressés, limite de vente, statistiques)…", style = MaterialTheme.typography.bodySmall)
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
        }
        message?.let { msg ->
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text(msg, style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = { message = null }, modifier = Modifier.align(Alignment.End)) { Text("OK") }
                    }
                }
            }
        }
        insight?.notes?.takeIf { it.isNotEmpty() }?.let { notes ->
            item { Text(notes.joinToString("\n"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        }

        // Limite de vente et annonces gratuites : ce que les remises en ligne consomment.
        item { LimitsCard(insight, usage, budget, onRefresh = { load() }, refreshing = loading || busy != null) }

        if (!vault.statsGranted) {
            item {
                ElevatedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Affichages et visites de chaque annonce", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Avec les statistiques d'eBay, Étal choisit le bon levier : une annonce peu vue est remise en ligne, une annonce vue " +
                                "mais pas achetée baisse. Il faut une autorisation de plus (lecture seule) : reconnecte-toi une fois. Si eBay la refuse, " +
                                "ta connexion actuelle reste intacte.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        OutlinedButton(onClick = { login = true }, enabled = busy == null) { Text("Autoriser les statistiques") }
                    }
                }
            }
        }

        if (pending.isNotEmpty()) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            "${pending.size} annonce(s) terminée(s) en attente de remise en ligne : eBay l'a refusée (souvent la limite de vente du mois). " +
                                "Étal attend ta validation.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        OutlinedButton(onClick = {
                            run("Remise en ligne des annonces en attente…") {
                                val (ok, errors) = service.retryPending(marks)
                                (listOf("$ok annonce(s) republiée(s).") + errors).joinToString("\n")
                            }
                        }, enabled = busy == null) { Text("Réessayer maintenant") }
                    }
                }
            }
        }

        item { SectionTitle("À relancer aujourd'hui") }
        if (due.isEmpty()) {
            item { Text(if (groups.isEmpty()) "Aucune annonce eBay en ligne." else "Rien à relancer : chaque annonce a moins de ${EbayBoost.EVERY_DAYS} jours depuis sa dernière relance.", style = MaterialTheme.typography.bodySmall) }
        } else {
            item {
                val plan = budget?.let { EbayBoost.plan(due, relistOn = watchersKnown, dropOn = true, budget = it, maxRelists = it.relists) }.orEmpty()
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Button(onClick = { confirmAll = plan }, enabled = plan.isNotEmpty() && busy == null, modifier = Modifier.fillMaxWidth()) {
                        Text("Tout relancer (${plan.size})")
                    }
                    if (plan.size < due.size) {
                        Text(
                            "${due.size - plan.size} annonce(s) attendent : " +
                                (if (!watchersKnown) "acheteurs intéressés pas encore lus, " else "") +
                                (if (budget?.pieces == null) "limite de vente inconnue, " else "") +
                                "remise en ligne hors limite ou prix déjà au plancher.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
            items(due, key = { "due-${it.group.sku}" }) { a ->
                BoostCard(
                    a,
                    relistEnabled = busy == null && watchersKnown && a.relistAllowed,
                    dropEnabled = busy == null,
                    onRelist = { confirmRelist = a.group },
                    onDrop = { to ->
                        run("Baisse de prix…") {
                            service.changePrice(a.group.lead.id, to)
                            marks.markDrop(a.group.rows.first(), System.currentTimeMillis())
                            "« ${a.group.lead.title.take(40)} » : ${Money.formatEuros(a.group.priceCents)} → ${Money.formatEuros(to)} sur eBay."
                        }
                    },
                    onView = { openUrl(context, a.group.rows.first().url) },
                    onOpen = { onOpenArticle(a.group.lead.id) },
                )
            }
        }

        // Acheteurs intéressés (favoris, panier) : offre à prix réduit, une fois par semaine au plus par annonce.
        val watchedGroups = groups.filter { it.interested }
        if (watchedGroups.isNotEmpty() && all != null && listings != null) {
            item { SectionTitle("Acheteurs intéressés") }
            val ebayRows = listings.filter { SalePlatform.of(it.platform) == SalePlatform.EBAY }
            val offers = EbayAutopilot.offers(insight?.interested.orEmpty().toList(), all, ebayRows, marks::lastOffer, now)
            if (offers.isNotEmpty()) {
                item {
                    Button(onClick = {
                        run("Envoi des offres…") {
                            val r = service.sendOffers(insight?.interested.orEmpty().toList(), marks)
                            (listOf("${r.offers} offre(s) envoyée(s)" + (if (r.buyers > 0) " à ${r.buyers} acheteur(s)" else "") + ".") + r.errors).joinToString("\n")
                        }
                    }, enabled = busy == null, modifier = Modifier.fillMaxWidth()) { Text("Envoyer les offres (${offers.size})") }
                }
            }
            items(watchedGroups, key = { "watch-${it.sku}" }) { g ->
                val plan = offers.firstOrNull { it.listingId == g.listingId }
                val last = g.listingId?.let { marks.lastOffer(it) } ?: 0L
                WatchedRow(g, plan, last, now, enabled = busy == null) {
                    run("Envoi de l'offre…") {
                        val r = service.sendOffers(listOfNotNull(g.listingId), marks)
                        (listOf(if (r.offers > 0) "Offre envoyée" + (if (r.buyers > 0) " à ${r.buyers} acheteur(s)" else "") + "." else "Aucune offre envoyée.") + r.errors).joinToString("\n")
                    }
                }
            }
        }

        item { SectionTitle("Livraison offerte") }
        item {
            FreeShippingCard(
                shipCents = vault.freeShippingCents, policyOn = vault.freeShippingPolicyOn, enabled = busy == null,
                onPlan = { freeShipping = true },
                onActivate = { run("Livraison gratuite chez eBay…") { service.setFreeShipping(true); "Livraison gratuite activée chez eBay." } },
                onOpenPolicies = { openUrl(context, "https://www.ebay.fr/bp/manage") },
                onRevert = { confirmRevert = true },
            )
        }

        item { SectionTitle("Offre directe") }
        item {
            BestOfferCard(
                on = vault.bestOffer, pct = vault.bestOfferPct, example = groups.firstOrNull(), enabled = busy == null,
            ) { on, pct ->
                run(if (on) "Offre directe sur tes annonces…" else "Retrait de l'offre directe…") { progress ->
                    val (done, skipped, errors) = service.applyBestOffer(on, pct, progress)
                    (listOf(
                        if (on) "Offre directe activée sur $done annonce(s)." else "Offre directe retirée de $done annonce(s).",
                    ) + listOfNotNull(skipped.takeIf { it > 0 }?.let { "$it annonce(s) laissée(s) sans : prix trop proche du plancher." }) + errors)
                        .joinToString("\n")
                }
            }
        }

        if (waiting.isNotEmpty()) {
            item { SectionTitle("Les autres annonces") }
            items(waiting, key = { "wait-${it.group.sku}" }) { a ->
                WaitingRow(a, relistEnabled = busy == null && watchersKnown && a.relistAllowed && a.days >= 7,
                    onRelist = { confirmRelist = a.group }, onOpen = { onOpenArticle(a.group.lead.id) })
            }
        }

        item { EbayAutopilotSection(enabled = vault.ready && busy == null) { label, block -> run(label) { block(); "Terminé." } } }
        item { Text(" ", Modifier.padding(bottom = 24.dp)) }
    }
}

private fun openUrl(context: android.content.Context, url: String) {
    if (url.isBlank()) return
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

private fun statsLine(s: EbayBoost.Stats?): String? =
    s?.let { "30 jours : ${it.impressions} affichage(s) · ${it.views} visite(s) · ${it.sales} vente(s)" }

@Composable
private fun LimitsCard(insight: EbayService.Insight?, usage: EbayBoost.Usage?, budget: EbayBoost.Budget?, onRefresh: () -> Unit, refreshing: Boolean) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Limites du mois", style = MaterialTheme.typography.titleSmall)
            val limits = insight?.limits
            Text(
                when {
                    insight == null -> "Limite de vente : lecture en cours."
                    limits == null -> "Limite de vente inconnue : pas de remise en ligne groupée tant qu'eBay ne l'a pas donnée."
                    limits.quantity == null && limits.amountCents == null -> "Pas de limite de vente sur ton compte eBay."
                    else -> "Limite de vente eBay : " + listOfNotNull(
                        limits.quantity?.let { "$it objets" }, limits.amountCents?.let { Money.formatEuros(it) },
                    ).joinToString(" et ") + " par mois."
                },
                style = MaterialTheme.typography.bodySmall,
            )
            usage?.let { u ->
                Text(
                    "Ce mois-ci, estimation d'Étal : ${u.pieces} objet(s) et ${Money.formatEuros(u.valueCents)} comptés, " +
                        "${u.listings} annonce(s) sur ${EbayBoost.FREE_LISTINGS} gratuites.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            budget?.let { b ->
                Text(
                    "Remises en ligne encore possibles : ${b.relists}" +
                        (b.pieces?.takeIf { it != Int.MAX_VALUE }?.let { ", marge de $it objet(s) sous la limite" } ?: "") + ".",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                )
            }
            Text(
                "Chaque remise en ligne compte de nouveau ses pièces dans la limite de vente et prend une annonce gratuite. " +
                    "Le chiffre exact est dans le Hub vendeur d'eBay (Aperçu, limites mensuelles).",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onRefresh, enabled = !refreshing) { Text("Actualiser") }
        }
    }
}

@Composable
private fun BoostCard(
    a: EbayBoost.Advice,
    relistEnabled: Boolean,
    dropEnabled: Boolean,
    onRelist: () -> Unit,
    onDrop: (Long) -> Unit,
    onView: () -> Unit,
    onOpen: () -> Unit,
) {
    val g = a.group
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PhotoThumb(g.lead.photos.firstOrNull())
                Column(Modifier.weight(1f)) {
                    Text(g.lead.title, style = MaterialTheme.typography.titleSmall, maxLines = 2)
                    Text(
                        "${Money.formatEuros(g.priceCents)} · ${g.quantity} pièce(s) · ${daysLabel(a.days)} sans vente",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    statsLine(g.stats)?.let { Text(it, style = MaterialTheme.typography.labelSmall) }
                    Text(a.reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            val dropTo = a.dropTo
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                when (a.action) {
                    EbayBoost.Action.RELIST -> {
                        Button(onClick = onRelist, enabled = relistEnabled, modifier = Modifier.weight(1f)) { Text("Remettre en ligne") }
                        if (dropTo != null) OutlinedButton(onClick = { onDrop(dropTo) }, enabled = dropEnabled, modifier = Modifier.weight(1f)) {
                            Text("→ ${Money.formatEuros(dropTo)}")
                        }
                    }
                    else -> {
                        if (dropTo != null) Button(onClick = { onDrop(dropTo) }, enabled = dropEnabled, modifier = Modifier.weight(1f)) {
                            Text("Baisser à ${Money.formatEuros(dropTo)}")
                        }
                        if (a.relistAllowed) OutlinedButton(onClick = onRelist, enabled = relistEnabled, modifier = Modifier.weight(1f)) { Text("Remettre en ligne") }
                    }
                }
            }
            Row {
                TextButton(onClick = onView) { Text("Voir sur eBay") }
                TextButton(onClick = onOpen) { Text("Fiche") }
            }
        }
    }
}

@Composable
private fun WatchedRow(g: EbayBoost.Group, plan: EbayAutopilot.OfferPlan?, lastOffer: Long, now: Long, enabled: Boolean, onSend: () -> Unit) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            PhotoThumb(g.lead.photos.firstOrNull(), size = 52.dp)
            Column(Modifier.weight(1f)) {
                Text(g.lead.title, style = MaterialTheme.typography.titleSmall, maxLines = 2)
                Text(
                    when {
                        plan != null -> "${Money.formatEuros(g.priceCents)} → offre à ${Money.formatEuros(plan.offerCents)} pendant 2 jours"
                        lastOffer > 0 && now - lastOffer < EbayAutopilot.OFFER_EVERY_DAYS * DAY_MS ->
                            "Offre envoyée il y a ${daysLabel(((now - lastOffer) / DAY_MS).toInt())} (une par semaine au plus)"
                        else -> "Prix déjà au plancher : pas d'offre possible"
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (plan != null) OutlinedButton(onClick = onSend, enabled = enabled) { Text("Envoyer") }
        }
    }
}

@Composable
private fun WaitingRow(a: EbayBoost.Advice, relistEnabled: Boolean, onRelist: () -> Unit, onOpen: () -> Unit) {
    val g = a.group
    ElevatedCard(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            PhotoThumb(g.lead.photos.firstOrNull(), size = 52.dp)
            Column(Modifier.weight(1f)) {
                Text(g.lead.title, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                Text("${Money.formatEuros(g.priceCents)} · ${g.quantity} p. · ${a.reason}", style = MaterialTheme.typography.bodySmall)
                statsLine(g.stats)?.let { Text(it, style = MaterialTheme.typography.labelSmall) }
                if (g.interested) Text("Suivie par des acheteurs", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
            Column(horizontalAlignment = Alignment.End) {
                if (relistEnabled) TextButton(onClick = onRelist) { Text("Remettre en ligne") }
                TextButton(onClick = onOpen) { Text("Fiche") }
            }
        }
    }
}

@Composable
private fun BestOfferCard(on: Boolean, pct: Int, example: EbayBoost.Group?, enabled: Boolean, onApply: (Boolean, Int) -> Unit) {
    var choice by remember(pct) { mutableIntStateOf(pct) }
    // Seuils en lecture seule : aucun changement sans cette confirmation.
    var asked by remember { mutableStateOf<Pair<Boolean, Int>?>(null) }
    asked?.let { (newOn, newPct) ->
        AlertDialog(
            onDismissRequest = { asked = null; choice = pct },
            title = { Text("Changer les seuils eBay ?") },
            text = {
                Text(
                    if (newOn) "Toutes tes annonces eBay : offre acceptée seule dès $newPct % du prix, refusée seule sous ton plancher. Aujourd'hui : " +
                        (if (on) "$pct %." else "offre directe désactivée.")
                    else "« Faire une offre » est retiré de toutes tes annonces eBay.",
                )
            },
            confirmButton = { TextButton(onClick = { asked = null; onApply(newOn, newPct) }) { Text("Changer") } },
            dismissButton = { TextButton(onClick = { asked = null; choice = pct }) { Text("Annuler") } },
        )
    }
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SwitchRow(
                "« Faire une offre » avec réponse automatique", on, { asked = it to choice },
                hint = "Les acheteurs proposent un prix ; eBay accepte seul à partir du seuil choisi et refuse seul sous ton plancher " +
                    "(prix plancher de la fiche, sinon coût + 1 €). Entre les deux, eBay te demande. Vaut aussi pour les annonces publiées ensuite.",
                enabled = enabled,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Accepter dès", style = MaterialTheme.typography.labelLarge)
                listOf(85, 90, 95).forEach { p ->
                    FilterChip(selected = choice == p, onClick = {
                        choice = p
                        if (on && p != pct) asked = true to p
                    }, label = { Text("$p %") }, enabled = enabled)
                }
            }
            example?.let { g ->
                EbayBoost.bestOffer(g.priceCents, g.pieces, choice)?.let { t ->
                    Text(
                        "Exemple : « ${g.lead.title.take(36)} » à ${Money.formatEuros(g.priceCents)} : offre de ${Money.formatEuros(t.acceptCents)} " +
                            "ou plus acceptée seule, sous ${Money.formatEuros(t.declineCents)} refusée seule.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun FreeShippingCard(
    shipCents: Long,
    policyOn: Boolean,
    enabled: Boolean,
    onPlan: () -> Unit,
    onActivate: () -> Unit,
    onOpenPolicies: () -> Unit,
    onRevert: () -> Unit,
) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            when {
                shipCents <= 0 -> {
                    Text(
                        "Prix affiché port compris, en « ,90 » (9,90 € au lieu de 5,45 € + 3,50 € de port), avec la mention « Livraison gratuite ». " +
                            "eBay prend ses frais de protection acheteur (7 %) aussi sur le port inclus : Étal calcule le prix exact à saisir pour " +
                            "tomber pile sur le palier. Tes prix planchers (baisses, offres, offre directe) comptent alors l'envoi.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Button(onClick = onPlan, enabled = enabled) { Text("Calculer les prix") }
                }
                !policyOn -> {
                    Text(
                        "Prix passés en livraison offerte, mais la livraison gratuite n'est pas encore activée chez eBay : " +
                            "tes acheteurs paient le port en plus. Active-la maintenant.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onActivate, enabled = enabled) { Text("Activer chez eBay") }
                        OutlinedButton(onClick = onOpenPolicies) { Text("Mes conditions") }
                    }
                    TextButton(onClick = onRevert, enabled = enabled) { Text("Revenir au port payant") }
                }
                else -> {
                    Text(
                        "Livraison offerte active. L'envoi (${Money.formatEuros(shipCents)}) est compté dans tes prix planchers, et les nouvelles " +
                            "annonces partent au palier « ,90 » port compris.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onPlan, enabled = enabled) { Text("Revoir les paliers") }
                        TextButton(onClick = onRevert, enabled = enabled) { Text("Revenir au port payant") }
                    }
                }
            }
        }
    }
}

/**
 * Calcul des prix en livraison offerte, annonce par annonce : total actuel, palier « ,90 » proposé (ou le voisin),
 * prix à saisir, ce qu'il reste par vente une fois l'envoi payé. Rien ne part avant « Appliquer ».
 */
@Composable
private fun FreeShippingDialog(
    service: EbayService,
    onDismiss: () -> Unit,
    onApply: (List<EbayPricing.Line>, Long) -> Unit,
) {
    val already = service.vault.freeShippingCents > 0
    var charged by remember { mutableStateOf<Long?>(if (already) 0L else null) }
    var service0 by remember { mutableStateOf("") }
    var costText by remember { mutableStateOf(if (already) Money.formatPlain(service.vault.freeShippingCents) else "") }
    var lines by remember { mutableStateOf<List<EbayPricing.Line>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val shipCost = Money.parseEuros(costText)
    LaunchedEffect(Unit) {
        if (charged == null) {
            try {
                val (code, cost) = service.currentShipping()
                service0 = code
                charged = cost
                if (costText.isBlank()) costText = Money.formatPlain(cost)
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                error = "Port actuel illisible chez eBay (${e.message}). Indique-le ci-dessous."
                charged = 0L
            }
        }
    }
    LaunchedEffect(charged, shipCost) {
        val c = charged ?: return@LaunchedEffect
        val s = shipCost ?: return@LaunchedEffect
        lines = try { service.freeShippingPlan(c, s) } catch (e: CancellationException) { throw e } catch (e: Exception) { error = e.message; emptyList() }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Livraison offerte") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                OutlinedTextField(
                    value = costText, onValueChange = { costText = it },
                    label = { Text("Ce que te coûte un envoi (€)") }, singleLine = true,
                    supportingText = { Text(if ((charged ?: 0L) > 0) "Port facturé aujourd'hui : ${Money.formatEuros(charged ?: 0L)}" + (if (service0.isNotBlank()) " ($service0)" else "") else "Port déjà offert") },
                )
                val l = lines
                when {
                    l == null || shipCost == null -> Text("Calcul…", style = MaterialTheme.typography.bodySmall)
                    l.isEmpty() -> Text("Aucune annonce eBay en ligne.", style = MaterialTheme.typography.bodySmall)
                    else -> {
                        val gain = l.sumOf { it.netAfter - it.netNow }
                        val losers = l.count { it.netAfter < it.netNow }
                        Text(
                            (if (gain >= 0) "Sur une vente de chaque, ${Money.formatEuros(gain)} de plus qu'aujourd'hui, envoi payé."
                            else "Sur une vente de chaque, ${Money.formatEuros(-gain)} de moins qu'aujourd'hui, envoi payé.") +
                                (if (losers > 0) " $losers annonce(s) rapportent moins : le palier au-dessus garde ta marge." else "") +
                                " Deux pièces dans la même enveloppe : un envoi de gagné.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        l.forEachIndexed { i, line ->
                            FreeShippingLine(line, charged ?: 0L) { total ->
                                lines = l.toMutableList().also { it[i] = line.retarget(total, shipCost) }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            val l = lines.orEmpty()
            val ok = shipCost != null && l.isNotEmpty() && l.none { it.belowFloor }
            TextButton(enabled = ok, onClick = { onApply(l, shipCost ?: 0L) }) { Text("Appliquer (${l.size})") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } },
    )
}

@Composable
private fun FreeShippingLine(line: EbayPricing.Line, charged: Long, onTarget: (Long) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(line.lead.title, style = MaterialTheme.typography.titleSmall, maxLines = 1)
        Text(
            "Aujourd'hui : ${Money.formatEuros(line.totalNow)}" +
                (if (charged > 0) " (${Money.formatEuros(EbayPricing.buyerPrice(line.itemCents))} + ${Money.formatEuros(charged)} de port)" else "") +
                (if (line.quantity > 1) " · ${line.quantity} pièces" else ""),
            style = MaterialTheme.typography.bodySmall,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val base = EbayPricing.tierAtOrAbove(line.totalNow)
            listOf(base - 100, base, base + 100).filter { it > 100 }.forEach { t ->
                FilterChip(selected = line.target in (t - 1)..t, onClick = { onTarget(t) }, label = { Text(Money.formatEuros(t)) })
            }
        }
        val delta = line.netAfter - line.netNow
        Text(
            "Prix saisi ${Money.formatEuros(line.newItemCents)} · il te reste ${Money.formatEuros(line.netAfter)} par vente, " +
                when {
                    delta > 0 -> "${Money.formatEuros(delta)} de plus qu'aujourd'hui"
                    delta < 0 -> "${Money.formatEuros(-delta)} de moins qu'aujourd'hui"
                    else -> "autant qu'aujourd'hui"
                },
            style = MaterialTheme.typography.labelSmall,
            color = if (line.belowFloor || delta < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (line.belowFloor) Text("Sous ton plancher (${Money.formatEuros(line.floorCents)}) : prends un palier plus haut.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
    }
}

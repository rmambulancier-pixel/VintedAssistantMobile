@file:OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package fr.vintedassistant.mobile.ui.screens

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import fr.vintedassistant.mobile.domain.Money
import fr.vintedassistant.mobile.domain.Payouts
import fr.vintedassistant.mobile.domain.Sale
import fr.vintedassistant.mobile.data.FundsSync
import fr.vintedassistant.mobile.domain.FundsTracking
import java.time.YearMonth
import fr.vintedassistant.mobile.ui.container
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Bandeau des fonds (Coffre#33) : totaux du mois par étape, nombre d'exceptions à valider, état de la lecture
 * MoneyPilot. Les chiffres viennent de la chaîne de chaque vente ; rien n'est prédit.
 */
@Composable
fun FundsBanner(state: FundsSync.State?, sales: List<Sale>, onReview: () -> Unit) {
    val fs = remember(sales) { sales.map { FundsTracking.fromSale(it) } }
    val all = remember(fs) { FundsTracking.totals(fs, YearMonth.now()).last() }
    val reviews = state?.reviews.orEmpty().count { it.issue != FundsTracking.Issue.LEFT_PENDING && it.issue != FundsTracking.Issue.HISTORY }
    val history = state?.reviews.orEmpty().count { it.issue == FundsTracking.Issue.HISTORY }
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Fonds des ventes", style = MaterialTheme.typography.titleSmall)
            Text("Reçu ce mois : ${Money.formatEuros(all.receivedThisMonth.cents)} (${all.receivedThisMonth.saleIds.size})",
                style = MaterialTheme.typography.bodyMedium)
            val before = remember(fs) { FundsTracking.soldBefore(fs, all.receivedThisMonth.saleIds, YearMonth.now()) }
            Text(
                "Argent arrivé ce mois, frais retirés" + (if (before > 0) ", dont $before vente(s) conclue(s) plus tôt" else "") +
                    ". Ce n'est pas le chiffre d'affaires du mois, qui compte les ventes conclues ce mois au prix de vente.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "Fonds libérés ${Money.formatEuros(all.releasedNotReceived.cents)} • transfert demandé " +
                    "${Money.formatEuros(all.transferRequested.cents)} • avant libération ${Money.formatEuros(all.beforeRelease.cents)}",
                style = MaterialTheme.typography.bodySmall,
            )
            Text(moneyPilotLine(state), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (reviews > 0) Button(onClick = onReview, modifier = Modifier.fillMaxWidth()) {
                Text(if (reviews == 1) "1 virement à valider" else "$reviews virements à valider")
            }
            val parked = state?.reviews.orEmpty().count { it.issue == FundsTracking.Issue.LEFT_PENDING }
            if (parked > 0) TextButton(onClick = onReview) { Text(if (parked == 1) "1 virement laissé en attente" else "$parked virements laissés en attente") }
            if (history > 0) OutlinedButton(onClick = onReview, modifier = Modifier.fillMaxWidth()) {
                Text("$history ancien(s) virement(s) à valider en lot")
            }
        }
    }
}

fun moneyPilotLine(state: FundsSync.State?): String = when {
    state == null -> "Lecture MoneyPilot en cours…"
    state.lecture.banque != null -> "MoneyPilot : ${state.transfers.size} virement(s) lus en banque" +
        (if (state.added > 0) ", ${state.added} apparié(s) à cette lecture" else "") + "."
    state.lecture.etat == "desactive" -> "Échange MoneyPilot coupé : virements bancaires non lus, suivi manuel."
    else -> "MoneyPilot absent ou pas à jour : virements bancaires non lus, suivi manuel."
}

/**
 * Exceptions à valider et journal des décisions (Coffre#33). Étal n'apparie d'office que les cas sûrs ; ici Mickael
 * confirme, choisit une autre proposition ou laisse en attente. Toute décision s'annule depuis le journal.
 */
@Composable
fun FundsReviewSection(state: FundsSync.State?, sales: List<Sale>, onState: (FundsSync.State) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val journal by remember { context.container().articleRepository.fundsDecisions }.collectAsStateWithLifecycle(initialValue = emptyList())
    val byId = remember(sales) { sales.associateBy { it.id } }
    val fmt = remember { java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", Locale.FRANCE) }
    var failure by remember { mutableStateOf<String?>(null) }
    fun act(block: suspend () -> FundsSync.State) {
        scope.launch {
            failure = null
            runCatching { withContext(Dispatchers.IO) { block() } }.onSuccess(onState)
                .onFailure { failure = "Rien n'a été validé : ${it.message ?: it.javaClass.simpleName}" }
        }
    }
    val soldFmt = remember { java.text.SimpleDateFormat("d MMM", Locale.FRANCE) }
    // Date de vente à côté du titre : deux exemplaires du même modèle se distinguent.
    fun names(ids: List<Long>) = ids.joinToString(" + ") { id ->
        byId[id]?.let { "« ${it.title.take(32)} » du ${soldFmt.format(Date(it.soldAt))}, ${Money.formatEuros(Payouts.netExpectedCents(it))}" } ?: "vente $id"
    }
    val transfers = state?.transfers.orEmpty().associateBy { it.id }
    val history = state?.reviews.orEmpty().filter { it.issue == FundsTracking.Issue.HISTORY }
    val open = state?.reviews.orEmpty().filter { it.issue != FundsTracking.Issue.HISTORY }
    var showHistory by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        failure?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        if (open.isEmpty() && history.isEmpty()) Text("Aucun virement à valider.", style = MaterialTheme.typography.bodySmall)
        if (history.isNotEmpty()) ElevatedCard(Modifier.fillMaxWidth()) {
            val limit = remember { FundsSync.historyBefore(context) }
            val total = history.sumOf { transfers[it.transferId]?.amountCents ?: 0L }
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Anciens virements, avant le ${limit.format(fmt)}", style = MaterialTheme.typography.titleSmall)
                Text("${history.size} virement(s), ${Money.formatEuros(total)}. Aucune vente sûre trouvée, même par montant et ordre " +
                    "chronologique : sans doute reçus avant le suivi des fonds. Les valider les range au journal sans toucher aucune vente ; " +
                    "le lot s'annule d'une touche.", style = MaterialTheme.typography.bodySmall)
                Button(onClick = { act { FundsSync.acceptHistory(context, history.map { it.transferId }) } }, modifier = Modifier.fillMaxWidth()) {
                    Text("Valider les ${history.size} en lot")
                }
                TextButton(onClick = { showHistory = !showHistory }) { Text(if (showHistory) "Masquer le détail" else "Voir le détail") }
                if (showHistory) history.mapNotNull { transfers[it.transferId] }.sortedBy { it.date }.forEach { t ->
                    Text("${t.date.format(fmt)} • ${t.platform} • ${Money.formatEuros(t.amountCents)}", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        open.forEach { r ->
            val t = transfers[r.transferId]
            ElevatedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(r.issue.label, style = MaterialTheme.typography.titleSmall)
                    t?.let { Text("Virement ${it.platform} du ${it.date.format(fmt)} : ${Money.formatEuros(it.amountCents)}", style = MaterialTheme.typography.bodyMedium) }
                    r.reasons.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    if (r.proposal.isNotEmpty()) Text("Proposition : ${names(r.proposal)}", style = MaterialTheme.typography.bodySmall)
                    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (r.proposal.isNotEmpty()) Button(onClick = {
                            act { FundsSync.decide(context, FundsTracking.Kind.CONFIRMED, r.transferId, r.proposal) }
                        }) { Text("Confirmer") }
                        if (r.issue != FundsTracking.Issue.LEFT_PENDING) TextButton(onClick = {
                            act { FundsSync.decide(context, FundsTracking.Kind.LEFT_PENDING, r.transferId, emptyList()) }
                        }) { Text("Laisser en attente") }
                    }
                    r.alternatives.forEach { alt ->
                        OutlinedButton(onClick = { act { FundsSync.decide(context, FundsTracking.Kind.CONFIRMED, r.transferId, alt) } },
                            modifier = Modifier.fillMaxWidth()) { Text("Plutôt : ${names(alt)}", maxLines = 2) }
                    }
                }
            }
        }
        val liveAll = FundsTracking.shown(journal)
        val batches = liveAll.filter { it.kind == FundsTracking.Kind.HISTORY }.groupBy { it.at }
        val live = liveAll.filter { it.kind != FundsTracking.Kind.HISTORY }.sortedByDescending { it.seq }.take(10)
        if (live.isNotEmpty() || batches.isNotEmpty()) {
            Text("Journal des appariements", style = MaterialTheme.typography.titleSmall)
            batches.entries.sortedByDescending { it.key }.forEach { (at, list) ->
                androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text("Lot de ${list.size} ancien(s) virement(s) validé, " +
                        Money.formatEuros(list.sumOf { transfers[it.transferId]?.amountCents ?: 0L }) + ", aucune vente touchée",
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    TextButton(onClick = { act { FundsSync.undoHistory(context, at) } }) { Text("Annuler le lot", maxLines = 1, softWrap = false) }
                }
            }
            live.forEach { d ->
                androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text(
                        "${kindLabel(d.kind)} : " + (transfers[d.transferId]?.let { "${it.platform} ${Money.formatEuros(it.amountCents)} du ${it.date.format(fmt)}" } ?: d.transferId) +
                            (if (d.saleIds.isNotEmpty()) " → ${names(d.saleIds)}"
                            else if (d.kind == FundsTracking.Kind.BALANCE) " : aucune vente entièrement soldée" else ""),
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { act { FundsSync.undo(context, d.seq) } }) { Text("Annuler", maxLines = 1, softWrap = false) }
                }
            }
        }
    }
}

fun kindLabel(k: FundsTracking.Kind) = when (k) {
    FundsTracking.Kind.AUTO -> "Apparié d'office"
    FundsTracking.Kind.CONFIRMED -> "Confirmé"
    FundsTracking.Kind.MANUAL -> "Choisi à la main"
    FundsTracking.Kind.LEFT_PENDING -> "Laissé en attente"
    FundsTracking.Kind.UNDONE -> "Annulé"
    FundsTracking.Kind.HISTORY -> "Ancien virement validé en lot"
    FundsTracking.Kind.CHRONO -> "Apparié par ordre chronologique"
    FundsTracking.Kind.NOT_SALE -> "Hors vente (moins de 1 €)"
    FundsTracking.Kind.BALANCE -> "Retrait du solde eBay"
}

/** Ligne de suivi des virements sur la fiche vente, avec marquage et édition des dates. */
@Composable
fun SalePayoutLine(sale: Sale) {
    val status = Payouts.status(sale) ?: return
    if (fr.vintedassistant.mobile.domain.SalePlatform.of(sale.platform) ==
        fr.vintedassistant.mobile.domain.SalePlatform.DIRECT
    ) return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf(false) }
    val dateFormat = remember { DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.FRANCE) }
    val now = System.currentTimeMillis()
    val waiting = Payouts.waitingDays(sale, now)

    fun save(delivered: Long?, released: Long?, paid: Long?, requested: Long? = sale.transferRequestedAt) {
        scope.launch {
            runCatching { context.container().articleRepository.setSalePayoutDates(sale.id, delivered, released, paid, requested) }
        }
    }

    if (editing) {
        PayoutDatesDialog(
            sale = sale,
            onDismiss = { editing = false },
            onSave = { d, r, q, p -> editing = false; save(d, r, p, q) },
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            "Virement : ${status.label} • net attendu ${Money.formatEuros(Payouts.netExpectedCents(sale))}" +
                (waiting?.let { " • en attente depuis $it jour(s)" } ?: "") +
                listOfNotNull(
                    sale.deliveredAt?.let { "livrée le ${dateFormat.format(Date(it))}" },
                    sale.fundsReleasedAt?.let { "fonds libérés le ${dateFormat.format(Date(it))}" },
                    sale.transferRequestedAt?.let { "transfert demandé le ${dateFormat.format(Date(it))}" },
                    sale.payoutReceivedAt?.let { "viré le ${dateFormat.format(Date(it))}" },
                ).joinToString(" • ", prefix = if (sale.deliveredAt != null || sale.fundsReleasedAt != null || sale.payoutReceivedAt != null) " • " else ""),
            style = MaterialTheme.typography.bodySmall,
            color = when (status) {
                Payouts.Status.PAID -> MaterialTheme.colorScheme.primary
                Payouts.Status.RELEASED -> MaterialTheme.colorScheme.onSurface
                Payouts.Status.WAITING -> MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
        // Boutons sur plusieurs lignes au besoin : dans une rangée fixe, « Dates » s'affichait lettre par lettre.
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            when (status) {
                Payouts.Status.WAITING -> OutlinedButton(
                    onClick = { save(sale.deliveredAt, now, sale.payoutReceivedAt) },
                ) { Text("Fonds libérés") }
                Payouts.Status.RELEASED -> Button(
                    onClick = { save(sale.deliveredAt, sale.fundsReleasedAt, now) },
                ) { Text("Viré reçu") }
                Payouts.Status.PAID -> Unit
            }
            if (status == Payouts.Status.WAITING) {
                TextButton(onClick = { save(sale.deliveredAt, now, now) }) { Text("Viré reçu directement") }
            }
            TextButton(onClick = { editing = true }) { Text("Dates", maxLines = 1, softWrap = false) }
        }
    }
}

@Composable
private fun PayoutDatesDialog(
    sale: Sale,
    onDismiss: () -> Unit,
    onSave: (Long?, Long?, Long?, Long?) -> Unit,
) {
    val fmt = remember { SimpleDateFormat("dd/MM/yyyy", Locale.FRANCE).apply { isLenient = false } }
    fun textOf(ms: Long?) = ms?.let { fmt.format(Date(it)) } ?: ""
    var delivered by remember { mutableStateOf(textOf(sale.deliveredAt)) }
    var released by remember { mutableStateOf(textOf(sale.fundsReleasedAt)) }
    var requested by remember { mutableStateOf(textOf(sale.transferRequestedAt)) }
    var paid by remember { mutableStateOf(textOf(sale.payoutReceivedAt)) }
    var error by remember { mutableStateOf<String?>(null) }

    fun parse(text: String): Long? {
        if (text.isBlank()) return null
        return runCatching { fmt.parse(text.trim())?.time }.getOrNull()
            ?: throw IllegalArgumentException(text)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Dates de virement") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "« ${sale.title.take(60)} », net attendu ${Money.formatEuros(Payouts.netExpectedCents(sale))}. " +
                        "Format jour/mois/année, vide = pas encore ou inconnu. Seules ces dates changent, " +
                        "le prix et l'historique de la vente ne bougent pas.",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(delivered, { delivered = it }, label = { Text("Livraison constatée") },
                    placeholder = { Text("12/12/2026") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(released, { released = it }, label = { Text("Fonds libérés par la plateforme") },
                    placeholder = { Text("14/12/2026") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(requested, { requested = it }, label = { Text("Transfert demandé vers la banque") },
                    placeholder = { Text("15/12/2026") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(paid, { paid = it }, label = { Text("Virement reçu sur le compte") },
                    placeholder = { Text("16/12/2026") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(onClick = {
                runCatching { listOf(parse(delivered), parse(released), parse(requested), parse(paid)) }
                    .onSuccess { (d, r, q, p) -> onSave(d, r, q, p) }
                    .onFailure { error = "Date invalide : utilise le format jour/mois/année, par exemple 16/12/2026, ou laisse vide." }
            }) { Text("Enregistrer") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } },
    )
}

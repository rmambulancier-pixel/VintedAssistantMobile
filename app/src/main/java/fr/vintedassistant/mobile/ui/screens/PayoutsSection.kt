@file:OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package fr.vintedassistant.mobile.ui.screens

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
import fr.vintedassistant.mobile.exchange.MoneyPilotExchange
import fr.vintedassistant.mobile.ui.container
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Section « Virements » de l'écran Ventes (1.61.0) : totaux reçus et en attente par
 * plateforme, ventes non virées plus anciennes d'abord, virements bancaires lus chez
 * MoneyPilot quand l'échange est actif. Aucun appariement inventé : la proposition FIFO
 * est étiquetée comme telle et ne marque rien sans confirmation de Mickael.
 */
@Composable
fun PayoutsHeader(sales: List<Sale>) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var lecture by remember { mutableStateOf<MoneyPilotExchange.Lecture?>(null) }
    LaunchedEffect(sales.size) { lecture = withContext(Dispatchers.IO) { MoneyPilotExchange.read(context) } }
    val totals = remember(sales) { Payouts.totalsByPlatform(sales) }
    val dateFormat = remember { DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.FRANCE) }
    var proposalFor by remember { mutableStateOf<Pair<String, List<Sale>>?>(null) }

    proposalFor?.let { (platform, proposed) ->
        AlertDialog(
            onDismissRequest = { proposalFor = null },
            title = { Text("Proposition d'appariement $platform") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "Les virements $platform lus en banque via MoneyPilot couvrent, en commençant par les ventes " +
                            "les plus anciennes, ces ${proposed.size} vente(s) pour ${Money.formatEuros(proposed.sumOf { Payouts.netExpectedCents(it) })}. " +
                            "C'est une proposition, pas une certitude : vérifie avant de confirmer. " +
                            "Elles seront marquées « viré reçu » à la date d'aujourd'hui, modifiable ensuite vente par vente.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    proposed.forEach { s ->
                        Text("• ${s.title.take(50)} : ${Money.formatEuros(Payouts.netExpectedCents(s))} net",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val now = System.currentTimeMillis()
                    scope.launch {
                        proposed.forEach { s ->
                            runCatching {
                                context.container().articleRepository.setSalePayoutDates(
                                    s.id, s.deliveredAt, s.fundsReleasedAt ?: now, now,
                                )
                            }
                        }
                    }
                    proposalFor = null
                }) { Text("Confirmer, marquer virées") }
            },
            dismissButton = { TextButton(onClick = { proposalFor = null }) { Text("Annuler") } },
        )
    }

    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Virements des plateformes", style = MaterialTheme.typography.titleSmall)
            Text(
                "Net attendu = prix moins frais. Dates constatées par toi, jamais prédites : " +
                    "« Fonds libérés » quand la plateforme débloque l'argent, « Viré reçu » quand il arrive sur ton compte.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (totals.isEmpty()) Text("Aucune vente de plateforme à suivre.", style = MaterialTheme.typography.bodySmall)
            totals.forEach { t ->
                Text(
                    "${t.platform} : reçu ${Money.formatEuros(t.receivedCents)} (${t.paidCount} vente(s)) • " +
                        "en attente ${Money.formatEuros(t.pendingCents)} " +
                        "(${t.waitingCount} en attente, ${t.releasedCount} fonds libérés)",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Payouts.stepsNote(t.platform)?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            val banque = lecture?.banque
            when {
                lecture == null -> Unit
                banque != null -> {
                    if (banque.versements.isEmpty()) {
                        Text("MoneyPilot : aucun virement de plateforme lu en banque sur la période.",
                            style = MaterialTheme.typography.bodySmall)
                    } else {
                        Text("Virements lus en banque via MoneyPilot, plus récents d'abord :",
                            style = MaterialTheme.typography.bodySmall)
                        banque.versements.sortedByDescending { it.date }.take(12).forEach { v ->
                            Text(
                                "• ${v.date.format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", Locale.FRANCE))} : " +
                                    "${v.plateforme} ${Money.formatEuros(v.montant)}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        if (banque.versements.size > 12) {
                            Text("… et ${banque.versements.size - 12} plus anciens.", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    // Proposition FIFO par plateforme, seulement s'il y a un excédent bancaire non marqué.
                    totals.forEach { t ->
                        val bankTotal = banque.versements.filter { it.plateforme == t.platform }.sumOf { it.montant }
                        val proposed = remember(sales, bankTotal) { Payouts.fifoProposal(sales, t.platform, bankTotal) }
                        if (proposed.isNotEmpty()) {
                            OutlinedButton(
                                onClick = { proposalFor = t.platform to proposed },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    "Proposition ${t.platform} : ${proposed.size} vente(s), " +
                                        "${Money.formatEuros(proposed.sumOf { Payouts.netExpectedCents(it) })} sans doute déjà virés, à confirmer",
                                )
                            }
                        }
                    }
                }
                lecture?.etat == "desactive" -> Text(
                    "Échange MoneyPilot coupé : les virements bancaires ne sont pas lus. Le suivi vente par vente reste manuel.",
                    style = MaterialTheme.typography.bodySmall,
                )
                else -> Text(
                    "MoneyPilot absent ou pas à jour : les virements bancaires ne sont pas lus. Le suivi vente par vente reste manuel.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Text(
                "Ci-dessous, les ventes non virées, plus anciennes d'abord. Date du ${dateFormat.format(Date())}.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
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

    fun save(delivered: Long?, released: Long?, paid: Long?) {
        scope.launch {
            runCatching { context.container().articleRepository.setSalePayoutDates(sale.id, delivered, released, paid) }
        }
    }

    if (editing) {
        PayoutDatesDialog(
            sale = sale,
            onDismiss = { editing = false },
            onSave = { d, r, p -> editing = false; save(d, r, p) },
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            "Virement : ${status.label} • net attendu ${Money.formatEuros(Payouts.netExpectedCents(sale))}" +
                (waiting?.let { " • en attente depuis $it jour(s)" } ?: "") +
                listOfNotNull(
                    sale.deliveredAt?.let { "livrée le ${dateFormat.format(Date(it))}" },
                    sale.fundsReleasedAt?.let { "fonds libérés le ${dateFormat.format(Date(it))}" },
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
    onSave: (Long?, Long?, Long?) -> Unit,
) {
    val fmt = remember { SimpleDateFormat("dd/MM/yyyy", Locale.FRANCE).apply { isLenient = false } }
    fun textOf(ms: Long?) = ms?.let { fmt.format(Date(it)) } ?: ""
    var delivered by remember { mutableStateOf(textOf(sale.deliveredAt)) }
    var released by remember { mutableStateOf(textOf(sale.fundsReleasedAt)) }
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
                OutlinedTextField(paid, { paid = it }, label = { Text("Virement reçu sur le compte") },
                    placeholder = { Text("16/12/2026") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(onClick = {
                runCatching { Triple(parse(delivered), parse(released), parse(paid)) }
                    .onSuccess { (d, r, p) -> onSave(d, r, p) }
                    .onFailure { error = "Date invalide : utilise le format jour/mois/année, par exemple 16/12/2026, ou laisse vide." }
            }) { Text("Enregistrer") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } },
    )
}

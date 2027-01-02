@file:OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package fr.vintedassistant.mobile.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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
import android.net.Uri
import fr.vintedassistant.mobile.domain.Finance
import fr.vintedassistant.mobile.domain.FundsTracking as FT
import fr.vintedassistant.mobile.domain.Money
import fr.vintedassistant.mobile.domain.Sale
import fr.vintedassistant.mobile.domain.ShippingStatus
import fr.vintedassistant.mobile.domain.ShippingDeadline
import fr.vintedassistant.mobile.domain.PurchaseOrder
import fr.vintedassistant.mobile.domain.StockLedger
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import java.time.format.DateTimeFormatter
import fr.vintedassistant.mobile.ui.container
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import kotlinx.coroutines.launch
import fr.vintedassistant.mobile.ui.openFile
import fr.vintedassistant.mobile.ui.shareFiles
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/**
 * Filtres de l'écran Ventes (Coffre#33) : un par statut principal de la vente, puis retours, annulées, colis perdus et
 * ventes à corriger. « Livrées » ne s'affiche que demandé depuis Stock (« Terminées »).
 */
enum class SalesFilter(val label: String) {
    ALL("Toutes"), TO_SHIP("À expédier"), SHIPPED("En route"), FUNDS("Fonds en attente"), RECEIVED("Reçues"), REVIEW("À valider"),
    DELIVERED("Livrées"), RETURNS("Retours"), CANCELLED("Annulées"), LOST("Colis perdus"), FIX("À corriger"),
}

@Composable
fun SalesScreen(
    sales: List<Sale>?,
    contributionRateBp: Int,
    modifier: Modifier,
    onAttachLabel: (Long, Uri) -> Unit,
    orders: List<PurchaseOrder> = emptyList(),
    onAttachPurchase: (Long, Long) -> Unit = { _, _ -> },
    actions: SaleActions = SaleActions(),
    articles: List<fr.vintedassistant.mobile.domain.Article> = emptyList(),
    stock: fr.vintedassistant.mobile.domain.StockOverview? = null,
    /** Paires de ventes qui se ressemblent (contrôle de cohérence) : même vente enregistrée deux fois ? */
    duplicates: List<fr.vintedassistant.mobile.domain.Coherence.Issue> = emptyList(),
    message: String? = null,
    onDismissMessage: () -> Unit = {},
    /** Filtre demandé depuis une autre page (Stock : « En route vers l'acheteur »…). */
    requestedFilter: SalesFilter? = null,
    onFilterConsumed: () -> Unit = {},
    /** Paramètres du bénéfice net toutes charges (Coffre#25). */
    netParams: fr.vintedassistant.mobile.domain.NetMargin.Params = fr.vintedassistant.mobile.domain.NetMargin.Params(),
) {
    var attachFor by remember { mutableStateOf<Sale?>(null) }
    var platformFor by remember { mutableStateOf<Sale?>(null) }
    var fixFor by remember { mutableStateOf<Sale?>(null) }
    var duplicateFor by remember { mutableStateOf<fr.vintedassistant.mobile.domain.Coherence.Issue?>(null) }
    val platformScope = androidx.compose.runtime.rememberCoroutineScope()
    val platformContext = LocalContext.current
    val listingFlow = remember { platformContext.container().articleRepository.platformListings }
    val allListings = listingFlow.collectAsStateWithLifecycle(initialValue = emptyList()).value
    val byArticle = remember(articles) { articles.associateBy { it.id } }
    platformFor?.let { sale ->
        SalePlatformDialog(sale, onDismiss = { platformFor = null }) { platform, payment, packaging ->
            platformFor = null
            platformScope.launch { runCatching { platformContext.container().articleRepository.setSalePlatform(sale.id, platform, payment, packaging) } }
        }
    }
    attachFor?.let { sale ->
        AttachPurchaseDialog(sale, orders, onDismiss = { attachFor = null }) { itemId ->
            attachFor = null
            onAttachPurchase(sale.id, itemId)
        }
    }
    fixFor?.let { sale ->
        SaleFixDialog(sale, sale.articleId?.let(byArticle::get), stock, articles, actions, onDismiss = { fixFor = null })
    }
    duplicateFor?.let { issue ->
        DuplicateSaleDialog(issue, sales.orEmpty(), articles, stock, actions, onDismiss = { duplicateFor = null })
    }
    val context = LocalContext.current
    var filter by rememberSaveable { mutableStateOf(SalesFilter.ALL) }
    androidx.compose.runtime.LaunchedEffect(requestedFilter) {
        if (requestedFilter != null) { filter = requestedFilter; onFilterConsumed() }
    }
    // Rapprochement des virements à chaque arrivée sur l'écran et à chaque changement des ventes (Coffre#33).
    var funds by remember { mutableStateOf<fr.vintedassistant.mobile.data.FundsSync.State?>(null) }
    androidx.compose.runtime.LaunchedEffect(sales?.size, sales?.hashCode()) {
        if (sales != null) runCatching {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { fr.vintedassistant.mobile.data.FundsSync.readAndReconcile(context) }
        }.onSuccess { funds = it }
    }
    var expanded by rememberSaveable { mutableStateOf<Long?>(null) }
    var labelForSale by rememberSaveable { mutableStateOf<Long?>(null) }
    val pickLabel = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val saleId = labelForSale
        if (uri != null && saleId != null) onAttachLabel(saleId, uri)
        labelForSale = null
    }
    val dateFormat = remember { DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.FRANCE) }
    val shortDate = remember { java.text.SimpleDateFormat("d MMM", Locale.FRANCE) }

    // Onze listes filtrées et triées : calculées hors de la liste, pas à chaque défilement ni à chaque appui.
    val today = java.time.LocalDate.now()
    val prepared = remember(sales, funds, duplicates, today) {
        val all = sales ?: return@remember null
        val now = System.currentTimeMillis()
    val dupOf = duplicates.flatMap { i -> listOfNotNull(i.otherId, i.pairId).map { it to i } }.toMap()
    val orphans = all.filter { it.counted && it.articleId == null }
    val inReview = funds?.reviews.orEmpty().filter { it.issue != FT.Issue.LEFT_PENDING && it.issue != FT.Issue.HISTORY }
        .flatMap { it.proposal + it.alternatives.flatten() }.toSet()
    val status = all.associate { it.id to FT.mainStatus(FT.fromSale(it), it.id in inReview) }
    val lists = mapOf(
        SalesFilter.ALL to all.filter { it.counted },
        SalesFilter.TO_SHIP to all.filter { it.shippingStatus == ShippingStatus.TO_SHIP }
            .sortedBy { ShippingDeadline.due(it, now)?.lastDay?.toEpochDay() ?: Long.MAX_VALUE },
        SalesFilter.SHIPPED to all.filter { it.onTheWay },
        // Fonds en attente : livrées, argent pas encore arrivé ; plus anciennes d'abord.
        SalesFilter.FUNDS to all.filter { status[it.id] == FT.MainStatus.FUNDS_PENDING }.sortedBy { it.soldAt },
        SalesFilter.RECEIVED to all.filter { status[it.id] == FT.MainStatus.RECEIVED },
        SalesFilter.REVIEW to all.filter { status[it.id] == FT.MainStatus.REVIEW },
        SalesFilter.DELIVERED to all.filter { it.counted && (it.shippingStatus == ShippingStatus.DELIVERED || (it.shippingStatus == ShippingStatus.SHIPPED && !it.onTheWay)) },
        SalesFilter.RETURNS to all.filter { it.inReturn },
        SalesFilter.CANCELLED to all.filter { it.shippingStatus == ShippingStatus.CANCELLED },
        SalesFilter.LOST to all.filter { it.shippingStatus == ShippingStatus.LOST },
        SalesFilter.FIX to all.filter { it in orphans || it.id in dupOf },
    )
        PreparedSales(lists, dupOf, orphans.toSet(), status)
    }

    LazyColumn(modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        message?.let { msg -> item { Column(Modifier.padding(top = 8.dp)) { fr.vintedassistant.mobile.ui.MessageCard(msg, onDismissMessage) } } }
        if (sales == null) {
            item { CircularProgressIndicator(Modifier.padding(16.dp)) }
            return@LazyColumn
        }
        val now = System.currentTimeMillis()
        val lists = prepared?.lists.orEmpty()
        val dupOf = prepared?.dupOf.orEmpty()
        val orphans = prepared?.orphans.orEmpty()
        val status = prepared?.status.orEmpty()
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 8.dp)) {
                SalesFilter.entries.forEach { f ->
                    val n = lists[f].orEmpty().size
                    val visible = if (f == SalesFilter.DELIVERED) f == filter
                        else n > 0 || f == SalesFilter.ALL || f == SalesFilter.TO_SHIP || f == filter ||
                            (f == SalesFilter.REVIEW && funds?.reviews.orEmpty().isNotEmpty())
                    if (visible) item {
                        FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text("${f.label} ($n)") })
                    }
                }
            }
        }
        val toShip = lists[SalesFilter.TO_SHIP].orEmpty()
        val labels = toShip.mapNotNull { it.labelPath }
        if (labels.isNotEmpty() && (filter == SalesFilter.ALL || filter == SalesFilter.TO_SHIP)) {
            item {
                OutlinedButton(
                    onClick = {
                        val store = context.container().labelStore
                        val pdf = labels.all { store.mimeType(it) == "application/pdf" }
                        shareFiles(
                            context,
                            labels.map { store.shareUri(it) },
                            if (pdf) "application/pdf" else "*/*",
                            "Imprimer ou envoyer les bordereaux…",
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Partager les ${labels.size} bordereau(x) à expédier") }
            }
        }
        val hint = when (filter) {
            SalesFilter.SHIPPED -> "Colis déposés, pas encore livrés. Sans nouvelle ${fr.vintedassistant.mobile.domain.SaleRules.PRESUMED_DELIVERED_DAYS} jours après le dépôt, " +
                "la vente passe « Livrée » d'office ; un colis qui n'est jamais arrivé se signale avec « Corriger », « Colis perdu »."
            SalesFilter.RETURNS -> "Retours en cours : litige cliente ou colis non récupéré. La vente compte toujours ; " +
                "à réception constatée, « Corriger » puis « Retour reçu » l'annule, la rembourse et remet la pièce en stock."
            SalesFilter.CANCELLED -> "Ventes annulées ou articles retournés : elles ne comptent pas, leur pièce est revenue en stock."
            SalesFilter.LOST -> "Colis perdus : la pièce ne revient pas ; chaque vente compte pour ce que tu as touché."
            SalesFilter.FUNDS -> "Ventes livrées dont l'argent n'est pas encore arrivé sur ton compte. Les virements lus par " +
                "MoneyPilot les passent « Reçue » d'office quand l'appariement est sûr ; sinon ils attendent dans « À valider »."
            SalesFilter.REVIEW -> "Virements qu'Étal n'a pas appariés sans doute. Rien n'est marqué reçu sans ta décision."
            SalesFilter.FIX -> "Ventes sans fiche (coût inconnu) et ventes qui ressemblent à une même vente enregistrée deux fois."
            SalesFilter.ALL -> lists[SalesFilter.CANCELLED].orEmpty().size.takeIf { it > 0 }?.let { "$it vente(s) annulée(s), à part et hors total." }
            else -> null
        }
        if (filter == SalesFilter.ALL && sales.any { it.counted }) item { NetMarginPeriodCard(sales, netParams, now) }
        hint?.let { item { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
        if (filter in setOf(SalesFilter.ALL, SalesFilter.FUNDS, SalesFilter.RECEIVED) && sales.any { it.counted }) item {
            FundsBanner(funds, sales, onReview = { filter = SalesFilter.REVIEW })
        }
        if (filter == SalesFilter.REVIEW) item { FundsReviewSection(funds, sales, onState = { funds = it }) }
        val shown = lists[filter].orEmpty()
        if (shown.isEmpty()) {
            item {
                if (sales.isEmpty()) fr.vintedassistant.mobile.ui.EmptyState(
                    fr.vintedassistant.mobile.R.drawable.illu_parcel, "Pas encore de vente",
                    "Ouvre une fiche et appuie sur « Marquer comme vendu », ou laisse Étal lire les notifications des plateformes.",
                ) else fr.vintedassistant.mobile.ui.EmptyState(fr.vintedassistant.mobile.R.drawable.illu_parcel, "Rien ici",
                    when (filter) {
                        SalesFilter.TO_SHIP -> "Tous les colis sont partis."
                        SalesFilter.FUNDS -> "Aucun fonds en attente."
                        SalesFilter.REVIEW -> "Aucune vente en attente de décision."
                        else -> "Aucune vente dans cette liste."
                    })
            }
        }
        items(shown, key = { it.id }) { sale ->
            val article = sale.articleId?.let(byArticle::get)
            CompactSaleRow(
                sale = sale,
                status = status[sale.id] ?: FT.MainStatus.TO_SHIP,
                date = if (sale.dateKnown) shortDate.format(Date(sale.soldAt)) else "date ?",
                // Fonds et À valider : le virement attendu, le même montant que sur les cartes de virement.
                netCents = if (filter == SalesFilter.FUNDS || filter == SalesFilter.REVIEW || filter == SalesFilter.RECEIVED)
                    fr.vintedassistant.mobile.domain.Payouts.netExpectedCents(sale) else Finance.netCents(sale, contributionRateBp),
                flagged = sale in orphans || sale.id in dupOf,
                open = expanded == sale.id,
                onClick = { expanded = if (expanded == sale.id) null else sale.id },
            )
            if (expanded == sale.id) SaleCard(
                sale = sale,
                netCents = Finance.netCents(sale, contributionRateBp),
                netMargin = if (sale.counted) fr.vintedassistant.mobile.domain.NetMargin.ofSale(sale, netParams) else null,
                missing = fr.vintedassistant.mobile.domain.MarginFacts.ofSale(sale, fr.vintedassistant.mobile.domain.MarginFacts.paidPackagingFrom(sales)),
                date = if (sale.dateKnown) dateFormat.format(Date(sale.soldAt)) else "Date inconnue (import Vinted)",
                due = if (sale.onVinted) ShippingDeadline.due(sale, now) else null,
                onStatus = { actions.status(sale.id, it) },
                onFix = { fixFor = sale },
                onPlatform = { platformFor = sale },
                state = saleStateText(sale, article),
                duplicate = dupOf[sale.id]?.let { issue ->
                    val other = sales.firstOrNull { it.id == (if (issue.otherId == sale.id) issue.pairId else issue.otherId) }
                    "Même vente en double ? « ${other?.title?.take(40).orEmpty()} » est aussi vendue à ${sale.buyer.trim()} le même jour, au même prix ou presque."
                },
                onDuplicate = { dupOf[sale.id]?.let { duplicateFor = it } },
                stillOnline = if (sale.counted && sale.shippingStatus != ShippingStatus.LOST && sale.articleId != null)
                    fr.vintedassistant.mobile.domain.MultiListing.toRemove(allListings, sale.articleId, sale.platform).map { it.platform } else emptyList(),
                onRemoved = { p -> sale.articleId?.let { id -> platformScope.launch { runCatching { platformContext.container().articleRepository.removeFrom(id, p) } } } },
                onAddLabel = {
                    labelForSale = sale.id
                    pickLabel.launch(arrayOf("application/pdf", "image/jpeg", "image/png"))
                },
                onAttachPurchase = if (sale.counted && sale.articleId == null && orders.isNotEmpty()) ({ attachFor = sale }) else null,
                onOpenLabel = {
                    val store = context.container().labelStore
                    sale.labelPath?.let { openFile(context, store.shareUri(it), store.mimeType(it)) }
                },
            )
        }
        item { Text(" ", Modifier.padding(bottom = 24.dp)) }
    }
}

private fun inReviewCount(state: fr.vintedassistant.mobile.data.FundsSync.State?) =
    state?.reviews.orEmpty().let { r ->
        r.count { it.issue != FT.Issue.LEFT_PENDING && it.issue != FT.Issue.HISTORY } + if (r.any { it.issue == FT.Issue.HISTORY }) 1 else 0
    }

/** Ligne compacte (Coffre#33) : statut, titre sur une ligne, date, net. Un tap déplie la fiche vente complète. */
@Composable
private fun CompactSaleRow(sale: Sale, status: FT.MainStatus, date: String, netCents: Long, flagged: Boolean, open: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val (bg, fg) = when (status) {
        FT.MainStatus.TO_SHIP -> scheme.errorContainer to scheme.onErrorContainer
        FT.MainStatus.REVIEW -> scheme.tertiaryContainer to scheme.onTertiaryContainer
        FT.MainStatus.RECEIVED -> scheme.primaryContainer to scheme.onPrimaryContainer
        FT.MainStatus.CANCELLED -> scheme.surfaceVariant to scheme.onSurfaceVariant
        else -> scheme.secondaryContainer to scheme.onSecondaryContainer
    }
    androidx.compose.material3.Surface(
        onClick = onClick,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
        color = if (open) scheme.surfaceContainerHigh else scheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        androidx.compose.foundation.layout.Row(
            Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            androidx.compose.material3.Surface(color = bg, contentColor = fg, shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp)) {
                Text(status.label, style = MaterialTheme.typography.labelSmall, maxLines = 1,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(sale.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Text("$date • ${fr.vintedassistant.mobile.domain.SalePlatform.of(sale.platform).label}" + (if (flagged) " • à corriger" else ""),
                    style = MaterialTheme.typography.bodySmall, color = if (flagged) scheme.error else scheme.onSurfaceVariant, maxLines = 1)
            }
            Text(Money.formatEuros(netCents), style = MaterialTheme.typography.titleSmall, maxLines = 1)
        }
    }
}

@Composable
private fun SaleCard(
    sale: Sale,
    netCents: Long,
    netMargin: fr.vintedassistant.mobile.domain.NetMargin.Breakdown? = null,
    missing: List<String> = emptyList(),
    date: String,
    due: ShippingDeadline.Due?,
    onStatus: (ShippingStatus) -> Unit,
    onFix: () -> Unit,
    onAddLabel: () -> Unit,
    onOpenLabel: () -> Unit,
    onAttachPurchase: (() -> Unit)? = null,
    onPlatform: () -> Unit = {},
    state: String? = null,
    duplicate: String? = null,
    onDuplicate: () -> Unit = {},
    stillOnline: List<String> = emptyList(),
    onRemoved: (String) -> Unit = {},
) {
    val context = LocalContext.current
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(sale.title, style = MaterialTheme.typography.titleSmall)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                fr.vintedassistant.mobile.ui.PlatformBadge(sale.platform)
                Text(
                    "$date • ${Money.formatEuros(sale.salePriceCents)}" + if (sale.buyer.isNotBlank()) " • ${sale.buyer}" else "",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Text(
                if (sale.counted) "Bénéfice net : ${Money.formatEuros(netCents)}" + (if (sale.packagingCents > 0) " (emballage ${Money.formatEuros(sale.packagingCents)} compris)" else "")
                else "Vente annulée : non comptée",
                color = if (!sale.counted) MaterialTheme.colorScheme.outline
                else if (netCents >= 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )
            netMargin?.let { NetMarginLine(it, missing = missing) }
            if (sale.counted) SalePayoutLine(sale)
            state?.let {
                Text(it, style = MaterialTheme.typography.bodySmall,
                    color = if (sale.counted && sale.shippingStatus != ShippingStatus.LOST) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (sale.inReturn || sale.returnReceivedAt != null) {
                Text(
                    listOfNotNull(
                        fr.vintedassistant.mobile.domain.ReturnFlow.kindLabel(sale.returnKind).takeIf { it.isNotEmpty() },
                        sale.returnReason.takeIf { it.isNotBlank() },
                        sale.returnCondition.takeIf { it.isNotBlank() }?.let { "État constaté : $it" },
                    ).joinToString(" • "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                )
            }
            duplicate?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                OutlinedButton(onClick = onDuplicate, modifier = Modifier.fillMaxWidth()) { Text("Comparer les deux ventes") }
            }
            due?.let { d ->
                val day = d.lastDay.format(DUE_FORMAT)
                Text(
                    when {
                        d.late -> "Délai Vinted dépassé (dernier jour : $day). Dépose vite le colis ou préviens l'acheteur."
                        d.workingDaysLeft == 1 -> "À déposer au plus tard le $day, dernier jour."
                        else -> "À déposer au plus tard le $day (${d.workingDaysLeft} jours ouvrés)."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (d.urgent) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (onAttachPurchase != null) {
                Text(
                    "Vente sans fiche : coût d'achat inconnu. Indique la pièce sortie du stock (lot, pièce envoyée à la place d'une autre…).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                OutlinedButton(onClick = onAttachPurchase, modifier = Modifier.fillMaxWidth()) { Text("Rattacher à un achat") }
            }
            if (sale.notes.isNotBlank()) Text(sale.notes, style = MaterialTheme.typography.bodySmall)
            stillOnline.forEach { p ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val sp = fr.vintedassistant.mobile.domain.SalePlatform.of(p)
                    Text("Encore en ligne sur $p : " + fr.vintedassistant.mobile.domain.PlatformTally.withdraw(sp).tile, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { openSellerApp(context, p) }) { Text("Ouvrir") }
                    TextButton(onClick = { onRemoved(p) }) { Text(fr.vintedassistant.mobile.domain.PlatformTally.done(sp)) }
                }
            }
            when (sale.shippingStatus) {
                ShippingStatus.TO_SHIP -> Button(onClick = { onStatus(ShippingStatus.SHIPPED) }, modifier = Modifier.fillMaxWidth()) { Text("Colis déposé : expédiée") }
                ShippingStatus.SHIPPED -> OutlinedButton(onClick = { onStatus(ShippingStatus.DELIVERED) }, modifier = Modifier.fillMaxWidth()) { Text("Colis livré") }
                else -> Unit
            }
            TextButton(onClick = onPlatform) { Text("Plateforme : ${sale.platform} • ${sale.paymentLabel}") }
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                OutlinedButton(onClick = onFix) { Text("Corriger") }
                Text(sale.shippingStatus.label, Modifier.align(Alignment.CenterVertically), style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (sale.labelPath != null) {
                    TextButton(onClick = onOpenLabel) { Text("Voir le bordereau") }
                    if (sale.shippingStatus == ShippingStatus.TO_SHIP) TextButton(onClick = onAddLabel) { Text("Remplacer") }
                } else if (sale.shippingStatus == ShippingStatus.TO_SHIP) {
                    TextButton(onClick = onAddLabel) { Text("Ajouter le bordereau") }
                }
            }
        }
    }
}

private val DUE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.FRANCE)

@Composable
private fun AttachPurchaseDialog(sale: Sale, orders: List<PurchaseOrder>, onDismiss: () -> Unit, onPick: (Long) -> Unit) {
    var filter by remember { mutableStateOf("") }
    val dateFormat = remember { DateFormat.getDateInstance(DateFormat.SHORT, Locale.FRANCE) }
    val lots = remember(orders) {
        orders.filter { it.received }.flatMap { o -> o.items.filter { it.remaining > 0 }.map { o to it } }
    }
    val words = StockLedger.normalize(filter).split(' ').filter { it.isNotBlank() }
    val shown = lots
        .filter { (_, i) -> val n = StockLedger.normalize(i.name); words.all { n.contains(it) } }
        .sortedByDescending { (_, i) -> StockLedger.similarity(i.name, sale.title) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Quelle pièce est partie ?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Vente « ${sale.title.take(60)} » ${Money.formatEuros(sale.salePriceCents)}", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(value = filter, onValueChange = { filter = it }, label = { Text("Chercher (ex. ange)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    if (shown.isEmpty()) item { Text("Aucune pièce disponible.", style = MaterialTheme.typography.bodySmall) }
                    items(shown, key = { it.second.id }) { (o, i) ->
                        TextButton(onClick = { onPick(i.id) }, modifier = Modifier.fillMaxWidth()) {
                            fr.vintedassistant.mobile.ui.PhotoThumb(i.imageFile, size = 48.dp, modifier = Modifier.padding(end = 8.dp))
                            Text(
                                "${i.name.take(90)}\nCommande du ${dateFormat.format(Date(o.orderedAt))} • reste ${i.remaining} • coût ${Money.formatEuros(i.landedUnitCents)}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Annuler") } },
    )
}

/** Les listes prêtes à afficher, et les ventes qui ressemblent à un doublon. */
private class PreparedSales(
    val lists: Map<SalesFilter, List<Sale>>,
    val dupOf: Map<Long, fr.vintedassistant.mobile.domain.Coherence.Issue>,
    val orphans: Set<Sale>,
    val status: Map<Long, FT.MainStatus>,
)

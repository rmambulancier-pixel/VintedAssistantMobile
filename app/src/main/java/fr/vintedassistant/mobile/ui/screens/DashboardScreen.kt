package fr.vintedassistant.mobile.ui.screens

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import fr.vintedassistant.mobile.domain.Article
import fr.vintedassistant.mobile.domain.Charts
import fr.vintedassistant.mobile.domain.DashboardStats
import fr.vintedassistant.mobile.domain.DataAudit
import fr.vintedassistant.mobile.domain.EbayBulk
import fr.vintedassistant.mobile.domain.MultiListing
import fr.vintedassistant.mobile.domain.PlatformTally
import fr.vintedassistant.mobile.domain.Restock
import fr.vintedassistant.mobile.domain.Sale
import fr.vintedassistant.mobile.domain.SalePlatform
import fr.vintedassistant.mobile.domain.ShippingDeadline
import fr.vintedassistant.mobile.domain.ShippingStatus
import fr.vintedassistant.mobile.domain.StaleListings
import fr.vintedassistant.mobile.domain.StockBoard
import fr.vintedassistant.mobile.domain.StockOverview
import fr.vintedassistant.mobile.exchange.MoneyPilotExchange
import fr.vintedassistant.mobile.ui.MessageCard
import fr.vintedassistant.mobile.ui.container
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val FICHE_ID = Regex("#(\\d+)")

private val DUE_DAY = java.time.format.DateTimeFormatter.ofPattern("EEEE d MMMM", java.util.Locale.FRANCE)

/**
 * « À faire » de l'accueil : seulement ce qui demande une action, avec son nombre. Une ligne n'apparaît que si
 * elle compte quelque chose ; rien à faire : « Tout est à jour ».
 */
data class HomeTodo(
    /** Colis à préparer, dont [urgent] à déposer aujourd'hui ou au prochain jour ouvré, et [late] en retard. */
    val toShip: Int = 0,
    val urgent: Int = 0,
    val late: Int = 0,
    /** Dernier jour pour déposer le colis le plus pressé. */
    val firstDue: java.time.LocalDate? = null,
    /** Pièces reçues sans fiche, et brouillons pas encore publiés. */
    val toList: Int = 0,
    /** Pièces vendues encore en ligne sur une autre plateforme. */
    val removals: Int = 0,
    /** Annonces en ligne depuis longtemps sans vendre (toutes plateformes). */
    val stale: Int = 0,
    /** Points à vérifier : contrôle des données et cohérence du stock. */
    val checks: Int = 0,
    /** Écarts relevés par MoneyPilot (achats payés absents d'Étal, montants différents, échange coupé). */
    val bank: Int = 0,
    /** Virements reçus à rattacher à leurs ventes. */
    val funds: Int = 0,
    /** Publications Facebook ou Instagram dont l'annonce est partie ou a changé de prix. */
    val showcase: Int = 0,
) {
    val empty: Boolean get() = toShip + toList + removals + stale + checks + bank + funds + showcase == 0
}

private enum class HomeDialog { REMOVALS, SHOWCASE, STALE, CHECKS, BANK }

/**
 * Accueil : la salutation, le mois en un coup d'œil, ce qu'il y a à faire, l'évolution des ventes, le stock par
 * plateforme et les bijoux qui rapportent. Le détail de chaque point s'ouvre d'un appui.
 */
@Composable
fun DashboardScreen(
    stats: DashboardStats?,
    contributionRateBp: Int,
    message: String?,
    onDismissMessage: () -> Unit,
    modifier: Modifier,
    onOpenArticle: (Long) -> Unit,
    findings: List<DataAudit.Finding> = emptyList(),
    sales: List<Sale> = emptyList(),
    onOpenSales: () -> Unit = {},
    /** Ouvre Ventes sur « À valider ». */
    onOpenFunds: () -> Unit = {},
    onOpenRepublish: () -> Unit = {},
    restock: List<Restock.Advice> = emptyList(),
    onOpenPurchases: () -> Unit = {},
    monthlyGoalEuros: Int = 0,
    board: StockBoard? = null,
    stock: StockOverview? = null,
    onOpenStock: () -> Unit = {},
    /** Encadré d'une plateforme touché : comparaison de ses annonces (écran Stock). */
    onComparePlatform: (fr.vintedassistant.mobile.domain.SalePlatform) -> Unit = {},
    onOpenGrowth: () -> Unit = {},
    articles: List<Article> = emptyList(),
    /** Points du contrôle de cohérence (onglet Stock). */
    issues: Int = 0,
    /** Null : calculé ici à partir des données de l'appli (les captures d'écran le fournissent). */
    todo: HomeTodo? = null,
    now: Long = System.currentTimeMillis(),
    /** Contrôle des chiffres : fait dans l'appli, pas dans les captures d'écran. */
    checkFigures: Boolean = false,
) {
    val figures = rememberFigures(checkFigures, articles, sales, stock, contributionRateBp)
    var dialog by remember { mutableStateOf<HomeDialog?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    val actionable = remember(findings) { findings.filterNot { it.title.startsWith("Ventes sans date") } }
    val t = todo ?: rememberHomeTodo(articles, sales, actionable, issues, board, stats?.stagnant?.size ?: 0, now, refresh)
    val close: () -> Unit = { dialog = null; refresh += 1 }

    when (dialog) {
        HomeDialog.REMOVALS -> HomeDetailDialog("À retirer ailleurs", close) { RemovalsCard(onOpenArticle, framed = false) }
        HomeDialog.SHOWCASE -> HomeDetailDialog("Vitrine à corriger", close) { fr.vintedassistant.mobile.ui.editor.ShowcaseTodo() }
        HomeDialog.STALE -> HomeDetailDialog("Annonces qui stagnent", close) {
            StaleListingsCard(onOpenArticle, framed = false)
            val vinted = stats?.stagnant?.size ?: 0
            if (vinted > 0) {
                Text(
                    if (vinted > 1) "Vinted : $vinted annonces en ligne depuis longtemps, à republier ou à baisser."
                    else "Vinted : 1 annonce en ligne depuis longtemps, à republier ou à baisser.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedButton(onClick = { close(); onOpenRepublish() }, modifier = Modifier.fillMaxWidth()) { Text("Ouvrir Republier") }
            }
        }
        HomeDialog.CHECKS -> FindingsDialog(actionable, issues, onDismiss = close, onOpenArticle = { close(); onOpenArticle(it) },
            onOpenSales = { close(); onOpenSales() }, onOpenStock = { close(); onOpenStock() })
        HomeDialog.BANK -> HomeDetailDialog("Banque (MoneyPilot)", close) { MoneyPilotCard(sales, framed = false) }
        null -> Unit
    }

    LazyColumn(modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        message?.let { item { MessageCard(it, onDismissMessage) } }
        if (stats == null) {
            item { CircularProgressIndicator(Modifier.padding(16.dp)) }
            return@LazyColumn
        }
        item { fr.vintedassistant.mobile.ui.GreetingHeader(now, toShip = t.toShip) }
        item {
            TodoCard(
                t,
                onShip = onOpenSales,
                onList = onOpenStock,
                onRemovals = { dialog = HomeDialog.REMOVALS },
                onShowcase = { dialog = HomeDialog.SHOWCASE },
                onStale = { dialog = HomeDialog.STALE },
                onChecks = { if (actionable.isNotEmpty()) dialog = HomeDialog.CHECKS else onOpenStock() },
                onBank = { dialog = HomeDialog.BANK },
                onFunds = onOpenFunds,
            )
        }
        figures?.mismatches?.takeIf { it.isNotEmpty() }?.let { item { FiguresCard(it) } }
        item { HeroCard(stats, monthlyGoalEuros, sales, now, doubt = figures?.blocking.orEmpty().isNotEmpty()) }
        item {
            val daily = remember(sales, now / 3_600_000) { Charts.daily(sales, 30, now) }
            val monthly = remember(sales, contributionRateBp, now / 3_600_000) { Charts.monthly(sales, contributionRateBp, 6, now) }
            val prevWeek = remember(sales, now / 3_600_000) { Charts.daily(sales, 14, now).take(7).sumOf { it.revenueCents } }
            val prevMonth = remember(sales, now / 3_600_000) { Charts.daily(sales, 60, now).take(30).sumOf { it.revenueCents } }
            RevenueChart(daily, monthly, prevWeek, prevMonth)
        }
        if (board != null) {
            item {
                val live = LocalLiveListings.current
                val tallies = remember(articles, live) { PlatformTally.of(articles, live, always = fr.vintedassistant.mobile.domain.MultiListing.PLATFORMS) }
                HomeStockCard(board, figures?.takeIf { it.blocking.isEmpty() }?.upcomingCents, figures?.unpriced ?: 0, tallies, onOpenStock, onComparePlatform)
            }
        }
        item {
            val top = remember(sales, stock, contributionRateBp) { Charts.topProducts(stock, sales, contributionRateBp).take(3) }
            TopProductsCard(top, stats.totalNetCents, restock, onOpenPurchases)
        }
        item {
            Column(Modifier.fillMaxWidth().padding(bottom = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                TextButton(onClick = onOpenGrowth) { Text("Gagner plus : prix, rachats, relances") }
                Text(
                    "Étal ${appVersion(LocalContext.current)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** Les nombres de « À faire », lus dans les données de l'appli (annonces, rappels « plus tard », MoneyPilot). */
@Composable
private fun rememberHomeTodo(
    articles: List<Article>,
    sales: List<Sale>,
    findings: List<DataAudit.Finding>,
    issues: Int,
    board: StockBoard?,
    stagnantVinted: Int,
    now: Long,
    refresh: Int,
): HomeTodo {
    val context = LocalContext.current
    val c = remember { context.container() }
    val rows by remember { c.articleRepository.platformListings }.collectAsStateWithLifecycle(initialValue = emptyList())
    val removals = remember(articles, rows, refresh) {
        EbayBulk.removals(articles, MultiListing.withVinted(rows, articles), ebayAutomatic = c.ebay.vault.connected).size
    }
    val posts by c.showcase.posts.collectAsStateWithLifecycle()
    // Annonces pas encore lues : rien n'est signalé à tort à l'ouverture.
    val showcase = remember(articles, rows, posts) {
        if (rows.isEmpty() || articles.isEmpty()) 0
        else posts.count { fr.vintedassistant.mobile.domain.Showcase.stateOf(it, articles, rows) != fr.vintedassistant.mobile.domain.Showcase.State.OK }
    }
    val prefs = remember { snoozes(context) }
    val stale = remember(articles, rows, now / 3_600_000, refresh) {
        val freeShip = c.ebay.vault.freeShippingCents
        StaleListings.find(articles, rows, now, extraCost = { if (it == SalePlatform.EBAY) freeShip else 0L }) { l ->
            maxOf(l.publishedAt, prefs.getLong(StaleListings.markKey(l), 0))
        }.size
    }
    val orders by remember { c.purchaseRepository.orders }.collectAsStateWithLifecycle(initialValue = emptyList())
    val supplies by remember { c.supplies.items }.collectAsStateWithLifecycle(initialValue = emptyList())
    var bank by remember { mutableIntStateOf(0) }
    val notStock by c.bankChoices.notStock.collectAsStateWithLifecycle()
    var funds by remember { mutableIntStateOf(0) }
    LaunchedEffect(sales.size, orders.size, supplies.size, refresh, notStock) {
        bank = withContext(Dispatchers.IO) {
            runCatching {
                val state = fr.vintedassistant.mobile.data.FundsSync.readAndReconcile(context)
                funds = state.reviews.count { it.issue != fr.vintedassistant.mobile.domain.FundsTracking.Issue.LEFT_PENDING }
                val l = state.lecture
                when {
                    l.etat == "absent" -> 0
                    l.banque == null -> 1
                    else -> MoneyPilotExchange.bilan(l.banque, sales, orders, supplies, java.time.LocalDate.now()).without(notStock).let { it.sansCommande.size + it.notables.size }
                }
            }.getOrDefault(0)
        }
    }
    val dues = remember(sales, now / 60_000) { sales.mapNotNull { ShippingDeadline.due(it, now) } }
    return HomeTodo(
        toShip = sales.count { it.shippingStatus == ShippingStatus.TO_SHIP },
        urgent = dues.count { it.urgent },
        late = dues.count { it.late },
        firstDue = dues.minOfOrNull { it.lastDay },
        toList = board?.toPutOnline ?: 0,
        removals = removals,
        stale = stale + stagnantVinted,
        checks = findings.sumOf { it.lines.size } + issues,
        bank = bank,
        funds = funds,
        showcase = showcase,
    )
}

/** Carte « À faire » : une ligne par sujet, avec son nombre ; un appui ouvre le détail ou l'écran concerné. */
@Composable
private fun TodoCard(
    t: HomeTodo,
    onShip: () -> Unit,
    onList: () -> Unit,
    onRemovals: () -> Unit,
    onShowcase: () -> Unit,
    onStale: () -> Unit,
    onChecks: () -> Unit,
    onBank: () -> Unit,
    onFunds: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    ElevatedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
        Column(Modifier.padding(vertical = 8.dp)) {
            Text("À faire", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp))
            if (t.empty) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = scheme.primary, modifier = Modifier.size(32.dp))
                    Column {
                        Text("Tout est à jour", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        Text("Aucun colis en attente, rien à retirer ni à vérifier.", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                    }
                }
                return@Column
            }
            data class Item(val count: Int, val title: String, val detail: String, val color: Color, val onClick: () -> Unit)
            val items = listOfNotNull(
                Item(
                    t.toShip, "Colis à préparer",
                    when {
                        t.late > 0 -> "dont ${t.late} en retard : à déposer au plus vite"
                        t.urgent > 0 -> "dont ${t.urgent} à déposer aujourd'hui ou au prochain jour ouvré"
                        else -> t.firstDue?.let { "dans les délais, premier dépôt au plus tard ${it.format(DUE_DAY)}" } ?: "dans les délais"
                    },
                    if (t.late > 0 || t.urgent > 0) scheme.error else scheme.secondary, onShip,
                ).takeIf { t.toShip > 0 },
                Item(t.funds, "Virements à valider", "reçus, à rattacher à leurs ventes", scheme.primary, onFunds).takeIf { t.funds > 0 },
                Item(t.removals, "À retirer ailleurs", "vendues, encore en ligne sur une autre plateforme", scheme.error, onRemovals).takeIf { t.removals > 0 },
                Item(t.showcase, "Vitrine à corriger", "Facebook ou Instagram : annonce partie ou prix changé", scheme.error, onShowcase).takeIf { t.showcase > 0 },
                Item(t.toList, "À mettre en vente", "reçues ou en brouillon, pas encore en ligne", scheme.primary, onList).takeIf { t.toList > 0 },
                Item(t.stale, "Annonces qui stagnent", "en ligne depuis longtemps sans vendre", scheme.tertiary, onStale).takeIf { t.stale > 0 },
                Item(t.checks, "Points à vérifier", "doublons, liens, ventes à rattacher", scheme.tertiary, onChecks).takeIf { t.checks > 0 },
                Item(t.bank, "Banque", "écart entre MoneyPilot et Étal", scheme.primary, onBank).takeIf { t.bank > 0 },
            )
            items.forEachIndexed { i, it ->
                if (i > 0) HorizontalDivider(Modifier.padding(start = 70.dp, end = 16.dp), color = scheme.outlineVariant.copy(alpha = 0.5f))
                TodoRow(it.count, it.title, it.detail, it.color, it.onClick)
            }
        }
    }
}

@Composable
private fun TodoRow(count: Int, title: String, detail: String, color: Color, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(color.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
            Text("$count", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = color)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Détail d'une ligne de « À faire » : feuille qui monte du bas, à portée du pouce, et se ferme en la tirant. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeDetailDialog(title: String, onDismiss: () -> Unit, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
            content()
            TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text("Fermer") }
        }
    }
}

/** Points à vérifier du contrôle des données, chacun avec son détail et sa correction quand elle existe. */
@Composable
private fun FindingsDialog(
    findings: List<DataAudit.Finding>,
    issues: Int,
    onDismiss: () -> Unit,
    onOpenArticle: (Long) -> Unit,
    onOpenSales: () -> Unit,
    onOpenStock: () -> Unit,
) {
    var open by remember { mutableStateOf(findings.singleOrNull()?.title) }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    HomeDetailDialog("Points à vérifier", onDismiss) {
        findings.forEach { f ->
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
            Text(
                "${f.title} : ${f.lines.size}",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.fillMaxWidth().clickable { open = if (open == f.title) null else f.title }.padding(vertical = 6.dp),
            )
            if (open != f.title) {
                Text("Touche pour voir le détail.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                return@forEach
            }
            f.lines.take(30).forEach { line ->
                val id = FICHE_ID.find(line)?.groupValues?.get(1)?.toLongOrNull()
                if (id != null) TextButton(onClick = { onOpenArticle(id) }) { Text(line, style = MaterialTheme.typography.bodySmall) }
                else Text(line, style = MaterialTheme.typography.bodySmall)
            }
            if (f.lines.size > 30) Text("… et ${f.lines.size - 30} autre(s).", style = MaterialTheme.typography.bodySmall)
            if (f.title == DataAudit.ONLINE_UNKNOWN) {
                // Annonces publiées depuis l'appli de la plateforme : les relier en une fois.
                val ids = f.lines.mapNotNull { FICHE_ID.find(it)?.groupValues?.get(1)?.toLongOrNull() }
                OutlinedButton(onClick = {
                    scope.launch { ids.forEach { id -> runCatching { ctx.container().articleRepository.syncListing(id, "Leboncoin", "", null) } } }
                }, modifier = Modifier.fillMaxWidth()) { Text("Toutes en vente sur Leboncoin") }
                Text("Sinon, ouvre chaque fiche : « Mise en vente », la plateforme, puis « C'est publié ».", style = MaterialTheme.typography.labelSmall)
            }
            if (f.title == DataAudit.SHARED_VINTED) {
                OutlinedButton(onClick = {
                    scope.launch { runCatching { ctx.container().articleRepository.fixSharedVintedLinks() } }
                }, modifier = Modifier.fillMaxWidth()) { Text("Corriger : une seule fiche par annonce") }
                Text(
                    "La fiche vendue garde l'annonce (la vente vient d'elle). L'autre perd le lien Vinted et reste en vente sur ses autres plateformes.",
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            if (f.title == DataAudit.PLACEHOLDER) PlaceholderFix(f, onOpenArticle)
            if (f.title.startsWith("Ventes sans fiche")) {
                OutlinedButton(onClick = onOpenSales, modifier = Modifier.fillMaxWidth()) { Text("Corriger dans Ventes : « Rattacher à un achat »") }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
        var linkNote by remember { mutableStateOf<String?>(null) }
        var linkBusy by remember { mutableStateOf(false) }
        OutlinedButton(enabled = !linkBusy, onClick = {
            linkBusy = true
            scope.launch {
                linkNote = runCatching { ctx.container().linkAuditor.run().note }.getOrElse { "Vérification interrompue." }
                linkBusy = false
            }
        }, modifier = Modifier.fillMaxWidth()) { Text(if (linkBusy) "Vérification…" else "Vérifier les rattachements d'achat (IA)") }
        Text(
            linkNote ?: "Variantes d'un même produit (même nom chez le fournisseur) : la photo de chaque fiche est comparée à celles du fournisseur, et le rattachement est corrigé quand c'est net. Fait aussi chaque jour tout seul.",
            style = MaterialTheme.typography.labelSmall,
        )
        if (issues > 0) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
            OutlinedButton(onClick = onOpenStock, modifier = Modifier.fillMaxWidth()) {
                Text(if (issues > 1) "Voir les $issues points du stock" else "Voir le point du stock")
            }
        }
    }
}


/**
 * Fiche créée par l'import pour une annonce dont le titre n'a pas pu être lu, souvent la nouvelle annonce d'une fiche
 * remplie juste avant dans Vinted intégré : on propose de lui rendre l'annonce, puis de supprimer la fiche en trop.
 */
@Composable
private fun PlaceholderFix(f: DataAudit.Finding, onOpenArticle: (Long) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tick by remember { mutableStateOf(0) }
    var done by remember { mutableStateOf<String?>(null) }
    val repo = ctx.container().articleRepository
    val pairs by androidx.compose.runtime.produceState(emptyList<Triple<Long, Long, String>>(), f, tick) {
        val hints = ctx.container().incidents.fills(60L * 24 * 3600 * 1000)
        val all = repo.getAllArticles().associateBy { it.id }
        value = repo.vintedImports.placeholders(hints).mapNotNull { (p, t) -> t?.let { Triple(p, it, all[it]?.title.orEmpty()) } }
    }
    pairs.forEach { (p, t, title) ->
        Text(
            "#$p est très probablement l'annonce de la fiche #$t « ${title.take(50)} », remplie dans Vinted intégré au même prix.",
            style = MaterialTheme.typography.bodySmall,
        )
        Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                scope.launch {
                    done = if (repo.vintedImports.mergePlaceholder(p, t)) "Annonce rendue à #$t, fiche #$p supprimée." else "Fusion refusée : une des fiches a changé."
                    tick++
                }
            }) { Text("Rendre l'annonce à #$t") }
            TextButton(onClick = { onOpenArticle(t) }) { Text("Voir #$t") }
        }
    }
    Text(
        if (pairs.isEmpty()) "Ouvre la fiche pour la compléter, ou rattache-la à son achat dans Stock."
        else "La fiche en trop n'a ni achat, ni vente, ni coût : elle est supprimée, la fiche publiée garde son achat et prend l'annonce.",
        style = MaterialTheme.typography.labelSmall,
    )
    done?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary) }
}

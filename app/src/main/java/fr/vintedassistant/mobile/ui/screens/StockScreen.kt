@file:OptIn(ExperimentalMaterial3Api::class)

package fr.vintedassistant.mobile.ui.screens

import androidx.compose.foundation.layout.width
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.material.icons.filled.Share

import fr.vintedassistant.mobile.ui.container
import androidx.compose.material3.HorizontalDivider
import fr.vintedassistant.mobile.domain.Sale
import fr.vintedassistant.mobile.domain.StockBoard
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import fr.vintedassistant.mobile.domain.Article
import fr.vintedassistant.mobile.domain.ArticleStatus
import fr.vintedassistant.mobile.domain.Money
import fr.vintedassistant.mobile.domain.StockLedger
import fr.vintedassistant.mobile.domain.StockLot
import fr.vintedassistant.mobile.domain.StockOverview
import fr.vintedassistant.mobile.domain.StockProduct
import fr.vintedassistant.mobile.ui.MessageCard
import fr.vintedassistant.mobile.ui.PhotoThumb
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** Vues du stock. « Pas encore en vente » compte des pièces achetées ; les autres, des fiches. */
private enum class StockView(val label: String) {
    NOT_LISTED("Pas encore en vente"),
    MODELS("Par modèle"),
    ONLINE("En ligne"),
    DRAFT("Brouillons"),
    RESERVED("Réservés acheteur"),
    SOLD("Vendus"),
    NO_PURCHASE("Sans achat"),
    ALL("Tous"),
}

private fun StockView.accepts(a: Article, stock: StockOverview?): Boolean = when (this) {
    StockView.NOT_LISTED, StockView.MODELS -> false
    StockView.ONLINE -> a.status == ArticleStatus.ONLINE
    StockView.DRAFT -> a.status == ArticleStatus.DRAFT
    StockView.RESERVED -> a.status == ArticleStatus.RESERVED
    StockView.SOLD -> a.status == ArticleStatus.SOLD
    StockView.NO_PURCHASE -> stock?.unlinked?.any { it.id == a.id } ?: (a.purchaseItemId == null)
    StockView.ALL -> true
}

/** Actions de l'écran Stock, regroupées pour garder un appel lisible. */
class StockActions(
    val openArticle: (Long) -> Unit,
    val openPurchases: () -> Unit,
    val openVinted: () -> Unit,
    /** « Opla intégré » : annonces préparées pour l'appli Opla, publiées par l'utilisateur. */
    val openOpla: () -> Unit = {},
    /** Depop intégré : le site Depop dans Étal. */
    val openDepop: () -> Unit = {},
    /** « Préparation en lot » : tableau des fiches, CSV, paquets de publication. */
    val openBatch: () -> Unit = {},
    /** « Optimiseur » : titres, prix, descriptions par plateforme, cohérence des photos. */
    val openOptimizer: () -> Unit = {},
    val openPlanning: () -> Unit = {},
    val openCatalog: () -> Unit = {},
    val openMacros: () -> Unit = {},
    /** Tout le stock publiable sur eBay, en une fois. */
    val openEbayBulk: () -> Unit = {},
    /** Copie de la fiche [templateId], rattachée au lot [itemId] s'il est donné. */
    val relaunch: (templateId: Long, itemId: Long?) -> Unit,
    val draftFromPurchase: (itemId: Long) -> Unit,
    val link: (article: Article, lot: StockLot) -> Unit,
    /** La pièce du lot est déjà prise par [holder] : la fiche la récupère ; [holder] est supprimée ou détachée. */
    val takeOver: (article: Article, lot: StockLot, holder: Article, deleteHolder: Boolean) -> Unit = { _, _, _, _ -> },
    /** Vente en double à supprimer (contrôle de cohérence). */
    val deleteSale: (saleId: Long) -> Unit = {},
    /** Échange des lignes d'achat de deux fiches (coloris inversés). */
    val swap: (a: Article, b: Article) -> Unit = { _, _ -> },
    /** Point du contrôle jugé correct par l'utilisateur : il ne revient plus. */
    val ignoreIssue: (key: String) -> Unit = {},
    /** La commande [orderId] est arrivée : ses pièces deviennent vendables. */
    val markReceived: (orderId: Long) -> Unit,
    /** Mise en vente express de toutes les pièces reçues sans fiche. */
    val expressAll: () -> Unit = {},
    /** Inventaire : compter ce qu'on a en main et corriger les écarts. */
    val inventory: () -> Unit = {},
    /** Registre du stock : tous les bijoux, bilan et points à corriger. */
    val register: () -> Unit = {},
    /** Fiche stock d'un bijou (clé du produit). */
    val openSheet: (String) -> Unit = {},
    /** Pièces sans fiche d'un bijou déjà sur eBay : une fiche par pièce, ajoutées à l'annonce [sku]. */
    val addToEbay: (templateId: Long, itemIds: List<Long>, sku: String) -> Unit = { _, _, _ -> },
    /** Corrections de vente (vente en double…), les mêmes que sur l'écran Ventes. */
    val saleActions: SaleActions = SaleActions(),
    /** Ouvre l'écran Ventes sur une liste (colis à préparer, en route, perdus…). */
    val openSales: (SalesFilter) -> Unit = {},
    /** Annonce absente de la plateforme : elle sort des annonces en ligne d'Étal (les fiches restent). */
    val listingGone: (articleIds: List<Long>, platform: String) -> Unit = { _, _ -> },
    /** Relecture des annonces eBay (null : eBay non connecté). Rend le compte rendu et le détail par annonce. */
    val checkEbay: ((onResult: (String, List<fr.vintedassistant.mobile.domain.EbayCheck.Review>) -> Unit) -> Unit)? = null,
    /** Quantité eBay remontée au nombre de pièces d'Étal. */
    val alignEbay: (offerId: String, onResult: (String, List<fr.vintedassistant.mobile.domain.EbayCheck.Review>) -> Unit) -> Unit = { _, _ -> },
    /** Dernier contrôle eBay connu. */
    val ebayReview: () -> List<fr.vintedassistant.mobile.domain.EbayCheck.Review> = { emptyList() },
    /** Regroupement validé (issue #5, étape 3) : modèle [existingId] complété, ou nouveau modèle, et exemplaires rattachés. */
    val validateModel: (existingId: Long?, title: String, referencePriceCents: Long?, groupKey: String, articleIds: List<Long>) -> Unit =
        { _, _, _, _, _ -> },
)

@Composable
fun StockScreen(
    articles: List<Article>?,
    stock: StockOverview?,
    message: String?,
    onDismissMessage: () -> Unit,
    modifier: Modifier,
    actions: StockActions,
    sales: List<Sale> = emptyList(),
    issues: List<fr.vintedassistant.mobile.domain.Coherence.Issue> = emptyList(),
    parents: List<fr.vintedassistant.mobile.domain.ParentModel> = emptyList(),
    markups: Map<fr.vintedassistant.mobile.domain.SalePlatform, Int> = emptyMap(),
    /** Comparaison demandée depuis l'Accueil (encadré d'une plateforme) ; [onCompareShown] la consomme. */
    compareRequest: fr.vintedassistant.mobile.domain.SalePlatform? = null,
    onCompareShown: () -> Unit = {},
) {
    var validating by remember { mutableStateOf<fr.vintedassistant.mobile.domain.ModelStock.Model?>(null) }
    validating?.let { m ->
        ValidateModelDialog(m, parents, LocalLiveListings.current, onDismiss = { validating = null }) { existing, title, ref, ids ->
            validating = null
            actions.validateModel(existing, title, ref, m.key, ids)
        }
    }
    var view by rememberSaveable { mutableStateOf(StockView.ONLINE) }
    var confirmSale by remember { mutableStateOf<fr.vintedassistant.mobile.domain.Coherence.Issue?>(null) }
    var mixedLot by remember { mutableStateOf<fr.vintedassistant.mobile.domain.Coherence.Issue?>(null) }
    var fixVariant by remember { mutableStateOf<fr.vintedassistant.mobile.domain.Coherence.Issue?>(null) }
    var modelFilter by remember { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var linkProduct by remember { mutableStateOf<StockProduct?>(null) }
    var linkArticle by remember { mutableStateOf<Article?>(null) }
    var takeOver by remember { mutableStateOf<Triple<Article, StockLot, Article>?>(null) }
    var copyFor by remember { mutableStateOf<StockProduct?>(null) }
    var blindRelaunch by remember { mutableStateOf<Article?>(null) }
    var comparePlatform by remember { mutableStateOf<fr.vintedassistant.mobile.domain.SalePlatform?>(null) }
    androidx.compose.runtime.LaunchedEffect(compareRequest) {
        if (compareRequest != null) { comparePlatform = compareRequest; onCompareShown() }
    }
    val dateFormat = remember { DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.FRANCE) }

    comparePlatform?.let { p ->
        val restocking = remember(stock) { stock?.products.orEmpty().filter { it.inTransit > 0 }.flatMap { pr -> pr.articles.map { it.id } }.toSet() }
        PlatformCompareDialog(p, articles.orEmpty(), actions, onDismiss = { comparePlatform = null }, restocking = restocking)
    }

    linkProduct?.let { product ->
        ArticlePickerDialog(
            product = product,
            candidates = stock?.unlinked.orEmpty(),
            onDismiss = { linkProduct = null },
            onPick = { a -> linkProduct = null; product.nextLot?.let { actions.link(a, it) } },
        )
    }
    copyFor?.let { product ->
        TemplatePickerDialog(
            product = product,
            articles = articles.orEmpty(),
            stock = stock,
            onDismiss = { copyFor = null },
            onPick = { a -> copyFor = null; product.nextLot?.let { actions.relaunch(a.id, it.itemId) } },
        )
    }
    linkArticle?.let { article ->
        LotPickerDialog(
            article = article,
            products = stock?.products.orEmpty(),
            dateFormat = dateFormat,
            model = modelFilter,
            onDismiss = { linkArticle = null; modelFilter = null },
            onPick = { lot -> linkArticle = null; modelFilter = null; actions.link(article, lot) },
            onTakeOver = { lot, holder -> linkArticle = null; modelFilter = null; takeOver = Triple(article, lot, holder) },
        )
    }
    takeOver?.let { (article, lot, holder) ->
        // Brouillon sans annonce ni vente : sans doute un doublon, on propose de le supprimer.
        val plainDraft = holder.status == fr.vintedassistant.mobile.domain.ArticleStatus.DRAFT && holder.vintedUrl.isBlank() &&
            sales.none { it.articleId == holder.id }
        AlertDialog(
            onDismissRequest = { takeOver = null },
            title = { Text("Récupérer cette pièce ?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("La pièce est rattachée à « ${holder.title} » (${holder.status.display.lowercase()}).", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        if (plainDraft) "Ce brouillon n'a ni annonce ni vente : c'est sans doute un doublon de « ${article.title.take(60)} »."
                        else "Cette fiche a une annonce ou une vente : elle passera dans « Sans achat », à rattacher ailleurs.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (plainDraft) {
                        Button(onClick = { takeOver = null; actions.takeOver(article, lot, holder, true) }, modifier = Modifier.fillMaxWidth()) {
                            Text("Récupérer et supprimer le brouillon")
                        }
                    }
                    if (article.purchaseItemId != null) {
                        // Coloris inversés entre deux fiches : chacune prend la ligne de l'autre.
                        Button(onClick = { takeOver = null; actions.swap(article, holder) }, modifier = Modifier.fillMaxWidth()) {
                            Text("Échanger les deux lignes")
                        }
                        Text(
                            "« ${holder.title.take(40)} » prendra la ligne actuelle de « ${article.title.take(40)} ».",
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                    OutlinedButton(onClick = { takeOver = null; actions.takeOver(article, lot, holder, false) }, modifier = Modifier.fillMaxWidth()) {
                        Text(if (plainDraft) "Récupérer, garder le brouillon sans achat" else "Récupérer la pièce")
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { takeOver = null }) { Text("Annuler") } },
        )
    }
    blindRelaunch?.let { a ->
        AlertDialog(
            onDismissRequest = { blindRelaunch = null },
            title = { Text("Aucun achat rattaché") },
            text = {
                Text(
                    "Cette fiche n'est rattachée à aucun achat : impossible de vérifier qu'il te reste ce bijou. " +
                        "Le mieux est de la rattacher d'abord à son achat (bouton « Rattacher un achat »). " +
                        "Tu peux aussi créer la copie quand même : elle gardera le coût d'achat de l'ancienne fiche.",
                )
            },
            confirmButton = { TextButton(onClick = { blindRelaunch = null; actions.relaunch(a.id, null) }) { Text("Copier quand même") } },
            dismissButton = { TextButton(onClick = { blindRelaunch = null }) { Text("Annuler") } },
        )
    }

    var wording by remember { mutableStateOf<fr.vintedassistant.mobile.domain.Coherence.Issue?>(null) }
    wording?.let { issue ->
        AlertDialog(
            onDismissRequest = { wording = null },
            title = { Text("Mention à vérifier") },
            text = { Text(issue.text + "\n\nTant qu'elle n'est ni corrigée ni validée, cette annonce ne se republie pas depuis Étal.") },
            confirmButton = { TextButton(onClick = { wording = null; issue.articleId?.let(actions.openArticle) }) { Text("Corriger la fiche") } },
            dismissButton = { TextButton(onClick = { wording = null; actions.ignoreIssue(issue.key) }) { Text("J'ai la preuve, valider") } },
        )
    }
    fixVariant?.let { issue ->
        val a = articles.orEmpty().firstOrNull { it.id == issue.articleId }
        val lineName = stock?.products.orEmpty().firstOrNull { p -> p.lots.any { it.itemId == issue.itemId } }?.name.orEmpty()
        AlertDialog(
            onDismissRequest = { fixVariant = null },
            title = { Text("Quel est le bon coloris ?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Titre : « ${a?.title.orEmpty()} »", style = MaterialTheme.typography.bodySmall)
                    Text("Commande : « ${fr.vintedassistant.mobile.domain.Coherence.variantOf(lineName)} »", style = MaterialTheme.typography.bodySmall, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                    Text("Regarde le bijou (ou le code NH… sur son sachet), puis choisis :", style = MaterialTheme.typography.bodySmall)
                    Button(onClick = {
                        fixVariant = null
                        if (a != null) { modelFilter = fr.vintedassistant.mobile.domain.ExpressListing.modelName(lineName); linkArticle = a }
                    }, modifier = Modifier.fillMaxWidth()) { Text("Le titre est juste : choisir la bonne ligne") }
                    OutlinedButton(onClick = { fixVariant = null; a?.let { actions.openArticle(it.id) } }, modifier = Modifier.fillMaxWidth()) {
                        Text("La commande est juste : corriger le titre")
                    }
                    TextButton(onClick = { fixVariant = null; actions.ignoreIssue(issue.key) }, modifier = Modifier.fillMaxWidth()) {
                        Text("C'est bon comme ça, ne plus signaler")
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { fixVariant = null }) { Text("Annuler") } },
        )
    }
    confirmSale?.let { issue ->
        if (issue.pairId != null) {
            DuplicateSaleDialog(issue, sales, articles.orEmpty(), stock, actions.saleActions, onDismiss = { confirmSale = null })
        } else AlertDialog(
            onDismissRequest = { confirmSale = null },
            title = { Text("Supprimer la vente en double ?") },
            text = { Text(issue.text + "\n\nLa vente la plus ancienne est gardée ; celle créée à l'import est supprimée. Sa pièce revient en stock si aucune autre vente ne la tient.") },
            confirmButton = { TextButton(onClick = { issue.otherId?.let(actions.deleteSale); confirmSale = null }) { Text("Supprimer") } },
            dismissButton = { TextButton(onClick = { confirmSale = null }) { Text("Annuler") } },
        )
    }
    mixedLot?.let { issue ->
        MixedLotDialog(
            issue, articles.orEmpty(), stock,
            onSwap = { a, b -> actions.swap(a, b) },
            onLink = { a, lot -> actions.link(a, lot) },
            onOpen = { id -> actions.openArticle(id) },
            onIgnore = { actions.ignoreIssue(issue.key) },
            onDismiss = { mixedLot = null },
        )
    }

    // Une ligne du bilan touchée change la liste affichée, puis fait défiler jusqu'aux onglets de liste,
    // sans quoi le changement se fait hors de l'écran et rien ne semble se passer.
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val chipsState = androidx.compose.foundation.lazy.rememberLazyListState()
    var jump by remember { mutableStateOf(0) }
    // Bilan détaillé replié : la liste des bijoux est visible dès l'ouverture.
    var summaryOpen by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val chipsIndex = (if (message != null) 1 else 0) + (if (issues.isNotEmpty()) 1 else 0) + 4
    LaunchedEffect(jump) { if (jump > 0) listState.animateScrollToItem(chipsIndex) }
    LaunchedEffect(view) { chipsState.animateScrollToItem(StockView.entries.indexOf(view)) }
    val models = modelsOf(stock, articles, sales)
    LazyColumn(modifier.padding(horizontal = 16.dp), state = listState, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        message?.let { msg -> item { Column(Modifier.padding(top = 8.dp)) { MessageCard(msg, onDismissMessage) } } }
        if (issues.isNotEmpty()) {
            item {
                IssuesCard(issues, onFix = { issue ->
                    val byId = articles.orEmpty().associateBy { it.id }
                    when (issue.kind) {
                        fr.vintedassistant.mobile.domain.Coherence.Kind.DUPLICATE_PIECE -> {
                            val a = issue.articleId?.let(byId::get)
                            val holder = issue.otherId?.let(byId::get)
                            val lot = stock?.products.orEmpty().flatMap { it.lots }.firstOrNull { it.itemId == issue.itemId }
                            if (a != null && holder != null && lot != null) takeOver = Triple(a, lot, holder)
                        }
                        fr.vintedassistant.mobile.domain.Coherence.Kind.DUPLICATE_SALE -> confirmSale = issue
                        fr.vintedassistant.mobile.domain.Coherence.Kind.VARIANT_MISMATCH -> fixVariant = issue
                        fr.vintedassistant.mobile.domain.Coherence.Kind.MIXED_LOT -> mixedLot = issue
                        fr.vintedassistant.mobile.domain.Coherence.Kind.WORDING -> wording = issue
                    }
                })
            }
        }
        item {
            val notHere = rememberNotHere()
            val toFix = remember(stock, sales, notHere) {
                stock?.let { st -> fr.vintedassistant.mobile.domain.StockRegister.build(st, sales, notHere).count { it.issues.isNotEmpty() || !it.balanced } } ?: 0
            }
            Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LinkFixesCard()
                StockTools(actions, toFix)
                if (toFix > 0) {
                    androidx.compose.material3.Card(
                        onClick = actions.register,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("$toFix bijou(x) à corriger dans le registre", Modifier.padding(horizontal = 16.dp, vertical = 12.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        if (articles == null || stock == null) {
            item { CircularProgressIndicator() }
            return@LazyColumn
        }
        item {
            StockHeader(stock, sales, summaryOpen, onToggle = { summaryOpen = !summaryOpen }) {
                StockSummary(stock, articles, sales, onPick = { view = it; jump++ }, onSales = actions.openSales, onCompare = { comparePlatform = it })
            }
        }
        item {
            OutlinedTextField(
                value = query, onValueChange = { query = it },
                placeholder = { Text("Rechercher un bijou, une marque…") }, singleLine = true,
                leadingIcon = { androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Filled.Search, contentDescription = null) },
                trailingIcon = if (query.isEmpty()) null else ({
                    androidx.compose.material3.IconButton(onClick = { query = "" }) {
                        androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Filled.Clear, contentDescription = "Effacer")
                    }
                }),
                shape = androidx.compose.foundation.shape.RoundedCornerShape(28.dp),
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            )
        }
        item {
            LazyRow(state = chipsState, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(StockView.entries) { v ->
                    val count = when (v) {
                        StockView.NOT_LISTED -> stock.notListed
                        StockView.MODELS -> models.size
                        else -> articles.count { v.accepts(it, stock) }
                    }
                    FilterChip(selected = view == v, onClick = { view = v }, label = { Text("${v.label} ($count)") })
                }
            }
        }
        val q = StockLedger.normalize(query)
        fun matches(vararg texts: String) = q.isEmpty() || texts.any { StockLedger.normalize(it).contains(q) }

        if (view == StockView.MODELS) {
            val shown = models.filter { matches(it.title) }
            item {
                Text(
                    "${shown.size} modèle(s). En réserve : en main sans annonce. Couverture : jours de stock au rythme des " +
                        "${fr.vintedassistant.mobile.domain.ModelStock.WINDOW_DAYS} derniers jours.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            items(shown, key = { "m:" + it.key }) { m ->
                ModelCard(m, parents, markups, onOpen = { m.pieces.firstOrNull()?.let { actions.openArticle(it.id) } }, onValidate = { validating = m })
            }
        } else if (view == StockView.NOT_LISTED) {
            val waiting = fr.vintedassistant.mobile.domain.StockWhere.waiting(stock)
            if (stock.notListed > 0) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            "${stock.notListed} pièce(s) reçue(s) n'ont pas encore de fiche, donc aucune annonce. " +
                                "Valeur d'achat ${Money.formatEuros(stock.notListedValueCents)}.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        waiting.forEach { (title, n) -> Text("• $n × ${title.take(70)}", style = MaterialTheme.typography.bodySmall) }
                        Button(onClick = actions.expressAll, modifier = Modifier.fillMaxWidth()) {
                            Text("Créer les ${stock.notListed} fiches d'un coup")
                        }
                        Text(
                            "Une fiche par pièce, texte et prix repris de ta dernière fiche du même bijou (sinon rédigés pour toi). " +
                                "Ensuite : photos si besoin, puis eBay (ajout à l'annonce du bijou s'il y en a une) ou Vinted intégré.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            val shown = stock.products
                .filter { (it.notListed > 0 || it.inTransit > 0) && matches(it.name, it.template?.title.orEmpty()) }
                .sortedBy { if (it.notListed > 0) 0 else 1 }
            if (stock.inTransit > 0) {
                item {
                    Text(
                        "En réassort : ${stock.inTransit} pièce(s), ${Money.formatEuros(stock.inTransitValueCents)}, à mettre en vente à réception.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            if (shown.isEmpty()) {
                item {
                    Text(
                        if (stock.products.isEmpty()) "Aucun achat enregistré. Importe tes commandes depuis « Achats fournisseur »."
                        else "Tout ce que tu as acheté a déjà une fiche.",
                        Modifier.padding(vertical = 16.dp),
                    )
                }
            }
            items(shown, key = { it.key }) { product ->
                ProductCard(
                    product = product,
                    dateFormat = dateFormat,
                    onRelaunch = { t -> actions.relaunch(t.id, product.nextLot?.itemId) },
                    onDraft = { product.nextLot?.let { actions.draftFromPurchase(it.itemId) } },
                    onLink = { linkProduct = product },
                    onCopyFrom = { copyFor = product },
                    onOpen = actions.openArticle,
                    onReceived = actions.markReceived,
                    onSheet = { actions.openSheet(product.key) },
                    onAddToEbay = actions.addToEbay,
                )
            }
        } else {
            val shown = articles.filter { view.accepts(it, stock) && matches(it.title, it.brand, it.category, it.size) }
            val groups = groupArticles(shown, stock)
            item {
                Text(
                    "${shown.size} fiche(s)" + (if (groups.size < shown.size) " en ${groups.size} groupe(s) de même bijou et même prix" else "") +
                        " · coût ${Money.formatEuros(shown.sumOf { it.costCents })} · affiché ${Money.formatEuros(shown.sumOf { it.priceCents })}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            if (view == StockView.NO_PURCHASE && shown.isNotEmpty()) {
                item {
                    Text(
                        "Ces fiches ne sont rattachées à aucun achat : leur coût est saisi à la main ou inconnu. " +
                            "Rattache-les pour que le stock et les marges soient exacts.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            if (shown.isEmpty()) {
                item {
                    fr.vintedassistant.mobile.ui.EmptyState(
                        fr.vintedassistant.mobile.R.drawable.illu_stall,
                        if (articles.isEmpty()) "L'étal est vide" else "Aucune fiche dans cette vue",
                        if (articles.isEmpty()) "Appuie sur + pour créer la première fiche." else "Change de filtre pour voir les autres pièces.",
                    )
                }
            }
            items(groups, key = { "g:" + it.key }) { g ->
                val menu = PieceMenuActions(
                    open = { a -> actions.openArticle(a.id) },
                    sheet = { a -> stock.productOf(a)?.let { actions.openSheet(it.key) } },
                    link = { a -> linkArticle = a },
                    relaunch = { a ->
                        val product = stock.productOf(a)
                        val lot = product?.nextLot
                        if (product == null) blindRelaunch = a else if (lot != null) actions.relaunch(a.id, lot.itemId)
                    },
                )
                if (g.items.size == 1) {
                    val article = g.items.first()
                    val product = stock.productOf(article)
                    ArticleRow(
                        article,
                        meta = purchaseLine(article, product, dateFormat),
                        metaWarn = product == null,
                        trailing = { PieceMenu(article, product, menu) },
                        footer = if (article.status == ArticleStatus.SOLD && product != null) ({ SoldFooter(product) { menu.relaunch(article) } }) else null,
                        onClick = { actions.openArticle(article.id) },
                    )
                } else {
                    GroupCard(g.items, stock, dateFormat, menu)
                }
            }
        }
        item { Text(" ", Modifier.padding(bottom = 72.dp)) }
    }
}

/** Bilan pièce par pièce, en blocs qui ne se recouvrent pas : chez moi, en réassort, en route, terminées. */
@Composable
private fun StockSummary(
    stock: StockOverview,
    articles: List<Article>,
    sales: List<Sale>,
    onPick: (StockView) -> Unit = {},
    onSales: (SalesFilter) -> Unit = {},
    onCompare: (fr.vintedassistant.mobile.domain.SalePlatform) -> Unit = {},
) {
    val today = remember { java.time.LocalDate.now() }
    val board = remember(stock, sales) { StockBoard.build(stock, sales, today) }
    val orderDate = remember { DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.FRANCE) }
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (stock.bought == 0 && articles.isEmpty()) {
                Text("Mon stock", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Aucun achat enregistré : importe tes commandes fournisseur pour suivre aussi les bijoux pas encore mis en vente.",
                    style = MaterialTheme.typography.bodySmall,
                )
                return@Column
            }
            SummaryBlock(
                title = "Chez moi",
                total = board.inHand,
                detail = "valeur d'achat ${Money.formatEuros(board.inHandCostCents)}",
                accent = MaterialTheme.colorScheme.primary,
            ) {
                val live = LocalLiveListings.current
                val where = remember(articles, live) { fr.vintedassistant.mobile.domain.StockWhere.overall(articles, live) }
                val models = stock.products.count { it.notListed > 0 }
                SummaryLine(
                    "À mettre en vente", board.toList, highlight = true,
                    hint = if (board.toList > 0) "reçues, sans fiche ni annonce : $models bijou(x) différent(s)" else "reçues, sans fiche ni annonce",
                    onClick = { onPick(StockView.NOT_LISTED) },
                )
                SummaryLine("En préparation", board.drafts, hint = "brouillons pas encore publiés", onClick = { onPick(StockView.DRAFT) })
                SummaryLine(
                    "En vente", board.online,
                    hint = if (board.online > 0) "affiché ${Money.formatEuros(board.onSaleValueCents)}" else null,
                    onClick = { onPick(StockView.ONLINE) },
                )
                val tallies = remember(articles, live) {
                    fr.vintedassistant.mobile.domain.PlatformTally.of(articles, live, always = fr.vintedassistant.mobile.domain.MultiListing.PLATFORMS)
                }
                if (tallies.isNotEmpty()) {
                    PlatformTiles(tallies, Modifier.padding(start = 16.dp, top = 2.dp), onOpen = onCompare)
                    Text(
                        listOfNotNull(
                            where.multi.takeIf { it > 0 }?.let { if (it > 1) "$it pièces sont sur plusieurs plateformes à la fois." else "1 pièce est sur plusieurs plateformes à la fois." },
                            where.nowhere.takeIf { it > 0 }?.let { "$it en ligne sans annonce connue." },
                            "Une annonce eBay regroupe plusieurs pièces identiques ; ailleurs, une annonce vaut une pièce.",
                            "Touche une plateforme pour comparer avec ses annonces.",
                        ).joinToString(" "),
                        Modifier.padding(start = 16.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (where.nowhere > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline,
                    )
                }
                if (board.reserved > 0) SummaryLine("Réservées", board.reserved, onClick = { onPick(StockView.RESERVED) })
                SummaryLine("Vendues, colis à préparer", board.toShip, highlight = board.toShip > 0, warn = true, onClick = { onSales(SalesFilter.TO_SHIP) })
            }
            HorizontalDivider()
            SummaryBlock(
                title = "En réassort",
                total = board.restocking,
                detail = if (board.restocking > 0) "commandées, pas encore arrivées • ${Money.formatEuros(board.restockCostCents)}" else "aucune commande en attente",
                accent = MaterialTheme.colorScheme.tertiary,
            ) {
                board.orders.forEach { o ->
                    Text(
                        "• ${o.pieces} pièce(s), commande du ${orderDate.format(java.util.Date(o.orderedAt))} : ${StockBoard.etaLabel(o, today)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (o.eta != null && o.eta.isBefore(today)) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            HorizontalDivider()
            SummaryBlock(
                title = "Vendues",
                total = board.sold,
                detail = null,
                accent = MaterialTheme.colorScheme.secondary,
            ) {
                SummaryLine("Colis à préparer", board.toShip, hint = "encore chez moi", onClick = { onSales(SalesFilter.TO_SHIP) })
                SummaryLine("En route vers l'acheteur", board.shipping, hint = "expédiées, pas encore reçues", onClick = { onSales(SalesFilter.SHIPPED) })
                SummaryLine("Terminées", board.done, hint = "livrées", onClick = { onSales(SalesFilter.DELIVERED) })
                if (board.lostParcels > 0) SummaryLine("Colis perdus", board.lostParcels, hint = "pièces sorties du stock", onClick = { onSales(SalesFilter.LOST) })
            }
            if (board.neverReceived > 0 || board.withdrawn > 0) {
                HorizontalDivider()
                if (board.neverReceived > 0) SummaryLine("Manquantes", board.neverReceived, hint = "jamais reçues, hors stock et hors bénéfice à venir")
                if (board.withdrawn > 0) SummaryLine("Retirées de la vente", board.withdrawn)
            }
            val outside = stock.unlinked
            if (outside.isNotEmpty()) {
                Text(
                    "Dont ${outside.size} fiche(s) sans achat rattaché : coût d'achat à vérifier (vue « Sans achat »).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun SummaryBlock(title: String, total: Int, detail: String?, accent: androidx.compose.ui.graphics.Color, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.Bottom) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = accent, fontWeight = FontWeight.Bold)
            detail?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Text(total.toString(), style = MaterialTheme.typography.headlineSmall, color = accent, fontWeight = FontWeight.Bold)
    }
    content()
}

@Composable
private fun SummaryLine(label: String, value: Int, highlight: Boolean = false, hint: String? = null, warn: Boolean = false, onClick: (() -> Unit)? = null) {
    val base = Modifier.fillMaxWidth()
    Row(
        (if (onClick != null) base.clickable(onClickLabel = "Voir la liste", onClick = onClick) else base).padding(start = 8.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            hint?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline) }
        }
        Text(
            value.toString(),
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (highlight && value > 0) FontWeight.Bold else FontWeight.Normal,
            color = when {
                warn && value > 0 -> MaterialTheme.colorScheme.error
                highlight && value > 0 -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.onSurface
            },
        )
        if (onClick != null) Text("  ›", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.outline)
    }
}

/**
 * Bijou acheté qui a des pièces sans fiche. De haut en bas : le bilan du bijou (sans fiche, en vente, vendues,
 * achetées), où sont les pièces en vente, quelles pièces attendent une fiche, puis les actions.
 */
@Composable
private fun ProductCard(
    product: StockProduct,
    dateFormat: DateFormat,
    onRelaunch: (Article) -> Unit,
    onDraft: () -> Unit,
    onLink: () -> Unit,
    onCopyFrom: () -> Unit,
    onOpen: (Long) -> Unit,
    onReceived: (Long) -> Unit,
    onSheet: () -> Unit = {},
    onAddToEbay: (templateId: Long, itemIds: List<Long>, sku: String) -> Unit = { _, _, _ -> },
) {
    val template = product.template
    val live = LocalLiveListings.current
    val where = remember(product, live) { fr.vintedassistant.mobile.domain.StockWhere.of(product.articles, live) }
    val free = remember(product) { fr.vintedassistant.mobile.domain.StockWhere.freeLots(product) }
    var more by remember { mutableStateOf(false) }
    var confirmEbay by remember { mutableStateOf(false) }
    val sku = where.ebaySku
    if (confirmEbay && template != null && sku != null) {
        val n = product.notListed
        AlertDialog(
            onDismissRequest = { confirmEbay = false },
            title = { Text("Ajouter $n pièce(s) sur eBay ?") },
            text = {
                Text(
                    "Étal crée une fiche par pièce (copie de « ${template.title.take(50)} », rattachée à sa commande), " +
                        "puis l'annonce eBay passe de ${where.ebayPieces} à ${where.ebayPieces + n} pièce(s)" +
                        (where.ebayPriceCents?.let { ", au même prix (${Money.formatEuros(it)})" } ?: "") + ". Rien n'est publié ailleurs.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmEbay = false
                    onAddToEbay(template.id, fr.vintedassistant.mobile.domain.StockWhere.freePieces(product), sku)
                }) { Text("Ajouter") }
            },
            dismissButton = { TextButton(onClick = { confirmEbay = false }) { Text("Annuler") } },
        )
    }
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PhotoThumb(template?.photos?.firstOrNull() ?: product.imageFile)
                Column(Modifier.weight(1f)) {
                    Text(template?.title ?: product.name, style = MaterialTheme.typography.titleSmall, maxLines = 2)
                    if (template != null) {
                        Text("Fournisseur : ${product.name}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline, maxLines = 1)
                    }
                }
            }

            // Bilan du bijou : quatre nombres qui se lisent ensemble (sans fiche + en vente + vendues = achetées).
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Tally("Sans fiche", product.notListed, MaterialTheme.colorScheme.primary, Modifier.weight(1f))
                Tally("En vente", product.forSale, MaterialTheme.colorScheme.tertiary, Modifier.weight(1f))
                Tally("Vendues", product.sold, MaterialTheme.colorScheme.secondary, Modifier.weight(1f))
                Tally("Achetées", product.bought, MaterialTheme.colorScheme.onSurfaceVariant, Modifier.weight(1f))
            }
            val others = buildList {
                if (product.drafts > 0) add("${product.drafts} en brouillon")
                if (product.inTransit > 0) add("${product.inTransit} en réassort")
                if (product.withdrawn > 0) add("${product.withdrawn} retirée(s)")
            }
            if (others.isNotEmpty()) Text("Et aussi : " + others.joinToString(", ") + ".", style = MaterialTheme.typography.bodySmall)

            // Où sont les pièces en vente.
            if (product.forSale > 0) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("En vente sur", style = MaterialTheme.typography.labelLarge)
                    where.perPlatform.forEach { (p, n) -> PlatformCount(p, n) }
                }
                val notes = buildList {
                    if (where.ebaySku != null && where.ebayPieces > 1) add("Sur eBay, une seule annonce regroupe les ${where.ebayPieces} pièces (quantité ${where.ebayPieces}).")
                    if (where.multi > 0) add("${where.multi} pièce(s) en vente sur deux plateformes à la fois : à retirer de l'autre dès qu'elle se vend.")
                }
                notes.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (where.nowhere > 0) {
                    Text(
                        "${where.nowhere} fiche(s) marquée(s) en ligne sans annonce connue : ouvre la fiche stock pour vérifier.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }

            // Quelles pièces attendent une fiche.
            if (free.isNotEmpty()) {
                Text("Pièces sans fiche", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                free.forEach { f ->
                    Text(
                        "• ${f.pieces} de la commande du ${dateFormat.format(Date(f.lot.orderedAt))}, ${Money.formatEuros(f.lot.landedUnitCents)} la pièce" +
                            (f.lot.sku.takeIf { it.isNotBlank() }?.let { " (étiquette $it)" } ?: ""),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            product.lots.filter { !it.received }.forEach { lot ->
                val eta = fr.vintedassistant.mobile.domain.StockBoard.etaDate(lot.deliveryEta, java.time.LocalDate.now())
                    ?.format(java.time.format.DateTimeFormatter.ofPattern("d MMMM", Locale.FRANCE))
                Text(
                    "• ${lot.quantity} en réassort, commande du ${dateFormat.format(Date(lot.orderedAt))}" +
                        (eta?.let { ", arrivée prévue le $it" } ?: if (lot.deliveryEta.isNotBlank()) ", prévue ${lot.deliveryEta}" else ""),
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedButton(onClick = { onReceived(lot.orderId) }) { Text("J'ai reçu cette commande") }
            }
            if (product.overLinked) {
                Text(
                    "Attention : ${product.articles.size} fiches pour ${product.bought} pièce(s) achetée(s). Vérifie les rattachements dans la fiche stock.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            // Actions.
            if (product.notListed > 0) {
                if (template != null && sku != null) {
                    Button(onClick = { confirmEbay = true }, modifier = Modifier.fillMaxWidth()) {
                        Text("Ajouter ${if (product.notListed > 1) "les ${product.notListed} pièces" else "la pièce"} à l'annonce eBay")
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (template != null) {
                        val primary = sku == null
                        val label = "Créer une fiche"
                        if (primary) Button(onClick = { onRelaunch(template) }) { Text(label) }
                        else OutlinedButton(onClick = { onRelaunch(template) }) { Text(label) }
                    } else {
                        Button(onClick = onCopyFrom) { Text("Partir d'une fiche existante") }
                    }
                    TextButton(onClick = onSheet) { Text("Fiche stock") }
                }
                if (template != null) {
                    Text(
                        "« Créer une fiche » prépare un brouillon pour une pièce : texte, prix (${Money.formatEuros(template.priceCents)}) et photos de ta dernière fiche" +
                            (if (product.costVaries) ", coût d'achat de la commande la plus ancienne" else "") + ".",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Column {
                    TextButton(onClick = { more = !more }) { Text(if (more) "Moins de choix" else "Autres choix") }
                    if (more) {
                        if (template != null) TextButton(onClick = { onOpen(template.id) }) { Text("Voir la dernière fiche") }
                        TextButton(onClick = onDraft) { Text("Fiche vierge (texte à rédiger)") }
                        TextButton(onClick = onLink) { Text("Rattacher une fiche déjà créée") }
                        if (template != null) TextButton(onClick = onCopyFrom) { Text("Copier une autre fiche") }
                    }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Mise en vente possible une fois la commande reçue.", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                    TextButton(onClick = onSheet) { Text("Fiche stock") }
                }
            }
        }
    }
}

/** Pastille d'une plateforme avec le nombre de pièces qui y sont en vente (« eBay 6 »). */
@Composable
internal fun PlatformCount(platform: fr.vintedassistant.mobile.domain.SalePlatform, count: Int) {
    val c = platformTint(platform)
    androidx.compose.material3.Surface(color = c.copy(alpha = 0.14f), contentColor = c, shape = androidx.compose.foundation.shape.RoundedCornerShape(50)) {
        Text("${platform.label} $count", Modifier.padding(horizontal = 10.dp, vertical = 3.dp), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
    }
}

/** Case du bilan d'un bijou : un nombre et ce qu'il compte. */
@Composable
private fun Tally(label: String, value: Int, color: androidx.compose.ui.graphics.Color, modifier: Modifier = Modifier) {
    androidx.compose.material3.Surface(
        modifier = modifier.semantics(mergeDescendants = true) {},
        shape = MaterialTheme.shapes.small,
        color = color.copy(alpha = 0.10f),
    ) {
        Column(Modifier.padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(value.toString(), style = MaterialTheme.typography.titleLarge, color = color, fontWeight = FontWeight.Bold)
            Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
    }
}

/** Sous une fiche : d'où elle vient et, pour un bijou vendu encore en stock, la remise en vente. */
/** Choix de la fiche existante à rattacher à un bijou acheté (fiches sans achat, les plus ressemblantes d'abord). */
@Composable
private fun ArticlePickerDialog(product: StockProduct, candidates: List<Article>, onDismiss: () -> Unit, onPick: (Article) -> Unit) {
    val sorted = remember(product, candidates) {
        candidates.sortedByDescending { StockLedger.similarity(it.title, product.name) }
    }
    PickerDialog(
        title = "Quelle fiche vient de cet achat ?",
        header = "${product.name}\nRevient ${product.nextLot?.let { Money.formatEuros(it.landedUnitCents) } ?: "?"} pièce",
        headerImage = product.imageFile,
        empty = "Aucune fiche sans achat. Toutes tes fiches sont déjà rattachées.",
        entries = sorted.map { a -> Triple(a.photos.firstOrNull(), a.title, "${a.status.display} • coût ${if (a.costCents == 0L) "non saisi" else Money.formatEuros(a.costCents)}") },
        onDismiss = onDismiss,
        onPick = { i -> onPick(sorted[i]) },
    )
}

/**
 * Choix de l'achat d'où vient une fiche : une ligne par commande qui a une pièce libre, pour choisir
 * précisément le bon lot (même bijou acheté deux fois). Les plus ressemblants d'abord.
 */
@Composable
private fun LotPickerDialog(
    article: Article,
    products: List<StockProduct>,
    dateFormat: DateFormat,
    onDismiss: () -> Unit,
    onPick: (StockLot) -> Unit,
    onTakeOver: (StockLot, Article) -> Unit = { _, _ -> },
    /** Modèle fournisseur : ne montrer que ses coloris (toutes les lignes, libres ou prises). */
    model: String? = null,
) {
    // Lignes reçues avec une pièce libre d'abord ; puis, plus bas, les lignes dont toutes les pièces ont déjà une
    // fiche (avec le nom de cette fiche) : le 25 novembre, un bracelet « introuvable » était sur une ligne prise
    // par un brouillon en double.
    data class Entry(val product: StockProduct, val lot: StockLot, val holder: Article?)
    val entries = remember(article, products, model) {
        if (model != null) {
            // Tous les coloris du modèle, avec la fiche qui tient chaque pièce (en ligne comprise).
            return@remember products.filter { fr.vintedassistant.mobile.domain.ExpressListing.modelName(it.name) == model }.flatMap { p ->
                p.lots.filter { it.received && it.itemId != article.purchaseItemId }.mapNotNull { lot ->
                    if (lot.remaining > 0) Entry(p, lot, null)
                    else p.articles.filter { it.purchaseItemId == lot.itemId && it.id != article.id && it.status.inStock }
                        .minByOrNull { if (it.status == fr.vintedassistant.mobile.domain.ArticleStatus.DRAFT) 0 else 1 }
                        ?.let { Entry(p, lot, it) }
                }
            }
        }
        val sim = { p: StockProduct -> StockLedger.similarity(article.title, p.name) }
        val free = products.flatMap { p -> p.lots.filter { it.received && it.remaining > 0 && it.itemId != article.purchaseItemId }.map { Entry(p, it, null) } }
            .sortedWith(compareByDescending<Entry> { sim(it.product) }.thenBy { it.lot.orderedAt })
        val taken = products.flatMap { p ->
            p.lots.filter { it.received && it.remaining == 0 && it.itemId != article.purchaseItemId }.mapNotNull { lot ->
                // La fiche qui occupe la pièce : de préférence une fiche encore en stock (brouillon d'abord).
                val holders = p.articles.filter { it.purchaseItemId == lot.itemId && it.id != article.id }
                val holder = holders.filter { it.status.inStock }.minByOrNull { if (it.status == fr.vintedassistant.mobile.domain.ArticleStatus.DRAFT) 0 else 1 }
                holder?.let { Entry(p, lot, it) }
            }
        }.sortedWith(
            // Pièce tenue par un brouillon d'abord (doublon probable), puis par ressemblance du nom.
            compareBy<Entry> { if (it.holder?.status == fr.vintedassistant.mobile.domain.ArticleStatus.DRAFT) 0 else 1 }
                .thenByDescending { sim(it.product) },
        ).take(20)
        free + taken
    }
    // Les noms Nihao sont des traductions automatiques (« motif Cœur » pour des trèfles) : en mode coloris,
    // la ligne s'affiche par son coloris et son code, avec la photo du vrai bijou qui tient la pièce.
    PickerDialog(
        title = if (model != null) "Quel coloris est ce bijou ?" else "De quel achat vient cette fiche ?",
        header = article.title + if (model != null) "\n\nLe nom du fournisseur (« ${entries.firstOrNull()?.product?.name?.let(::stripVariant)?.take(50).orEmpty()} ») " +
            "est une traduction automatique : fie-toi au coloris, au code NH du sachet et à la photo." else "",
        headerImage = article.photos.firstOrNull(),
        empty = "Aucune ligne d'achat ne correspond. Importe la commande correspondante dans « Achats fournisseur ».",
        entries = entries.map { e ->
            val variant = fr.vintedassistant.mobile.domain.ExpressListing.variant(e.product.name)
            val image = e.product.imageFile ?: e.holder?.photos?.firstOrNull()
                ?: e.product.articles.firstNotNullOfOrNull { it.photos.firstOrNull() }
            Triple(
                image,
                if (model != null && variant.isNotBlank()) variant + (e.lot.sku.takeIf { it.isNotBlank() }?.let { " • $it" } ?: "")
                else variantFirst(e.product.name) + (e.lot.sku.takeIf { it.isNotBlank() }?.let { " • $it" } ?: ""),
                if (e.holder == null) "Libre • commande du ${dateFormat.format(Date(e.lot.orderedAt))} • revient ${Money.formatEuros(e.lot.landedUnitCents)}"
                else "Tenue par « ${e.holder.title.take(50)} » (${e.holder.status.display.lowercase()}) • toucher pour l'échanger ou la récupérer",
            )
        },
        onDismiss = onDismiss,
        onPick = { i -> entries[i].let { e -> if (e.holder == null) onPick(e.lot) else onTakeOver(e.lot, e.holder) } },
    )
}

@Composable
private fun PickerDialog(
    title: String,
    header: String,
    headerImage: String?,
    empty: String,
    entries: List<Triple<String?, String, String>>,
    onDismiss: () -> Unit,
    onPick: (Int) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    PhotoThumb(headerImage, size = 48.dp)
                    Text(header, style = MaterialTheme.typography.bodySmall, maxLines = 4)
                }
                if (entries.isEmpty()) Text(empty, style = MaterialTheme.typography.bodySmall)
                Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                    entries.forEachIndexed { i, (image, name, detail) ->
                        Row(
                            Modifier.fillMaxWidth().clickable { onPick(i) }.padding(vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PhotoThumb(image, size = 48.dp)
                            Column(Modifier.weight(1f)) {
                                Text(name, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                                Text(detail, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Annuler") } },
    )
}

/** Plateformes où chaque fiche est en ligne (identifiant de fiche → plateformes), pour les lignes de fiche. */
val LocalLivePlatforms = androidx.compose.runtime.staticCompositionLocalOf<Map<Long, List<String>>> { emptyMap() }

/** Annonces en ligne (toutes plateformes, Vinted d'avant le suivi compris), avec leur référence eBay. */
val LocalLiveListings = androidx.compose.runtime.staticCompositionLocalOf<List<fr.vintedassistant.mobile.domain.PlatformListing>> { emptyList() }

/** Fiches préparées après une vente, pour reconnaître un même bijou sous deux titres. */
val LocalRenewals = androidx.compose.runtime.staticCompositionLocalOf<List<fr.vintedassistant.mobile.domain.Renewal>> { emptyList() }

/** Fournit à tout l'écran les plateformes où chaque fiche est en ligne. */
@Composable
fun ProvideLivePlatforms(content: @Composable () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val flow = androidx.compose.runtime.remember { context.container().articleRepository.platformListings }
    val rows: List<fr.vintedassistant.mobile.domain.PlatformListing> = flow.collectAsStateWithLifecycle(initialValue = emptyList()).value
    val renewalFlow = androidx.compose.runtime.remember { context.container().articleRepository.renewals }
    val renewals = renewalFlow.collectAsStateWithLifecycle(initialValue = emptyList()).value
    val live = androidx.compose.runtime.remember(rows) { rows.filter { it.live } }
    val map = androidx.compose.runtime.remember(live) { live.groupBy({ it.articleId }, { it.platform }) }
    androidx.compose.runtime.CompositionLocalProvider(LocalLivePlatforms provides map, LocalLiveListings provides live, LocalRenewals provides renewals, content = content)
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ArticleRow(
    article: Article,
    /** Ligne discrète sous le prix (provenance, achat…). */
    meta: String? = null,
    metaWarn: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    onClick: () -> Unit,
) {
    ElevatedCard(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PhotoThumb(article.photos.firstOrNull(), size = 72.dp, corner = 12.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    article.title, style = MaterialTheme.typography.titleSmall, maxLines = 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                val details = listOf(article.brand, article.size, article.condition).filter { it.isNotBlank() }.joinToString(" · ")
                if (details.isNotEmpty()) {
                    Text(
                        details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                }
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(Money.formatEuros(article.priceCents), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text(
                        "marge brute ${Money.formatEuros(article.marginCents)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (article.marginCents >= 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    )
                }
                meta?.let {
                    Text(
                        it, style = MaterialTheme.typography.labelMedium, maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        color = if (metaWarn) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val on = LocalLivePlatforms.current[article.id].orEmpty().distinct()
                // Vues et favoris viennent de Vinted : affichés seulement si la fiche y est encore en ligne.
                val onVinted = on.any { fr.vintedassistant.mobile.domain.SalePlatform.of(it) == fr.vintedassistant.mobile.domain.SalePlatform.VINTED }
                val stats = if (!onVinted) "" else listOfNotNull(
                    article.favoritesCount?.let { if (it > 1) "$it favoris" else "$it favori" },
                    article.viewsCount?.let { if (it > 1) "$it vues" else "$it vue" },
                ).joinToString(" · ")
                // Statut affiché quand les pastilles ne le disent pas déjà (en ligne sur au moins une plateforme).
                val showStatus = article.status != ArticleStatus.ONLINE || on.isEmpty()
                if (showStatus || on.isNotEmpty() || stats.isNotEmpty()) {
                    androidx.compose.foundation.layout.FlowRow(
                        Modifier.padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (showStatus) StatusPill(article.status, unknownPlace = article.status == ArticleStatus.ONLINE && on.isEmpty())
                        on.forEach { fr.vintedassistant.mobile.ui.PlatformBadge(it) }
                        if (stats.isNotEmpty()) {
                            Text("Vinted : $stats", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            trailing?.invoke()
        }
        footer?.let {
            HorizontalDivider(Modifier.padding(horizontal = 12.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
            Column(Modifier.padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp), content = it)
        }
    }
}

/** Statut d'une fiche en petite pastille : « Brouillon », « Réservé », « Vendu »… */
@Composable
private fun StatusPill(status: ArticleStatus, unknownPlace: Boolean = false) {
    val color = when {
        unknownPlace -> MaterialTheme.colorScheme.error
        status == ArticleStatus.SOLD -> MaterialTheme.colorScheme.secondary
        status == ArticleStatus.RESERVED -> MaterialTheme.colorScheme.tertiary
        status == ArticleStatus.ONLINE -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.outline
    }
    androidx.compose.material3.Surface(color = color.copy(alpha = 0.12f), contentColor = color, shape = androidx.compose.foundation.shape.RoundedCornerShape(50)) {
        Text(
            if (unknownPlace) "En ligne : où ?" else status.display,
            Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold,
        )
    }
}

/** Petit bouton texte des pieds de fiche : moins haut qu'un bouton, assez grand pour le doigt. */
@Composable
private fun FooterLink(text: String, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 0.dp),
        modifier = Modifier.heightIn(min = 36.dp),
    ) { Text(text, style = MaterialTheme.typography.labelLarge) }
}

/** « Collier … (Or) » devient « [Or] Collier … » : la variante reste visible quand le nom est coupé. */
private fun variantFirst(name: String): String {
    val m = Regex("""^(.*?)\s*\(([^()]*(?:\([^()]*\))?[^()]*)\)\s*$""").find(name) ?: return name
    val variant = m.groupValues[2].trim()
    return if (variant.isEmpty()) name else "[$variant] ${m.groupValues[1].trim()}"
}

/** Nom fournisseur tel quel, sans la variante finale entre parenthèses. */
private fun stripVariant(name: String): String = name.replace(Regex("""\s*\(([^()]*(?:\([^()]*\))?[^()]*)\)\s*$"""), "").trim()

/** Nom fournisseur sans la variante finale : « Bracelet Cœur … (Argent + bleu) » → « Bracelet Cœur … ». */
private fun baseName(name: String): String =
    StockLedger.normalize(name.replace(Regex("""\s*\(([^()]*(?:\([^()]*\))?[^()]*)\)\s*$"""), ""))

/**
 * Fiche modèle pour une nouvelle annonce : d'abord les fiches du même modèle fournisseur (toutes couleurs,
 * même vendues), puis les plus ressemblantes. La copie reprend texte, prix et photos ; on adapte ensuite la couleur.
 */
@Composable
private fun TemplatePickerDialog(
    product: StockProduct,
    articles: List<Article>,
    stock: StockOverview?,
    onDismiss: () -> Unit,
    onPick: (Article) -> Unit,
) {
    val sorted = remember(product, articles, stock) {
        val base = baseName(product.name)
        val family = stock?.products.orEmpty().filter { baseName(it.name) == base }.flatMap { it.articles }.map { it.id }.toSet()
        articles.filter { it.status != ArticleStatus.WITHDRAWN }
            .sortedWith(compareByDescending<Article> { it.id in family }.thenByDescending { StockLedger.similarity(it.title, product.name) })
    }
    PickerDialog(
        title = "Partir de quelle fiche ?",
        header = "${product.name}\nLa copie reprend texte, prix et photos ; change ensuite la couleur si besoin.",
        headerImage = product.imageFile,
        empty = "Aucune fiche à copier.",
        entries = sorted.map { a ->
            Triple(a.photos.firstOrNull(), a.title, listOf(a.status.display, a.color.ifBlank { null }, Money.formatEuros(a.priceCents)).filterNotNull().joinToString(" • "))
        },
        onDismiss = onDismiss,
        onPick = { i -> onPick(sorted[i]) },
    )
}

/** Points à vérifier du contrôle de cohérence, chacun avec sa correction en un toucher. */
@Composable
private fun IssuesCard(issues: List<fr.vintedassistant.mobile.domain.Coherence.Issue>, onFix: (fr.vintedassistant.mobile.domain.Coherence.Issue) -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                if (issues.size == 1) "1 point à vérifier" else "${issues.size} points à vérifier",
                style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onErrorContainer,
            )
            issues.forEach { issue ->
                Text(issue.text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
                TextButton(onClick = { onFix(issue) }) {
                    Text(
                        when (issue.kind) {
                            fr.vintedassistant.mobile.domain.Coherence.Kind.DUPLICATE_PIECE -> "Récupérer la pièce"
                            fr.vintedassistant.mobile.domain.Coherence.Kind.DUPLICATE_SALE -> if (issue.pairId != null) "Comparer les deux ventes" else "Supprimer la vente en double"
                            fr.vintedassistant.mobile.domain.Coherence.Kind.VARIANT_MISMATCH -> "Corriger"
                            fr.vintedassistant.mobile.domain.Coherence.Kind.MIXED_LOT -> "Corriger le lot"
                            fr.vintedassistant.mobile.domain.Coherence.Kind.WORDING -> "Vérifier la mention"
                        },
                    )
                }
            }
        }
    }
}

/** Modèles du stock (issue #5), recalculés quand le stock, les annonces ou les ventes changent. */
@Composable
private fun modelsOf(stock: StockOverview?, articles: List<Article>?, sales: List<Sale>): List<fr.vintedassistant.mobile.domain.ModelStock.Model> {
    val live = LocalLiveListings.current
    return remember(stock, articles, live, sales) {
        if (stock == null || articles == null) emptyList()
        else fr.vintedassistant.mobile.domain.ModelStock.build(stock, live, sales, System.currentTimeMillis())
    }
}

/** Un modèle : exemplaires par état, plateformes, rythme de vente et points de prix. */
@Composable
private fun ModelCard(
    m: fr.vintedassistant.mobile.domain.ModelStock.Model,
    parents: List<fr.vintedassistant.mobile.domain.ParentModel>,
    markups: Map<fr.vintedassistant.mobile.domain.SalePlatform, Int>,
    onOpen: () -> Unit,
    onValidate: () -> Unit,
) {
    val live = LocalLiveListings.current
    val parent = remember(m, parents) { fr.vintedassistant.mobile.domain.ParentModels.parentOf(m.pieces, parents) }
    val divergences = remember(m, parent, live, markups) {
        parent?.let { fr.vintedassistant.mobile.domain.ParentModels.divergences(it, m.pieces, live, markups) }.orEmpty()
    }
    val loose = m.pieces.count { it.modelId == null }
    androidx.compose.material3.Card(onClick = onOpen, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PhotoThumb(m.imageFile)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(m.title, style = MaterialTheme.typography.titleSmall, maxLines = 2)
                Text(
                    listOfNotNull(
                        "${m.reserve} en réserve",
                        "${m.listed} en annonce" + (m.listedOn.takeIf { it.isNotEmpty() }?.joinToString(", ", " (", ")") { "${it.first} ${it.second}" } ?: ""),
                        m.held.takeIf { it > 0 }?.let { "$it réservé(s) acheteur" },
                        m.inTransit.takeIf { it > 0 }?.let { "$it en réassort" },
                    ).joinToString(" • "),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "${m.sold} vendu(s) à expédier • ${m.shipped} expédié(s) • ${m.recentSales} vente(s) sur ${fr.vintedassistant.mobile.domain.ModelStock.WINDOW_DAYS} jours" +
                        (m.coverageDays?.let { " • couverture $it j" } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (m.reserve > 0 && m.listed == 0 && m.recentSales > 0) {
                    Text("Aucun exemplaire en annonce alors qu'il en reste en réserve.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                m.priceIssues.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                parent?.let { p ->
                    Text(
                        "Modèle validé" + (p.referencePriceCents?.let { " • référence ${Money.formatEuros(it)}" } ?: " • sans prix de référence"),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                divergences.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                if (loose > 0) {
                    TextButton(onClick = onValidate) {
                        Text(if (parent == null) "Valider ce modèle ($loose exemplaire(s))" else "Rattacher $loose exemplaire(s) au modèle")
                    }
                }
            }
        }
    }
}

/**
 * Validation d'un regroupement proposé (issue #5, étape 3) : titre, prix de référence, exemplaires à rattacher
 * (décocher pour scinder), et modèle existant à compléter (fusion). Rien n'est rattaché sans ce choix.
 */
@Composable
private fun ValidateModelDialog(
    m: fr.vintedassistant.mobile.domain.ModelStock.Model,
    parents: List<fr.vintedassistant.mobile.domain.ParentModel>,
    live: List<fr.vintedassistant.mobile.domain.PlatformListing>,
    onDismiss: () -> Unit,
    onConfirm: (existingId: Long?, title: String, referencePriceCents: Long?, articleIds: List<Long>) -> Unit,
) {
    val own = remember(m, parents) { fr.vintedassistant.mobile.domain.ParentModels.parentOf(m.pieces, parents) }
    var title by remember { mutableStateOf(own?.title ?: m.title) }
    var price by remember {
        mutableStateOf((own?.referencePriceCents ?: fr.vintedassistant.mobile.domain.ParentModels.suggestedReference(m.pieces, live))?.let { Money.formatPlain(it) }.orEmpty())
    }
    var target by remember { mutableStateOf(own?.id) }
    var search by remember { mutableStateOf("") }
    val loose = remember(m) { m.pieces.filter { it.modelId == null } }
    var picked by remember { mutableStateOf(loose.map { it.id }.toSet()) }
    val parsed = price.trim().takeIf { it.isNotEmpty() }?.let { Money.parseEuros(it) }
    val priceOk = price.isBlank() || (parsed != null && parsed > 0)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (own == null) "Valider ce modèle" else "Rattacher au modèle") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(title, { title = it }, label = { Text("Titre du modèle") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    price, { price = it }, label = { Text("Prix de référence (€)") }, singleLine = true, isError = !priceOk,
                    supportingText = { Text("Prix d'annonce = référence + majoration de la plateforme (Réglages), arrondi à l'euro supérieur.") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Exemplaires à rattacher (décoche pour scinder)", style = MaterialTheme.typography.labelMedium)
                loose.forEach { a ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.Checkbox(a.id in picked, { on -> picked = if (on) picked + a.id else picked - a.id })
                        Text("${a.title.take(50)} • ${a.status.display} • ${Money.formatEuros(a.priceCents)}", style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (own == null && parents.isNotEmpty()) {
                    Text("Ou ajouter à un modèle déjà validé (fusion)", style = MaterialTheme.typography.labelMedium)
                    OutlinedTextField(search, { search = it }, label = { Text("Rechercher un modèle") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    val q = StockLedger.normalize(search)
                    val choices = listOf<fr.vintedassistant.mobile.domain.ParentModel?>(null) +
                        parents.filter { q.isNotEmpty() && StockLedger.normalize(it.title).contains(q) }.take(5)
                    choices.forEach { p ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.material3.RadioButton(target == p?.id, { target = p?.id; p?.let { title = it.title } })
                            Text(p?.title ?: "Nouveau modèle", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = title.isNotBlank() && priceOk && picked.isNotEmpty(),
                onClick = { onConfirm(target, title, parsed, loose.map { it.id }.filter { it in picked }) },
            ) { Text("Valider") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } },
    )
}

// ---------- Outils ----------

/** Raccourcis de l'écran Stock : deux rangées de cinq, au lieu de huit grands boutons. */
/** Une seule rangée qui défile : les plateformes puis les outils, sans repousser la liste hors de l'écran. */
@Composable
private fun StockTools(actions: StockActions, toFix: Int) {
    val I = androidx.compose.material.icons.Icons.Filled
    val ctx = androidx.compose.ui.platform.LocalContext.current
    fun tint(p: fr.vintedassistant.mobile.domain.SalePlatform) = fr.vintedassistant.mobile.ui.EtalColors.platform(p)
    val tile = Modifier.width(68.dp)
    LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        item { ToolTile("Vinted", actions.openVinted, tile, letter = "V", tint = tint(fr.vintedassistant.mobile.domain.SalePlatform.VINTED)) }
        item {
            ToolTile("Leboncoin", { openSellerApp(ctx, fr.vintedassistant.mobile.domain.SalePlatform.LEBONCOIN.label) }, tile, letter = "L",
                tint = tint(fr.vintedassistant.mobile.domain.SalePlatform.LEBONCOIN))
        }
        item { ToolTile("eBay", actions.openEbayBulk, tile, letter = "e", tint = tint(fr.vintedassistant.mobile.domain.SalePlatform.EBAY)) }
        item { ToolTile("Opla", actions.openOpla, tile, letter = "O", tint = tint(fr.vintedassistant.mobile.domain.SalePlatform.OPLA)) }
        item { ToolTile("Depop", actions.openDepop, tile, letter = "D", tint = tint(fr.vintedassistant.mobile.domain.SalePlatform.DEPOP)) }
        item { ToolTile("Achats", actions.openPurchases, tile, icon = I.ShoppingCart) }
        item { ToolTile("Inventaire", actions.inventory, tile, icon = I.Search) }
        item { ToolTile("Registre", actions.register, tile, icon = I.CheckCircle, badge = toFix) }
        item { ToolTile("En lot", actions.openBatch, tile, icon = I.List) }
        item { ToolTile("Optimiseur", actions.openOptimizer, tile, icon = I.Build) }
        item { ToolTile("Planning", actions.openPlanning, tile, icon = I.DateRange) }
        item { ToolTile("Photos", actions.openMacros, tile, icon = I.Edit) }
        item { ToolTile("Catalogue", actions.openCatalog, tile, icon = I.Share) }
    }
}

/** Le stock en quatre nombres ; un appui déplie le bilan détaillé. */
@Composable
private fun StockHeader(stock: StockOverview, sales: List<Sale>, open: Boolean, onToggle: () -> Unit, detail: @Composable () -> Unit) {
    val today = remember { java.time.LocalDate.now() }
    val board = remember(stock, sales) { StockBoard.build(stock, sales, today) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Card(
            onClick = onToggle,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth()) {
                    Figure(board.inHand, "chez moi", Modifier.weight(1f))
                    Figure(board.online, "en vente", Modifier.weight(1f))
                    Figure(board.toPutOnline, "à mettre", Modifier.weight(1f), highlight = board.toPutOnline > 0)
                    Figure(board.restocking, "en réassort", Modifier.weight(1f))
                }
                Text(
                    if (open) "Replier le détail" else "Voir le détail",
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        if (open) detail()
    }
}

@Composable
private fun Figure(value: Int, label: String, modifier: Modifier, highlight: Boolean = false) {
    Column(modifier.semantics(mergeDescendants = true) {}) {
        Text(
            "$value", style = MaterialTheme.typography.headlineSmall,
            color = if (highlight) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurface,
        )
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}

@Composable
private fun ToolTile(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    letter: String? = null,
    tint: androidx.compose.ui.graphics.Color? = null,
    badge: Int = 0,
) {
    Column(
        modifier
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
            .clickable(onClick = onClick, role = androidx.compose.ui.semantics.Role.Button)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        androidx.compose.foundation.layout.Box {
            val bg = tint ?: MaterialTheme.colorScheme.surfaceContainerHighest
            val fg = if (tint != null) androidx.compose.ui.graphics.Color.White else MaterialTheme.colorScheme.primary
            androidx.compose.material3.Surface(
                shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                color = bg, contentColor = fg,
                modifier = Modifier.size(48.dp),
            ) {
                androidx.compose.foundation.layout.Box(contentAlignment = Alignment.Center) {
                    if (icon != null) androidx.compose.material3.Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp))
                    else Text(letter.orEmpty(), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                }
            }
            if (badge > 0) {
                androidx.compose.material3.Badge(Modifier.align(Alignment.TopEnd).padding(start = 0.dp)) { Text(if (badge > 99) "99+" else "$badge") }
            }
        }
        Text(
            label, style = MaterialTheme.typography.labelSmall, maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

// ---------- Liste regroupée ----------

/** Fiches identiques (même bijou, même statut, même prix) réunies en une seule carte. */
private class ArticleGroup(val key: String, val items: List<Article>)

private fun groupArticles(shown: List<Article>, stock: StockOverview): List<ArticleGroup> =
    shown.groupBy { a -> (stock.productOf(a)?.key ?: ("t:" + StockLedger.normalize(a.title))) + "|" + a.status.name + "|" + a.priceCents }
        .map { (k, l) -> ArticleGroup(k, l) }

private fun purchaseLine(a: Article, product: StockProduct?, dateFormat: DateFormat): String {
    if (product == null) return "Aucun achat rattaché"
    val lot = product.lots.firstOrNull { it.itemId == a.purchaseItemId } ?: return "Achat rattaché"
    return "Achat du ${dateFormat.format(Date(lot.orderedAt))} · ${Money.formatEuros(lot.landedUnitCents)}"
}

private class PieceMenuActions(
    val open: (Article) -> Unit,
    val sheet: (Article) -> Unit,
    val link: (Article) -> Unit,
    val relaunch: (Article) -> Unit,
)

/** Actions secondaires d'une pièce, rangées dans le menu « ⋮ ». */
@Composable
private fun PieceMenu(article: Article, product: StockProduct?, actions: PieceMenuActions) {
    var open by remember { mutableStateOf(false) }
    androidx.compose.foundation.layout.Box {
        androidx.compose.material3.IconButton(onClick = { open = true }, modifier = Modifier.size(36.dp)) {
            androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Filled.MoreVert, contentDescription = "Plus d'actions")
        }
        androidx.compose.material3.DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            androidx.compose.material3.DropdownMenuItem(text = { Text("Ouvrir la fiche") }, onClick = { open = false; actions.open(article) })
            if (product != null) {
                androidx.compose.material3.DropdownMenuItem(text = { Text("Fiche stock du bijou") }, onClick = { open = false; actions.sheet(article) })
            }
            androidx.compose.material3.DropdownMenuItem(
                text = { Text(if (product == null) "Rattacher un achat" else "Changer l'achat rattaché") },
                onClick = { open = false; actions.link(article) },
            )
            if (article.status == ArticleStatus.SOLD) {
                androidx.compose.material3.DropdownMenuItem(text = { Text("Remettre en vente") }, onClick = { open = false; actions.relaunch(article) })
            }
        }
    }
}

/** Bijou vendu : reste-t-il une pièce pour le remettre en vente ? */
@Composable
private fun ColumnScope.SoldFooter(product: StockProduct, onRelaunch: () -> Unit) {
    val other = product.forSale + product.drafts
    val (text, relaunch) = when {
        product.notListed > 0 -> "Encore ${product.notListed} en stock, pas encore en vente." to true
        product.inTransit > 0 -> "${product.inTransit} en réassort : remise en vente possible à l'arrivée." to false
        other > 0 -> "Les autres pièces ont déjà une fiche ($other)." to false
        else -> "Plus aucune pièce en stock." to false
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text, Modifier.weight(1f).padding(vertical = 10.dp),
            style = MaterialTheme.typography.labelMedium,
            color = if (relaunch) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (relaunch) FooterLink("Remettre en vente", onRelaunch)
    }
}

/** Plusieurs pièces du même bijou : une carte, quantité en pastille, détail des pièces à la demande. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun GroupCard(items: List<Article>, stock: StockOverview, dateFormat: DateFormat, actions: PieceMenuActions) {
    val live = LocalLivePlatforms.current
    // 1.77.2 : une fiche par bijou à l'écran. Les pièces ajoutées à l'annonce eBay ont chacune une fiche technique
    // (en ligne sur eBay seulement) : elles sont regroupées en une ligne au lieu d'une « Pièce » chacune.
    val (ebayOnly, mains) = items.partition { a ->
        a.status == ArticleStatus.ONLINE && a.vintedUrl.isBlank() && live[a.id].orEmpty().let { it.isNotEmpty() && it.all { p -> p == "eBay" } }
    }.let { (tech, rest) -> if (rest.isEmpty()) tech.drop(1) to tech.take(1) else tech to rest }
    val first = mains.firstOrNull { it.photos.isNotEmpty() } ?: items.firstOrNull { it.photos.isNotEmpty() } ?: mains.first()
    var expanded by rememberSaveable(first.id) { mutableStateOf(false) }
    var showTech by rememberSaveable(first.id) { mutableStateOf(false) }
    val platforms = items.flatMap { live[it.id].orEmpty() }.distinct()
    val costs = items.map { it.costCents }
    ElevatedCard(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            androidx.compose.foundation.layout.Box {
                PhotoThumb(first.photos.firstOrNull(), size = 72.dp, corner = 12.dp)
                androidx.compose.material3.Surface(
                    color = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary,
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(50),
                    modifier = Modifier.align(Alignment.BottomEnd).padding(2.dp),
                ) {
                    Text("×${items.size}", Modifier.padding(horizontal = 7.dp, vertical = 1.dp), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(first.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                val details = listOf(first.brand, first.size, first.condition).filter { it.isNotBlank() }.joinToString(" · ")
                if (details.isNotEmpty()) {
                    Text(details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(Money.formatEuros(first.priceCents), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    val margin = items.sumOf { it.marginCents } / items.size
                    Text(
                        "marge brute ${Money.formatEuros(margin)} / pièce",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (margin >= 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    )
                }
                Text(
                    "${items.size} pièces · coût " + (if (costs.distinct().size == 1) Money.formatEuros(costs.first()) else "${Money.formatEuros(costs.min())} à ${Money.formatEuros(costs.max())}"),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (platforms.isNotEmpty() || first.status != ArticleStatus.ONLINE) {
                    androidx.compose.foundation.layout.FlowRow(
                        Modifier.padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (first.status != ArticleStatus.ONLINE || platforms.isEmpty()) StatusPill(first.status, unknownPlace = first.status == ArticleStatus.ONLINE && platforms.isEmpty())
                        platforms.forEach { fr.vintedassistant.mobile.ui.PlatformBadge(it) }
                    }
                }
            }
            androidx.compose.material3.Icon(
                if (expanded) androidx.compose.material.icons.Icons.Filled.KeyboardArrowUp else androidx.compose.material.icons.Icons.Filled.KeyboardArrowDown,
                contentDescription = if (expanded) "Masquer les pièces" else "Voir les pièces",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (expanded) {
            mains.forEachIndexed { i, a ->
                val product = stock.productOf(a)
                HorizontalDivider(Modifier.padding(horizontal = 12.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                Row(
                    Modifier.fillMaxWidth().clickable { actions.open(a) }.padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(if (mains.size == 1) "Fiche du bijou" else "Fiche ${i + 1}", style = MaterialTheme.typography.labelLarge)
                        Text(
                            purchaseLine(a, product, dateFormat), style = MaterialTheme.typography.labelMedium,
                            color = if (product == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    live[a.id].orEmpty().distinct().forEach { fr.vintedassistant.mobile.ui.PlatformBadge(it) }
                    PieceMenu(a, product, actions)
                }
            }
            if (ebayOnly.isNotEmpty()) {
                HorizontalDivider(Modifier.padding(horizontal = 12.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                val c = ebayOnly.map { it.costCents }
                Row(
                    Modifier.fillMaxWidth().clickable { showTech = !showTech }.padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("${ebayOnly.size} pièce${if (ebayOnly.size > 1) "s" else ""} sur l'annonce eBay", style = MaterialTheme.typography.labelLarge)
                        Text("coût " + (if (c.distinct().size == 1) Money.formatEuros(c.first()) else "${Money.formatEuros(c.min())} à ${Money.formatEuros(c.max())}") +
                            " · même annonce que la fiche du bijou", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    fr.vintedassistant.mobile.ui.PlatformBadge("eBay")
                    Text(if (showTech) "Masquer" else "Détail", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
                if (showTech) ebayOnly.forEach { a ->
                    Row(
                        Modifier.fillMaxWidth().clickable { actions.open(a) }.padding(start = 28.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("n° ${a.id} · " + purchaseLine(a, stock.productOf(a), dateFormat), Modifier.weight(1f),
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        PieceMenu(a, stock.productOf(a), actions)
                    }
                }
            }
        }
    }
}


/** Rattachements d'achat corrigés sans intervention (photo identique ou IA), à voir et éventuellement annuler. */
@Composable
private fun LinkFixesCard() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // Hors de l'appli (captures d'écran de test) : pas de conteneur, pas de carte.
    val app = ctx.applicationContext as? fr.vintedassistant.mobile.VintedBoostApp ?: return
    val auditor = app.container.linkAuditor
    val changes by auditor.changes.collectAsStateWithLifecycle()
    val fresh = changes.filter { !it.seen }
    if (fresh.isEmpty()) return
    val scope = rememberCoroutineScope()
    var note by remember { mutableStateOf<String?>(null) }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                if (fresh.size == 1) "Rattachement d'achat automatique" else "${fresh.size} rattachements d'achat automatiques",
                style = MaterialTheme.typography.titleSmall,
            )
            fresh.forEach { c ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Fiche n° ${c.articleId} « ${c.title.take(48)} »", style = MaterialTheme.typography.bodySmall, maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        Text(
                            "${c.fromLabel} → ${c.toLabel} (${c.how})" + if (c.undoneAt != null) " · annulé" else "",
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (c.undoneAt == null) TextButton(onClick = {
                        scope.launch { note = if (auditor.undo(c)) "Remis comme avant." else "La fiche a changé depuis : rien n'a été touché." }
                    }) { Text("Annuler") }
                }
            }
            note?.let { Text(it, style = MaterialTheme.typography.labelMedium) }
            TextButton(onClick = { auditor.markSeen() }, modifier = Modifier.align(Alignment.End)) { Text("C'est noté") }
        }
    }
}

@file:OptIn(ExperimentalMaterial3Api::class)

package fr.vintedassistant.mobile.ui

import androidx.compose.ui.Alignment
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRail
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import fr.vintedassistant.mobile.ui.editor.ArticleEditorScreen
import fr.vintedassistant.mobile.ui.screens.ActivityScreen
import fr.vintedassistant.mobile.ui.screens.DashboardScreen
import fr.vintedassistant.mobile.ui.screens.ExpressScreen
import fr.vintedassistant.mobile.ui.screens.RepublishScreen
import fr.vintedassistant.mobile.ui.screens.SalesScreen
import fr.vintedassistant.mobile.ui.screens.SettingsScreen
import fr.vintedassistant.mobile.ui.screens.StockActions
import fr.vintedassistant.mobile.ui.screens.StockScreen
import fr.vintedassistant.mobile.ui.vinted.VintedWebScreen
import fr.vintedassistant.mobile.ui.purchases.PurchasesScreen
import fr.vintedassistant.mobile.ui.purchases.SupplierWebScreen

enum class Tab(val label: String, val icon: ImageVector) {
    HOME("Accueil", Icons.Filled.Home),
    STOCK("Stock", Icons.AutoMirrored.Filled.List),
    REPUBLISH("Republier", Icons.Filled.Refresh),
    SALES("Ventes", Icons.Filled.ShoppingCart),
}

const val EXTRA_SHORTCUT = "etal_shortcut"
const val SHORTCUT_NEW = "new"
const val SHORTCUT_SALES = "sales"
const val SHORTCUT_OPLA = "opla"
const val SHORTCUT_CATALOG = "catalog"
const val SHORTCUT_OFFERS = "offers"

/** Écrans affichés par-dessus les onglets. */
private enum class Overlay(val title: String) {
    NONE(""), SETTINGS("Réglages"), ACTIVITY("Activité des plateformes"), VINTED("Vinted intégré (bêta)"),
    PURCHASES("Achats fournisseur"), SUPPLIER("Nihaojewelry"), EXPRESS("Mise en vente express"), INVENTORY("Inventaire"),
    REGISTER("Registre du stock"), SHEET("Fiche stock"), GROWTH("Gagner plus"),
    WISHLIST("À acheter plus tard"), OPLA("Opla intégré"), EBAY_BULK("Mise en vente sur eBay"),
    BATCH("Préparation en lot"), OPTIMIZER("Optimiseur"), PLANNING("Planification"), MACROS("Macros photo"),
    GUIDED("Inventaire guidé"), DEPOP("Depop intégré"), CATALOG("Catalogue PDF"),
    PREVIEW("Fiche à publier"), LIBRARY("Textes et photos du bijou"),
    OFFERS("Offres sur favoris"),
}

/**
 * Navigation simple par état : 5 onglets, la fiche article et des écrans par-dessus.
 * Pas de bibliothèque de navigation : inutile à cette taille, et une dépendance de moins.
 */
@Composable
fun AppRoot(initialTab: Tab = Tab.HOME, tabRequest: Int = 0, sharedLink: String? = null, onSharedLinkHandled: () -> Unit = {}, shortcut: String? = null, openArticle: Long = -1L, salesFilterName: String? = null) {
    val vm: MainViewModel = viewModel(factory = MainViewModel.Factory)
    var tabIndex by rememberSaveable { mutableIntStateOf(initialTab.ordinal) }
    // Fiche ouverte : -1 aucune, 0 nouvelle, sinon identifiant. La session rend chaque ouverture unique.
    var editorId by rememberSaveable { mutableLongStateOf(-1L) }
    var editorSession by rememberSaveable { mutableIntStateOf(0) }
    var overlayIndex by rememberSaveable { mutableIntStateOf(Overlay.NONE.ordinal) }
    var vintedArticle by rememberSaveable { mutableStateOf<Long?>(null) }
    // Fiche ouverte dans « Opla intégré » depuis la fiche (sinon le premier bijou à publier).
    var oplaArticle by rememberSaveable { mutableStateOf<Long?>(null) }
    // Republication en série : fiches à republier l'une après l'autre dans Vinted intégré.
    var vintedQueue by rememberSaveable { mutableStateOf<ArrayList<Long>>(ArrayList()) }
    // Mise en vente express : fiches préparées à compléter (photos, prix) avant publication.
    // Fiche stock ouverte (clé du bijou) et écran d'où elle a été ouverte.
    var sheetKey by rememberSaveable { mutableStateOf("") }
    var sheetFromRegister by rememberSaveable { mutableStateOf(false) }
    var sheetFromGuided by rememberSaveable { mutableStateOf(false) }
    // Aperçu d'une fiche à publier, et bibliothèque de son bijou (ouverte depuis l'aperçu ou la fiche article).
    var previewId by rememberSaveable { mutableLongStateOf(-1L) }
    var libraryKey by rememberSaveable { mutableStateOf("") }
    var libraryFromPreview by rememberSaveable { mutableStateOf(false) }
    var expressIds by rememberSaveable { mutableStateOf<ArrayList<Long>>(ArrayList()) }
    // Mise en vente groupée sur eBay : vide = tout le stock publiable, sinon ces fiches seulement.
    var ebayOnly by rememberSaveable { mutableStateOf<ArrayList<Long>>(ArrayList()) }

    val settings by vm.settings.collectAsStateWithLifecycle()
    val articles by vm.articles.collectAsStateWithLifecycle()
    val sales by vm.sales.collectAsStateWithLifecycle()
    val parentModels by vm.parentModels.collectAsStateWithLifecycle()
    val dashboard by vm.dashboard.collectAsStateWithLifecycle()
    val plan by vm.republishPlan.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val aiStatus by vm.aiStatus.collectAsStateWithLifecycle()
    val notices by vm.notices.collectAsStateWithLifecycle()
    val exportReport by vm.exportReport.collectAsStateWithLifecycle()
    val stock by vm.stock.collectAsStateWithLifecycle()
    val findings by vm.findings.collectAsStateWithLifecycle()
    val orders by vm.orders.collectAsStateWithLifecycle()
    val restock by vm.restock.collectAsStateWithLifecycle()
    val board by vm.board.collectAsStateWithLifecycle()
    // Fiche créée par « Remettre en vente » : que faire ensuite ?
    var created by rememberSaveable { mutableStateOf<Long?>(null) }
    // Encadré d'une plateforme touché sur l'Accueil : comparaison ouverte dans Stock.
    var stockCompare by remember { mutableStateOf<fr.vintedassistant.mobile.domain.SalePlatform?>(null) }

    // Rattachements d'achat entre variantes : vérifiés une fois par jour, appli ouverte (l'IA du téléphone l'exige).
    val auditContext = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(8_000)
        runCatching { auditContext.container().linkAuditor.runIfDue() }
    }

    LaunchedEffect(tabRequest) {
        if (tabRequest > 0) {
            tabIndex = initialTab.ordinal
            overlayIndex = Overlay.NONE.ordinal
            editorId = -1L
            // Raccourcis de l'icône (appui long) : nouvelle fiche, Opla intégré, catalogue.
            when (shortcut) {
                SHORTCUT_NEW -> { editorSession++; editorId = 0L }
                SHORTCUT_OPLA -> { oplaArticle = null; overlayIndex = Overlay.OPLA.ordinal }
                SHORTCUT_OFFERS -> overlayIndex = Overlay.OFFERS.ordinal
                SHORTCUT_CATALOG -> overlayIndex = Overlay.CATALOG.ordinal
            }
            // Alerte de bénéfice net touchée : la fiche concernée.
            if (openArticle > 0) { editorSession++; editorId = openArticle }
        }
    }
    val resumeContext = androidx.compose.ui.platform.LocalContext.current
    LifecycleResumeEffect(Unit) {
        vm.refreshClock()
        // Retour dans l'appli : les ventes eBay payées depuis la dernière synchronisation arrivent tout de suite,
        // sans attendre le passage régulier (toutes les 30 minutes).
        runCatching {
            val ebay = resumeContext.container().ebay
            if (ebay.vault.connected && System.currentTimeMillis() - ebay.vault.lastOrderSync > 10 * 60_000L) {
                fr.vintedassistant.mobile.data.ebay.EbaySyncWorker.now(resumeContext)
            }
        }
        onPauseOrDispose { }
    }

    fun openEditor(id: Long) {
        editorSession++
        editorId = id
    }

    // Lien d'annonce partagé depuis Vinted ou Leboncoin : à quelle fiche l'associer ?
    if (sharedLink != null) {
        AlertDialog(
            onDismissRequest = onSharedLinkHandled,
            title = { Text("Associer ce lien " + (fr.vintedassistant.mobile.domain.PlatformLinks.platformOf(sharedLink)?.label ?: "")) },
            text = {
                Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(sharedLink)
                    val stock = articles.orEmpty().filter { it.status.inStock }
                    if (stock.isEmpty()) Text("Aucun article en stock.")
                    stock.forEach { a ->
                        TextButton(onClick = { vm.linkArticle(a.id, sharedLink); onSharedLinkHandled() }) { Text(a.title) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = onSharedLinkHandled) { Text("Annuler") } },
        )
    }

    created?.let { id ->
        AlertDialog(
            onDismissRequest = { created = null },
            title = { Text("Fiche prête en brouillon") },
            text = {
                Text(
                    "La nouvelle fiche reprend le texte, le prix et les photos, avec le coût d'achat de ta commande. " +
                        "Rien n'est publié tant que tu ne publies pas toi-même (Vinted, Leboncoin).",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    created = null
                    vintedQueue = ArrayList()
                    vintedArticle = id
                    overlayIndex = Overlay.VINTED.ordinal
                }) { Text("Publier dans Vinted intégré") }
            },
            dismissButton = { TextButton(onClick = { created = null; openEditor(id) }) { Text("Voir la fiche") } },
        )
    }

    if (editorId >= 0) {
        ArticleEditorScreen(
            articleId = editorId,
            sessionKey = "editor-$editorSession",
            aiEnabled = settings.aiEnabled,
            onClose = { editorId = -1L; vm.refreshClock() },
            onOpenOpla = { id -> editorId = -1L; oplaArticle = id; overlayIndex = Overlay.OPLA.ordinal },
            onOpenLibrary = { key -> editorId = -1L; libraryKey = key; libraryFromPreview = false; overlayIndex = Overlay.LIBRARY.ordinal },
        )
        return
    }

    val overlay = Overlay.entries[overlayIndex]
    var settingsPage by rememberSaveable { mutableStateOf<String?>(null) }
    fun close() {
        if (overlay == Overlay.SETTINGS && settingsPage != null) { settingsPage = null; return }
        overlayIndex = when {
            overlay == Overlay.SUPPLIER -> Overlay.PURCHASES.ordinal
            overlay == Overlay.SHEET && sheetFromGuided -> Overlay.GUIDED.ordinal
            overlay == Overlay.SHEET && sheetFromRegister -> Overlay.REGISTER.ordinal
            overlay == Overlay.GUIDED -> Overlay.INVENTORY.ordinal
            overlay == Overlay.LIBRARY && libraryFromPreview -> Overlay.PREVIEW.ordinal
            else -> Overlay.NONE.ordinal
        }
    }
    BackHandler(enabled = overlay != Overlay.NONE && overlay != Overlay.VINTED && overlay != Overlay.SUPPLIER && overlay != Overlay.OPLA && overlay != Overlay.DEPOP) {
        close()
    }
    val tab = Tab.entries.getOrElse(tabIndex) { Tab.HOME }
    val unread = notices.count { !it.handled }
    var supplierUrl by remember { mutableStateOf<String?>(null) }
    // Contrôle de cohérence : refait à chaque changement des fiches, ventes ou achats. Les points jugés corrects
    // par l'utilisateur (« ne plus signaler ») sont gardés dans les préférences.
    val appContext = androidx.compose.ui.platform.LocalContext.current
    val coherencePrefs = remember { appContext.getSharedPreferences("coherence", android.content.Context.MODE_PRIVATE) }
    var ignored by remember { mutableStateOf(coherencePrefs.getStringSet("ignored", emptySet()).orEmpty()) }
    val ignoreIssue: (String) -> Unit = { key ->
        ignored = ignored + key
        coherencePrefs.edit().putStringSet("ignored", ignored).apply()
    }
    // Corrections de vente : les mêmes depuis l'écran Ventes et depuis le contrôle de cohérence du Stock.
    val saleActions = remember(vm) {
        fr.vintedassistant.mobile.ui.screens.SaleActions(
            status = vm::setShippingStatus,
            cancel = vm::cancelSale,
            delete = vm::deleteSale,
            lost = vm::markLost,
            reportReturn = vm::reportReturn,
            returnTransit = vm::markReturnTransit,
            rejectReturn = vm::rejectReturn,
            receiveReturn = vm::receiveReturn,
            edit = vm::updateSale,
            moveTo = vm::moveSale,
            moveToLot = vm::moveSaleToLot,
            ignoreIssue = { key -> ignoreIssue(key) },
        )
    }
    var salesFilter by remember { mutableStateOf<fr.vintedassistant.mobile.ui.screens.SalesFilter?>(null) }
    // Notification « virements à valider » : Ventes, filtre « À valider ».
    LaunchedEffect(tabRequest, salesFilterName) {
        salesFilterName?.let { n -> fr.vintedassistant.mobile.ui.screens.SalesFilter.entries.firstOrNull { it.name == n }?.let { salesFilter = it } }
    }
    val issues = remember(articles, sales, stock, ignored) {
        val lines = stock?.products.orEmpty().flatMap { p -> p.lots.map { fr.vintedassistant.mobile.domain.Coherence.Line(it.itemId, p.name, if (it.received) it.remaining else 0) } }
        fr.vintedassistant.mobile.domain.Coherence.check(articles.orEmpty(), sales.orEmpty(), lines, System.currentTimeMillis())
            .filter { it.key !in ignored }
    }

    // Android 17 ne laisse plus bloquer l'orientation à partir de 600 dp de large : la navigation passe alors sur le
    // côté et le contenu reste à une largeur lisible.
    val wide = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= 600
    val tabIcon: @Composable (Tab) -> Unit = { t ->
        if (t == Tab.STOCK && issues.isNotEmpty()) {
            BadgedBox(badge = { Badge { Text(issues.size.toString()) } }) { Icon(t.icon, contentDescription = "${issues.size} point(s) à vérifier") }
        } else Icon(t.icon, contentDescription = null)
    }
    val selectTab: (Tab) -> Unit = { t -> tabIndex = t.ordinal; vm.refreshClock() }

    fr.vintedassistant.mobile.ui.screens.ProvideLivePlatforms {
    Row(Modifier.fillMaxSize()) {
    if (wide && overlay == Overlay.NONE) {
        NavigationRail {
            Tab.entries.forEach { t ->
                NavigationRailItem(selected = t == tab, onClick = { selectTab(t) }, icon = { tabIcon(t) }, label = { Text(t.label) })
            }
        }
    }
    Scaffold(
        modifier = Modifier.weight(1f),
        topBar = {
            TopAppBar(
                title = {
                    Text(when {
                        overlay == Overlay.SETTINGS -> fr.vintedassistant.mobile.ui.screens.settingsPageTitle(settingsPage) ?: overlay.title
                        overlay != Overlay.NONE -> overlay.title
                        else -> tab.label
                    })
                },
                navigationIcon = {
                    if (overlay != Overlay.NONE) {
                        IconButton(onClick = { close() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Retour") }
                    }
                },
                actions = {
                    if (overlay == Overlay.NONE) {
                        IconButton(onClick = { overlayIndex = Overlay.ACTIVITY.ordinal }) {
                            BadgedBox(badge = { if (unread > 0) Badge { Text(unread.coerceAtMost(99).toString()) } }) {
                                Icon(Icons.Filled.Notifications, "Activité des plateformes")
                            }
                        }
                        IconButton(onClick = { settingsPage = null; overlayIndex = Overlay.SETTINGS.ordinal }) { Icon(Icons.Filled.Settings, "Réglages") }
                    }
                },
            )
        },
        bottomBar = {
            if (!wide && overlay == Overlay.NONE) {
                NavigationBar {
                    Tab.entries.forEach { t ->
                        NavigationBarItem(selected = t == tab, onClick = { selectTab(t) }, icon = { tabIcon(t) }, label = { Text(t.label) })
                    }
                }
            }
        },
        floatingActionButton = {
            if (overlay == Overlay.NONE && tab == Tab.STOCK) {
                FloatingActionButton(onClick = { openEditor(0L) }) { Icon(Icons.Filled.Add, "Nouvel article") }
            }
        },
    ) { padding ->
        // Les navigateurs intégrés gardent toute la largeur ; le reste est centré, 720 dp au plus.
        val fullWidth = overlay == Overlay.VINTED || overlay == Overlay.SUPPLIER || overlay == Overlay.OPLA || overlay == Overlay.DEPOP
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
        val modifier = if (fullWidth) Modifier.fillMaxSize() else Modifier.widthIn(max = 720.dp).fillMaxSize()
        when (overlay) {
            Overlay.SETTINGS -> SettingsScreen(
                settings = settings,
                aiStatus = aiStatus,
                modifier = modifier,
                onUpdate = vm::updateSettings,
                onCheckAi = vm::checkAi,
                onDownloadAi = vm::downloadAi,
                onMessage = { vm.show(it) },
                exportReport = exportReport,
                onPickExport = vm::readExport,
                onConfirmExport = { vm.confirmExportImport(); close() },
                onDismissExport = vm::dismissExport,
                onOpenActivity = { overlayIndex = Overlay.ACTIVITY.ordinal },
                page = settingsPage,
                onPage = { settingsPage = it },
            )
            Overlay.CATALOG -> androidx.compose.foundation.layout.Column(
                modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) { fr.vintedassistant.mobile.ui.catalog.CatalogSection { vm.show(it) } }
            Overlay.ACTIVITY -> ActivityScreen(
                notices = notices,
                articles = articles,
                modifier = modifier,
                onHandled = vm::markNoticeHandled,
                onAllHandled = vm::markAllNoticesHandled,
                onOpenArticle = { close(); openEditor(it) },
                onOpenSales = { tabIndex = Tab.SALES.ordinal; close() },
                onOpenOffers = { overlayIndex = Overlay.OFFERS.ordinal },
            )
            Overlay.OFFERS -> fr.vintedassistant.mobile.ui.offers.FavoriteOffersScreen(modifier, onOpenArticle = ::openEditor, onMessage = vm::show, onOpenVinted = { vintedArticle = null; overlayIndex = Overlay.VINTED.ordinal })
            Overlay.PURCHASES -> PurchasesScreen(
                articles = articles,
                modifier = modifier,
                onOpenSupplier = { overlayIndex = Overlay.SUPPLIER.ordinal },
                onOpenArticle = { close(); openEditor(it) },
                onOpenWishlist = { overlayIndex = Overlay.WISHLIST.ordinal },
                onMessage = vm::show,
            )
            Overlay.REGISTER -> fr.vintedassistant.mobile.ui.screens.StockRegisterScreen(
                stock = stock,
                sales = sales.orEmpty(),
                modifier = modifier,
                onOpenSheet = { sheetKey = it; sheetFromRegister = true; sheetFromGuided = false; overlayIndex = Overlay.SHEET.ordinal },
                onOpenArticle = { openEditor(it) },
            )
            Overlay.SHEET -> fr.vintedassistant.mobile.ui.screens.StockSheetScreen(
                key = sheetKey,
                stock = stock,
                sales = sales.orEmpty(),
                modifier = modifier,
                onOpenArticle = { openEditor(it) },
                onMessage = vm::show,
            )
            Overlay.INVENTORY -> fr.vintedassistant.mobile.ui.screens.InventoryScreen(
                stock = stock,
                sales = sales.orEmpty(),
                modifier = modifier,
                onDone = { vm.show(it); close() },
                onGuided = { overlayIndex = Overlay.GUIDED.ordinal },
            )
            Overlay.GUIDED -> fr.vintedassistant.mobile.ui.screens.GuidedInventoryScreen(
                stock = stock,
                sales = sales.orEmpty(),
                modifier = modifier,
                onOpenSheet = { sheetKey = it; sheetFromGuided = true; overlayIndex = Overlay.SHEET.ordinal },
                onOpenArticle = { openEditor(it) },
            )
            Overlay.EXPRESS -> ExpressScreen(
                ids = expressIds,
                articles = articles,
                aiEnabled = settings.aiEnabled,
                modifier = modifier,
                onPublish = { ids -> vintedQueue = ArrayList(ids); vintedArticle = ids.firstOrNull(); overlayIndex = Overlay.VINTED.ordinal },
                onPublishEbay = { ids -> ebayOnly = ArrayList(ids); overlayIndex = Overlay.EBAY_BULK.ordinal },
                onOpenArticle = { openEditor(it) },
            )
            Overlay.EBAY_BULK -> fr.vintedassistant.mobile.ui.ebay.EbayBulkScreen(
                only = ebayOnly.takeIf { it.isNotEmpty() },
                modifier = modifier,
                onOpenArticle = { openEditor(it) },
            )
            Overlay.GROWTH -> fr.vintedassistant.mobile.ui.screens.GrowthScreen(
                articles = articles,
                sales = sales.orEmpty(),
                stock = stock,
                stats = dashboard,
                modifier = modifier,
                onExpress = { vm.startExpress { ids -> expressIds = ArrayList(ids); overlayIndex = Overlay.EXPRESS.ordinal } },
                onPublish = { ids -> vintedQueue = ArrayList(ids); vintedArticle = ids.firstOrNull(); overlayIndex = Overlay.VINTED.ordinal },
                onOpenArticle = { openEditor(it) },
                onOpenSupplier = { overlayIndex = Overlay.SUPPLIER.ordinal },
                onMessage = vm::show,
            )
            Overlay.SUPPLIER -> SupplierWebScreen(
                modifier = modifier,
                onClose = { supplierUrl = null; overlayIndex = Overlay.PURCHASES.ordinal },
                initialUrl = supplierUrl,
                onOpenWishlist = { overlayIndex = Overlay.WISHLIST.ordinal },
            )
            Overlay.WISHLIST -> fr.vintedassistant.mobile.ui.purchases.WishlistScreen(
                modifier = modifier,
                onOpen = { url -> supplierUrl = url; overlayIndex = Overlay.SUPPLIER.ordinal },
            )
            Overlay.BATCH -> fr.vintedassistant.mobile.ui.batch.BatchScreen(
                articles = articles, modifier = modifier, onOpenArticle = { close(); openEditor(it) },
            )
            Overlay.PLANNING -> fr.vintedassistant.mobile.ui.planning.PlanningScreen(
                articles = articles, modifier = modifier, onOpenArticle = { close(); openEditor(it) },
            )
            Overlay.MACROS -> fr.vintedassistant.mobile.ui.macro.MacroScreen(articles = articles, modifier = modifier)
            Overlay.OPTIMIZER -> fr.vintedassistant.mobile.ui.optimizer.OptimizerScreen(
                articles = articles, modifier = modifier, onOpenArticle = { close(); openEditor(it) },
            )
            Overlay.PREVIEW -> fr.vintedassistant.mobile.ui.renewal.ListingPreviewScreen(
                articleId = previewId,
                wordingChecked = ignored,
                modifier = modifier,
                onWordingOk = ignoreIssue,
                onPublished = { id, platform -> vm.publishedOn(id, platform) },
                onOpenLibrary = { key -> libraryKey = key; libraryFromPreview = true; overlayIndex = Overlay.LIBRARY.ordinal },
                onOpenArticle = ::openEditor,
            )
            Overlay.LIBRARY -> fr.vintedassistant.mobile.ui.renewal.ListingLibraryScreen(refKey = libraryKey, aiEnabled = settings.aiEnabled, modifier = modifier, onOpenArticle = ::openEditor)
            Overlay.DEPOP -> fr.vintedassistant.mobile.ui.depop.DepopWebScreen(
                articles = articles,
                origins = remember(stock) { fr.vintedassistant.mobile.ui.pieceOrigins(stock) },
                modifier = modifier,
                onOpenArticle = { close(); openEditor(it) },
                onPublished = { id, url -> vm.publishedOn(id, fr.vintedassistant.mobile.domain.SalePlatform.DEPOP.label, url) },
                onClose = { close() },
                betaAccepted = settings.betaDepopAccepted,
                onBeta = { on -> vm.updateSettings { it.copy(betaDepopAccepted = on) } },
                onImported = { pairs -> pairs.forEach { (id, url) -> vm.publishedOn(id, fr.vintedassistant.mobile.domain.SalePlatform.DEPOP.label, url) } },
            )
            Overlay.OPLA -> fr.vintedassistant.mobile.ui.opla.OplaWebScreen(
                articles = articles,
                modifier = modifier,
                introSeen = settings.oplaIntroSeen,
                onIntroSeen = { vm.updateSettings { it.copy(oplaIntroSeen = true) } },
                onOpenArticle = { oplaArticle = null; close(); openEditor(it) },
                onPublished = { id, url -> vm.publishedOn(id, fr.vintedassistant.mobile.domain.SalePlatform.OPLA.label, url) },
                onGone = { ids -> vm.listingGone(ids, fr.vintedassistant.mobile.domain.SalePlatform.OPLA.label) },
                onClose = { oplaArticle = null; close() },
                message = message,
                onDismissMessage = vm::dismissMessage,
                initialArticleId = oplaArticle,
                // Bêta « Remplir » arrêtée le 9 décembre : Opla refuse les annonces qu'elle remplit (article 17).
                betaAccepted = false,
                onBeta = { vm.updateSettings { it.copy(betaOplaAccepted = false) } },
            )
            Overlay.VINTED -> VintedWebScreen(
                articles = articles,
                initialArticleId = vintedArticle,
                accepted = settings.betaVintedAccepted,
                modifier = modifier,
                onAccept = { vm.updateSettings { it.copy(betaVintedAccepted = true) } },
                onPublished = vm::markPublishedOrRepublished,
                onLinkArticle = vm::linkArticle,
                onClose = { vintedQueue = ArrayList(); close() },
                queue = vintedQueue,
                origins = remember(stock) { fr.vintedassistant.mobile.ui.pieceOrigins(stock) },
                onFavoritesRead = { vm.show(it); overlayIndex = Overlay.OFFERS.ordinal },
            )
            Overlay.NONE -> when (tab) {
                Tab.HOME -> DashboardScreen(
                    stats = dashboard,
                    contributionRateBp = settings.contributionRateBp,
                    message = message,
                    onDismissMessage = vm::dismissMessage,
                    modifier = modifier,
                    onOpenArticle = ::openEditor,
                    findings = findings,
                    sales = sales.orEmpty(),
                    onOpenSales = { tabIndex = Tab.SALES.ordinal },
                    onOpenFunds = { salesFilter = fr.vintedassistant.mobile.ui.screens.SalesFilter.REVIEW; tabIndex = Tab.SALES.ordinal },
                    onOpenRepublish = { tabIndex = Tab.REPUBLISH.ordinal },
                    restock = restock,
                    monthlyGoalEuros = settings.monthlyGoalEuros,
                    board = board,
                    stock = stock,
                    onOpenPurchases = { overlayIndex = Overlay.PURCHASES.ordinal },
                    onOpenStock = { tabIndex = Tab.STOCK.ordinal },
                    onComparePlatform = { p -> stockCompare = p; tabIndex = Tab.STOCK.ordinal },
                    onOpenGrowth = { overlayIndex = Overlay.GROWTH.ordinal },
                    articles = articles.orEmpty(),
                    issues = issues.size,
                    checkFigures = true,
                )
                Tab.STOCK -> StockScreen(
                    compareRequest = stockCompare,
                    onCompareShown = { stockCompare = null },
                    articles = articles,
                    stock = stock,
                    message = message,
                    onDismissMessage = vm::dismissMessage,
                    modifier = modifier,
                    sales = sales.orEmpty(),
                    issues = issues,
                    parents = parentModels,
                    markups = settings.markups,
                    actions = StockActions(
                        openArticle = ::openEditor,
                        openPurchases = { overlayIndex = Overlay.PURCHASES.ordinal },
                        openVinted = { vintedQueue = ArrayList(); vintedArticle = null; overlayIndex = Overlay.VINTED.ordinal },
                        openOpla = { oplaArticle = null; overlayIndex = Overlay.OPLA.ordinal },
                        openDepop = { overlayIndex = Overlay.DEPOP.ordinal },
                        openBatch = { overlayIndex = Overlay.BATCH.ordinal },
                        openOptimizer = { overlayIndex = Overlay.OPTIMIZER.ordinal },
                        openPlanning = { overlayIndex = Overlay.PLANNING.ordinal },
                        openCatalog = { overlayIndex = Overlay.CATALOG.ordinal },
                        openMacros = { overlayIndex = Overlay.MACROS.ordinal },
                        openEbayBulk = { ebayOnly = ArrayList(); overlayIndex = Overlay.EBAY_BULK.ordinal },
                        relaunch = { templateId, itemId -> vm.relaunch(templateId, itemId) { created = it } },
                        draftFromPurchase = { itemId -> vm.draftFromPurchase(itemId, ::openEditor) },
                        link = { a, lot -> vm.linkToPurchase(a.id, lot.itemId, a.title, lot.landedUnitCents) },
                        takeOver = { a, lot, holder, delete -> vm.takeOverPurchase(a.id, lot.itemId, a.title, holder.id, holder.title, delete) },
                        deleteSale = { id -> vm.deleteDuplicateSale(id) },
                        swap = { a, b -> vm.swapPurchases(a.id, a.title, b.id, b.title) },
                        ignoreIssue = ignoreIssue,
                        saleActions = saleActions,
                        openSales = { f -> salesFilter = f; tabIndex = Tab.SALES.ordinal },
                        markReceived = { orderId -> vm.setOrderReceived(orderId, true) },
                        inventory = { overlayIndex = Overlay.INVENTORY.ordinal },
                        register = { overlayIndex = Overlay.REGISTER.ordinal },
                        openSheet = { key -> sheetKey = key; sheetFromRegister = false; sheetFromGuided = false; overlayIndex = Overlay.SHEET.ordinal },
                        expressAll = { vm.startExpress { ids -> expressIds = ArrayList(ids); overlayIndex = Overlay.EXPRESS.ordinal } },
                        addToEbay = { templateId, itemIds, sku -> vm.addFreePiecesToEbay(templateId, itemIds, sku) },
                        listingGone = vm::listingGone,
                        checkEbay = if (appContext.container().ebay.vault.connected) vm::checkEbayListings else null,
                        alignEbay = vm::alignEbay,
                        ebayReview = { appContext.container().ebay.lastReview },
                        validateModel = vm::validateModel,
                    ),
                )
                Tab.REPUBLISH -> RepublishScreen(
                    plan = plan,
                    stagnant = dashboard?.stagnant.orEmpty(),
                    settings = settings,
                    modifier = modifier,
                    wordingChecked = ignored,
                    onWordingOk = ignoreIssue,
                    onUpdateSettings = vm::updateSettings,
                    onUpdated = vm::markUpdated,
                    onRepublished = vm::markRepublished,
                    onPrepare = { id -> previewId = id; overlayIndex = Overlay.PREVIEW.ordinal },
                    onApplyPrice = vm::applyPrice,
                    onApplyAllPrices = vm::applyPrices,
                    onOpenArticle = ::openEditor,
                    onOpenInVinted = { id -> vintedQueue = ArrayList(); vintedArticle = id; overlayIndex = Overlay.VINTED.ordinal },
                    onRepublishAll = { ids -> vintedQueue = ArrayList(ids); vintedArticle = ids.firstOrNull(); overlayIndex = Overlay.VINTED.ordinal },
                )
                Tab.SALES -> SalesScreen(
                    sales = sales,
                    contributionRateBp = settings.contributionRateBp,
                    netParams = settings.netMargin,
                    modifier = modifier,
                    onAttachLabel = vm::attachLabel,
                    orders = orders,
                    onAttachPurchase = vm::attachSaleToPurchase,
                    actions = saleActions,
                    articles = articles.orEmpty(),
                    stock = stock,
                    duplicates = issues.filter { it.kind == fr.vintedassistant.mobile.domain.Coherence.Kind.DUPLICATE_SALE },
                    message = message,
                    onDismissMessage = vm::dismissMessage,
                    requestedFilter = salesFilter,
                    onFilterConsumed = { salesFilter = null },
                )
            }
        }
        }
    }
    }
    }
}

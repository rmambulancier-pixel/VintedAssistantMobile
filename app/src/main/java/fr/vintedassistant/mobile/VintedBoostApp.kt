package fr.vintedassistant.mobile

import android.app.Application
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import android.content.Context
import fr.vintedassistant.mobile.ai.ListingAssistant
import fr.vintedassistant.mobile.data.ArticleRepository
import fr.vintedassistant.mobile.data.SettingsStore
import fr.vintedassistant.mobile.data.files.LabelStore
import fr.vintedassistant.mobile.data.files.PhotoStore
import fr.vintedassistant.mobile.data.legacy.LegacyInventoryImporter
import fr.vintedassistant.mobile.data.local.VintedBoostDatabase
import fr.vintedassistant.mobile.reminders.RepublishReminder
import kotlinx.coroutines.flow.first

class VintedBoostApp : Application() {
    /** Créé à la première utilisation, une seule fois pour toute l'application. */
    val container: AppContainer by lazy { AppContainer(this) }
    /** Accès direct de Muse par Tailscale (démarré seulement si activé dans Réglages). */
    val museServer: fr.vintedassistant.mobile.data.muse.MuseServer by lazy { fr.vintedassistant.mobile.data.muse.MuseServer(this) }

    override fun onCreate() {
        super.onCreate()
        // Suivi des erreurs : un plantage est noté avant que l'appli se ferme, puis Android le traite comme d'habitude.
        runCatching {
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, error ->
                fr.vintedassistant.mobile.data.ErrorStore.get(this).recordNow(
                    fr.vintedassistant.mobile.domain.ErrorLog.Entry(
                        at = System.currentTimeMillis(),
                        source = fr.vintedassistant.mobile.domain.ErrorLog.Source.CRASH,
                        version = fr.vintedassistant.mobile.data.ErrorStore.get(this).version,
                        message = fr.vintedassistant.mobile.domain.ErrorLog.headline(error).take(500),
                        detail = fr.vintedassistant.mobile.domain.ErrorLog.stack(error, 80),
                        where = "fil ${thread.name}",
                    ),
                )
                previous?.uncaughtException(thread, error)
            }
            fr.vintedassistant.mobile.data.ErrorStore.get(this).importExitReasons()
        }
        // Une tâche planifiée qui échoue (WorkManager indisponible, coffre illisible) ne doit jamais empêcher l'appli de s'ouvrir.
        runCatching { RepublishReminder.createChannel(this) }
        runCatching { fr.vintedassistant.mobile.reminders.ShippingReminder.schedule(this) }
        runCatching { fr.vintedassistant.mobile.reminders.AutoBackup.schedule(this) }
        runCatching { watchWidget() }
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch { runCatching { container.watchFreshness(this@VintedBoostApp) } }
        runCatching { watchNetMargin() }
        runCatching { watchMuse() }
        runCatching { watchNextPiece() }
        // 1.77.0 : une fiche par bijou ; brouillons en double fusionnés (idempotent, copie de la base avant).
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            runCatching { fr.vintedassistant.mobile.data.DraftMergeRunner.run(this@VintedBoostApp) }
        }
        // eBay : synchronisation régulière, et immédiate après une vente enregistrée ailleurs.
        runCatching {
            container.articleRepository.onSaleRecorded = { fr.vintedassistant.mobile.data.ebay.EbaySyncWorker.now(this) }
            if (container.ebay.vault.connected) {
                fr.vintedassistant.mobile.data.ebay.EbaySyncWorker.schedule(this)
                fr.vintedassistant.mobile.data.ebay.EbayAutopilotWorker.schedule(this)
            }
        }
    }

    /**
     * Muse : synchronisation vers Drive 30 s après un changement (une seule pour une rafale de changements) et
     * au moins une fois par jour ; serveur Tailscale s'il est activé.
     */
    @OptIn(kotlinx.coroutines.FlowPreview::class)
    private fun watchMuse() {
        val muse = container.muse
        if (muse.syncEnabled) fr.vintedassistant.mobile.data.muse.MuseSyncWorker.schedule(this)
        if (muse.serverEnabled) museServer.start()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
        scope.launch {
            kotlinx.coroutines.flow.combine(
                container.articleRepository.articles,
                container.articleRepository.sales,
                container.purchaseRepository.orders,
                container.articleRepository.platformListings,
            ) { _, _, _, _ -> Unit }
                .debounce(30_000)
                .collect { if (muse.syncEnabled) fr.vintedassistant.mobile.data.muse.MuseSyncWorker.now(this@VintedBoostApp) }
        }
    }

    /**
     * Bénéfice net (Coffre#25) : à chaque changement d'une vente, d'une fiche (prix, offre acceptée) ou des réglages
     * (ACRE, impôt), recalcul et notification immédiate des ventes et fiches passées orange ou rouge. Le processus
     * tourne aussi quand une vente arrive en arrière-plan (lecture des notifications, synchronisation eBay).
     */
    @OptIn(kotlinx.coroutines.FlowPreview::class)
    private fun watchNetMargin() {
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
        scope.launch {
            kotlinx.coroutines.flow.combine(
                container.articleRepository.articles,
                container.articleRepository.sales,
                container.settingsStore.settings,
                container.purchaseRepository.orders,
            ) { a, s, st, o -> listOf(a, s, st.netMargin, o) }
                .debounce(1_500)
                .collect { l ->
                    @Suppress("UNCHECKED_CAST") val a = l[0] as List<fr.vintedassistant.mobile.domain.Article>
                    @Suppress("UNCHECKED_CAST") val s = l[1] as List<fr.vintedassistant.mobile.domain.Sale>
                    val p = l[2] as fr.vintedassistant.mobile.domain.NetMargin.Params
                    @Suppress("UNCHECKED_CAST") val o = l[3] as List<fr.vintedassistant.mobile.domain.PurchaseOrder>
                    // 1.77.0 : plancher des fiches au coût moyen pondéré du stock restant de leur bijou.
                    val stock = fr.vintedassistant.mobile.domain.StockLedger.build(o, a)
                    val weighted = a.mapNotNull { art -> stock.productOf(art)?.weightedCostCents?.let { art.id to it } }.toMap()
                    runCatching { fr.vintedassistant.mobile.notifications.NetMarginNotifier.check(this@VintedBoostApp, s, a, p, weighted, container.favoriteOffers.terms.first().packagingCents) }
                }
        }
    }

    /** Exemplaire suivant (1.76.4) : chaque vente nouvelle prépare la fiche de la pièce suivante en réserve. */
    @OptIn(kotlinx.coroutines.FlowPreview::class)
    private fun watchNextPiece() {
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
        scope.launch {
            container.articleRepository.sales.debounce(3_000).collect { sales ->
                runCatching { fr.vintedassistant.mobile.data.NextPieceRunner.onSales(this@VintedBoostApp, sales) }
            }
        }
    }

    /** Le widget suit les données : une vente, un colis déposé, une fiche publiée le mettent à jour (2 s après). */
    @OptIn(kotlinx.coroutines.FlowPreview::class)
    private fun watchWidget() {
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
        scope.launch {
            kotlinx.coroutines.flow.combine(
                container.articleRepository.articles,
                container.articleRepository.sales,
                container.purchaseRepository.orders,
                container.settingsStore.settings,
                kotlinx.coroutines.flow.combine(container.supplies.items, container.articleRepository.platformListings) { _, _ -> Unit },
            ) { _, _, _, _, _ -> Unit }
                .debounce(2_000)
                .collect {
                    fr.vintedassistant.mobile.widget.SalesWidget.refresh(this@VintedBoostApp)
                    fr.vintedassistant.mobile.exchange.CentreExchange.notifyCentre(this@VintedBoostApp)
                    fr.vintedassistant.mobile.widget.EtalCompactWidget.refresh(this@VintedBoostApp)
                }
        }
    }
}

/**
 * Assemblage des dépendances, fait à la main : plus lisible et plus léger
 * qu'un framework d'injection tant que l'application reste de cette taille.
 */
class AppContainer(context: Context) {
    private val database = VintedBoostDatabase.create(context)
    private val legacyPrefs = context.getSharedPreferences(LegacyInventoryImporter.PREFS_NAME, Context.MODE_PRIVATE)

    val photoStore = PhotoStore(context)
    val labelStore = LabelStore(context)
    val settingsStore = SettingsStore(context.getSharedPreferences(SettingsStore.PREFS_NAME, Context.MODE_PRIVATE))
    /** Publications Facebook et Instagram, dans les réglages : sauvegardées avec eux. */
    val bankChoices = fr.vintedassistant.mobile.data.BankChoices(context.getSharedPreferences(SettingsStore.PREFS_NAME, Context.MODE_PRIVATE))
    val showcase = fr.vintedassistant.mobile.data.ShowcaseStore(context.getSharedPreferences(SettingsStore.PREFS_NAME, Context.MODE_PRIVATE))
    val assistant = ListingAssistant(context)
    val photoEnhancer = fr.vintedassistant.mobile.data.files.PhotoEnhancer(context)
    val labelScanner = fr.vintedassistant.mobile.data.files.LabelScanner(context)

    val purchaseRepository = fr.vintedassistant.mobile.data.PurchaseRepository(database, photoStore)
    /** Rattachements d'achat entre variantes d'un même produit, vérifiés et corrigés (photo identique ou IA). */
    val linkAuditor by lazy { fr.vintedassistant.mobile.data.LinkAuditor(context, articleRepository, purchaseRepository, photoStore, assistant) }

    val articleRepository = ArticleRepository(
        db = database,
        importer = LegacyInventoryImporter(legacyPrefs, database.articleDao()),
        photoStore = photoStore,
        labelStore = labelStore,
    )

    /** Textes et lots de photos préparés par bijou, et fiche de l'exemplaire suivant après une vente. */
    val listingLibrary = fr.vintedassistant.mobile.data.ListingLibrary(database, photoStore)
    val prepareNextListing = fr.vintedassistant.mobile.data.PrepareNextListing(database, articleRepository, purchaseRepository, listingLibrary)

    val republishPlans by lazy { fr.vintedassistant.mobile.data.RepublishPlans(articleRepository, purchaseRepository, settingsStore) }

    val corrections = fr.vintedassistant.mobile.data.Corrections(articleRepository, purchaseRepository)

    val wishes = fr.vintedassistant.mobile.data.WishRepository(database, photoStore)

    val supplies = fr.vintedassistant.mobile.data.SupplyRepository(database)

    val ebay: fr.vintedassistant.mobile.data.ebay.EbayService by lazy {
        val vault = fr.vintedassistant.mobile.data.ebay.EbayVault(context)
        fr.vintedassistant.mobile.data.ebay.EbayService(vault, fr.vintedassistant.mobile.data.ebay.EbayClient(vault), articleRepository, photoStore,
            // Même liste que l'écran Stock : une mention validée là-bas ne retient plus la remise en ligne.
            wordingChecked = { context.getSharedPreferences("coherence", Context.MODE_PRIVATE).getStringSet("ignored", emptySet()).orEmpty() },
            marginProblem = { price, cost ->
                val s = settingsStore.current()
                val packaging = fr.vintedassistant.mobile.domain.Supplies.forecastCents(supplies.items.first(), articleRepository.sales.first(), "eBay", s.packagingDefaultCents)
                fr.vintedassistant.mobile.domain.EbayAutopilot.marginProblem(
                    price, cost, packaging, fr.vintedassistant.mobile.domain.EbayShipping(vault.freeShippingCents, s.ebayChargedCents, s.ebayLabelCents), s.netMargin,
                )
            },
            labelCents = { settingsStore.current().ebayLabelCents },
            chargedCents = { settingsStore.current().ebayChargedCents })
    }

    fun watchFreshness(context: Context) = fr.vintedassistant.mobile.data.Freshness.watch(context, database)

    val incidents = fr.vintedassistant.mobile.data.IncidentStore(context)
    /** Cadencement des tâches automatiques (HumanScheduler). */
    val pacer = fr.vintedassistant.mobile.scheduler.Pacer(context, database.schedulerStateDao())

    /** Offres sur favoris : marge vérifiée, file cadencée, envoi à la main. */
    val favoriteOffers = fr.vintedassistant.mobile.data.FavoriteOffers(database, articleRepository, supplies, settingsStore, pacer, fr.vintedassistant.mobile.data.VintedTitles(context))

    val dataExport = fr.vintedassistant.mobile.data.DataExport(context, database, articleRepository, purchaseRepository, incidents, supplies)

    val muse = fr.vintedassistant.mobile.data.muse.MuseLink(context)
    val registerChoices = fr.vintedassistant.mobile.data.RegisterChoices(context)

    val costCorrections = fr.vintedassistant.mobile.data.CostCorrections(database, context.getSharedPreferences(SettingsStore.PREFS_NAME, Context.MODE_PRIVATE))

    val backup = fr.vintedassistant.mobile.data.Backup(
        context = context,
        db = database,
        settingsPrefs = context.getSharedPreferences(SettingsStore.PREFS_NAME, Context.MODE_PRIVATE),
        closeDatabase = { database.close() },
    )

    val museImporter = fr.vintedassistant.mobile.data.muse.MuseImporter(context, articleRepository, { v -> backup.saveToDownloads(v, prefix = "avant-muse") })
}

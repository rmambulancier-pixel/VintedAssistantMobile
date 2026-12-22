package fr.vintedassistant.mobile.ui

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import fr.vintedassistant.mobile.VintedBoostApp
import fr.vintedassistant.mobile.ai.AiAvailability
import fr.vintedassistant.mobile.ai.ListingAssistant
import fr.vintedassistant.mobile.data.AppSettings
import fr.vintedassistant.mobile.data.ArticleRepository
import fr.vintedassistant.mobile.data.SettingsStore
import fr.vintedassistant.mobile.data.PurchaseRepository
import fr.vintedassistant.mobile.domain.StockLedger
import fr.vintedassistant.mobile.domain.StockOverview
import fr.vintedassistant.mobile.data.legacy.LegacyInventoryImporter.Outcome
import fr.vintedassistant.mobile.domain.Article
import fr.vintedassistant.mobile.domain.DashboardStats
import fr.vintedassistant.mobile.domain.RepublishPlan
import fr.vintedassistant.mobile.domain.RepublishPlanner
import fr.vintedassistant.mobile.domain.Sale
import fr.vintedassistant.mobile.domain.ShippingStatus
import fr.vintedassistant.mobile.domain.VintedNotice
import fr.vintedassistant.mobile.data.importer.ExportReport
import fr.vintedassistant.mobile.data.importer.VintedExportParser
import kotlinx.coroutines.withContext
import fr.vintedassistant.mobile.domain.computeDashboard
import fr.vintedassistant.mobile.reminders.RepublishReminder
import fr.vintedassistant.mobile.domain.SalePlatform
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** État partagé par les onglets : stock, ventes, tableau de bord, plan de republication, réglages. */
class MainViewModel(
    private val appContext: Context,
    private val repository: ArticleRepository,
    private val settingsStore: SettingsStore,
    private val assistant: ListingAssistant,
    private val purchases: PurchaseRepository,
    private val supplies: fr.vintedassistant.mobile.data.SupplyRepository,
) : ViewModel() {

    private val clock = MutableStateFlow(System.currentTimeMillis())
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _aiStatus = MutableStateFlow<AiAvailability?>(null)
    val aiStatus: StateFlow<AiAvailability?> = _aiStatus.asStateFlow()

    val settings: StateFlow<AppSettings> = settingsStore.settings

    val articles: StateFlow<List<Article>?> =
        repository.articles.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val sales: StateFlow<List<Sale>?> =
        repository.sales.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val parentModels: StateFlow<List<fr.vintedassistant.mobile.domain.ParentModel>> =
        repository.parentModels.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Regroupement validé par l'utilisateur (issue #5, étape 3) : modèle créé ou complété, exemplaires rattachés. */
    fun validateModel(existingId: Long?, title: String, referencePriceCents: Long?, groupKey: String, articleIds: List<Long>) =
        launchSafely("Validation du modèle impossible.") {
            repository.validateModel(existingId, title, referencePriceCents, groupKey, articleIds)
            _message.value = "Modèle « ${title.trim().take(40)} » validé : ${articleIds.size} exemplaire(s) rattaché(s)."
        }

    val notices: StateFlow<List<VintedNotice>> =
        repository.notices.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _exportReport = MutableStateFlow<ExportReport?>(null)
    val exportReport: StateFlow<ExportReport?> = _exportReport.asStateFlow()

    val dashboard: StateFlow<DashboardStats?> =
        combine(
            combine(repository.articles, repository.sales, ::Pair),
            settingsStore.settings, clock, supplies.items, repository.platformListings,
        ) { (a, s), st, now, sup, l ->
            computeDashboard(a, s, st.dashboard, now, supplies = sup, listings = l)
        }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Stock pièce par pièce : achats fournisseur croisés avec les fiches. */
    val stock: StateFlow<StockOverview?> =
        combine(purchases.orders, repository.articles) { o, a -> StockLedger.build(o, a) }
            .flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Points à vérifier (doublons, fiches sans lien, ventes sans achat…), affichés sur l'accueil. */
    val findings: StateFlow<List<fr.vintedassistant.mobile.domain.DataAudit.Finding>> =
        combine(repository.articles, repository.sales, stock, repository.platformListings) { a, s, st, l ->
            fr.vintedassistant.mobile.domain.DataAudit.findings(a, s, st, l)
        }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Stock en blocs : chez moi, en réassort, en route vers l'acheteur, terminées. */
    val board: StateFlow<fr.vintedassistant.mobile.domain.StockBoard?> =
        combine(stock, repository.sales, clock) { st, s, _ -> st?.let { fr.vintedassistant.mobile.domain.StockBoard.build(it, s) } }
            .flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Bijoux à racheter : vendus au moins deux fois, presque plus de stock. */
    val restock: StateFlow<List<fr.vintedassistant.mobile.domain.Restock.Advice>> =
        combine(stock, repository.sales) { st, s -> if (st == null) emptyList() else fr.vintedassistant.mobile.domain.Restock.advise(st, s) }
            .flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val republishPlan: StateFlow<RepublishPlan?> =
        combine(repository.articles, repository.republishedTimestamps, settingsStore.settings, clock, repository.platformListings) { a, t, st, now, l ->
            RepublishPlanner.plan(a, t, st.republish, now, listings = l)
        }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        viewModelScope.launch {
            val outcome = try {
                repository.importLegacyIfNeeded()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Outcome.Failed("La reprise des données de l'ancienne version a échoué. Elles sont conservées.")
            }
            describe(outcome)?.let { _message.value = it }
            // Lignes d'achat fantômes (récapitulatif de page lu comme un bijou) : retirées.
            try {
                val n = purchases.removeSuspiciousLines()
                if (n > 0) _message.value = "$n ligne(s) d'achat fantôme(s) retirée(s) du stock (récapitulatif de page lu comme un bijou)."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Non bloquant.
            }
            // Colis expédiés sans nouvelle depuis longtemps : livrés d'office (sinon « en route » pour toujours).
            try {
                val n = repository.settleDeliveries()
                if (n > 0) _message.value = "$n vente(s) expédiée(s) depuis plus de ${fr.vintedassistant.mobile.domain.SaleRules.PRESUMED_DELIVERED_DAYS} jours passée(s) « Livrée »."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Non bloquant.
            }
            // Annonce eBay non groupée d'une pièce vendue ailleurs : elle passe sur une pièce identique encore en stock.
            try {
                val n = repository.handOver()
                if (n > 0) _message.value = "$n annonce(s) eBay d'une pièce vendue passée(s) sur une pièce identique encore en stock : rien à retirer."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Non bloquant.
            }
            // Remise en ordre des imports des versions précédentes (sans effet si déjà fait).
            try {
                val r = repository.vintedImports.cleanUpImportedData()
                val parts = buildList {
                    if (r.salesCreated > 0) add("${r.salesCreated} vente(s) passée(s) ajoutée(s) au tableau de bord")
                    if (r.keywordsMoved > 0) add("mots-clés séparés de la description sur ${r.keywordsMoved} fiche(s)")
                    if (r.photosRemoved > 0) add("${r.photosRemoved} photo(s) de profil retirée(s) des fiches")
                }
                if (parts.isNotEmpty()) _message.value = parts.joinToString(", ").replaceFirstChar { it.uppercase() } + "."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Non bloquant : l'application reste utilisable.
            }
        }
    }

    /** Recalcule ce qui dépend de l'heure (articles qui stagnent, plan du jour). */
    fun refreshClock() {
        clock.value = System.currentTimeMillis()
    }

    fun dismissMessage() {
        _message.value = null
    }

    fun show(message: String) {
        _message.value = message
    }

    fun markRepublished(id: Long) = launchSafely("Impossible d'enregistrer la republication.") {
        repository.markRepublished(id)
        refreshClock()
    }

    fun applyPrice(id: Long, cents: Long) = applyPrices(listOf(id to cents))

    val orders: StateFlow<List<fr.vintedassistant.mobile.domain.PurchaseOrder>> =
        purchases.orders.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun attachSaleToPurchase(saleId: Long, itemId: Long) = launchSafely("Rattachement impossible.") {
        purchases.attachSaleToPurchase(saleId, itemId)
        _message.value = "Vente rattachée : fiche « Vendu » créée pour la pièce envoyée, coût d'achat repris."
    }

    /** Pilote des prix : toutes les baisses conseillées appliquées d'un geste. */
    /**
     * Baisses de prix : la fiche prend le nouveau prix ; une annonce eBay en ligne le prend aussi (toute l'annonce,
     * donc toutes ses pièces). Vinted et Leboncoin n'ont pas d'accès autorisé : le message dit où le changer à la main.
     */
    fun applyPrices(prices: List<Pair<Long, Long>>) = launchSafely("Impossible de changer les prix.") {
        prices.forEach { (id, cents) -> repository.applyPrice(id, cents) }
        refreshClock()
        val live = repository.platformListings.first().filter { it.live && it.articleId in prices.map { p -> p.first }.toSet() }
        val ebayIds = live.filter { SalePlatform.of(it.platform) == SalePlatform.EBAY }.map { it.articleId }.toSet()
        var ebayDone = 0
        var ebayError: String? = null
        val ebay = appContext.container().ebay
        // Une seule fois par annonce eBay (plusieurs fiches peuvent partager la même).
        val seenSku = mutableSetOf<String>()
        for ((id, cents) in prices.filter { it.first in ebayIds }) {
            val sku = live.firstOrNull { it.articleId == id && SalePlatform.of(it.platform) == SalePlatform.EBAY }?.sku.orEmpty()
            if (sku.isNotBlank() && !seenSku.add(sku)) continue
            // Livraison offerte : le prix de la fiche (port en plus) devient le palier « ,90 » port compris.
            try { ebay.changePrice(id, ebay.ebayPrice(cents)); ebayDone++ } catch (e: CancellationException) { throw e } catch (e: Exception) { ebayError = e.message }
        }
        val manual = live.filter { SalePlatform.of(it.platform) != SalePlatform.EBAY }
            .groupBy({ SalePlatform.of(it.platform).label }, { it.articleId }).mapValues { it.value.distinct().size }
        _message.value = buildString {
            append("${prices.size} prix mis à jour dans Étal.")
            if (ebayDone > 0) append(" eBay : $ebayDone annonce(s) changée(s) aussi.")
            ebayError?.let { append(" eBay a refusé un changement : $it.") }
            if (manual.isNotEmpty()) append(" À changer toi-même : " + manual.entries.joinToString(", ") { "${it.value} sur ${it.key}" } + ".")
        }
    }

    /** Annonce publiée par l'utilisateur dans l'appli de la plateforme (Opla intégré) : notée en ligne, au prix de la fiche. */
    fun publishedOn(articleId: Long, platform: String, url: String = "") = launchReporting("Impossible d'enregistrer la publication.") {
        val a = repository.getArticle(articleId) ?: return@launchReporting
        repository.publishOn(articleId, platform, a.priceCents, url)
        _message.value = "« ${a.title.take(50)} » noté en ligne sur $platform à ${fr.vintedassistant.mobile.domain.Money.formatEuros(a.priceCents)}."
    }

    /**
     * Annonce absente de la plateforme (comparaison du stock) : elle sort des annonces en ligne d'Étal. Les fiches
     * restent en stock : en vente sur leurs autres plateformes, sinon en brouillon, prêtes à remettre en vente.
     */
    fun listingGone(articleIds: List<Long>, platform: String) = launchReporting("Impossible de mettre à jour l'annonce.") {
        articleIds.forEach { repository.removeFrom(it, platform) }
        val after = repository.articles.first().filter { it.id in articleIds }
        val drafts = after.count { it.status == fr.vintedassistant.mobile.domain.ArticleStatus.DRAFT }
        val label = SalePlatform.of(platform).label
        _message.value = "Annonce $label sortie d'Étal." + when {
            drafts == 0 -> " La pièce reste en vente ailleurs."
            after.size == 1 -> " La fiche repasse en brouillon : remets-la en vente quand tu veux."
            else -> " $drafts fiche(s) repassent en brouillon."
        }
    }

    /** Relecture des annonces eBay : commandes d'abord (une vente n'est pas une annonce « terminée »), puis chaque offre. */
    fun checkEbayListings(onResult: (String, List<fr.vintedassistant.mobile.domain.EbayCheck.Review>) -> Unit) {
        viewModelScope.launch {
            val ebay = appContext.container().ebay
            val text = try {
                ebay.sync(check = false)
                ebay.checkListings()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "Contrôle eBay impossible : ${e.message ?: "erreur réseau"}."
            }
            onResult(text, ebay.lastReview)
        }
    }

    /** Quantité eBay remontée au nombre de pièces qu'Étal a pour l'annonce [offerId]. */
    fun alignEbay(offerId: String, onResult: (String, List<fr.vintedassistant.mobile.domain.EbayCheck.Review>) -> Unit) {
        viewModelScope.launch {
            val ebay = appContext.container().ebay
            val text = try {
                ebay.align(offerId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.message ?: "eBay a refusé le changement."
            }
            onResult(text, ebay.lastReview)
        }
    }

    /** Phrase qui dit ce qu'est devenue la pièce après une correction de vente. */
    private fun pieceText(o: fr.vintedassistant.mobile.data.ArticleRepository.PieceOutcome?): String {
        o ?: return ""
        val t = "« ${o.title.take(50)} »"
        return when {
            o.stillSold -> " $t reste vendue : une autre vente la tient."
            o.status == fr.vintedassistant.mobile.domain.ArticleStatus.ONLINE ->
                " $t revient en stock" + (o.livePlatforms.distinct().takeIf { it.isNotEmpty() }?.let { ", en vente sur ${it.joinToString(", ")} : vérifie que l'annonce y est bien en ligne." } ?: ", en vente.")
            o.status == fr.vintedassistant.mobile.domain.ArticleStatus.DRAFT -> " $t revient en stock, en brouillon : remets-la en vente."
            else -> " $t : ${o.status.display.lowercase()}."
        }
    }

    /** Comme [launchSafely], mais une règle refusée (pièce revendue, plus en stock…) donne son explication. */
    private fun launchReporting(errorMessage: String, block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalStateException) {
                _message.value = e.message ?: errorMessage
            } catch (e: Exception) {
                fr.vintedassistant.mobile.data.ErrorStore.record(appContext, fr.vintedassistant.mobile.domain.ErrorLog.Source.ACTION, errorMessage, e)
                _message.value = errorMessage
            }
        }
    }

    fun setShippingStatus(saleId: Long, status: ShippingStatus) = launchReporting("Impossible de changer l'état du colis.") {
        val before = repository.getSale(saleId)?.shippingStatus
        val o = repository.setShippingStatus(saleId, status)
        when {
            status == ShippingStatus.CANCELLED -> _message.value = "Vente annulée : elle ne compte plus." + pieceText(o)
            before == ShippingStatus.CANCELLED.label -> _message.value = "Vente rétablie" + (o?.let { " : « ${it.title.take(50)} » est de nouveau vendue." } ?: ".")
        }
    }

    fun cancelSale(saleId: Long) = setShippingStatus(saleId, ShippingStatus.CANCELLED)

    fun reportReturn(saleId: Long, kind: String, reason: String) = launchReporting("Retour non enregistré.") {
        if (repository.reportReturn(saleId, kind, reason)) {
            _message.value = if (kind == fr.vintedassistant.mobile.domain.ReturnFlow.UNCLAIMED)
                "Colis non récupéré enregistré : en retour vers toi, la vente compte toujours jusqu'à réception."
            else "Litige retour enregistré : la vente compte toujours jusqu'à réception du retour."
        }
    }

    fun markReturnTransit(saleId: Long) = launchReporting("Retour non mis à jour.") {
        if (repository.markReturnTransit(saleId)) _message.value = "Retour en transit vers toi."
    }

    fun rejectReturn(saleId: Long) = launchReporting("Retour non mis à jour.") {
        if (repository.rejectReturn(saleId)) _message.value = "Litige rejeté : vente maintenue livrée."
    }

    fun receiveReturn(saleId: Long, condition: String, decision: fr.vintedassistant.mobile.domain.ReturnFlow.Decision) =
        launchReporting("Réception du retour impossible.") {
            val o = repository.receiveReturn(saleId, condition, decision)
            _message.value = "Retour reçu : vente annulée et remboursée, elle ne compte plus." + pieceText(o) +
                " Pense au remboursement sur la plateforme."
        }

    fun deleteSale(saleId: Long) = launchReporting("Suppression impossible.") {
        val o = repository.deleteSale(saleId)
        _message.value = "Vente supprimée." + pieceText(o)
    }

    fun markLost(saleId: Long, receivedCents: Long) = launchReporting("Impossible d'enregistrer le colis perdu.") {
        repository.markLost(saleId, receivedCents)
        _message.value = "Colis perdu enregistré : la pièce reste sortie du stock, la vente compte pour " +
            "${fr.vintedassistant.mobile.domain.Money.formatEuros(receivedCents)}."
    }

    fun updateSale(saleId: Long, priceCents: Long, feesCents: Long, buyer: String) = launchReporting("Vente non modifiée.") {
        repository.updateSale(saleId, priceCents, feesCents, buyer)
        _message.value = "Vente corrigée : ${fr.vintedassistant.mobile.domain.Money.formatEuros(priceCents)}."
    }

    fun moveSale(saleId: Long, articleId: Long) = launchReporting("Changement de pièce impossible.") {
        val o = repository.moveSale(saleId, articleId)
        _message.value = "Vente passée sur la bonne pièce." + pieceText(o)
    }

    fun moveSaleToLot(saleId: Long, itemId: Long) = launchReporting("Changement de pièce impossible.") {
        val o = repository.moveSaleToLot(saleId, itemId)
        _message.value = "Fiche créée pour la pièce vendue, vente passée dessus." + pieceText(o)
    }

    fun attachLabel(saleId: Long, uri: Uri) = launchSafely("Bordereau non enregistré : PDF, JPEG ou PNG de 15 Mo maximum.") {
        repository.attachLabel(saleId, uri)
        _message.value = "Bordereau enregistré."
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val before = settingsStore.current()
        settingsStore.update(transform)
        val after = settingsStore.current()
        val reminderChanged = before.reminderEnabled != after.reminderEnabled || before.reminderHour != after.reminderHour
        if (reminderChanged) {
            if (after.reminderEnabled) RepublishReminder.schedule(appContext, after.reminderHour)
            else RepublishReminder.cancel(appContext)
        }
    }

    fun markNoticeHandled(id: Long) = launchSafely("Action impossible.") { repository.markNoticeHandled(id) }

    fun markAllNoticesHandled() = launchSafely("Action impossible.") { repository.markAllNoticesHandled() }

    fun linkArticle(id: Long, url: String) = launchSafely("Lien non enregistré.") {
        val platform = fr.vintedassistant.mobile.domain.PlatformLinks.platformOf(url) ?: fr.vintedassistant.mobile.domain.SalePlatform.VINTED
        if (platform == fr.vintedassistant.mobile.domain.SalePlatform.VINTED) repository.setVintedUrl(id, url)
        else repository.syncListing(id, platform.label, url, null)
        _message.value = "Lien ${platform.label} associé à l'article."
    }

    fun markPublishedOrRepublished(article: Article) = launchSafely("Impossible d'enregistrer la publication.") {
        if (article.firstPublishedAt == null) repository.markPublished(article.id) else repository.markRepublished(article.id)
        refreshClock()
    }

    /** Lit l'archive ZIP de l'export RGPD et affiche ce qui a été trouvé, sans rien importer encore. */
    private var exportUri: Uri? = null

    fun readExport(uri: Uri) = launchSafely("Archive illisible. Choisis le fichier ZIP envoyé par Vinted.") {
        exportUri = uri
        val report = withContext(Dispatchers.IO) {
            appContext.contentResolver.openInputStream(uri)?.use { VintedExportParser.parse(it) }
        } ?: throw IllegalStateException("Fichier introuvable")
        _exportReport.value = report
    }

    fun confirmExportImport() = launchSafely("Import impossible.") {
        val report = _exportReport.value ?: return@launchSafely
        _exportReport.value = null
        if (report.isHtml) {
            val uri = exportUri
            _message.value = "Import de l'export Vinted en cours…"
            val r = repository.vintedImports.importVintedExport(report) { wanted ->
                val found = HashMap<String, ByteArray>()
                if (uri != null) withContext(Dispatchers.IO) {
                    appContext.contentResolver.openInputStream(uri)?.use { VintedExportParser.readEntries(it, wanted) { name, bytes -> found[name] = bytes } }
                }
                found
            }
            refreshClock()
            _message.value = buildString {
                append("Export Vinted importé : ${r.updated} fiche(s) mise(s) à jour, ${r.created} ajoutée(s)")
                if (r.markedSold > 0) append(", ${r.markedSold} passée(s) en « Vendu »")
                append(". Ventes : ${r.salesDated} datée(s), ${r.salesAdded} ajoutée(s).")
                if (r.photosAdded > 0) append(" ${r.photosAdded} photo(s) ajoutée(s).")
                if (r.unmatchedOrders > 0) append(" ${r.unmatchedOrders} commande(s) non rattachée(s) à une annonce.")
            }
            return@launchSafely
        }
        val added = repository.vintedImports.importFromExport(report.candidates)
        _message.value = "$added article(s) ajouté(s) en brouillon depuis l'export Vinted. Complète leur coût d'achat."
    }

    fun dismissExport() {
        _exportReport.value = null
    }

    fun checkAi() = launchSafely("Impossible de vérifier l'IA.") {
        _aiStatus.value = assistant.availability()
    }

    fun downloadAi() = launchSafely("Téléchargement du modèle IA impossible.") {
        _aiStatus.value = AiAvailability.DOWNLOADING
        val ok = assistant.download()
        _aiStatus.value = assistant.availability()
        _message.value = if (ok) "Modèle IA téléchargé." else "Téléchargement non terminé. Réessaie en Wi-Fi."
    }

    /**
     * Nouvelle fiche brouillon copiée de [templateId], rattachée au lot [itemId] s'il est donné.
     * [onCreated] reçoit l'identifiant de la nouvelle fiche.
     */
    fun relaunch(templateId: Long, itemId: Long?, onCreated: (Long) -> Unit) =
        launchSafely("Remise en vente impossible : plus de pièce libre pour ce bijou, ou fiche introuvable.") {
            // 1.76.2 : copie d'une fiche sans rattachement (ou sans lot donné) : si son titre désigne un seul bijou acheté
            // qui a une pièce libre, la copie prend la plus ancienne, au lieu de rester sans rattachement.
            val lot = itemId ?: repository.getArticle(templateId)?.let { t ->
                val stock = StockLedger.build(purchases.orders.first(), repository.articles.first())
                (stock.productOf(t) ?: fr.vintedassistant.mobile.domain.RestockPlan.productForTitle(stock, t.title))?.nextLot?.itemId
            }
            onCreated(purchases.duplicateForSale(templateId, lot))
        }

    /** Mise en vente express : une fiche brouillon par bijou en stock jamais mis en vente. */
    fun startExpress(onReady: (List<Long>) -> Unit) = launchSafely("Préparation impossible.") {
        val stock = StockLedger.build(purchases.orders.first(), repository.articles.first())
        val plan = fr.vintedassistant.mobile.domain.ExpressListing.plan(stock)
        if (plan.isEmpty()) {
            _message.value = "Aucune pièce reçue sans fiche."
            return@launchSafely
        }
        val sales = repository.sales.first()
        val ids = plan.map { purchases.prepareExpress(it, sales) }
        onReady(ids)
    }

    /**
     * Pièces reçues sans fiche d'un bijou déjà en vente sur eBay : une fiche par pièce (copie de [templateId],
     * rattachée à sa commande), puis la quantité de l'annonce eBay [sku] est relevée d'autant.
     */
    fun addFreePiecesToEbay(templateId: Long, itemIds: List<Long>, sku: String) = viewModelScope.launch {
        val created = mutableListOf<Long>()
        try {
            itemIds.forEach { created += purchases.duplicateForSale(templateId, it, soldPhotos = true) }
            val pieces = created.mapNotNull { repository.getArticle(it) }
            appContext.container().ebay.addPieces(sku, pieces)
            _message.value = "${created.size} pièce(s) ajoutée(s) à l'annonce eBay : elle compte désormais " +
                "${repository.ebayRows().count { it.live && it.sku == sku }} pièce(s)."
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _message.value = if (created.isEmpty()) "Création des fiches impossible : ${e.message ?: "erreur inconnue"}."
            else "${created.size} fiche(s) créée(s) en brouillon, mais l'annonce eBay n'a pas été modifiée : " +
                "${e.message ?: "erreur inconnue"}. Réessaie depuis « Tout sur eBay »."
        }
    }

    /** Fiche brouillon vierge depuis un produit acheté (photo et nom du fournisseur). */
    fun draftFromPurchase(itemId: Long, onCreated: (Long) -> Unit) =
        launchSafely("Création de la fiche impossible.") { onCreated(purchases.createFromKnown(itemId)) }

    /** Rattache une fiche à un lot d'achat : son coût d'achat devient le coût de revient du lot. */
    fun linkToPurchase(articleId: Long, itemId: Long, title: String, costCents: Long) =
        launchSafely("Rattachement impossible.") {
            purchases.link(articleId, itemId)
            _message.value = "« ${title.take(60)} » rattaché : coût d'achat ${fr.vintedassistant.mobile.domain.Money.formatEuros(costCents)}."
        }

    fun setOrderReceived(orderId: Long, received: Boolean) = launchSafely("Mise à jour de la commande impossible.") {
        purchases.setReceived(orderId, received)
        _message.value = if (received) "Commande reçue : ses pièces peuvent être mises en vente." else "Commande remise en réassort (pas encore arrivée)."
    }

    fun unlinkPurchase(articleId: Long) = launchSafely("Détachement impossible.") { purchases.unlink(articleId) }

    fun swapPurchases(articleId: Long, title: String, otherId: Long, otherTitle: String) = launchSafely("Échange impossible.") {
        purchases.swapLinks(articleId, otherId)
        _message.value = "Lignes d'achat échangées entre « ${title.take(40)} » et « ${otherTitle.take(40)} »."
    }

    /** Vente en double repérée par le contrôle de cohérence : supprimée après confirmation de l'utilisateur. */
    fun deleteDuplicateSale(saleId: Long) = deleteSale(saleId)

    /**
     * La pièce d'un achat est prise par une autre fiche (souvent un brouillon en double) : [articleId] la récupère.
     * L'autre fiche est supprimée si [deleteHolder] (brouillon sans annonce ni vente), sinon elle passe « sans achat ».
     */
    fun takeOverPurchase(articleId: Long, itemId: Long, title: String, holderId: Long, holderTitle: String, deleteHolder: Boolean) =
        launchSafely("Rattachement impossible.") {
            if (deleteHolder) repository.delete(holderId) else purchases.unlink(holderId)
            purchases.link(articleId, itemId)
            _message.value = "« ${title.take(50)} » rattaché. « ${holderTitle.take(40)} » " +
                (if (deleteHolder) "supprimé (doublon)." else "passe dans « Sans achat ».")
        }

    private fun launchSafely(errorMessage: String, block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _message.value = errorMessage
            }
        }
    }

    private fun describe(outcome: Outcome): String? = when (outcome) {
        Outcome.AlreadyDone, Outcome.NothingToImport -> null
        is Outcome.Failed -> outcome.reason
        is Outcome.Imported -> buildString {
            if (outcome.count > 0) append("${outcome.count} article(s) repris de l'ancienne version.")
            if (outcome.skipped > 0) {
                if (isNotEmpty()) append(' ')
                append("${outcome.skipped} entrée(s) incomplète(s) ignorée(s).")
            }
        }.ifEmpty { null }
    }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as VintedBoostApp
                val c = app.container
                MainViewModel(app.applicationContext, c.articleRepository, c.settingsStore, c.assistant, c.purchaseRepository, c.supplies)
            }
        }
    }
}

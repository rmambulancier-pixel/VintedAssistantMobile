package fr.vintedassistant.mobile.data

import android.net.Uri
import androidx.room.withTransaction
import fr.vintedassistant.mobile.data.importer.ExportCandidate
import fr.vintedassistant.mobile.data.importer.ImportedListing
import fr.vintedassistant.mobile.data.files.ImageDownloader
import fr.vintedassistant.mobile.domain.VintedLinks
import fr.vintedassistant.mobile.domain.ImportReconcile
import fr.vintedassistant.mobile.domain.ListingTemplates
import fr.vintedassistant.mobile.domain.RelativeDates
import fr.vintedassistant.mobile.data.importer.VintedExportParser
import fr.vintedassistant.mobile.data.files.LabelStore
import fr.vintedassistant.mobile.data.files.PhotoStore
import fr.vintedassistant.mobile.data.legacy.LegacyInventoryImporter
import fr.vintedassistant.mobile.data.local.ArticleEntity
import fr.vintedassistant.mobile.data.local.ListingEventEntity
import fr.vintedassistant.mobile.data.local.PhotoEntity
import fr.vintedassistant.mobile.data.local.SaleEntity
import fr.vintedassistant.mobile.data.local.VintedBoostDatabase
import fr.vintedassistant.mobile.data.local.VintedNotificationEntity
import fr.vintedassistant.mobile.data.local.toDomain
import fr.vintedassistant.mobile.domain.Article
import fr.vintedassistant.mobile.domain.ArticleFields
import fr.vintedassistant.mobile.domain.ArticleStatus
import fr.vintedassistant.mobile.domain.NewArticle
import fr.vintedassistant.mobile.domain.Sale
import fr.vintedassistant.mobile.domain.SaleValidation
import fr.vintedassistant.mobile.domain.ShippingStatus
import fr.vintedassistant.mobile.domain.ReturnFlow
import fr.vintedassistant.mobile.domain.DAY_MS
import fr.vintedassistant.mobile.domain.FundsTracking as FT
import fr.vintedassistant.mobile.domain.VintedEventKind
import fr.vintedassistant.mobile.domain.VintedNotice
import fr.vintedassistant.mobile.domain.VintedNotificationClassifier
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/**
 * Point d'accès unique aux données pour les écrans : articles, photos, ventes, journal.
 * Toute opération qui touche plusieurs tables passe par une transaction.
 */
class ArticleRepository(
    private val db: VintedBoostDatabase,
    private val importer: LegacyInventoryImporter,
    private val photoStore: PhotoStore? = null,
    private val labelStore: LabelStore? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val articleDao = db.articleDao()
    private val photoDao = db.photoDao()

    /** Appelé après chaque vente enregistrée (eBay : ajuster tout de suite l'annonce de la pièce vendue). */
    var onSaleRecorded: (() -> Unit)? = null
    private val saleDao = db.saleDao()
    private val eventDao = db.listingEventDao()
    private val noticeDao = db.vintedNotificationDao()
    private val listingDao = db.platformListingDao()

    /** Import des annonces Vinted (pages ouvertes, export de données) : dans sa propre classe, voir [VintedImports]. */
    val vintedImports: VintedImports = VintedImports(
        db, photoStore, clock,
        moveSale = { saleId, toArticleId, now -> moveSaleInTransaction(saleId, toArticleId, now, fromImport = true) },
        deleteArticle = { id -> delete(id) },
    )

    val articles: Flow<List<Article>> =
        combine(articleDao.observeAll(), photoDao.observeAll()) { articles, photos ->
            val byArticle = photos.groupBy({ it.articleId }, { it.fileName })
            articles.map { it.toDomain(byArticle[it.id].orEmpty()) }
        }

    /** Fiches préparées après une vente : elles restent le même bijou que la pièce vendue, même sous un autre titre. */
    val renewals: Flow<List<fr.vintedassistant.mobile.domain.Renewal>> = db.renewalDao().observeRenewals().map { l -> l.map { it.toDomain() } }

    private val modelDao = db.modelDao()

    /** Modèles parents validés (issue #5, étape 3). */
    val parentModels: Flow<List<fr.vintedassistant.mobile.domain.ParentModel>> = modelDao.observeAll().map { l -> l.map { it.toDomain() } }

    /**
     * Regroupement validé par l'utilisateur : crée le modèle (ou met à jour [existingId], fusion comprise) et y rattache
     * [articleIds]. Seule `model_id` change sur les fiches : coût, achat, historique et ventes restent intacts.
     */
    suspend fun validateModel(
        existingId: Long?, title: String, referencePriceCents: Long?, groupKey: String, articleIds: List<Long>,
    ): Long = db.withTransaction {
        require(title.isNotBlank()) { "Titre du modèle vide" }
        val now = clock()
        val first = articleIds.firstNotNullOfOrNull { articleDao.getById(it) }
        val id = existingId?.let { modelDao.getById(it) }?.let { m ->
            modelDao.update(m.copy(title = title.trim(), referencePriceCents = referencePriceCents ?: m.referencePriceCents, updatedAt = now))
            m.id
        } ?: modelDao.insert(
            fr.vintedassistant.mobile.data.local.ModelEntity(
                title = title.trim(), description = first?.description.orEmpty(), category = first?.category.orEmpty(),
                referencePriceCents = referencePriceCents, groupKey = groupKey, createdAt = now, updatedAt = now,
            ),
        )
        if (articleIds.isNotEmpty()) modelDao.attach(id, articleIds)
        id
    }

    val sales: Flow<List<Sale>> = saleDao.observeAll().map { list -> list.map { it.toDomain() } }

    val notices: Flow<List<VintedNotice>> = noticeDao.observeRecent().map { list ->
        list.map {
            VintedNotice(it.id, it.postedAt, it.title, it.text, VintedEventKind.fromName(it.kind), it.articleId, it.amountCents, it.handled, it.platform)
        }
    }

    /** Mises en vente par plateforme, Vinted compris (y compris les fiches publiées avant ce suivi). */
    val platformListings: Flow<List<fr.vintedassistant.mobile.domain.PlatformListing>> =
        combine(listingDao.observeAll(), articles) { rows, arts ->
            fr.vintedassistant.mobile.domain.MultiListing.withVinted(rows.map { it.toDomain() }, arts)
        }

    private fun fr.vintedassistant.mobile.data.local.PlatformListingEntity.toDomain() =
        fr.vintedassistant.mobile.domain.PlatformListing(id, articleId, platform, url, priceCents, publishedAt, removedAt, externalId, sku)

    /** Fiche en ligne sur Vinted d'après ses champs, sans ligne Vinted : la ligne est écrite (avant une vente, un retrait). */
    private suspend fun persistVintedIfNeeded(entity: ArticleEntity) {
        val a = entity.toDomain(emptyList())
        if (listingDao.get(a.id, "Vinted") == null && fr.vintedassistant.mobile.domain.MultiListing.vintedFromArticle(a)) {
            listingDao.upsert(fr.vintedassistant.mobile.data.local.PlatformListingEntity(
                articleId = a.id, platform = "Vinted", url = a.vintedUrl, publishedAt = a.lastVisibleAt ?: a.createdAt,
            ))
        }
    }

    /**
     * L'utilisateur a publié la fiche sur [platform] (prix et lien facultatifs). Vinted garde en plus son suivi
     * habituel (dates de publication, republication). Une fiche en brouillon ou retirée passe « En ligne ».
     */
    suspend fun publishOn(id: Long, platform: String, priceCents: Long?, url: String) = db.withTransaction {
        val current = articleDao.getById(id) ?: return@withTransaction
        val now = clock()
        val vinted = fr.vintedassistant.mobile.domain.SalePlatform.of(platform) == fr.vintedassistant.mobile.domain.SalePlatform.VINTED
        if (vinted) {
            markPublishedInTransaction(current, now)
            if (url.isNotBlank()) articleDao.getById(id)?.let { articleDao.update(it.copy(vintedUrl = url.trim())) }
        } else if (current.status == ArticleStatus.DRAFT.label || current.status == ArticleStatus.WITHDRAWN.label) {
            articleDao.update(current.copy(status = ArticleStatus.ONLINE.label, updatedAt = now))
        }
        val old = listingDao.get(id, platform)
        listingDao.upsert(fr.vintedassistant.mobile.data.local.PlatformListingEntity(
            id = old?.id ?: 0, articleId = id, platform = platform, url = url.trim().ifBlank { old?.url.orEmpty() },
            priceCents = priceCents, publishedAt = now, externalId = old?.externalId.orEmpty(), sku = old?.sku.orEmpty(),
        ))
    }

    /**
     * Annonce constatée en ligne sur [platform] (lien partagé, page « Mes annonces » lue) : la ligne est créée ou
     * mise à jour (lien, prix), sans changer sa date de publication si elle était déjà en ligne. Vinted : lien seul.
     */
    suspend fun syncListing(id: Long, platform: String, url: String, priceCents: Long?) = db.withTransaction {
        val current = articleDao.getById(id) ?: return@withTransaction
        val now = clock()
        if (fr.vintedassistant.mobile.domain.SalePlatform.of(platform) == fr.vintedassistant.mobile.domain.SalePlatform.VINTED) {
            articleDao.update(current.copy(vintedUrl = url.trim(), updatedAt = now))
            return@withTransaction
        }
        val old = listingDao.get(id, platform)
        listingDao.upsert(fr.vintedassistant.mobile.data.local.PlatformListingEntity(
            id = old?.id ?: 0, articleId = id, platform = platform, url = url.trim().ifBlank { old?.url.orEmpty() },
            priceCents = priceCents ?: old?.priceCents,
            publishedAt = if (old != null && old.removedAt == null) old.publishedAt else now,
            externalId = old?.externalId.orEmpty(), sku = old?.sku.orEmpty(),
        ))
        if (current.status == ArticleStatus.DRAFT.label || current.status == ArticleStatus.WITHDRAWN.label) {
            articleDao.update(current.copy(status = ArticleStatus.ONLINE.label, updatedAt = now))
        }
    }

    // ---------- eBay ----------

    /** Annonce eBay publiée : chaque fiche du groupe (annonce à quantité) reçoit la ligne eBay, même SKU et même offre. */
    suspend fun ebayPublished(ids: List<Long>, sku: String, offerId: String, listingUrl: String, priceCents: Long) = db.withTransaction {
        val now = clock()
        for (id in ids) {
            val current = articleDao.getById(id) ?: continue
            val old = listingDao.get(id, "eBay")
            listingDao.upsert(fr.vintedassistant.mobile.data.local.PlatformListingEntity(
                id = old?.id ?: 0, articleId = id, platform = "eBay", url = listingUrl, priceCents = priceCents,
                publishedAt = now, externalId = offerId, sku = sku,
            ))
            if (current.status == ArticleStatus.DRAFT.label || current.status == ArticleStatus.WITHDRAWN.label) {
                articleDao.update(current.copy(status = ArticleStatus.ONLINE.label, updatedAt = now))
            }
        }
    }

    /** Lignes eBay enregistrées (toutes, retirées comprises). */
    suspend fun ebayRows(): List<fr.vintedassistant.mobile.domain.PlatformListing> = listingDao.byPlatform("eBay").map { it.toDomain() }

    /** Annonce eBay [sku] remise en ligne : nouveau lien pour toutes ses pièces, date de mise en ligne remise à aujourd'hui. */
    suspend fun ebayRelisted(sku: String, listingUrl: String) = db.withTransaction {
        val now = clock()
        listingDao.byPlatform("eBay").filter { it.removedAt == null && it.sku == sku }
            .forEach { listingDao.upsert(it.copy(url = listingUrl, publishedAt = now)) }
    }

    /**
     * Commande eBay déjà enregistrée à la main (voir [fr.vintedassistant.mobile.domain.EbayCheck.manualSaleFor]) :
     * la vente reçoit le repère de la commande, rien d'autre ne change. Vrai si la commande est déjà connue.
     */
    suspend fun adoptEbaySale(articleIds: Set<Long>, marker: String, orderedAt: Long, priceCents: Long): Boolean = db.withTransaction {
        val all = saleDao.getAll()
        if (all.any { it.notes.contains(marker) }) return@withTransaction true
        val manual = fr.vintedassistant.mobile.domain.EbayCheck.manualSaleFor(all.map { it.toDomain() }, articleIds, orderedAt, priceCents)
            ?: return@withTransaction false
        val entity = all.first { it.id == manual.id }
        saleDao.update(entity.copy(notes = listOf(entity.notes, marker).filter { it.isNotBlank() }.joinToString(" • ")))
        true
    }

    /** Vente eBay lue dans les commandes : enregistrée une seule fois (repère dans la note). Renvoie vrai si nouvelle. */
    suspend fun recordEbaySale(articleId: Long, priceCents: Long, buyer: String, marker: String, soldAt: Long, feesCents: Long = 0): Boolean = db.withTransaction {
        if (saleDao.getAll().any { it.notes.contains(marker) }) return@withTransaction false
        val article = articleDao.getById(articleId) ?: return@withTransaction false
        if (article.status == ArticleStatus.SOLD.label) return@withTransaction false
        recordSale(articleId, SaleValidation.Valid(priceCents, feesCents, buyer, platform = "eBay"))
        saleDao.forArticle(articleId).lastOrNull()?.let { s -> saleDao.update(s.copy(notes = marker, soldAt = soldAt.takeIf { it > 0 } ?: s.soldAt)) }
        true
    }

    /** Net réel d'une vente eBay retrouvée par son repère de commande (voir EbayNet). Vrai si la vente a changé. */
    suspend fun fixEbaySale(marker: String, itemCents: Long, deliveryCents: Long, labelCents: Long, offeredCents: Long,
                            chargedCents: Long = 0): Boolean = db.withTransaction {
        val exact = Regex(Regex.escape(marker) + "(?![0-9])")
        val sale = saleDao.getAll().firstOrNull { exact.containsMatchIn(it.notes) } ?: return@withTransaction false
        val fix = fr.vintedassistant.mobile.domain.EbayNet.fix(sale.salePriceCents, sale.feesCents, sale.notes,
            itemCents, deliveryCents, labelCents, offeredCents, chargedCents) ?: return@withTransaction false
        saleDao.update(sale.copy(salePriceCents = fix.priceCents, feesCents = fix.feesCents, notes = fix.notes))
        fix.priceCents != sale.salePriceCents || fix.feesCents != sale.feesCents
    }

    /**
     * Bordereau des ventes eBay lues dans les commandes, corrigé sans réseau : un frais égal au tarif du port est
     * remplacé par le coût moyen d'une étiquette. Renvoie le nombre de ventes corrigées.
     */
    suspend fun fixEbayLabels(labelCents: Long, offeredCents: Long, chargedCents: Long): Int = db.withTransaction {
        var n = 0
        saleDao.getAll().filter { it.platform == "eBay" && fr.vintedassistant.mobile.domain.EbayCheck.ORDER_MARK in it.notes && it.feesCents > 0 }
            .forEach { sale ->
                val fix = fr.vintedassistant.mobile.domain.EbayNet.fix(sale.salePriceCents, sale.feesCents, sale.notes,
                    sale.salePriceCents, 0, labelCents, offeredCents, chargedCents) ?: return@forEach
                saleDao.update(sale.copy(feesCents = fix.feesCents, notes = fix.notes))
                n++
            }
        n
    }

    /** Nouveau prix affiché sur une plateforme (noté par l'utilisateur, ou appliqué sur eBay). */
    suspend fun setListingPrice(id: Long, platform: String, priceCents: Long) {
        val old = listingDao.get(id, platform) ?: return
        listingDao.upsert(old.copy(priceCents = priceCents))
    }

    /** Annonce retirée de [platform]. Plus aucune annonce en ligne : la fiche (non vendue) repasse en brouillon. */
    suspend fun removeFrom(id: Long, platform: String) = db.withTransaction {
        val current = articleDao.getById(id) ?: return@withTransaction
        val now = clock()
        persistVintedIfNeeded(current)
        listingDao.markRemoved(id, platform, now)
        val stillLive = listingDao.forArticle(id).any { it.removedAt == null }
        if (!stillLive && current.status != ArticleStatus.SOLD.label) {
            articleDao.update(current.copy(status = ArticleStatus.DRAFT.label, updatedAt = now))
        }
    }

    /**
     * L'annonce Vinted de ces fiches n'existe plus (absente du dressing, ou reliée par erreur à une autre fiche) :
     * annonce Vinted marquée retirée et lien effacé. La fiche reste en vente ailleurs ; sans autre annonce, elle
     * redevient brouillon (prête à remettre en vente). Jamais supprimée, jamais vendue.
     */
    suspend fun forgetVinted(ids: Collection<Long>) = db.withTransaction {
        val now = clock()
        for (id in ids) {
            val current = articleDao.getById(id) ?: continue
            persistVintedIfNeeded(current)
            listingDao.markRemoved(id, "Vinted", now)
            val stillLive = listingDao.forArticle(id).any { it.removedAt == null }
            val status = if (!stillLive && current.status != ArticleStatus.SOLD.label) ArticleStatus.DRAFT.label else current.status
            articleDao.update(current.copy(vintedUrl = "", status = status, favoritesCount = null, viewsCount = null, updatedAt = now))
        }
    }

    /** Même annonce Vinted reliée à plusieurs fiches : une seule la garde (voir [fr.vintedassistant.mobile.domain.ListingCheck]). */
    suspend fun fixSharedVintedLinks(): Int {
        val ids = fr.vintedassistant.mobile.domain.ListingCheck.sharedVintedToClear(getAllArticles())
        forgetVinted(ids)
        return ids.size
    }

    /** Mises en ligne, republications et mises à jour confirmées sur Vinted, la plus récente d'abord. */
    val listingActions: Flow<List<fr.vintedassistant.mobile.domain.ListingEvent>> = eventDao.observeActions().map { l ->
        l.map { fr.vintedassistant.mobile.domain.ListingEvent(it.articleId, fr.vintedassistant.mobile.domain.ListingEvent.Kind.valueOf(it.type), it.at) }
    }

    /** L'utilisateur a modifié son annonce Vinted sur place : la date de mise en ligne ne change pas. */
    suspend fun markUpdated(id: Long) = db.withTransaction {
        val current = articleDao.getById(id) ?: return@withTransaction
        eventDao.insert(ListingEventEntity(articleId = id, type = ListingEventEntity.UPDATED, at = clock(), priceCents = current.priceCents))
    }

    val republishedTimestamps: Flow<List<Long>> = eventDao.observeTimestamps(ListingEventEntity.REPUBLISHED)

    suspend fun importLegacyIfNeeded(): LegacyInventoryImporter.Outcome = importer.importIfNeeded()

    suspend fun getArticle(id: Long): Article? {
        val entity = articleDao.getById(id) ?: return null
        return entity.toDomain(photoDao.forArticle(id).map { it.fileName })
    }

    suspend fun getAllArticles(): List<Article> = articleDao.getAll().map { it.toDomain() }

    suspend fun countRepublishedSince(since: Long): Int =
        eventDao.countSince(ListingEventEntity.REPUBLISHED, since)

    // ---------- Articles ----------

    /** Formulaire rapide (nom, coût, prix). */
    suspend fun add(article: NewArticle): Long {
        val now = clock()
        return articleDao.insert(
            ArticleEntity(
                title = article.title,
                costCents = article.costCents,
                priceCents = article.priceCents,
                status = ArticleStatus.DRAFT.label,
                createdAt = now,
                updatedAt = now,
            )
        )
    }

    suspend fun create(fields: ArticleFields): Long {
        val now = clock()
        return articleDao.insert(
            ArticleEntity(
                title = fields.title,
                costCents = fields.costCents,
                priceCents = fields.priceCents,
                status = ArticleStatus.DRAFT.label,
                createdAt = now,
                updatedAt = now,
            ).withFields(fields)
        )
    }

    /** Met à jour la fiche. Un changement de prix est inscrit au journal. */
    suspend fun update(id: Long, fields: ArticleFields) = db.withTransaction {
        val current = articleDao.getById(id) ?: return@withTransaction
        val now = clock()
        articleDao.update(current.withFields(fields).copy(updatedAt = now))
        if (current.costCents != fields.costCents) saleDao.syncCostForImported(id, fields.costCents)
        if (current.priceCents != fields.priceCents) {
            eventDao.insert(ListingEventEntity(articleId = id, type = ListingEventEntity.PRICE_CHANGED, at = now, priceCents = fields.priceCents))
        }
    }

    /** Nouveau prix (conseil de prix) : noté dans l'historique des prix. */
    suspend fun setPrice(id: Long, priceCents: Long) = db.withTransaction {
        val a = articleDao.getById(id) ?: return@withTransaction
        if (a.priceCents == priceCents) return@withTransaction
        val now = clock()
        articleDao.update(a.copy(priceCents = priceCents, floorPriceCents = a.floorPriceCents?.takeIf { it <= priceCents }, updatedAt = now))
        eventDao.insert(ListingEventEntity(articleId = id, type = ListingEventEntity.PRICE_CHANGED, at = now, priceCents = priceCents))
    }

    /** Photo principale changée : la première passe en dernier (annonce qui stagne, nouvelle vignette). */
    suspend fun rotateMainPhoto(id: Long): Boolean = db.withTransaction {
        val photos = photoDao.forArticle(id).sortedBy { it.position }
        if (photos.size < 2) return@withTransaction false
        val order = photos.drop(1) + photos.first()
        photoDao.deleteForArticle(id)
        order.forEachIndexed { i, ph -> photoDao.insert(ph.copy(id = 0, position = i)) }
        articleDao.getById(id)?.let { articleDao.update(it.copy(updatedAt = clock())) }
        true
    }

    suspend fun setStatus(id: Long, status: ArticleStatus) = db.withTransaction {
        val current = articleDao.getById(id) ?: return@withTransaction
        // Retirée de la vente : toutes ses annonces sont considérées retirées.
        if (status == ArticleStatus.WITHDRAWN) listingDao.markAllRemoved(id, clock())
        articleDao.update(current.copy(status = status.label, updatedAt = clock()))
    }

    /** L'utilisateur a publié l'annonce sur Vinted. */
    suspend fun markPublished(id: Long) = db.withTransaction {
        val current = articleDao.getById(id) ?: return@withTransaction
        markPublishedInTransaction(current, clock())
    }

    private suspend fun markPublishedInTransaction(current: ArticleEntity, now: Long) {
        val id = current.id
        articleDao.update(
            current.copy(
                status = ArticleStatus.ONLINE.label,
                firstPublishedAt = current.firstPublishedAt ?: now,
                lastPublishedAt = now,
                updatedAt = now,
            )
        )
        eventDao.insert(ListingEventEntity(articleId = id, type = ListingEventEntity.PUBLISHED, at = now, priceCents = current.priceCents))
        // Suivi par plateforme : la ligne Vinted repasse en ligne (republication après un retrait comprise).
        val old = listingDao.get(id, "Vinted")
        listingDao.upsert(fr.vintedassistant.mobile.data.local.PlatformListingEntity(
            id = old?.id ?: 0, articleId = id, platform = "Vinted", url = current.vintedUrl.ifBlank { old?.url.orEmpty() },
            priceCents = old?.priceCents, publishedAt = now,
        ))
    }

    /** L'utilisateur a republié l'annonce sur Vinted. */
    suspend fun markRepublished(id: Long) = db.withTransaction {
        val current = articleDao.getById(id) ?: return@withTransaction
        val now = clock()
        articleDao.update(
            current.copy(
                status = ArticleStatus.ONLINE.label,
                firstPublishedAt = current.firstPublishedAt ?: now,
                lastPublishedAt = now,
                updatedAt = now,
            )
        )
        eventDao.insert(ListingEventEntity(articleId = id, type = ListingEventEntity.REPUBLISHED, at = now, priceCents = current.priceCents))
        val old = listingDao.get(id, "Vinted")
        listingDao.upsert(fr.vintedassistant.mobile.data.local.PlatformListingEntity(
            id = old?.id ?: 0, articleId = id, platform = "Vinted", url = current.vintedUrl.ifBlank { old?.url.orEmpty() },
            priceCents = old?.priceCents, publishedAt = now,
        ))
    }

    /** Nouveau prix appliqué (par exemple une baisse suggérée), inscrit au journal. */
    suspend fun applyPrice(id: Long, priceCents: Long) = db.withTransaction {
        val current = articleDao.getById(id) ?: return@withTransaction
        if (current.priceCents == priceCents) return@withTransaction
        val now = clock()
        val floor = current.floorPriceCents?.takeIf { it <= priceCents }
        articleDao.update(current.copy(priceCents = priceCents, floorPriceCents = floor, updatedAt = now))
        eventDao.insert(ListingEventEntity(articleId = id, type = ListingEventEntity.PRICE_CHANGED, at = now, priceCents = priceCents))
    }

    /** Supprime l'article, ses photos et son journal. Les ventes passées sont conservées. */
    /** Vrai si la fiche porte une vente comptée : la supprimer ferait perdre le lien vente, achat et coût. */
    suspend fun hasSale(id: Long): Boolean =
        saleDao.forArticle(id).any { it.shippingStatus != ShippingStatus.CANCELLED.label }

    suspend fun delete(id: Long, allowSold: Boolean = false): Int {
        check(allowSold || !hasSale(id)) { "Cette fiche porte une vente : elle ne peut pas être supprimée." }
        val files = photoDao.forArticle(id).map { it.fileName }
        val deleted = db.withTransaction {
            photoDao.deleteForArticle(id)
            eventDao.deleteForArticle(id)
            saleDao.detachArticle(id)
            articleDao.deleteById(id)
        }
        files.forEach { photoStore?.delete(it) }
        return deleted
    }

    // ---------- Photos ----------

    /** Importe les photos choisies. Renvoie le nombre d'échecs. */
    suspend fun addPhotos(articleId: Long, uris: List<Uri>): Int {
        val store = photoStore ?: return uris.size
        var failures = 0
        for (uri in uris) {
            val name = try {
                store.import(uri)
            } catch (e: Exception) {
                failures++
                continue
            }
            try {
                val position = photoDao.maxPosition(articleId) + 1
                photoDao.insert(PhotoEntity(articleId = articleId, fileName = name, position = position, createdAt = clock()))
            } catch (e: Exception) {
                store.delete(name)
                failures++
            }
        }
        return failures
    }

    /**
     * Version améliorée d'une photo (détourage, fond clair, lumière), ajoutée en première position.
     * L'originale est conservée. Renvoie vrai si le bijou a pu être détouré.
     */
    suspend fun enhancePhoto(articleId: Long, fileName: String, enhancer: fr.vintedassistant.mobile.data.files.PhotoEnhancer): Boolean {
        val store = photoStore ?: throw IllegalStateException("Photos indisponibles")
        val bytes = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { store.file(fileName).readBytes() }
        val result = enhancer.enhanceFile(bytes)
        val name = store.importBytes(result.bytes)
        val print = photoDao.find(articleId, fileName)?.originPrint.orEmpty().ifEmpty { store.print(fileName)?.hex.orEmpty() }
        photoDao.insert(PhotoEntity(articleId = articleId, fileName = name, position = photoDao.minPosition(articleId) - 1, createdAt = clock(), originPrint = print))
        return result.cutOut
    }

    /**
     * Photo retouchée (macro) à la place de l'originale, à la même position. L'ancien fichier est gardé dans le dossier
     * privé : rien n'est perdu si l'enregistrement échoue, au prix d'un peu de place.
     */
    suspend fun replacePhoto(articleId: Long, fileName: String, bytes: ByteArray): String {
        val store = photoStore ?: throw IllegalStateException("Photos indisponibles")
        val name = store.importBytes(bytes)
        val print = store.print(fileName)?.hex.orEmpty()
        db.withTransaction {
            val old = photoDao.find(articleId, fileName) ?: throw IllegalStateException("Photo introuvable")
            photoDao.insert(PhotoEntity(articleId = articleId, fileName = name, position = old.position, createdAt = clock(), originPrint = old.originPrint.ifEmpty { print }))
            photoDao.deleteById(old.id)
            articleDao.getById(articleId)?.let { articleDao.update(it.copy(updatedAt = clock())) }
        }
        return name
    }

    /** Déplace une photo de [by] rangs ; l'ordre affiché est celui du partage. */
    suspend fun movePhoto(articleId: Long, fileName: String, by: Int) = db.withTransaction {
        val photos = photoDao.forArticle(articleId).toMutableList()
        val from = photos.indexOfFirst { it.fileName == fileName }
        if (from < 0) return@withTransaction
        photos.add((from + by).coerceIn(0, photos.lastIndex), photos.removeAt(from))
        photos.forEachIndexed { i, p -> if (p.position != i) photoDao.setPosition(p.id, i) }
    }

    suspend fun removePhoto(articleId: Long, fileName: String) {
        val photo = photoDao.find(articleId, fileName) ?: return
        photoDao.deleteById(photo.id)
        photoStore?.delete(fileName)
    }

    // ---------- Ventes ----------

    /** Enregistre une vente : instantané des données de l'article, article passé à « Vendu ». */
    suspend fun recordSale(articleId: Long, sale: SaleValidation.Valid): Long = db.withTransaction {
        val article = articleDao.getById(articleId) ?: throw IllegalStateException("Article introuvable")
        val now = clock()
        // Avant de passer « Vendu » : l'annonce Vinted encore en ligne est notée, pour rappeler de la retirer.
        persistVintedIfNeeded(article)
        listingDao.markRemoved(articleId, sale.platform, now)
        // Emballage : une pochette (et toute fourniture « une par colis ») au prix de revient, sauf remise en main propre.
        val packaging = sale.packagingCents ?: run {
            val supplies = db.supplyDao().getAll().map {
                fr.vintedassistant.mobile.domain.Supply(it.id, it.boughtAt, it.label, fr.vintedassistant.mobile.domain.SupplyKind.of(it.kind),
                    it.supplier, it.quantity, it.amountCents, it.perParcel, it.note)
            }
            fr.vintedassistant.mobile.domain.Supplies.packagingCents(supplies, saleDao.getAll().map { it.toDomain() }, sale.platform)
        }
        val id = saleDao.insert(
            SaleEntity(
                articleId = articleId,
                title = article.title,
                category = article.category,
                salePriceCents = sale.salePriceCents,
                costCents = article.costCents,
                feesCents = sale.feesCents,
                soldAt = now,
                listedAt = article.firstPublishedAt ?: article.createdAt,
                buyer = sale.buyer,
                shippingStatus = ShippingStatus.TO_SHIP.label,
                shippedAt = null,
                labelFile = null,
                notes = "",
                platform = sale.platform,
                payment = sale.payment,
                packagingCents = packaging,
            )
        )
        articleDao.update(article.copy(status = ArticleStatus.SOLD.label, updatedAt = now))
        // Annonces encore en ligne ailleurs : elles passent sur une pièce identique encore en stock.
        handOver(articleId)
        if (sale.platform != "eBay") onSaleRecorded?.invoke()
        id
    }

    /** Annonces passées sur une autre pièce lors de la dernière vente enregistrée (plateforme, titre). */
    var lastHandover: List<String> = emptyList()
        private set

    /**
     * Voir [fr.vintedassistant.mobile.domain.ListingHandover]. [onlyFrom] : la pièce qui vient de se vendre ; null :
     * toutes les pièces vendues encore en ligne (remise en ordre au démarrage). Renvoie le nombre d'annonces passées.
     */
    suspend fun handOver(onlyFrom: Long? = null): Int = db.withTransaction {
        val articles = getAllArticles()
        val rows = listingDao.getAll().map { it.toDomain() }
        val moves = fr.vintedassistant.mobile.domain.ListingHandover.plan(
            articles, rows, onlyFrom,
            db.renewalDao().renewals().map { it.toDomain() },
        )
        val now = clock()
        for (m in moves) {
            val from = articleDao.getById(m.fromId) ?: continue
            val to = articleDao.getById(m.toId) ?: continue
            val old = listingDao.get(m.fromId, m.listing.platform) ?: continue
            val existing = listingDao.get(m.toId, m.listing.platform)
            listingDao.markRemoved(m.fromId, m.listing.platform, now)
            listingDao.upsert(old.copy(id = existing?.id ?: 0, articleId = m.toId, removedAt = null))
            var target = to.copy(status = if (to.status == ArticleStatus.DRAFT.label) ArticleStatus.ONLINE.label else to.status, updatedAt = now)
            if (fr.vintedassistant.mobile.domain.SalePlatform.of(m.listing.platform) == fr.vintedassistant.mobile.domain.SalePlatform.VINTED) {
                // Le lien Vinted, ses relevés et ses dates suivent l'annonce ; la pièce vendue ne le garde pas (sinon
                // deux fiches pour la même annonce).
                target = target.copy(
                    vintedUrl = from.vintedUrl.ifBlank { old.url }, favoritesCount = from.favoritesCount, viewsCount = from.viewsCount,
                    firstPublishedAt = from.firstPublishedAt ?: target.firstPublishedAt, lastPublishedAt = from.lastPublishedAt ?: target.lastPublishedAt,
                )
                articleDao.update(from.copy(vintedUrl = "", favoritesCount = null, viewsCount = null, updatedAt = now))
            }
            articleDao.update(target)
        }
        lastHandover = moves.map { "${it.listing.platform} : ${articles.firstOrNull { a -> a.id == it.toId }?.title.orEmpty()}" }
        moves.size
    }

    /**
     * Ce qu'une correction de vente a fait de la pièce, pour le dire à l'utilisateur : titre, nouvel état,
     * plateformes où elle est de nouveau en ligne. [stillSold] : une autre vente tient encore la pièce.
     */
    data class PieceOutcome(val title: String, val status: ArticleStatus, val livePlatforms: List<String>, val stillSold: Boolean = false)

    private suspend fun outcomeOf(articleId: Long): PieceOutcome? {
        val a = articleDao.getById(articleId) ?: return null
        val live = listingDao.forArticle(articleId).filter { it.removedAt == null }.map { it.platform }
        return PieceOutcome(a.title, ArticleStatus.fromLabel(a.status), live)
    }

    private fun countedLabel(label: String) = label != ShippingStatus.CANCELLED.label

    private fun dayText(ms: Long): String =
        java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
            .format(java.time.format.DateTimeFormatter.ofPattern("d MMMM", java.util.Locale.FRANCE))

    /**
     * La vente [saleId] ne tient plus la pièce [articleId] (annulée, supprimée, déplacée) : la pièce revient en stock,
     * sauf si une autre vente comptée la tient encore. [reopen] : l'annonce de la plateforme de la vente est rouverte
     * (la pièce n'a pas quitté cette annonce, ou la plateforme la remet en ligne après une annulation).
     * En ligne s'il lui reste une annonce, sinon brouillon (prête à remettre en vente).
     */
    private suspend fun releasePiece(articleId: Long, platform: String, reopen: Boolean, now: Long, saleId: Long): PieceOutcome? {
        val article = articleDao.getById(articleId) ?: return null
        val held = saleDao.forArticle(articleId).any { it.id != saleId && countedLabel(it.shippingStatus) }
        if (held) return outcomeOf(articleId)?.copy(stillSold = true)
        if (article.status != ArticleStatus.SOLD.label) return outcomeOf(articleId)
        if (reopen) listingDao.get(articleId, platform)?.let { row -> if (row.removedAt != null) listingDao.upsert(row.copy(removedAt = null)) }
        val live = listingDao.forArticle(articleId).filter { it.removedAt == null }
        // Fiche Vinted d'avant le suivi par plateforme (lien sans ligne) : toujours en ligne.
        val legacyVinted = article.vintedUrl.isNotBlank() && listingDao.get(articleId, "Vinted") == null
        val back = if (live.isNotEmpty() || legacyVinted) ArticleStatus.ONLINE else ArticleStatus.DRAFT
        articleDao.update(article.copy(status = back.label, updatedAt = now))
        return PieceOutcome(article.title, back, live.map { it.platform } + if (legacyVinted) listOf("Vinted") else emptyList())
    }

    /** La vente [sale] reprend la pièce [articleId] : elle doit être libre ; elle passe « Vendu », hors de l'annonce de la vente. */
    private suspend fun takePiece(sale: SaleEntity, articleId: Long, now: Long) {
        val article = articleDao.getById(articleId) ?: throw IllegalStateException("Fiche introuvable")
        val other = saleDao.forArticle(articleId).firstOrNull { it.id != sale.id && countedLabel(it.shippingStatus) }
        check(other == null) {
            "« ${article.title.take(40)} » a été revendue depuis (vente du ${dayText(other!!.soldAt)}) : " +
                "change d'abord la pièce de cette vente (« Ce n'est pas la bonne pièce »)."
        }
        persistVintedIfNeeded(article)
        listingDao.markRemoved(articleId, sale.platform, now)
        if (article.status != ArticleStatus.SOLD.label) articleDao.update(article.copy(status = ArticleStatus.SOLD.label, updatedAt = now))
    }

    /**
     * Change l'état du colis. « Annulée » (vente annulée ou article retourné) : la vente ne compte plus et la pièce
     * revient en stock, son annonce sur la plateforme de la vente rouverte. Rétablir une vente annulée reprend la pièce,
     * si elle n'a pas été revendue entre-temps. Renvoie ce qu'est devenue la pièce.
     */
    suspend fun setShippingStatus(saleId: Long, status: ShippingStatus): PieceOutcome? = db.withTransaction {
        val sale = saleDao.getById(saleId) ?: return@withTransaction null
        val was = ShippingStatus.fromLabel(sale.shippingStatus)
        if (was == status) return@withTransaction sale.articleId?.let { outcomeOf(it) }
        val now = clock()
        val articleId = sale.articleId
        if (was == ShippingStatus.CANCELLED && articleId != null) takePiece(sale, articleId, now)
        saleDao.update(
            sale.copy(
                shippingStatus = status.label,
                shippedAt = if (status == ShippingStatus.SHIPPED) now else sale.shippedAt,
                // « Colis livré » est un constat : il date la livraison si elle n'est pas déjà datée.
                deliveredAt = if (status == ShippingStatus.DELIVERED) sale.deliveredAt ?: now else sale.deliveredAt,
            )
        )
        if (articleId == null) return@withTransaction null
        if (status == ShippingStatus.CANCELLED) releasePiece(articleId, sale.platform, reopen = true, now = now, saleId = saleId)
        else outcomeOf(articleId)
    }

    /**
     * Colis perdu : la pièce ne revient pas, la vente compte pour [receivedCents] (indemnité de la plateforme,
     * ou 0 : la perte est alors le coût de la pièce). Le prix de vente d'origine est gardé dans la note.
     */
    suspend fun markLost(saleId: Long, receivedCents: Long) = db.withTransaction {
        val sale = saleDao.getById(saleId) ?: return@withTransaction
        val now = clock()
        if (sale.shippingStatus == ShippingStatus.CANCELLED.label && sale.articleId != null) takePiece(sale, sale.articleId, now)
        val note = "Colis perdu (${dayText(now)}) : vendue ${fr.vintedassistant.mobile.domain.Money.formatEuros(sale.salePriceCents)}, " +
            "touché ${fr.vintedassistant.mobile.domain.Money.formatEuros(receivedCents)}."
        saleDao.update(
            sale.copy(
                shippingStatus = ShippingStatus.LOST.label,
                salePriceCents = receivedCents.coerceAtLeast(0),
                notes = listOf(sale.notes, note).filter { it.isNotBlank() }.joinToString("\n"),
            )
        )
    }

    private fun appendNote(sale: SaleEntity, note: String): String =
        listOf(sale.notes, note).filter { it.isNotBlank() }.joinToString("\n")

    /**
     * Signale un retour : [ReturnFlow.DISPUTE] cliente mécontente (motif libre), ou
     * [ReturnFlow.UNCLAIMED] colis non récupéré au point relais. La vente compte toujours,
     * la pièce reste « Vendu » : rien ne revient en stock avant réception constatée.
     */
    suspend fun reportReturn(saleId: Long, kind: String, reason: String): Boolean = db.withTransaction {
        val sale = saleDao.getById(saleId) ?: return@withTransaction false
        val to = ReturnFlow.reported(kind, ShippingStatus.fromLabel(sale.shippingStatus))
            ?: return@withTransaction false
        val now = clock()
        val note = "${ReturnFlow.kindLabel(kind)} signalé le ${dayText(now)}" +
            (reason.trim().takeIf { it.isNotEmpty() }?.let { " : $it" } ?: "") + "."
        saleDao.update(sale.copy(
            shippingStatus = to.label, returnKind = kind,
            returnReason = reason.trim().take(500), returnReportedAt = now,
            notes = appendNote(sale, note),
        ))
        true
    }

    /** La cliente a expédié le retour : colis en transit vers Mickael. */
    suspend fun markReturnTransit(saleId: Long): Boolean = db.withTransaction {
        val sale = saleDao.getById(saleId) ?: return@withTransaction false
        val to = ReturnFlow.transit(ShippingStatus.fromLabel(sale.shippingStatus)) ?: return@withTransaction false
        val now = clock()
        saleDao.update(sale.copy(
            shippingStatus = to.label,
            notes = appendNote(sale, "Retour expédié par la cliente, en transit (${dayText(now)})."),
        ))
        true
    }

    /** Litige rejeté par la plateforme : vente maintenue livrée, retour clos sans remboursement. */
    suspend fun rejectReturn(saleId: Long): Boolean = db.withTransaction {
        val sale = saleDao.getById(saleId) ?: return@withTransaction false
        val to = ReturnFlow.disputeRejected(ShippingStatus.fromLabel(sale.shippingStatus)) ?: return@withTransaction false
        val now = clock()
        saleDao.update(sale.copy(
            shippingStatus = to.label,
            notes = appendNote(sale, "Litige rejeté le ${dayText(now)} : vente maintenue, pas de remboursement."),
        ))
        true
    }

    /**
     * Retour reçu et constaté : la vente s'annule (elle ne compte plus, remboursement à faire
     * sur la plateforme, « Bien reçu » pour un colis non récupéré), et la pièce suit [decision] :
     * remise en stock, remise en stock en l'état avec mention dans la description de la fiche,
     * ou perte (fiche « Retiré », annonce non rouverte). L'historique de la vente est conservé.
     */
    suspend fun receiveReturn(saleId: Long, condition: String, decision: ReturnFlow.Decision): PieceOutcome? =
        db.withTransaction {
            val sale = saleDao.getById(saleId) ?: return@withTransaction null
            ReturnFlow.received(ShippingStatus.fromLabel(sale.shippingStatus)) ?: return@withTransaction null
            val now = clock()
            val note = "Retour reçu le ${dayText(now)}" +
                (condition.trim().takeIf { it.isNotEmpty() }?.let { ", état constaté : $it" } ?: "") +
                ". Vente annulée et remboursée, ${decision.label.lowercase()}."
            saleDao.update(sale.copy(
                shippingStatus = ShippingStatus.CANCELLED.label,
                returnReceivedAt = now, returnCondition = condition.trim().take(500),
                refundedAt = now, notes = appendNote(sale, note),
            ))
            val articleId = sale.articleId ?: return@withTransaction null
            when (decision) {
                ReturnFlow.Decision.RESTOCK ->
                    releasePiece(articleId, sale.platform, reopen = true, now = now, saleId = saleId)
                ReturnFlow.Decision.RESTOCK_AS_IS -> {
                    val article = articleDao.getById(articleId)
                    if (article != null) {
                        val mention = "Retour cliente, état constaté le ${dayText(now)}" +
                            (condition.trim().takeIf { it.isNotEmpty() }?.let { " : $it" } ?: "") + "."
                        articleDao.update(article.copy(
                            description = listOf(article.description, mention)
                                .filter { it.isNotBlank() }.joinToString("\n"),
                            updatedAt = now,
                        ))
                    }
                    releasePiece(articleId, sale.platform, reopen = true, now = now, saleId = saleId)
                }
                ReturnFlow.Decision.LOSS -> {
                    val article = articleDao.getById(articleId)
                    if (article != null && article.status == ArticleStatus.SOLD.label) {
                        listingDao.markRemoved(articleId, sale.platform, now)
                        articleDao.update(article.copy(status = ArticleStatus.WITHDRAWN.label, updatedAt = now))
                    }
                    outcomeOf(articleId)
                }
            }
        }

    /** Corrige le prix, les frais et l'acheteur d'une vente (offre acceptée, prix lu sur une notification…). */
    suspend fun updateSale(saleId: Long, priceCents: Long, feesCents: Long, buyer: String) {
        val sale = saleDao.getById(saleId) ?: return
        saleDao.update(sale.copy(salePriceCents = priceCents.coerceAtLeast(0), feesCents = feesCents.coerceAtLeast(0), buyer = buyer.trim().take(fr.vintedassistant.mobile.domain.Article.TITLE_MAX_LENGTH)))
    }

    /**
     * Les ventes « Expédiée » sans nouvelle depuis [fr.vintedassistant.mobile.domain.SaleRules.PRESUMED_DELIVERED_DAYS]
     * jours passent « Livrée », avec une note. Renvoie leur nombre.
     */
    suspend fun settleDeliveries(): Int = db.withTransaction {
        val now = clock()
        var n = 0
        saleDao.getAll().forEach { e ->
            if (fr.vintedassistant.mobile.domain.SaleRules.presumedDelivered(e.toDomain(), now)) {
                val note = "Livrée d'office : aucune nouvelle ${fr.vintedassistant.mobile.domain.SaleRules.PRESUMED_DELIVERED_DAYS} jours après l'envoi."
                saleDao.update(e.copy(shippingStatus = ShippingStatus.DELIVERED.label, notes = listOf(e.notes, note).filter { it.isNotBlank() }.joinToString("\n")))
                n++
            }
        }
        n
    }

    suspend fun attachLabel(saleId: Long, uri: Uri) {
        val store = labelStore ?: throw IllegalStateException("Stockage indisponible")
        val sale = saleDao.getById(saleId) ?: return
        val name = store.import(uri)
        try {
            saleDao.update(sale.copy(labelFile = name))
        } catch (e: Exception) {
            store.delete(name)
            throw e
        }
        sale.labelFile?.let { store.delete(it) }
    }

    /**
     * Déplace une vente vers une autre fiche (la bonne pièce) : la nouvelle passe « Vendu », hors de l'annonce de la
     * vente ; l'ancienne revient en stock (son annonce rouverte, sauf [fromImport] : l'import sait déjà ce qui est en ligne).
     * Le coût d'achat de la vente devient celui de la nouvelle pièce.
     */
    private suspend fun moveSaleInTransaction(saleId: Long, toArticleId: Long, now: Long, fromImport: Boolean = false): PieceOutcome? {
        val sale = saleDao.getById(saleId) ?: return null
        val target = articleDao.getById(toArticleId) ?: return null
        val former = sale.articleId
        if (former == toArticleId) return null
        val counted = countedLabel(sale.shippingStatus)
        if (counted && !fromImport) {
            check(ArticleStatus.fromLabel(target.status).inStock) {
                "« ${target.title.take(40)} » n'est plus en stock (${ArticleStatus.fromLabel(target.status).label.lowercase()}) : choisis une pièce encore chez toi."
            }
        }
        val moved = sale.copy(articleId = toArticleId, costCents = target.costCents.takeIf { it > 0 } ?: sale.costCents, category = sale.category.ifBlank { target.category })
        saleDao.update(moved)
        if (!counted) return null
        if (fromImport) articleDao.update(target.copy(status = ArticleStatus.SOLD.label, updatedAt = now)) else takePiece(moved, toArticleId, now)
        return former?.let { releasePiece(it, sale.platform, reopen = !fromImport, now = now, saleId = saleId) }
    }

    /** « Ce n'est pas la bonne pièce » : la vente passe sur [toArticleId]. Renvoie ce qu'est devenue l'ancienne pièce. */
    suspend fun moveSale(saleId: Long, toArticleId: Long): PieceOutcome? = db.withTransaction { moveSaleInTransaction(saleId, toArticleId, clock()) }

    /**
     * La bonne pièce n'a pas encore de fiche (pièce sans annonce d'un lot) : une fiche est créée pour elle dans ce lot,
     * au titre de l'annonce vendue, puis la vente y passe. Renvoie ce qu'est devenue l'ancienne pièce.
     */
    suspend fun moveSaleToLot(saleId: Long, itemId: Long): PieceOutcome? = db.withTransaction {
        val sale = saleDao.getById(saleId) ?: throw IllegalStateException("Vente introuvable")
        val purchases = db.purchaseDao()
        val item = purchases.getItem(itemId) ?: throw IllegalStateException("Achat introuvable")
        check(articleDao.linkedToPurchase(itemId).size < item.quantity - item.missing) { "Toutes les pièces reçues de cet achat ont déjà une fiche." }
        val now = clock()
        val id = articleDao.insert(
            ArticleEntity(
                title = sale.title.ifBlank { item.name }.take(fr.vintedassistant.mobile.domain.Article.TITLE_MAX_LENGTH),
                costCents = item.landedUnitCents,
                priceCents = sale.salePriceCents,
                status = ArticleStatus.DRAFT.label,
                createdAt = now,
                updatedAt = now,
                category = sale.category,
                purchaseItemId = itemId,
            ),
        )
        moveSaleInTransaction(saleId, id, now)
    }

    /** Corrige la plateforme et le mode d'encaissement d'une vente (livre des recettes, compteur DAC7). */
    suspend fun setSalePlatform(saleId: Long, platform: String, payment: String, packagingCents: Long? = null) {
        val sale = saleDao.getById(saleId) ?: return
        saleDao.update(sale.copy(platform = platform, payment = payment, packagingCents = packagingCents ?: sale.packagingCents))
    }

    /**
     * Supprime une vente (doublon, erreur de saisie). Comptée, elle rend sa pièce au stock (annonce rouverte),
     * sauf si une autre vente la tient. Le bordereau joint est effacé. Renvoie ce qu'est devenue la pièce.
     */
    suspend fun deleteSale(saleId: Long): PieceOutcome? {
        val sale = saleDao.getById(saleId) ?: return null
        val out = db.withTransaction {
            saleDao.deleteById(saleId)
            val id = sale.articleId
            if (id == null || !countedLabel(sale.shippingStatus)) null
            else releasePiece(id, sale.platform, reopen = true, now = clock(), saleId = saleId)
        }
        sale.labelFile?.let { name -> runCatching { labelStore?.delete(name) } }
        return out
    }

    /**
     * Suivi des virements (1.61.0) : ne touche que les trois dates constatées (livraison,
     * libération des fonds, virement reçu). Prix, article, notes et historique inchangés.
     */
    /**
     * Dates du suivi des fonds saisies par Mickaël : chaque date modifiée devient une correction manuelle (elle prime
     * sur les notifications et sur MoneyPilot). [transferRequestedAt] : garder la valeur actuelle si non fourni.
     */
    suspend fun setSalePayoutDates(saleId: Long, deliveredAt: Long?, fundsReleasedAt: Long?, payoutReceivedAt: Long?,
                                   transferRequestedAt: Long? = KEEP) {
        val sale = saleDao.getById(saleId) ?: return
        val transfer = if (transferRequestedAt == KEEP) sale.transferRequestedAt else transferRequestedAt
        val sources = FT.decodeSources(sale.fundsSources).toMutableMap()
        fun mark(step: FT.Step, old: Long?, new: Long?) {
            if (old == new) return
            if (new == null) sources.remove(step) else sources[step] = FT.Source.MANUAL
        }
        mark(FT.Step.DELIVERED, sale.deliveredAt, deliveredAt)
        mark(FT.Step.RELEASED, sale.fundsReleasedAt, fundsReleasedAt)
        mark(FT.Step.TRANSFER_REQUESTED, sale.transferRequestedAt, transfer)
        mark(FT.Step.RECEIVED, sale.payoutReceivedAt, payoutReceivedAt)
        saleDao.update(sale.copy(deliveredAt = deliveredAt, fundsReleasedAt = fundsReleasedAt, payoutReceivedAt = payoutReceivedAt,
            transferRequestedAt = transfer, fundsSources = FT.encodeSources(sources)))
    }

    // ---------- Suivi des fonds (Coffre#33) ----------

    private val fundsDao = db.fundsDecisionDao()

    val fundsDecisions: Flow<List<fr.vintedassistant.mobile.domain.FundsTracking.Decision>> =
        fundsDao.observeAll().map { l -> l.map { it.toDecision() } }

    suspend fun fundsJournal(): List<fr.vintedassistant.mobile.domain.FundsTracking.Decision> = fundsDao.getAll().map { it.toDecision() }

    /** Ajoute au journal ; un numéro déjà présent est ignoré (le journal ne fait qu'ajouter). */
    suspend fun addFundsDecisions(list: List<fr.vintedassistant.mobile.domain.FundsTracking.Decision>) {
        if (list.isNotEmpty()) fundsDao.insertAll(list.map {
            fr.vintedassistant.mobile.data.local.FundsDecisionEntity(it.seq, it.kind.name, it.transferId, it.saleIds.joinToString(","), it.at, it.undoes)
        })
    }

    private fun fr.vintedassistant.mobile.data.local.FundsDecisionEntity.toDecision() = fr.vintedassistant.mobile.domain.FundsTracking.Decision(
        seq, fr.vintedassistant.mobile.domain.FundsTracking.Kind.valueOf(kind), transferId,
        saleIds.split(',').mapNotNull { it.trim().toLongOrNull() }, at, undoes,
    )

    /**
     * Pose une étape datée [at] venant de [source], selon les règles de la chaîne : une correction manuelle prime, une
     * notification ne remplace pas une date manuelle et ne pose jamais « Virement reçu », un doublon garde la date la
     * plus ancienne. Renvoie vrai si la vente a changé.
     */
    suspend fun setFundsStep(saleId: Long, step: fr.vintedassistant.mobile.domain.FundsTracking.Step, at: Long?,
                             source: fr.vintedassistant.mobile.domain.FundsTracking.Source,
                             zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): Boolean {
        val entity = saleDao.getById(saleId) ?: return false
        val before = FT.fromSale(entity.toDomain(), zone).chain
        val date = at?.let { java.time.Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
        val after = before.with(step, date, source)
        if (after == before) return false
        val sources = FT.decodeSources(entity.fundsSources).toMutableMap().apply { this[step] = source }
        val ms = at
        val updated = when (step) {
            FT.Step.SHIPPED -> entity.copy(shippedAt = ms ?: entity.shippedAt)
            FT.Step.DELIVERED -> entity.copy(deliveredAt = ms)
            FT.Step.RELEASED -> entity.copy(fundsReleasedAt = ms)
            FT.Step.TRANSFER_REQUESTED -> entity.copy(transferRequestedAt = ms)
            FT.Step.RECEIVED -> entity.copy(payoutReceivedAt = ms)
            FT.Step.SOLD -> entity
        }
        saleDao.update(updated.copy(fundsSources = FT.encodeSources(sources)))
        return true
    }

    /**
     * Preuve bancaire appliquée : « Virement reçu » (source MoneyPilot, date du virement) sur les ventes appariées,
     * retiré quand l'appariement a été annulé ; une date manuelle seulement si elle est postérieure au virement (1.76.1), rétablie si l'appariement est annulé. Renvoie le nombre de ventes modifiées.
     */
    suspend fun applyBankProof(before: List<fr.vintedassistant.mobile.domain.FundsTracking.FundsSale>,
                               after: List<fr.vintedassistant.mobile.domain.FundsTracking.FundsSale>,
                               zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): Int {
        val old = before.associateBy { it.id }
        var n = 0
        after.forEach { s ->
            val prev = old[s.id]
            val was = prev?.chain?.dates?.get(FT.Step.RECEIVED)
            val now = s.chain.dates[FT.Step.RECEIVED]
            if (was == now && prev?.manualReceived == s.manualReceived) return@forEach
            val entity = saleDao.getById(s.id) ?: return@forEach
            val sources = FT.decodeSources(entity.fundsSources).toMutableMap()
            // Le moteur décide (withBankProof) : une saisie manuelle n'est remplacée que si elle est postérieure au
            // virement relié, et elle revient si l'appariement est annulé.
            val ms = now?.date?.atTime(12, 0)?.atZone(zone)?.toInstant()?.toEpochMilli()
            if (now == null) sources.remove(FT.Step.RECEIVED) else sources[FT.Step.RECEIVED] = now.source
            saleDao.update(entity.copy(payoutReceivedAt = ms, fundsSources = FT.encodeSources(sources, s.manualReceived)))
            n++
        }
        return n
    }

    /**
     * Notification de fonds (libérés, transfert demandé) : pose l'étape sur les ventes reconnues sans ambiguïté
     * (FundsTracking.noticeTargets). Renvoie les ventes modifiées.
     */
    suspend fun fundsFromNotice(title: String, text: String, postedAt: Long, platform: String): List<Long> {
        val step = FT.stepFromNotice(title, text) ?: return emptyList()
        val sales = saleDao.getAll().map { it.toDomain() }
        val article = VintedNotificationClassifier.matchArticle("$title $text", getAllArticles())
        val saleOfArticle = article?.let { a -> sales.filter { it.articleId == a.id && it.counted }.maxByOrNull { it.soldAt }?.id }
        val targets = FT.noticeTargets(step, platform, VintedNotificationClassifier.amountCents("$title $text"), saleOfArticle,
            sales.map { FT.fromSale(it) })
        return targets.filter { setFundsStep(it, step, postedAt, FT.Source.NOTIFICATION) }
    }

    suspend fun getSale(saleId: Long) = saleDao.getById(saleId)

    // ---------- Vinted : lien, notifications, import ----------

    /** Retouche rapide d'une fiche (mise en vente express) : titre, prix, texte. */
    suspend fun quickEdit(id: Long, title: String, priceCents: Long, description: String? = null, keywords: String? = null) {
        val a = articleDao.getById(id) ?: return
        articleDao.update(
            a.copy(
                title = title.trim().take(Article.TITLE_MAX_LENGTH).ifBlank { a.title },
                priceCents = priceCents.coerceAtLeast(0),
                description = description ?: a.description,
                keywords = keywords ?: a.keywords,
                updatedAt = clock(),
            ),
        )
    }

    suspend fun setVintedUrl(id: Long, url: String) {
        val current = articleDao.getById(id) ?: return
        articleDao.update(current.copy(vintedUrl = url, updatedAt = clock()))
    }

    /** Enregistre une notification Vinted reçue sur le téléphone. Renvoie false si elle était déjà connue. */
    /** Vente enregistrée d'office à partir d'une notification Vinted. */
    data class AutoSale(val articleId: Long, val title: String, val priceCents: Long, val priceFromNotice: Boolean)

    /**
     * Enregistre la notification puis, si c'est une vente dont la fiche est reconnue sans ambiguïté et encore
     * en stock, enregistre la vente : statut « À expédier », prix lu dans la notification s'il est plausible
     * (au plus le prix affiché, au moins la moitié), sinon le prix affiché, à vérifier.
     */
    suspend fun handleNotification(key: String, postedAt: Long, title: String, text: String): AutoSale? {
        if (!recordNotification(key, postedAt, title, text)) return null
        return saleFromNotice(key, title, text)
    }

    data class Handled(val sale: AutoSale?, val reply: fr.vintedassistant.mobile.domain.QuickReply.Prepared?)

    /** Notification Vinted reçue : vente enregistrée, ou réponse préparée pour un message ou une offre (favori : [FavoriteOffers]). */
    suspend fun processNotification(key: String, postedAt: Long, title: String, text: String, platform: String = "Vinted"): Handled {
        if (!recordNotification(key, postedAt, title, text, platform)) return Handled(null, null)
        if (platform == "Vinted") runCatching { fillBuyers() }
        // Fonds libérés ou transfert demandé : chaîne de suivi des fonds (Coffre#33), sans toucher au reste.
        if (runCatching { fundsFromNotice(title, text, postedAt, platform) }.getOrDefault(emptyList()).isNotEmpty()) {
            noticeDao.markHandledByKey(key)
            return Handled(null, null)
        }
        val kind = VintedNotificationClassifier.classify(title, text)
        if (kind == fr.vintedassistant.mobile.domain.VintedEventKind.SALE) {
            return Handled(if (fr.vintedassistant.mobile.domain.SellerApps.autoSale(platform)) saleFromNotice(key, title, text, platform) else null, null)
        }
        val article = VintedNotificationClassifier.matchArticle("$title $text", getAllArticles().filter { it.status.inStock })
            ?: return Handled(null, null)
        return Handled(null, fr.vintedassistant.mobile.domain.QuickReply.prepare(kind, title, text, article))
    }

    /** Pseudos d'acheteurs retrouvés dans les notifications, sur les ventes Vinted qui n'en ont pas. */
    suspend fun fillBuyers(): Int = db.withTransaction {
        val sales = saleDao.getAll().filter { it.platform == "Vinted" }
        val found = fr.vintedassistant.mobile.domain.BuyerNames.assign(
            noticeDao.getAll().filter { it.platform == "Vinted" }.map { fr.vintedassistant.mobile.domain.BuyerNames.Notice(it.postedAt, it.title, it.text) },
            sales.map { fr.vintedassistant.mobile.domain.BuyerNames.Sold(it.id, it.title, it.soldAt, it.buyer) },
        )
        sales.filter { it.id in found }.forEach { saleDao.update(it.copy(buyer = found.getValue(it.id))) }
        found.size
    }

    private suspend fun saleFromNotice(key: String, title: String, text: String, platform: String = "Vinted"): AutoSale? {
        if (VintedNotificationClassifier.classify(title, text) != fr.vintedassistant.mobile.domain.VintedEventKind.SALE) return null
        val content = "$title $text"
        val article = VintedNotificationClassifier.soldArticle(content, getAllArticles().filter { it.status.inStock }) ?: return null
        if (saleDao.forArticle(article.id).isNotEmpty()) return null
        // Prix affiché sur la plateforme de la vente (Leboncoin à 10 € quand la fiche dit 9 €), sinon celui de la fiche.
        val listed = listingDao.get(article.id, platform)?.priceCents ?: article.priceCents
        val read = VintedNotificationClassifier.plausiblePrice(content, listed)
        val price = read ?: listed
        val plausible = read != null
        recordSale(article.id, SaleValidation.Valid(price, 0, "", platform = platform))
        saleDao.forArticle(article.id).lastOrNull()?.let { s ->
            saleDao.update(s.copy(notes = if (plausible) "Enregistrée depuis la notification $platform."
                else "Enregistrée depuis la notification $platform : prix affiché, à corriger si une offre a été acceptée."))
        }
        noticeDao.markHandledByKey(key)
        return AutoSale(article.id, article.title, price, plausible)
    }

    suspend fun recordNotification(key: String, postedAt: Long, title: String, text: String, platform: String = "Vinted"): Boolean {
        val articles = getAllArticles().filter { it.status != ArticleStatus.WITHDRAWN }
        val content = "$title $text"
        val inserted = noticeDao.insert(
            VintedNotificationEntity(
                notificationKey = key,
                postedAt = postedAt,
                title = title.take(300),
                text = text.take(1000),
                kind = VintedNotificationClassifier.classify(title, text).name,
                articleId = VintedNotificationClassifier.matchArticle(content, articles)?.id,
                amountCents = VintedNotificationClassifier.amountCents(content),
                handled = false,
                platform = platform,
            )
        )
        noticeDao.deleteOlderThan(clock() - 60 * DAY_MS)
        return inserted != -1L
    }

    suspend fun markNoticeHandled(id: Long) {
        noticeDao.markHandled(id)
    }

    suspend fun markAllNoticesHandled() {
        noticeDao.markAllHandled()
    }

    private fun ArticleEntity.withFields(f: ArticleFields) = copy(
        title = f.title,
        costCents = f.costCents,
        priceCents = f.priceCents,
        floorPriceCents = f.floorPriceCents,
        brand = f.brand,
        size = f.size,
        category = f.category,
        condition = f.condition,
        color = f.color,
        description = f.description,
        keywords = f.keywords,
        vintedUrl = f.vintedUrl,
        material = f.material ?: material,
        minNetBp = if (f.minNetBp == fr.vintedassistant.mobile.domain.KEEP_MIN_NET) minNetBp else f.minNetBp,
    )
}

/** « Garder la valeur actuelle » pour une date facultative de [ArticleRepository.setSalePayoutDates]. */
private const val KEEP = Long.MIN_VALUE

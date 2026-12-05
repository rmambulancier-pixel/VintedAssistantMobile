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
import fr.vintedassistant.mobile.domain.DAY_MS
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
        moveSale = { saleId, toArticleId, now -> moveSaleInTransaction(saleId, toArticleId, now) },
        deleteArticle = { id -> delete(id) },
    )

    val articles: Flow<List<Article>> =
        combine(articleDao.observeAll(), photoDao.observeAll()) { articles, photos ->
            val byArticle = photos.groupBy({ it.articleId }, { it.fileName })
            articles.map { it.toDomain(byArticle[it.id].orEmpty()) }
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

    /** Vente eBay lue dans les commandes : enregistrée une seule fois (repère dans la note). Renvoie vrai si nouvelle. */
    suspend fun recordEbaySale(articleId: Long, priceCents: Long, buyer: String, marker: String, soldAt: Long): Boolean = db.withTransaction {
        if (saleDao.getAll().any { it.notes.contains(marker) }) return@withTransaction false
        val article = articleDao.getById(articleId) ?: return@withTransaction false
        if (article.status == ArticleStatus.SOLD.label) return@withTransaction false
        recordSale(articleId, SaleValidation.Valid(priceCents, 0, buyer, platform = "eBay"))
        saleDao.forArticle(articleId).lastOrNull()?.let { s -> saleDao.update(s.copy(notes = marker, soldAt = soldAt.takeIf { it > 0 } ?: s.soldAt)) }
        true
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
        photoDao.insert(PhotoEntity(articleId = articleId, fileName = name, position = photoDao.minPosition(articleId) - 1, createdAt = clock()))
        return result.cutOut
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
        if (sale.platform != "eBay") onSaleRecorded?.invoke()
        id
    }

    /**
     * Change le statut d'expédition. Une vente annulée remet l'article en vente
     * (en ligne s'il avait été publié, sinon en brouillon).
     */
    suspend fun setShippingStatus(saleId: Long, status: ShippingStatus) = db.withTransaction {
        val sale = saleDao.getById(saleId) ?: return@withTransaction
        val now = clock()
        saleDao.update(
            sale.copy(
                shippingStatus = status.label,
                shippedAt = if (status == ShippingStatus.SHIPPED) now else sale.shippedAt,
            )
        )
        val articleId = sale.articleId ?: return@withTransaction
        val article = articleDao.getById(articleId) ?: return@withTransaction
        if (status == ShippingStatus.CANCELLED && article.status == ArticleStatus.SOLD.label) {
            // Vente annulée : l'annonce de la plateforme de la vente est de nouveau en ligne (si elle existait).
            val row = listingDao.get(articleId, sale.platform)
            if (row != null) listingDao.upsert(row.copy(removedAt = null))
            val live = listingDao.forArticle(articleId).any { it.removedAt == null }
            val back = if (article.firstPublishedAt != null || live) ArticleStatus.ONLINE else ArticleStatus.DRAFT
            articleDao.update(article.copy(status = back.label, updatedAt = now))
        }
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

    /** Déplace une vente vers une autre fiche (qui passe « Vendu ») ; l'ancienne fiche, sans autre vente, revient en brouillon. */
    private suspend fun moveSaleInTransaction(saleId: Long, toArticleId: Long, now: Long) {
        val sale = saleDao.getById(saleId) ?: return
        val target = articleDao.getById(toArticleId) ?: return
        val former = sale.articleId
        saleDao.update(sale.copy(articleId = toArticleId, costCents = target.costCents.takeIf { it > 0 } ?: sale.costCents))
        articleDao.update(target.copy(status = ArticleStatus.SOLD.label, updatedAt = now))
        if (former != null && former != toArticleId && saleDao.forArticle(former).isEmpty()) {
            articleDao.getById(former)?.let { articleDao.update(it.copy(status = ArticleStatus.DRAFT.label, updatedAt = now)) }
        }
    }

    suspend fun moveSale(saleId: Long, toArticleId: Long) = db.withTransaction { moveSaleInTransaction(saleId, toArticleId, clock()) }

    /** Supprime une vente (doublon). La fiche reste « Vendu » si une autre vente la porte encore. */
    /** Corrige la plateforme et le mode d'encaissement d'une vente (livre des recettes, compteur DAC7). */
    suspend fun setSalePlatform(saleId: Long, platform: String, payment: String, packagingCents: Long? = null) {
        val sale = saleDao.getById(saleId) ?: return
        saleDao.update(sale.copy(platform = platform, payment = payment, packagingCents = packagingCents ?: sale.packagingCents))
    }

    suspend fun deleteSale(saleId: Long) = db.withTransaction { saleDao.deleteById(saleId) }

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

    /** Notification Vinted reçue : vente enregistrée, ou réponse préparée pour un message, une offre, un favori. */
    suspend fun processNotification(key: String, postedAt: Long, title: String, text: String, priceDropPercent: Int, platform: String = "Vinted"): Handled {
        if (!recordNotification(key, postedAt, title, text, platform)) return Handled(null, null)
        val kind = VintedNotificationClassifier.classify(title, text)
        if (kind == fr.vintedassistant.mobile.domain.VintedEventKind.SALE) {
            return Handled(if (fr.vintedassistant.mobile.domain.SellerApps.autoSale(platform)) saleFromNotice(key, title, text, platform) else null, null)
        }
        val article = VintedNotificationClassifier.matchArticle("$title $text", getAllArticles().filter { it.status.inStock })
            ?: return Handled(null, null)
        return Handled(null, fr.vintedassistant.mobile.domain.QuickReply.prepare(kind, title, text, article, priceDropPercent))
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
    )
}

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
 * Import des annonces Vinted dans les fiches : annonce lue dans une page ouverte par l'utilisateur, dressing complet
 * (fusion des doublons avant import), export de données Vinted, nettoyage après import, photos des annonces.
 * Sorti d'[ArticleRepository] (1.36) ; même base, mêmes règles : ne remplace jamais ce que l'utilisateur a saisi.
 */
class VintedImports internal constructor(
    private val db: VintedBoostDatabase,
    private val photoStore: PhotoStore?,
    private val clock: () -> Long,
    /** Déplacement d'une vente vers une autre fiche, dans la transaction en cours (règle tenue par [ArticleRepository]). */
    private val moveSale: suspend (saleId: Long, toArticleId: Long, now: Long) -> Unit,
    /** Suppression d'une fiche (photos comprises), refusée si une vente y est liée : règle tenue par [ArticleRepository]. */
    private val deleteArticle: suspend (Long) -> Unit,
) {
    private val articleDao = db.articleDao()
    private val photoDao = db.photoDao()
    private val saleDao = db.saleDao()
    private val eventDao = db.listingEventDao()
    private val noticeDao = db.vintedNotificationDao()
    private val listingDao = db.platformListingDao()

    // ---------- Vinted : import des annonces depuis les pages ouvertes ----------

    /** Résultat de la fusion d'une annonce relevée sur Vinted. */
    data class UpsertResult(val articleId: Long, val created: Boolean)

    /**
     * Ajoute ou met à jour l'article correspondant à une annonce Vinted (même numéro d'annonce).
     * Ne remplace jamais ce que l'utilisateur a saisi : seuls les champs vides sont complétés ;
     * le prix et les compteurs suivent Vinted. [sold] : annonce vue dans le filtre « Vendus ».
     */
    private suspend fun reconcileFiches(): List<ImportReconcile.Fiche> {
        val withSale = saleDao.articleIdsWithSales().toSet()
        return articleDao.getAll().map {
            ImportReconcile.Fiche(
                it.id, it.title, VintedLinks.itemId(it.vintedUrl), ArticleStatus.fromLabel(it.status),
                hasPurchase = it.purchaseItemId != null, hasSale = it.id in withSale, costCents = it.costCents, createdAt = it.createdAt,
                priceCents = it.priceCents,
            )
        }
    }

    /** Fiches de l'import au titre illisible, avec la fiche à qui revient leur annonce quand elle est sûre. */
    suspend fun placeholders(hints: List<Pair<Long, Long>>): List<Pair<Long, Long?>> {
        val fiches = reconcileFiches()
        return fiches.filter { ImportReconcile.unread(it.title) && it.importedOnly }.map { it.id to ImportReconcile.placeholderTarget(it, fiches, hints) }
    }

    /**
     * L'annonce Vinted de la fiche provisoire [placeholderId] passe à [targetId] (en ligne s'il était brouillon), puis la
     * fiche provisoire est supprimée. Refusé si elle a un achat, une vente ou un coût, ou si la cible a déjà une annonce.
     */
    suspend fun mergePlaceholder(placeholderId: Long, targetId: Long): Boolean {
        val ok = db.withTransaction {
            val p = articleDao.getById(placeholderId) ?: return@withTransaction false
            val t = articleDao.getById(targetId) ?: return@withTransaction false
            val pf = reconcileFiches().firstOrNull { it.id == placeholderId } ?: return@withTransaction false
            if (!ImportReconcile.unread(p.title) || !pf.importedOnly || t.vintedUrl.isNotBlank() || p.vintedUrl.isBlank()) return@withTransaction false
            val st = ArticleStatus.fromLabel(t.status)
            if (!st.inStock) return@withTransaction false
            articleDao.update(
                t.copy(
                    vintedUrl = p.vintedUrl,
                    status = (if (st == ArticleStatus.DRAFT) ArticleStatus.ONLINE else st).label,
                    firstPublishedAt = t.firstPublishedAt ?: p.firstPublishedAt ?: clock(),
                    favoritesCount = p.favoritesCount ?: t.favoritesCount,
                    viewsCount = p.viewsCount ?: t.viewsCount,
                    updatedAt = clock(),
                ),
            )
            articleDao.update(p.copy(vintedUrl = "", updatedAt = clock()))
            true
        }
        if (ok) deleteArticle(placeholderId)
        return ok
    }

    data class ReconcileResult(val merged: Int, val removed: Int, val markedSold: Int, val skipItemIds: Set<Long>)

    /**
     * Avant un import complet du dressing : fusionne les doublons (annonce republiée, annonce vendue lue en ligne),
     * retire les doublons sans achat dont l'annonce n'existe plus. Ne touche jamais une fiche avec achat ou vente,
     * sauf pour lui donner le lien de sa nouvelle annonce.
     */
    suspend fun reconcileImport(active: Set<Long>, sold: Set<Long>, reliable: Boolean): ReconcileResult {
        val plan = ImportReconcile.plan(reconcileFiches(), active, sold, reliable)
        if (plan.isEmpty) return ReconcileResult(0, 0, 0, emptySet())
        val now = clock()
        val skip = HashSet<Long>()
        db.withTransaction {
            plan.merges.forEach { (keepId, dropId) ->
                val keep = articleDao.getById(keepId) ?: return@forEach
                val drop = articleDao.getById(dropId) ?: return@forEach
                val keepStatus = ArticleStatus.fromLabel(keep.status)
                articleDao.update(
                    keep.copy(
                        vintedUrl = drop.vintedUrl,
                        favoritesCount = drop.favoritesCount ?: keep.favoritesCount,
                        viewsCount = drop.viewsCount ?: keep.viewsCount,
                        priceCents = if (keepStatus.inStock) drop.priceCents.takeIf { it > 0 } ?: keep.priceCents else keep.priceCents,
                        status = if (keepStatus == ArticleStatus.DRAFT) ArticleStatus.ONLINE.label else keep.status,
                        firstPublishedAt = keep.firstPublishedAt ?: drop.firstPublishedAt,
                        updatedAt = now,
                    )
                )
                // Photos : la fiche gardée prend celles du doublon seulement si elle n'en a aucune.
                if (photoDao.forArticle(keepId).isEmpty()) {
                    photoDao.forArticle(dropId).forEach { ph -> photoDao.insert(ph.copy(id = 0, articleId = keepId)) }
                    photoDao.deleteForArticle(dropId)
                }
            }
            plan.markSold.forEach { id ->
                val a = articleDao.getById(id) ?: return@forEach
                articleDao.update(a.copy(status = ArticleStatus.SOLD.label, updatedAt = now))
                VintedLinks.itemId(a.vintedUrl)?.let { skip += it }
            }
        }
        // Retrait en dernier, hors transaction (fichiers photo) ; refusé de toute façon si une vente y est liée.
        (plan.merges.map { it.second } + plan.drops).forEach { id -> runCatching { deleteArticle(id) } }
        return ReconcileResult(plan.merges.size, plan.drops.size, plan.markSold.size, skip)
    }

    /**
     * Crée ou met à jour la fiche d'une annonce lue sur Vinted. [scan] : identifiants vus dans le dressing (import
     * complet) ; null pour une seule annonce. [taken] : fiches déjà attribuées pendant cet import. [createSold] :
     * créer une fiche (et une vente sans date) pour une annonce vendue inconnue ; à éviter quand des ventes sont
     * déjà enregistrées, pour ne pas les doubler.
     */
    suspend fun upsertImported(
        listing: ImportedListing,
        sold: Boolean,
        scan: Set<Long>? = null,
        taken: MutableSet<Long>? = null,
        createSold: Boolean = true,
        soldScan: Set<Long>? = null,
        /** Fiches remplies récemment dans Vinted intégré, la plus récente d'abord (voir [ImportReconcile.match]). */
        hints: List<Long> = emptyList(),
    ): UpsertResult = db.withTransaction {
        val now = clock()
        val all = articleDao.getAll()
        val matchId = ImportReconcile.match(listing.itemId, listing.title, sold, reconcileFiches(), scan, taken.orEmpty(), listing.priceCents, hints)
        val existing = matchId?.let { id -> all.firstOrNull { it.id == id } }
        existing?.let { taken?.add(it.id) }
        val (cleanDescription, foundKeywords) = ListingTemplates.splitKeywords(listing.description)
        val added = RelativeDates.parse(listing.addedText, now)
        if (existing == null && sold && !createSold) return@withTransaction UpsertResult(0, created = false)
        if (existing == null) {
            val id = articleDao.insert(
                ArticleEntity(
                    title = listing.title.take(fr.vintedassistant.mobile.domain.Article.TITLE_MAX_LENGTH),
                    costCents = 0,
                    priceCents = listing.priceCents ?: 0,
                    status = (if (sold) ArticleStatus.SOLD else ArticleStatus.ONLINE).label,
                    createdAt = now,
                    updatedAt = now,
                    brand = listing.brand,
                    size = listing.size,
                    condition = listing.condition,
                    color = listing.color,
                    category = listing.category,
                    description = cleanDescription,
                    keywords = foundKeywords,
                    vintedUrl = listing.url,
                    favoritesCount = listing.favorites,
                    viewsCount = listing.views,
                    firstPublishedAt = if (sold) null else added,
                )
            )
            if (sold) articleDao.getById(id)?.let { ensureImportedSale(it) }
            taken?.add(id)
            return@withTransaction UpsertResult(id, created = true)
        }
        val status = ArticleStatus.fromLabel(existing.status)
        val newStatus = when {
            sold -> ArticleStatus.SOLD
            status == ArticleStatus.DRAFT -> ArticleStatus.ONLINE
            else -> status
        }
        val newPrice = listing.priceCents ?: existing.priceCents
        articleDao.update(
            existing.copy(
                // Fiche reliée par défaut de titre lisible : elle garde le sien ; un titre provisoire est remplacé.
                title = if (ImportReconcile.unread(existing.title) && !ImportReconcile.unread(listing.title))
                    listing.title.take(fr.vintedassistant.mobile.domain.Article.TITLE_MAX_LENGTH) else existing.title,
                priceCents = newPrice,
                floorPriceCents = existing.floorPriceCents?.takeIf { it <= newPrice },
                status = newStatus.label,
                brand = existing.brand.ifBlank { listing.brand },
                size = existing.size.ifBlank { listing.size },
                condition = existing.condition.ifBlank { listing.condition },
                color = existing.color.ifBlank { listing.color },
                category = existing.category.ifBlank { listing.category },
                description = existing.description.ifBlank { cleanDescription },
                keywords = existing.keywords.ifBlank { foundKeywords },
                firstPublishedAt = existing.firstPublishedAt ?: if (newStatus == ArticleStatus.SOLD) null else added,
                vintedUrl = listing.url,
                favoritesCount = listing.favorites ?: existing.favoritesCount,
                viewsCount = listing.views ?: existing.viewsCount,
                updatedAt = now,
            )
        )
        if (newPrice != existing.priceCents) {
            eventDao.insert(ListingEventEntity(articleId = existing.id, type = ListingEventEntity.PRICE_CHANGED, at = now, priceCents = newPrice))
        }
        if (newStatus == ArticleStatus.SOLD) {
            // Vente déjà enregistrée, mais sur une autre fiche du même bijou : on la déplace au lieu d'en créer une.
            val misplaced = if (status.inStock && soldScan != null && saleDao.forArticle(existing.id).isEmpty()) {
                val fiches = reconcileFiches()
                val sales = saleDao.getAll().map { ImportReconcile.SaleRef(it.id, it.articleId, it.title, it.soldAt) }
                fiches.firstOrNull { it.id == existing.id }?.let { ImportReconcile.misattributedSale(it, sales, fiches, soldScan, now) }
            } else null
            if (misplaced != null) {
                moveSale(misplaced, existing.id, now)
            } else if (status.inStock && saleDao.forArticle(existing.id).isEmpty()) {
                // Fiche encore en vente dans l'application, vendue sur Vinted : vente récente, colis à envoyer.
                // Date du jour (au plus tôt) ; prix affiché, l'éventuelle offre acceptée n'étant pas visible ici.
                val sold = articleDao.getById(existing.id)!!
                saleDao.insert(
                    SaleEntity(
                        articleId = sold.id, title = sold.title, category = sold.category,
                        salePriceCents = sold.priceCents, costCents = sold.costCents, feesCents = 0,
                        soldAt = now, listedAt = sold.firstPublishedAt, buyer = "",
                        shippingStatus = ShippingStatus.TO_SHIP.label, shippedAt = null, labelFile = null,
                        notes = "Vue vendue à l'import du dressing : prix affiché, à corriger si une offre a été acceptée.",
                        dateKnown = true,
                    )
                )
            } else {
                articleDao.getById(existing.id)?.let { ensureImportedSale(it) }
            }
        }
        UpsertResult(existing.id, created = false)
    }

    /**
     * Vente d'un article vendu sur Vinted avant l'import : prix affiché, date inconnue.
     * Comptée dans le total, pas dans le mois. Créée une seule fois par article.
     */
    private suspend fun ensureImportedSale(article: ArticleEntity) {
        if (article.id in saleDao.articleIdsWithSales()) return
        saleDao.insert(
            SaleEntity(
                articleId = article.id,
                title = article.title,
                category = article.category,
                salePriceCents = article.priceCents,
                costCents = article.costCents,
                feesCents = 0,
                soldAt = clock(),
                listedAt = article.firstPublishedAt,
                buyer = "",
                shippingStatus = ShippingStatus.DELIVERED.label,
                shippedAt = null,
                labelFile = null,
                notes = "Importée de Vinted",
                dateKnown = false,
            )
        )
    }

    data class ExportImportReport(
        val updated: Int,
        val created: Int,
        val markedSold: Int,
        val salesDated: Int,
        val salesAdded: Int,
        val photosAdded: Int,
        val unmatchedOrders: Int,
    )

    /**
     * Import de l'export Vinted au format HTML. Chaque annonce est rapprochée de sa fiche par son numéro
     * Vinted ; à défaut, par un titre identique sur une fiche sans lien ou liée à une annonce supprimée
     * (republication). Ce que l'utilisateur a saisi n'est jamais écrasé : seuls les champs vides sont
     * complétés. Les annonces vendues d'après les commandes passent en « Vendu », avec la vraie date et le
     * vrai montant de la vente. Les photos ne sont ajoutées qu'aux fiches qui n'en ont aucune.
     */
    suspend fun importVintedExport(
        report: fr.vintedassistant.mobile.data.importer.ExportReport,
        loadPhotos: suspend (Set<String>) -> Map<String, ByteArray>,
    ): ExportImportReport {
        val now = clock()
        val sold = report.sold.datings.associateBy { it.articleId }
        val deletedIds = report.deleted.mapNotNull { it.itemId }.toSet()
        val needPhotos = LinkedHashMap<Long, List<String>>()
        var updated = 0
        var created = 0
        var markedSold = 0
        var salesDated = 0
        var salesAdded = 0
        db.withTransaction {
            val all = articleDao.getAll()
            val withPhotos = all.filter { photoDao.forArticle(it.id).isNotEmpty() }.map { it.id }.toHashSet()
            val claimed = HashSet<Long>()
            for (l in report.listings.sortedBy { it.createdAt ?: 0L }) {
                val itemId = l.itemId ?: continue
                val dating = sold[itemId]
                val key = fr.vintedassistant.mobile.domain.StockLedger.normalize(l.title)
                val wantSold = dating != null
                val existing = all.firstOrNull { it.id !in claimed && VintedLinks.itemId(it.vintedUrl) == itemId }
                    ?: all.filter {
                        it.id !in claimed && fr.vintedassistant.mobile.domain.StockLedger.normalize(it.title) == key &&
                            (it.vintedUrl.isBlank() || VintedLinks.itemId(it.vintedUrl) in deletedIds)
                    }.sortedBy { (ArticleStatus.fromLabel(it.status) == ArticleStatus.SOLD) != wantSold }.firstOrNull()
                val (cleanDescription, foundKeywords) = ListingTemplates.splitKeywords(l.description)
                val articleId: Long
                if (existing == null) {
                    articleId = articleDao.insert(
                        ArticleEntity(
                            title = l.title.take(Article.TITLE_MAX_LENGTH),
                            costCents = 0,
                            priceCents = l.priceCents ?: 0,
                            status = (if (wantSold) ArticleStatus.SOLD else ArticleStatus.ONLINE).label,
                            createdAt = now,
                            updatedAt = now,
                            brand = l.brand.take(120),
                            size = l.size.take(120),
                            condition = l.condition.take(60),
                            color = l.color.take(60),
                            description = cleanDescription,
                            keywords = foundKeywords,
                            vintedUrl = l.url,
                            favoritesCount = l.favorites,
                            viewsCount = l.views,
                            firstPublishedAt = l.createdAt,
                        )
                    )
                    created++
                    needPhotos[articleId] = l.photoPaths
                } else {
                    articleId = existing.id
                    val status = ArticleStatus.fromLabel(existing.status)
                    val newStatus = if (wantSold) ArticleStatus.SOLD else status
                    if (newStatus != status) markedSold++
                    articleDao.update(
                        existing.copy(
                            status = newStatus.label,
                            priceCents = if (!wantSold && status.inStock) l.priceCents ?: existing.priceCents else existing.priceCents,
                            brand = existing.brand.ifBlank { l.brand.take(120) },
                            size = existing.size.ifBlank { l.size.take(120) },
                            condition = existing.condition.ifBlank { l.condition.take(60) },
                            color = existing.color.ifBlank { l.color.take(60) },
                            description = existing.description.ifBlank { cleanDescription },
                            keywords = existing.keywords.ifBlank { foundKeywords },
                            vintedUrl = l.url,
                            favoritesCount = l.favorites ?: existing.favoritesCount,
                            viewsCount = l.views ?: existing.viewsCount,
                            // Vraie date de mise en ligne de l'annonce, sauf republication déjà notée dans l'application.
                            firstPublishedAt = if (existing.lastPublishedAt == null) l.createdAt ?: existing.firstPublishedAt else existing.firstPublishedAt,
                            updatedAt = now,
                        )
                    )
                    updated++
                    if (existing.id !in withPhotos && l.photoPaths.isNotEmpty()) needPhotos[articleId] = l.photoPaths
                }
                claimed += articleId
                if (dating != null) {
                    val article = articleDao.getById(articleId) ?: continue
                    val sales = saleDao.forArticle(articleId)
                    val undated = sales.firstOrNull { !it.dateKnown }
                    val shipping = if (dating.orderStatus.contains("envoy", ignoreCase = true)) ShippingStatus.SHIPPED else ShippingStatus.DELIVERED
                    when {
                        sales.any { it.dateKnown } -> Unit // vente déjà enregistrée à la main : on n'y touche pas
                        undated != null -> {
                            saleDao.update(
                                undated.copy(
                                    soldAt = dating.soldAt, dateKnown = true, salePriceCents = dating.priceCents,
                                    listedAt = l.createdAt ?: undated.listedAt, shippingStatus = shipping.label,
                                )
                            )
                            salesDated++
                        }
                        else -> {
                            saleDao.insert(
                                SaleEntity(
                                    articleId = articleId, title = article.title, category = article.category,
                                    salePriceCents = dating.priceCents, costCents = article.costCents, feesCents = 0,
                                    soldAt = dating.soldAt, listedAt = l.createdAt, buyer = "",
                                    shippingStatus = shipping.label, shippedAt = null, labelFile = null,
                                    notes = "Importée de l'export Vinted", dateKnown = true,
                                )
                            )
                            salesAdded++
                        }
                    }
                }
            }
        }
        // Photos en dehors de la transaction : lecture de l'archive et réencodage.
        var photosAdded = 0
        val store = photoStore
        if (store != null && needPhotos.isNotEmpty()) {
            val bytes = loadPhotos(needPhotos.values.flatten().toSet())
            for ((articleId, paths) in needPhotos) {
                var position = photoDao.maxPosition(articleId) + 1
                for (path in paths.take(20)) {
                    val data = bytes[path] ?: continue
                    val name = try { store.importBytes(data) } catch (e: Exception) { continue }
                    photoDao.insert(PhotoEntity(articleId = articleId, fileName = name, position = position++, createdAt = now))
                    photosAdded++
                }
            }
        }
        return ExportImportReport(updated, created, markedSold, salesDated, salesAdded, photosAdded, report.sold.unmatched.size)
    }

    data class CleanupReport(val salesCreated: Int, val keywordsMoved: Int, val photosRemoved: Int, val noticesReclassified: Int)

    /**
     * Remise en ordre des données importées par les versions précédentes, sans toucher à la saisie utilisateur :
     * ventes manquantes des articles vendus, mots-clés restés dans la description, image répétée dans de
     * nombreuses fiches (photo de profil), notifications à reclasser. Sans effet si tout est déjà propre.
     */
    suspend fun cleanUpImportedData(): CleanupReport {
        var sales = 0
        var keywords = 0
        db.withTransaction {
            val withSales = saleDao.articleIdsWithSales().toSet()
            // Catégorie manquante (import Vinted) : déduite du titre, sur la fiche et sur ses ventes.
            for (a in articleDao.getAll()) {
                if (a.category.isNotBlank()) continue
                val guess = fr.vintedassistant.mobile.domain.JewelryCategory.guess(a.title) ?: continue
                articleDao.update(a.copy(category = guess))
            }
            // Vente enregistrée avant le rattachement de la fiche à son achat : coût repris de la fiche.
            for (s in saleDao.getAll()) {
                if (s.costCents != 0L) continue
                val cost = s.articleId?.let { articleDao.getById(it)?.costCents } ?: continue
                if (cost > 0) saleDao.update(s.copy(costCents = cost))
            }
            for (s in saleDao.getAll()) {
                if (s.category.isNotBlank()) continue
                val fromArticle = s.articleId?.let { articleDao.getById(it)?.category }?.takeIf { it.isNotBlank() }
                val guess = fromArticle ?: fr.vintedassistant.mobile.domain.JewelryCategory.guess(s.title) ?: continue
                saleDao.update(s.copy(category = guess))
            }
            for (a in articleDao.getAll()) {
                if (a.vintedUrl.isBlank()) continue
                if (a.status == ArticleStatus.SOLD.label && a.id !in withSales) {
                    ensureImportedSale(a)
                    sales++
                }
                if (a.keywords.isBlank()) {
                    val (desc, kw) = ListingTemplates.splitKeywords(a.description)
                    if (kw.isNotEmpty()) {
                        articleDao.update(a.copy(description = desc, keywords = kw))
                        keywords++
                    }
                }
            }
        }
        val photos = removeRepeatedPhotos()
        var notices = 0
        val articles = articleDao.getAll().map { it.toDomain() }
        for (n in noticeDao.getAll()) {
            val kind = VintedNotificationClassifier.classify(n.title, n.text).name
            val match = n.articleId ?: VintedNotificationClassifier.matchArticle("${n.title} ${n.text}", articles)?.id
            if (kind != n.kind || match != n.articleId) {
                noticeDao.reclassify(n.id, kind, match)
                notices++
            }
        }
        return CleanupReport(sales, keywords, photos, notices)
    }

    /** Supprime une image identique présente dans au moins 5 fiches différentes (photo de profil, bannière). */
    private suspend fun removeRepeatedPhotos(): Int {
        val store = photoStore ?: return 0
        val photos = photoDao.getAll()
        val byHash = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            photos.groupBy { p ->
                val f = store.file(p.fileName)
                if (!f.exists()) "absent-${p.id}" else java.security.MessageDigest.getInstance("SHA-256")
                    .digest(f.readBytes()).joinToString("") { "%02x".format(it) }
            }
        }
        var removed = 0
        byHash.values.filter { group -> group.map { it.articleId }.distinct().size >= 5 }.flatten().forEach { p ->
            photoDao.deleteById(p.id)
            store.delete(p.fileName)
            removed++
        }
        return removed
    }

    /** Télécharge les photos d'une annonce importée, seulement si la fiche n'en a encore aucune. Renvoie le nombre ajouté. */
    suspend fun attachRemotePhotos(articleId: Long, urls: List<String>, max: Int = 10): Int {
        val store = photoStore ?: return 0
        if (photoDao.forArticle(articleId).isNotEmpty()) return 0
        var added = 0
        for (url in urls.take(max)) {
            try {
                val name = store.importBytes(ImageDownloader.download(url))
                try {
                    photoDao.insert(PhotoEntity(articleId = articleId, fileName = name, position = added, createdAt = clock()))
                    added++
                } catch (e: Exception) {
                    store.delete(name)
                }
            } catch (e: Exception) {
                // Photo indisponible : on passe à la suivante.
            }
        }
        return added
    }

    /** Crée en brouillon les articles de l'export RGPD absents du stock (même nom et même prix). Renvoie le nombre ajouté. */
    suspend fun importFromExport(candidates: List<ExportCandidate>): Int = db.withTransaction {
        val existing = articleDao.getAll().map { VintedExportParser.normalize(it.title) to it.priceCents }.toHashSet()
        val now = clock()
        var added = 0
        for (c in candidates) {
            val price = c.priceCents ?: 0L
            if (!existing.add(VintedExportParser.normalize(c.title) to price)) continue
            articleDao.insert(
                ArticleEntity(
                    title = c.title.take(fr.vintedassistant.mobile.domain.Article.TITLE_MAX_LENGTH),
                    costCents = 0,
                    priceCents = price,
                    status = ArticleStatus.DRAFT.label,
                    createdAt = now,
                    updatedAt = now,
                    brand = c.brand.take(120),
                    size = c.size.take(120),
                    description = c.description,
                )
            )
            added++
        }
        added
    }
}

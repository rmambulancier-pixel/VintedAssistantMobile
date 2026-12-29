package fr.vintedassistant.mobile.data

import androidx.room.withTransaction
import fr.vintedassistant.mobile.data.files.ImageDownloader
import fr.vintedassistant.mobile.data.files.PhotoStore
import fr.vintedassistant.mobile.data.importer.ParsedOrder
import fr.vintedassistant.mobile.data.local.ArticleEntity
import fr.vintedassistant.mobile.data.local.PhotoEntity
import fr.vintedassistant.mobile.data.local.PurchaseItemEntity
import fr.vintedassistant.mobile.data.local.PurchaseOrderEntity
import fr.vintedassistant.mobile.data.local.VintedBoostDatabase
import fr.vintedassistant.mobile.data.local.toDomain
import fr.vintedassistant.mobile.domain.Article
import fr.vintedassistant.mobile.domain.ArticleStatus
import fr.vintedassistant.mobile.domain.LandedCost
import fr.vintedassistant.mobile.domain.PurchaseItem
import fr.vintedassistant.mobile.domain.PurchaseLine
import fr.vintedassistant.mobile.domain.PurchaseOrder
import fr.vintedassistant.mobile.domain.StockJournal
import fr.vintedassistant.mobile.domain.StockJournal.Kind
import fr.vintedassistant.mobile.domain.StockLedger
import fr.vintedassistant.mobile.data.local.toEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** Achats fournisseur : commandes, coût de revient, rattachement aux fiches. */
class PurchaseRepository(
    private val db: VintedBoostDatabase,
    private val photoStore: PhotoStore?,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val dao = db.purchaseDao()
    private val articleDao = db.articleDao()
    private val saleDao = db.saleDao()
    private val photoDao = db.photoDao()
    private val journalDao = db.stockActionDao()

    /** Dernières corrections de stock, de la plus récente à la plus ancienne. */
    val journal: Flow<List<StockJournal.Action>> = journalDao.observeRecent().map { l -> l.map { it.toDomain() } }

    val orders: Flow<List<PurchaseOrder>> =
        combine(dao.observeOrders(), dao.observeItems(), articleDao.observePurchaseLinks()) { orders, items, links ->
            val linked = links.associate { it.itemId to it.count }
            val byOrder = items.groupBy { it.orderId }
            orders.map { o ->
                PurchaseOrder(
                    id = o.id, supplier = o.supplier, orderRef = o.orderRef, orderedAt = o.orderedAt,
                    itemsTotalCents = o.itemsTotalCents, shippingCents = o.shippingCents, feesCents = o.feesCents,
                    items = byOrder[o.id].orEmpty().map {
                        PurchaseItem(it.id, it.orderId, it.name, it.imageFile, it.unitPriceCents, it.quantity, it.landedUnitCents, linked[it.id] ?: 0, it.imageUrl, it.sku, it.missing, it.productUrl)
                    },
                    received = o.received,
                    deliveryEta = o.deliveryEta,
                )
            }
        }

    data class SaveResult(val orderId: Long, val created: Boolean, val items: Int, val pieces: Int = 0, val expectedPieces: Int? = null)

    /**
     * Enregistre une commande (importée ou saisie). Une commande déjà connue (même fournisseur et
     * même référence) n'est pas dupliquée. Les photos des produits sont téléchargées si possible.
     */
    suspend fun saveOrder(supplier: String, order: ParsedOrder, downloadImages: Boolean = true, received: Boolean? = null): SaveResult {
        val existing = dao.findOrder(supplier, order.orderRef)
        // Commande déjà importée : elle est remplacée par la nouvelle lecture, rattachements conservés
        // (même code produit et même nom, sinon même position), et le coût des fiches rattachées est recalculé.
        val oldItems = existing?.let { e -> dao.itemsOf(e.id).sortedBy { it.id } }.orEmpty()
        val used = HashSet<Long>()
        val matched = order.lines.mapIndexed { index, line ->
            // Même code produit ; s'il apparaît plusieurs fois, même nom d'abord. Le nom seul peut changer
            // d'une lecture à l'autre (nettoyage), le code non.
            val sameSku = if (line.sku.isBlank()) emptyList() else oldItems.filter { it.id !in used && it.sku == line.sku }
            val bySku = sameSku.firstOrNull { StockLedger.normalize(it.name) == StockLedger.normalize(line.name) } ?: sameSku.firstOrNull()
            // Par position seulement si les codes produit sont inconnus : un produit nouvellement lu
            // (ligne manquée à l'import précédent) ne doit pas prendre le rattachement d'un autre.
            val byPosition = if (line.sku.isNotBlank() && oldItems.any { it.sku.isNotBlank() }) null
                else oldItems.getOrNull(index)?.takeIf { it.id !in used }
            (bySku ?: byPosition)?.also { used += it.id }
        }
        val previousLinks: Map<Int, List<Long>> = matched.mapIndexedNotNull { i, old ->
            old?.let { i to articleDao.linkedToPurchase(it.id).map { a -> a.id } }
        }.toMap()
        // Fiches rattachées à un produit qui n'existe plus dans la nouvelle lecture : détachées, coût conservé.
        val orphanLinks = oldItems.filter { it.id !in used }.flatMap { articleDao.linkedToPurchase(it.id).map { a -> a.id } }
        val oldImages = existing?.let { e -> dao.itemsOf(e.id).mapNotNull { it.imageFile } }.orEmpty()
        // Pièces jamais reçues déjà signalées : conservées à la relecture, et sans part des frais de port.
        val missing = order.lines.mapIndexed { i, line -> (matched[i]?.missing ?: 0).coerceIn(0, line.quantity) }
        val landed = allocateDelivered(order.lines.mapIndexed { i, l -> Triple(l.unitPriceCents, l.quantity, missing[i]) }, order.shippingCents + order.feesCents)
        val images = order.lines.map { line ->
            if (!downloadImages || line.imageUrl.isBlank() || photoStore == null) null
            else try {
                photoStore.importBytes(ImageDownloader.download(line.imageUrl, anyHttps = true))
            } catch (e: Exception) {
                null
            }
        }
        val now = clock()
        val orderId = db.withTransaction {
            if (existing != null) {
                (previousLinks.values.flatten() + orphanLinks).forEach { aid -> articleDao.getById(aid)?.let { articleDao.update(it.copy(purchaseItemId = null)) } }
                dao.deleteOrder(existing.id)
            }
            val id = dao.insertOrder(
                PurchaseOrderEntity(
                    supplier = supplier, orderRef = order.orderRef, // Date illisible à la relecture : on garde celle déjà connue (éventuellement corrigée à la main).
                    orderedAt = order.orderedAt ?: existing?.orderedAt ?: now,
                    itemsTotalCents = order.itemsTotalCents, shippingCents = order.shippingCents, feesCents = order.feesCents,
                    url = order.url, importedAt = now,
                    // En livraison seulement si le site annonce encore une livraison ; sans annonce, la commande est reçue.
                    received = received ?: (order.deliveryEta.isBlank() || existing?.received == true),
                    deliveryEta = order.deliveryEta,
                )
            )
            order.lines.forEachIndexed { i, line ->
                val itemId = dao.insertItem(
                    PurchaseItemEntity(
                        orderId = id, name = line.name, imageFile = images[i], imageUrl = line.imageUrl,
                        productUrl = line.productUrl, unitPriceCents = line.unitPriceCents,
                        quantity = line.quantity, landedUnitCents = landed[i], sku = line.sku, missing = missing[i],
                    )
                )
                previousLinks[i].orEmpty().forEach { aid ->
                    articleDao.getById(aid)?.let { a ->
                        articleDao.update(a.copy(purchaseItemId = itemId, costCents = landed[i], updatedAt = now))
                        saleDao.syncCostForImported(aid, landed[i])
                    }
                }
            }
            id
        }
        oldImages.forEach { photoStore?.delete(it) }
        return SaveResult(orderId, created = existing == null, items = order.lines.size,
            pieces = order.lines.sumOf { it.quantity }, expectedPieces = order.expectedPieces)
    }

    /** Rattachement relu dans un export de l'application : fiche → produit (commande, code, nom). */
    data class LinkBackup(val articleId: Long, val orderRef: String, val sku: String, val name: String)

    /**
     * Rétablit les rattachements d'un export précédent (après suppression et réimport d'une commande).
     * Le produit est retrouvé par référence de commande et code produit (puis nom). Une fiche déjà
     * rattachée, introuvable, ou un produit déjà complet ne sont pas touchés. Renvoie le nombre rétabli.
     */
    suspend fun restoreLinks(backup: List<LinkBackup>): Int {
        var restored = 0
        val orders = dao.observeOrders().first()
        val items = dao.observeItems().first()
        for (b in backup) {
            val article = articleDao.getById(b.articleId) ?: continue
            if (article.purchaseItemId != null && dao.getItem(article.purchaseItemId) != null) continue
            val order = orders.firstOrNull { it.orderRef == b.orderRef } ?: continue
            val candidates = items.filter { it.orderId == order.id && (b.sku.isBlank() || it.sku == b.sku) }
            val item = (candidates.filter { StockLedger.normalize(it.name) == StockLedger.normalize(b.name) } + candidates)
                .firstOrNull { articleDao.linkedToPurchase(it.id).size < it.quantity - it.missing } ?: continue
            link(article.id, item.id)
            restored++
        }
        return restored
    }

    /** Date de commande corrigée à la main (conservée aux réimports si le site reste illisible). */
    suspend fun setOrderedAt(orderId: Long, at: Long) {
        dao.setOrderedAt(orderId, at)
    }

    /** Commande reçue (pièces vendables) ou de nouveau marquée en cours de livraison. */
    suspend fun setReceived(orderId: Long, received: Boolean) {
        dao.setReceived(orderId, received)
    }

    /**
     * Rattache un article à un produit acheté : son coût d'achat devient le coût de revient unitaire. Une pièce vendue
     * qui change de lot (erreur de lot corrigée) : ses ventes prennent aussi le coût du vrai lot.
     */
    suspend fun link(articleId: Long, itemId: Long) = db.withTransaction {
        val item = dao.getItem(itemId) ?: return@withTransaction
        val article = articleDao.getById(articleId) ?: return@withTransaction
        applyLink(article, item)
        record(Kind.LINK, "Fiche n° $articleId rattachée à « ${item.name.take(60)} »", articleId = articleId,
            link = article.purchaseItemId to itemId, costBefore = article.costCents)
    }

    /**
     * Réassort par référence (1.76.2) : rattache chaque fiche du plan à sa pièce, une action au journal par fiche
     * (annulable). Une fiche vendue prend le coût du lot, sa vente aussi, qu'elle ait été rattachée ou non avant.
     */
    suspend fun applyRestock(moves: List<fr.vintedassistant.mobile.domain.RestockPlan.Move>): Int = db.withTransaction {
        var n = 0
        moves.forEach { m ->
            val item = dao.getItem(m.lot.itemId) ?: return@forEach
            val article = articleDao.getById(m.article.id) ?: return@forEach
            if (article.purchaseItemId != m.fromItemId) return@forEach
            if (articleDao.linkedToPurchase(item.id).size >= item.quantity - item.missing) return@forEach
            articleDao.update(article.copy(costCents = item.landedUnitCents, purchaseItemId = item.id, updatedAt = clock()))
            if (article.status == ArticleStatus.SOLD.label) saleDao.syncCost(article.id, item.landedUnitCents)
            record(Kind.LINK, "Réassort : fiche n° ${article.id} rattachée à « ${item.name.take(60)} »", articleId = article.id,
                link = article.purchaseItemId to item.id, costBefore = article.costCents)
            n++
        }
        n
    }

    private suspend fun applyLink(article: ArticleEntity, item: PurchaseItemEntity) {
        val moved = article.purchaseItemId != null && article.purchaseItemId != item.id
        articleDao.update(article.copy(costCents = item.landedUnitCents, purchaseItemId = item.id, updatedAt = clock()))
        if (moved && article.status == ArticleStatus.SOLD.label) saleDao.syncCost(article.id, item.landedUnitCents)
        else saleDao.syncCostForImported(article.id, item.landedUnitCents)
    }

    /** Inscrit une action au journal (rien si elle ne change rien). */
    private suspend fun record(
        kind: Kind, text: String, itemId: Long? = null, articleId: Long? = null, missing: Pair<Int, Int>? = null,
        status: Pair<String, String>? = null, link: Pair<Long?, Long?>? = null, costBefore: Long? = null,
    ) {
        val a = StockJournal.Action(
            0, kind, text, clock(), itemId, articleId, missing?.first, missing?.second, status?.first, status?.second,
            linkChanged = link != null, linkBefore = link?.first, linkAfter = link?.second, costBefore = costBefore,
        )
        if (a.changesSomething) journalDao.insert(a.toEntity())
    }

    /**
     * Annule une action du journal si l'état qu'elle a laissé n'a pas bougé depuis ; sinon lève une erreur qui
     * explique pourquoi. La fiche revient d'abord (statut, ligne d'achat), puis les pièces manquantes.
     */
    suspend fun undo(actionId: Long) = db.withTransaction {
        val a = journalDao.getById(actionId)?.toDomain() ?: throw IllegalStateException("Action introuvable.")
        val item = a.itemId?.let { dao.getItem(it) }
        val article = a.articleId?.let { articleDao.getById(it) }
        val back = a.linkBefore?.let { dao.getItem(it) }
        StockJournal.undoBlocker(a, StockJournal.Current(item != null, item?.missing, article != null, article?.status, article?.purchaseItemId, back != null))
            ?.let { throw IllegalStateException(it) }
        if (article != null && (a.touchesStatus || a.linkChanged)) {
            var x = article
            if (a.touchesStatus) x = x.copy(status = a.statusBefore!!, updatedAt = clock())
            if (a.linkChanged && back != null) applyLink(x, back)
            else {
                if (a.linkChanged) x = x.copy(purchaseItemId = null, costCents = a.costBefore ?: x.costCents)
                articleDao.update(x)
                if (a.linkChanged) saleDao.syncCostForImported(x.id, x.costCents)
            }
        }
        if (item != null && a.touchesMissing) applyMissing(item.id, a.missingBefore!!)
        journalDao.markUndone(a.id, clock())
    }

    /**
     * Pièce signalée manquante finalement reçue (Coffre#21, cas 1), en une seule action annulable : la ligne perd
     * une pièce manquante (port réparti à nouveau) et, si [articleId] est donné, la fiche créée pour cette pièce
     * est rattachée à la ligne et prend son coût de revient. Refuse de créer un doublon ([StockJournal.receiveBlocker]).
     */
    suspend fun pieceReceivedAfterAll(itemId: Long, articleId: Long?) = db.withTransaction {
        val item = dao.getItem(itemId) ?: throw IllegalStateException("Produit introuvable")
        val article = articleId?.let { articleDao.getById(it) ?: throw IllegalStateException("Fiche introuvable") }
        if (article == null) {
            check(item.missing > 0) { "Aucune pièce manquante sur cette ligne." }
        } else {
            val current = article.purchaseItemId?.let { dao.getItem(it) }
            StockJournal.receiveBlocker(
                item.missing, ArticleStatus.fromLabel(article.status).inStock, current?.id, itemId,
                linkedOnCurrent = current?.let { articleDao.linkedToPurchase(it.id).size } ?: 0,
                deliveredOnCurrent = current?.let { it.quantity - it.missing } ?: 0,
            )?.let { throw IllegalStateException(it) }
        }
        applyMissing(itemId, item.missing - 1)
        // Relues après la nouvelle répartition du port : la fiche prend le coût à jour de la ligne.
        if (article != null) dao.getItem(itemId)?.let { applyLink(articleDao.getById(article.id) ?: article, it) }
        record(
            Kind.RECEIVED,
            "« ${item.name.take(60)} » finalement reçue" + (article?.let { ", fiche n° ${it.id} rattachée" } ?: ""),
            itemId = itemId, articleId = article?.id, missing = item.missing to item.missing - 1,
            link = article?.let { it.purchaseItemId to itemId }, costBefore = article?.costCents,
        )
    }

    /**
     * Pièce en main sans fiche (Coffre#21, étape 2) : crée une fiche brouillon pour elle, en une seule action annulable.
     * Avec [itemId], la fiche est rattachée à cette ligne d'achat et prend son coût de revient : une pièce libre de la
     * ligne, sinon une pièce marquée manquante, alors finalement reçue (port réparti à nouveau). Sans ligne, la fiche
     * garde [costCents] (0 : coût à saisir). L'annulation passe la fiche « Retiré », la détache et rend la pièce
     * manquante, seulement si la fiche est encore en brouillon sur la même ligne.
     */
    suspend fun createForLoosePiece(itemId: Long?, draft: fr.vintedassistant.mobile.domain.LoosePiece.Draft, costCents: Long = 0): Long = db.withTransaction {
        val item = itemId?.let { dao.getItem(it) ?: throw IllegalStateException("Produit introuvable") }
        var missing: Pair<Int, Int>? = null
        if (item != null) {
            check(dao.getOrder(item.orderId)?.received != false) { "Commande pas encore reçue : la pièce est en réassort." }
            val linked = articleDao.linkedToPurchase(item.id).size
            if (linked >= item.quantity - item.missing) {
                check(item.missing > 0) { "Toutes les pièces de cette ligne ont déjà une fiche : choisis une autre ligne ou « aucun achat »." }
                applyMissing(item.id, item.missing - 1)
                missing = item.missing to item.missing - 1
            }
        }
        val landed = item?.let { dao.getItem(it.id)?.landedUnitCents }
        val now = clock()
        val id = articleDao.insert(
            ArticleEntity(
                title = draft.title, costCents = landed ?: costCents.coerceAtLeast(0), priceCents = draft.priceCents,
                status = ArticleStatus.DRAFT.label, createdAt = now, updatedAt = now, category = draft.category,
                description = draft.description, purchaseItemId = item?.id, modelId = draft.modelId,
            ),
        )
        record(
            Kind.CREATED,
            "Fiche n° $id « ${draft.title.take(50)} » créée pour une pièce sans fiche" +
                (item?.let { " (achat « ${it.name.take(40)} »" + (if (missing != null) ", pièce manquante finalement reçue)" else ")") } ?: ", sans achat"),
            itemId = item?.id, articleId = id, missing = missing,
            status = ArticleStatus.WITHDRAWN.label to ArticleStatus.DRAFT.label,
            link = item?.let { null to it.id }, costBefore = costCents.coerceAtLeast(0),
        )
        id
    }

    /** Échange les lignes d'achat de deux fiches (coloris inversés) ; chacune prend le coût de sa nouvelle ligne. */
    suspend fun swapLinks(articleA: Long, articleB: Long) = db.withTransaction {
        val a = articleDao.getById(articleA) ?: return@withTransaction
        val b = articleDao.getById(articleB) ?: return@withTransaction
        val now = clock()
        val itemA = a.purchaseItemId?.let { dao.getItem(it) }
        val itemB = b.purchaseItemId?.let { dao.getItem(it) }
        articleDao.update(a.copy(purchaseItemId = itemB?.id, costCents = itemB?.landedUnitCents ?: a.costCents, updatedAt = now))
        articleDao.update(b.copy(purchaseItemId = itemA?.id, costCents = itemA?.landedUnitCents ?: b.costCents, updatedAt = now))
        // Lots inversés : les ventes des pièces déjà vendues prennent le coût de leur vrai lot.
        itemB?.let { saleDao.syncCost(articleA, it.landedUnitCents) }
        itemA?.let { saleDao.syncCost(articleB, it.landedUnitCents) }
    }

    /**
     * Vente sans fiche (lot Vinted, pièce envoyée à la place d'une autre…) : crée une fiche « Vendu » pour la
     * pièce réellement sortie du stock, rattachée à son achat, et lui associe la vente avec ce coût d'achat.
     * Le titre de la vente ne change pas ; la pièce envoyée est notée dans la vente.
     */
    suspend fun attachSaleToPurchase(saleId: Long, itemId: Long): Long = db.withTransaction {
        val sale = saleDao.getById(saleId) ?: throw IllegalStateException("Vente introuvable")
        check(sale.articleId == null) { "Cette vente a déjà une fiche" }
        val item = dao.getItem(itemId) ?: throw IllegalStateException("Produit introuvable")
        val linked = articleDao.linkedToPurchase(itemId).size
        check(linked < item.quantity - item.missing) { "Toutes les pièces reçues de ce produit sont déjà rattachées" }
        val now = clock()
        val id = articleDao.insert(
            ArticleEntity(
                title = item.name.take(fr.vintedassistant.mobile.domain.Article.TITLE_MAX_LENGTH),
                costCents = item.landedUnitCents,
                priceCents = sale.salePriceCents,
                status = ArticleStatus.SOLD.label,
                createdAt = sale.soldAt,
                updatedAt = now,
                category = sale.category,
                firstPublishedAt = sale.listedAt,
                purchaseItemId = itemId,
            ),
        )
        val note = "Pièce envoyée : ${item.name.take(80)}"
        saleDao.update(sale.copy(articleId = id, costCents = item.landedUnitCents, notes = listOf(sale.notes, note).filter { it.isNotBlank() }.joinToString("\n")))
        id
    }

    /** Frais de port répartis sur les seules pièces reçues ; une ligne jamais reçue garde son prix payé. */
    private fun allocateDelivered(lines: List<Triple<Long, Int, Int>>, extraCents: Long): List<Long> {
        val delivered = lines.withIndex().filter { (_, l) -> l.second - l.third > 0 }
        val share = LandedCost.allocate(delivered.map { (_, l) -> PurchaseLine(l.first, l.second - l.third) }, extraCents)
        val out = lines.map { it.first }.toMutableList()
        delivered.forEachIndexed { k, (i, _) -> out[i] = share[k] }
        return out
    }

    /**
     * Signale [missing] pièces jamais reçues sur un produit (rupture, colis incomplet). Elles sortent du stock
     * et les frais de port de la commande sont répartis à nouveau sur les pièces reçues ; le coût des fiches
     * encore en stock suit. Les ventes passées gardent leur coût.
     */
    suspend fun setMissing(itemId: Long, missing: Int, kind: Kind = Kind.MISSING) = db.withTransaction {
        val before = dao.getItem(itemId) ?: throw IllegalStateException("Produit introuvable")
        applyMissing(itemId, missing)
        val after = dao.getItem(itemId)?.missing ?: return@withTransaction
        record(kind, "« ${before.name.take(60)} » : ${before.missing} → $after manquante(s)", itemId = itemId, missing = before.missing to after)
    }

    private suspend fun applyMissing(itemId: Long, missing: Int) {
        val item = dao.getItem(itemId) ?: throw IllegalStateException("Produit introuvable")
        val linked = articleDao.linkedToPurchase(itemId).size
        val value = missing.coerceIn(0, item.quantity)
        check(item.quantity - value >= linked) { "Des fiches sont rattachées à ces pièces : détache-les d'abord." }
        dao.updateItem(item.copy(missing = value))
        val order = dao.getOrder(item.orderId) ?: return
        val items = dao.itemsOf(order.id).sortedBy { it.id }
        val landed = allocateDelivered(items.map { Triple(it.unitPriceCents, it.quantity, it.missing) }, order.shippingCents + order.feesCents)
        val now = clock()
        items.forEachIndexed { i, it ->
            if (it.landedUnitCents == landed[i]) return@forEachIndexed
            dao.updateItem(it.copy(landedUnitCents = landed[i]))
            articleDao.linkedToPurchase(it.id).filter { a -> ArticleStatus.fromLabel(a.status).inStock }.forEach { a ->
                articleDao.update(a.copy(costCents = landed[i], updatedAt = now))
            }
        }
    }

    /**
     * Inventaire : applique un manque constaté. Les pièces sans fiche sont déclarées manquantes (hors stock,
     * port réparti à nouveau), puis les brouillons en trop passent « Retiré » (réversible, rien n'est supprimé).
     */
    suspend fun applyShortfall(s: fr.vintedassistant.mobile.domain.Inventory.Shortfall) {
        s.missing.forEach { (itemId, k) ->
            val item = dao.getItem(itemId) ?: return@forEach
            setMissing(itemId, item.missing + k, Kind.SHORTFALL)
        }
        s.withdrawDrafts.forEach { a -> articleDao.getById(a.id)?.let { setStatus(it, ArticleStatus.WITHDRAWN, Kind.SHORTFALL) } }
    }

    private suspend fun setStatus(a: ArticleEntity, status: ArticleStatus, kind: Kind) = db.withTransaction {
        articleDao.update(a.copy(status = status.label, updatedAt = clock()))
        record(kind, "Fiche n° ${a.id} « ${a.title.take(50)} » : ${a.status} → ${status.label}", articleId = a.id, status = a.status to status.label)
    }

    /**
     * Retire les lignes d'achat qui ne sont pas des bijoux (récapitulatif de page lu comme un produit), sans
     * fiche rattachée et sans code produit. Une commande qui n'a plus aucune ligne est supprimée. Renvoie le
     * nombre de lignes retirées.
     */
    suspend fun removeSuspiciousLines(): Int = db.withTransaction {
        var removed = 0
        val orders = dao.observeOrders().first()
        for (o in orders) {
            val items = dao.itemsOf(o.id)
            val bad = items.filter { it.sku.isBlank() && fr.vintedassistant.mobile.domain.SupplierLines.suspicious(it.name) && articleDao.linkedToPurchase(it.id).isEmpty() }
            if (bad.isEmpty()) continue
            if (bad.size == items.size) {
                dao.deleteOrder(o.id)
            } else {
                bad.forEach { dao.deleteItem(it.id) }
                val rest = dao.itemsOf(o.id).sortedBy { it.id }
                val landed = allocateDelivered(rest.map { Triple(it.unitPriceCents, it.quantity, it.missing) }, o.shippingCents + o.feesCents)
                rest.forEachIndexed { i, it -> if (it.landedUnitCents != landed[i]) dao.updateItem(it.copy(landedUnitCents = landed[i])) }
            }
            removed += bad.size
        }
        removed
    }

    /**
     * Vente sans fiche dont la pièce a déjà une fiche en stock (brouillon ou en vente) : la fiche devient « Vendu »
     * et porte la vente, avec son coût d'achat. La pièce sort de « chez moi ».
     */
    suspend fun attachSaleToArticle(saleId: Long, articleId: Long) = db.withTransaction {
        val sale = saleDao.getById(saleId) ?: throw IllegalStateException("Vente introuvable")
        check(sale.articleId == null) { "Cette vente a déjà une fiche" }
        val article = articleDao.getById(articleId) ?: throw IllegalStateException("Fiche introuvable")
        check(ArticleStatus.fromLabel(article.status).inStock) { "Cette fiche n'est plus en stock" }
        val now = clock()
        articleDao.update(article.copy(status = ArticleStatus.SOLD.label, updatedAt = now))
        saleDao.update(sale.copy(articleId = articleId, costCents = article.costCents, category = sale.category.ifBlank { article.category }))
    }

    /** Pièce constatée absente : sans fiche, elle passe manquante ; avec une fiche en stock, la fiche passe « Retiré ». */
    suspend fun pieceAbsent(itemId: Long, articleId: Long?) {
        if (articleId == null) {
            val item = dao.getItem(itemId) ?: return
            setMissing(itemId, item.missing + 1, Kind.ABSENT)
        } else {
            val a = articleDao.getById(articleId) ?: return
            check(ArticleStatus.fromLabel(a.status).inStock) { "Fiche plus en stock" }
            setStatus(a, ArticleStatus.WITHDRAWN, Kind.ABSENT)
        }
    }

    /** Pièce manquante retrouvée : elle revient en main, sans annonce. */
    suspend fun pieceFound(itemId: Long) {
        val item = dao.getItem(itemId) ?: return
        if (item.missing > 0) setMissing(itemId, item.missing - 1, Kind.FOUND)
    }

    /** Fiche retirée remise en stock, en brouillon. */
    suspend fun restoreWithdrawn(articleId: Long) {
        val a = articleDao.getById(articleId) ?: return
        if (a.status == ArticleStatus.WITHDRAWN.label) setStatus(a, ArticleStatus.DRAFT, Kind.RESTORED)
    }

    /** Détache l'article ; son coût d'achat est conservé (modifiable à la main). */
    suspend fun unlink(articleId: Long) {
        val article = articleDao.getById(articleId) ?: return
        db.withTransaction {
            articleDao.update(article.copy(purchaseItemId = null, updatedAt = clock()))
            record(Kind.UNLINK, "Fiche n° $articleId détachée de sa ligne d'achat", articleId = articleId,
                link = article.purchaseItemId to null, costBefore = article.costCents)
        }
    }

    /** Annule un premier rattachement automatique : la fiche (et sa vente) redevient sans coût d'achat. */
    suspend fun cancelFirstLink(articleId: Long) = db.withTransaction {
        unlink(articleId)
        val article = articleDao.getById(articleId) ?: return@withTransaction
        articleDao.update(article.copy(costCents = 0, updatedAt = clock()))
        saleDao.syncCost(articleId, 0)
    }

    suspend fun linkedArticles(itemId: Long): List<Article> = articleDao.linkedToPurchase(itemId).map { it.toDomain() }

    /** Crée une fiche brouillon depuis un produit acheté : nom, photo du fournisseur, coût de revient. Prix à fixer. */
    suspend fun createDraft(itemId: Long, supplierPhoto: Boolean = true): Long {
        val item = dao.getItem(itemId) ?: throw IllegalStateException("Produit introuvable")
        check(dao.getOrder(item.orderId)?.received != false) { "Commande pas encore reçue" }
        val now = clock()
        val photo = item.imageFile?.takeIf { supplierPhoto }?.let { source ->
            val store = photoStore ?: return@let null
            try {
                val bytes = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { store.file(source).readBytes() }
                store.importBytes(bytes)
            } catch (e: Exception) {
                null
            }
        }
        return db.withTransaction {
            val id = articleDao.insert(
                ArticleEntity(
                    title = item.name.take(Article.TITLE_MAX_LENGTH),
                    costCents = item.landedUnitCents,
                    priceCents = 0,
                    status = ArticleStatus.DRAFT.label,
                    createdAt = now,
                    updatedAt = now,
                    purchaseItemId = item.id,
                )
            )
            if (photo != null) photoDao.insert(PhotoEntity(articleId = id, fileName = photo, position = 0, createdAt = now))
            id
        }
    }

    /**
     * Remise en vente d'un bijou déjà vendu (ou déjà en ligne) : nouvelle fiche brouillon qui reprend
     * le titre, la description, les détails, le prix et les photos de [templateId].
     * Avec [itemId], la fiche est rattachée à ce lot d'achat et prend son coût de revient ;
     * sans lot, elle garde le coût de la fiche d'origine. La fiche d'origine et sa vente ne changent pas.
     */
    /**
     * « Créer la fiche » d'une pièce (1.76.4) : si ce bijou (même code et même variante, toutes commandes) a déjà une
     * fiche avec tes photos ou un texte, la nouvelle fiche en est une copie (titre, description, prix, détails, photos), rattachée à
     * [itemId]. Sinon, brouillon tiré de la fiche fournisseur, comme avant.
     */
    suspend fun createFromKnown(itemId: Long): Long {
        val item = dao.getItem(itemId) ?: throw IllegalStateException("Achat introuvable")
        val key = StockLedger.productKey(item.name, item.imageUrl, item.sku)
        val same = dao.observeItems().first().filter { StockLedger.productKey(it.name, it.imageUrl, it.sku) == key }.map { it.id }.toSet()
        // 1.77.0, règle 1 : une fiche par bijou ; s'il a déjà un brouillon, c'est lui qu'on ouvre.
        articleDao.getAll().filter { it.purchaseItemId in same && it.status == ArticleStatus.DRAFT.label }
            .minWithOrNull(compareBy({ it.createdAt }, { it.id }))?.let { return it.id }
        // Tes photos d'abord : une fiche vendue ou en ligne qui en a l'emporte sur la photo du fournisseur.
        val template = articleDao.getAll().filter { it.purchaseItemId in same }
            .map { it to photoDao.forArticle(it.id).isNotEmpty() }
            .filter { (a, photos) -> photos || (a.description.isNotBlank() && a.priceCents > 0) }
            .maxWithOrNull(compareBy({ it.second }, { it.first.description.isNotBlank() }, { it.first.createdAt }, { it.first.id }))?.first
        return if (template != null) duplicateForSale(template.id, itemId) else createDraft(itemId)
    }

    /**
     * Brouillon incomplet (fiche fournisseur sans texte ni prix) rempli depuis l'annonce connue du même bijou (1.76.6) :
     * titre, description, prix, détails et photos de [templateId] ; son rattachement et son coût ne changent pas.
     */
    suspend fun refillFromTemplate(articleId: Long, templateId: Long) {
        val template = articleDao.getById(templateId) ?: return
        val target = articleDao.getById(articleId) ?: return
        if (target.status != ArticleStatus.DRAFT.label) return
        val copies = photoDao.forArticle(templateId).mapNotNull { photo ->
            val store = photoStore ?: return@mapNotNull null
            try {
                val bytes = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { store.file(photo.fileName).readBytes() }
                store.importBytes(bytes) to photo.originPrint
            } catch (e: Exception) {
                null
            }
        }
        db.withTransaction {
            val now = clock()
            if (copies.isNotEmpty()) {
                photoDao.forArticle(articleId).forEach { photoStore?.delete(it.fileName) }
                photoDao.deleteForArticle(articleId)
                copies.forEachIndexed { i, (name, print) -> photoDao.insert(PhotoEntity(articleId = articleId, fileName = name, position = i, createdAt = now, originPrint = print)) }
            }
            articleDao.update(template.copy(
                id = target.id, status = target.status, costCents = target.costCents, purchaseItemId = target.purchaseItemId,
                createdAt = target.createdAt, updatedAt = now, firstPublishedAt = null, lastPublishedAt = null,
                vintedUrl = "", favoritesCount = null, viewsCount = null,
            ))
        }
    }

    suspend fun duplicateForSale(templateId: Long, itemId: Long?): Long {
        val template = articleDao.getById(templateId) ?: throw IllegalStateException("Fiche introuvable")
        val item = itemId?.let { dao.getItem(it) ?: throw IllegalStateException("Achat introuvable") }
        if (item != null) check(dao.getOrder(item.orderId)?.received != false) { "Commande pas encore reçue" }
        if (item != null) {
            val used = articleDao.linkedToPurchase(item.id).size
            check(used < item.quantity - item.missing) { "Plus de pièce libre dans ce lot" }
        }
        val now = clock()
        val copies = photoDao.forArticle(templateId).mapNotNull { photo ->
            val store = photoStore ?: return@mapNotNull null
            try {
                val bytes = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { store.file(photo.fileName).readBytes() }
                store.importBytes(bytes) to photo.originPrint
            } catch (e: Exception) {
                null
            }
        }
        return db.withTransaction {
            val id = articleDao.insert(
                template.copy(
                    id = 0,
                    status = ArticleStatus.DRAFT.label,
                    costCents = item?.landedUnitCents ?: template.costCents,
                    purchaseItemId = item?.id,
                    createdAt = now,
                    updatedAt = now,
                    firstPublishedAt = null,
                    lastPublishedAt = null,
                    vintedUrl = "",
                    favoritesCount = null,
                    viewsCount = null,
                )
            )
            copies.forEachIndexed { i, (name, print) -> photoDao.insert(PhotoEntity(articleId = id, fileName = name, position = i, createdAt = now, originPrint = print)) }
            id
        }
    }

    /**
     * Mise en vente express : fiche brouillon pour [item]. Copie du modèle s'il existe (sans ses photos si c'est
     * une autre couleur : Vinted veut des photos de l'objet vendu), sinon fiche vierge sans la photo du fournisseur,
     * avec catégorie déduite et prix conseillé d'après les ventes.
     */
    suspend fun prepareExpress(item: fr.vintedassistant.mobile.domain.ExpressListing.Item, sales: List<fr.vintedassistant.mobile.domain.Sale>): Long {
        val templateId = item.templateId
        if (templateId != null) {
            val id = duplicateForSale(templateId, item.itemId)
            if (!item.sameVariant) {
                photoDao.forArticle(id).forEach { photoStore?.delete(it.fileName) }
                photoDao.deleteForArticle(id)
                // Titre et couleur ramenés au coloris réellement acheté (et non celui du modèle copié).
                articleDao.getById(id)?.let {
                    val variant = fr.vintedassistant.mobile.domain.ExpressListing.variant(item.productName)
                    articleDao.update(
                        it.copy(
                            title = fr.vintedassistant.mobile.domain.ExpressListing.retitle(it.title, item.productName),
                            color = if (variant.isBlank()) "" else fr.vintedassistant.mobile.domain.ExpressListing.colorField(variant),
                            updatedAt = clock(),
                        ),
                    )
                }
            }
            return id
        }
        val id = createDraft(item.itemId, supplierPhoto = false)
        articleDao.getById(id)?.let { a ->
            articleDao.update(
                a.copy(
                    priceCents = fr.vintedassistant.mobile.domain.ExpressListing.suggestPrice(a.title, sales) ?: 0,
                    category = fr.vintedassistant.mobile.domain.JewelryCategory.guess(a.title) ?: "",
                    updatedAt = clock(),
                ),
            )
        }
        return id
    }

    /** Supprime une commande. Les articles rattachés gardent leur coût d'achat. */
    suspend fun deleteOrder(orderId: Long) {
        val items = dao.itemsOf(orderId)
        db.withTransaction {
            items.forEach { item -> articleDao.linkedToPurchase(item.id).forEach { a -> articleDao.update(a.copy(purchaseItemId = null)) } }
            dao.deleteOrder(orderId)
        }
        items.mapNotNull { it.imageFile }.forEach { photoStore?.delete(it) }
    }

}

package fr.vintedassistant.mobile.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.vintedassistant.mobile.data.legacy.LegacyInventoryImporter
import fr.vintedassistant.mobile.data.local.ListingEventEntity
import fr.vintedassistant.mobile.data.local.PhotoEntity
import fr.vintedassistant.mobile.data.local.VintedBoostDatabase
import fr.vintedassistant.mobile.domain.ArticleFields
import fr.vintedassistant.mobile.domain.ArticleStatus
import fr.vintedassistant.mobile.domain.StockLedger
import fr.vintedassistant.mobile.domain.SaleValidation
import fr.vintedassistant.mobile.domain.ShippingStatus
import fr.vintedassistant.mobile.domain.VintedEventKind
import fr.vintedassistant.mobile.data.importer.ExportCandidate
import fr.vintedassistant.mobile.data.importer.ImportedListing
import fr.vintedassistant.mobile.data.importer.ExportReport
import fr.vintedassistant.mobile.data.importer.ExportOrderItem
import fr.vintedassistant.mobile.data.importer.ExportOrder
import fr.vintedassistant.mobile.data.importer.ExportListing
import fr.vintedassistant.mobile.data.importer.ParsedOrder
import fr.vintedassistant.mobile.data.importer.ParsedOrderLine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** Base Room réelle (en mémoire) sur Android : chaque opération métier du dépôt. */
@RunWith(AndroidJUnit4::class)
class RepositoryTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: VintedBoostDatabase
    private lateinit var repo: ArticleRepository
    private val prefsName = "legacy-test-${UUID.randomUUID()}"
    private var now = 1_000_000L

    private fun fields(price: Long = 2500, floor: Long? = null) = ArticleFields(
        title = "Pull", costCents = 500, priceCents = price, floorPriceCents = floor,
        brand = "Zara", size = "M", category = "Femmes", condition = "Bon état", color = "Bleu",
        description = "Joli pull", keywords = "pull",
    )

    @Before
    fun setUp() {
        db = VintedBoostDatabase.create(context, name = null)
        val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        repo = ArticleRepository(db, LegacyInventoryImporter(prefs, db.articleDao()), clock = { now })
    }

    @After
    fun tearDown() {
        db.close()
        context.deleteSharedPreferences(prefsName)
    }

    @Test
    fun validatedModelAttachesPiecesWithoutTouchingThem() = runBlocking {
        val a = repo.create(fields(price = 1500))
        val b = repo.create(fields(price = 1700))
        val c = repo.create(fields())
        val before = repo.getArticle(a)!!
        val id = repo.validateModel(null, " Bague test ", 1500, "titre:bague test", listOf(a, b))
        val models = repo.parentModels.first()
        assertEquals(1, models.size)
        assertEquals("Bague test", models[0].title)
        assertEquals(1500L, models[0].referencePriceCents)
        assertEquals("Joli pull", models[0].description)
        assertEquals(id, repo.getArticle(a)!!.modelId)
        assertEquals(id, repo.getArticle(b)!!.modelId)
        assertNull(repo.getArticle(c)!!.modelId)
        // Seul le rattachement change : coût, prix, statut et dates restent ceux de l'exemplaire.
        assertEquals(before.copy(modelId = id), repo.getArticle(a)!!.copy(photos = before.photos))
        // Fusion : un autre exemplaire rejoint le modèle existant, sans doublon de modèle.
        repo.validateModel(id, "Bague test", null, "autre", listOf(c))
        assertEquals(1, repo.parentModels.first().size)
        assertEquals(1500L, repo.parentModels.first()[0].referencePriceCents)
        assertEquals(id, repo.getArticle(c)!!.modelId)
    }

    @Test
    fun createUpdateAndPriceJournal() = runBlocking {
        val id = repo.create(fields())
        repo.update(id, fields(price = 2000, floor = 1800))
        val article = repo.getArticle(id)!!
        assertEquals(2000L, article.priceCents)
        assertEquals(1800L, article.floorPriceCents)
        assertEquals("Zara", article.brand)
        assertEquals(ArticleStatus.DRAFT, article.status)
        assertEquals(1, db.listingEventDao().countSince(ListingEventEntity.PRICE_CHANGED, 0))
    }

    @Test
    fun publishThenRepublishUpdatesDatesAndCounts() = runBlocking {
        val id = repo.create(fields())
        repo.markPublished(id)
        now += 10_000
        repo.markRepublished(id)
        val article = repo.getArticle(id)!!
        assertEquals(ArticleStatus.ONLINE, article.status)
        assertEquals(1_000_000L, article.firstPublishedAt)
        assertEquals(1_010_000L, article.lastPublishedAt)
        assertEquals(listOf(1_010_000L), repo.republishedTimestamps.first())
        assertEquals(1, repo.countRepublishedSince(1_005_000L))
    }

    @Test
    fun applyPriceLowersFloorWhenNeeded() = runBlocking {
        val id = repo.create(fields(price = 2500, floor = 2200))
        repo.applyPrice(id, 2000)
        val article = repo.getArticle(id)!!
        assertEquals(2000L, article.priceCents)
        assertNull(article.floorPriceCents)
    }

    @Test
    fun saleSnapshotsArticleAndCancelPutsItBackOnline() = runBlocking {
        val id = repo.create(fields())
        repo.markPublished(id)
        val saleId = repo.recordSale(id, SaleValidation.Valid(salePriceCents = 2200, feesCents = 100, buyer = "lea"))
        assertEquals(ArticleStatus.SOLD, repo.getArticle(id)!!.status)
        val sale = repo.sales.first().single()
        assertEquals(500L, sale.costCents)
        assertEquals("Pull", sale.title)
        assertEquals("Femmes", sale.category)
        assertEquals(ShippingStatus.TO_SHIP, sale.shippingStatus)

        repo.setShippingStatus(saleId, ShippingStatus.CANCELLED)
        assertEquals(ArticleStatus.ONLINE, repo.getArticle(id)!!.status)
        assertEquals(ShippingStatus.CANCELLED, repo.sales.first().single().shippingStatus)
    }

    @Test
    fun deleteRemovesPhotosButKeepsSales() = runBlocking {
        val id = repo.create(fields())
        db.photoDao().insert(PhotoEntity(articleId = id, fileName = "a.jpg", position = 0, createdAt = now))
        db.photoDao().insert(PhotoEntity(articleId = id, fileName = "b.jpg", position = 1, createdAt = now))
        assertEquals(listOf("a.jpg", "b.jpg"), repo.articles.first().single().photos)

        repo.recordSale(id, SaleValidation.Valid(2000, 0, ""))
        // Une fiche qui porte une vente est protégée : suppression refusée sauf demande explicite.
        val refused = try { repo.delete(id); false } catch (e: IllegalStateException) { true }
        assertTrue(refused)
        repo.delete(id, allowSold = true)

        assertTrue(repo.articles.first().isEmpty())
        assertEquals(0, db.photoDao().forArticle(id).size)
        val sale = repo.sales.first().single()
        assertNull(sale.articleId)
        assertEquals("Pull", sale.title)
    }

    @Test
    fun legacyImportIsIdempotentAndKeepsOriginal() = runBlocking {
        val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val raw = """[{"id":1760777000000,"title":"Veste","cost":8.5,"price":25.0,"status":"Brouillon"}]"""
        prefs.edit().putString(LegacyInventoryImporter.KEY_ITEMS, raw).commit()

        val first = repo.importLegacyIfNeeded()
        assertEquals(LegacyInventoryImporter.Outcome.Imported(count = 1, skipped = 0), first)
        assertEquals(LegacyInventoryImporter.Outcome.AlreadyDone, repo.importLegacyIfNeeded())

        val articles = repo.articles.first()
        assertEquals(1, articles.size)
        assertEquals(850L, articles.single().costCents)
        assertNotNull(prefs.getString(LegacyInventoryImporter.KEY_ITEMS, null))

        // Même si le drapeau est effacé, pas de doublon.
        prefs.edit().remove(LegacyInventoryImporter.KEY_DONE).commit()
        assertEquals(LegacyInventoryImporter.Outcome.Imported(count = 0, skipped = 0), repo.importLegacyIfNeeded())
        assertEquals(1, repo.articles.first().size)
    }

    @Test
    fun corruptLegacyDataIsNotMarkedDone() = runBlocking {
        val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        prefs.edit().putString(LegacyInventoryImporter.KEY_ITEMS, "{pas du json").commit()
        assertTrue(repo.importLegacyIfNeeded() is LegacyInventoryImporter.Outcome.Failed)
        assertEquals(false, prefs.getBoolean(LegacyInventoryImporter.KEY_DONE, false))
    }

    @Test
    fun vintedNotificationIsClassifiedLinkedAndDeduplicated() = runBlocking {
        val id = repo.create(fields())
        assertTrue(repo.recordNotification("k1", now, "Nouvelle offre", "lea te propose 18 € pour Pull"))
        assertTrue(!repo.recordNotification("k1", now, "Nouvelle offre", "lea te propose 18 € pour Pull"))
        val notice = repo.notices.first().single()
        assertEquals(VintedEventKind.OFFER, notice.kind)
        assertEquals(id, notice.articleId)
        assertEquals(1800L, notice.amountCents)
        repo.markNoticeHandled(notice.id)
        assertTrue(repo.notices.first().single().handled)
    }

    @Test
    fun oldNotificationsArePurged() = runBlocking {
        repo.recordNotification("old", 0, "Vinted", "ancienne")
        now += 61L * 24 * 60 * 60 * 1000
        repo.recordNotification("new", now, "Vinted", "récente")
        assertEquals(listOf("récente"), repo.notices.first().map { it.text })
    }

    @Test
    fun exportImportSkipsExistingArticles() = runBlocking {
        repo.create(fields(price = 2500))
        val added = repo.vintedImports.importFromExport(
            listOf(
                ExportCandidate("pull", 2500), // même nom (casse ignorée) et même prix : ignoré
                ExportCandidate("Robe", 1999, brand = "Zara"),
                ExportCandidate("Robe", 1999),
            )
        )
        assertEquals(1, added)
        val robe = repo.articles.first().first { it.title == "Robe" }
        assertEquals(ArticleStatus.DRAFT, robe.status)
        assertEquals("Zara", robe.brand)
        assertEquals(0L, robe.costCents)
    }

    @Test
    fun vintedLinkIsStored() = runBlocking {
        val id = repo.create(fields())
        repo.setVintedUrl(id, "https://www.vinted.fr/items/1-pull")
        assertEquals("https://www.vinted.fr/items/1-pull", repo.getArticle(id)!!.vintedUrl)
    }

    @Test
    fun importedListingsAreMergedNotDuplicated() = runBlocking {
        val url = "https://www.vinted.fr/items/222-bracelet-dore"
        val first = repo.vintedImports.upsertImported(ImportedListing(222, url, "Bracelet doré", 600, favorites = 4, views = 22), sold = false)
        assertTrue(first.created)
        var article = repo.getArticle(first.articleId)!!
        assertEquals(ArticleStatus.ONLINE, article.status)
        assertEquals(4, article.favoritesCount)
        assertNull(article.lastVisibleAt) // date inconnue : prioritaire dans le plan de republication

        // L'utilisateur complète sa fiche, puis réimporte la page détaillée.
        repo.update(first.articleId, fields(price = 600).copy(title = "Mon bracelet", description = "Ma description", brand = "", vintedUrl = url))
        val again = repo.vintedImports.upsertImported(
            ImportedListing(222, url, "Bracelet doré", 500, description = "Texte Vinted", brand = "Sans marque", favorites = 5, detailed = true),
            sold = false,
        )
        assertTrue(!again.created)
        assertEquals(first.articleId, again.articleId)
        article = repo.getArticle(first.articleId)!!
        assertEquals("Mon bracelet", article.title) // jamais écrasé
        assertEquals("Ma description", article.description)
        assertEquals("Sans marque", article.brand) // champ vide complété
        assertEquals(500L, article.priceCents) // le prix suit Vinted
        assertEquals(5, article.favoritesCount)
        assertEquals(1, repo.articles.first().size)

        // Vue ensuite dans « Vendus ».
        repo.vintedImports.upsertImported(ImportedListing(222, url, "Bracelet doré", 500), sold = true)
        assertEquals(ArticleStatus.SOLD, repo.getArticle(first.articleId)!!.status)
    }

    @Test
    fun soldImportCreatesOneUndatedSaleAndKeywordsAreSplit() = runBlocking {
        val listing = ImportedListing(
            333, "https://www.vinted.fr/items/333-collier", "Collier", 1100,
            description = "Joli collier doré.\n\ncollier chapelet dore acier medaille",
            category = "Colliers", detailed = true,
        )
        val r = repo.vintedImports.upsertImported(listing, sold = true)
        repo.vintedImports.upsertImported(listing, sold = true) // deuxième import : pas de deuxième vente
        val sales = repo.sales.first()
        assertEquals(1, sales.size)
        assertEquals(1100L, sales.single().salePriceCents)
        assertTrue(!sales.single().dateKnown)
        val article = repo.getArticle(r.articleId)!!
        assertEquals("Joli collier doré.", article.description)
        assertEquals("collier chapelet dore acier medaille", article.keywords)
        assertEquals("Colliers", article.category)

        // Le coût saisi ensuite se reporte sur la vente importée.
        repo.update(r.articleId, fields(price = 1100).copy(title = "Collier", costCents = 300, vintedUrl = listing.url))
        assertEquals(300L, repo.sales.first().single().costCents)
    }

    @Test
    fun cleanUpCreatesMissingSalesAndReclassifiesNotices() = runBlocking {
        // Article vendu importé par une version précédente (sans vente).
        val id = repo.create(fields().copy(vintedUrl = "https://www.vinted.fr/items/444-pull"))
        repo.setStatus(id, ArticleStatus.SOLD)
        repo.recordNotification("n1", now, "grognack", "grognack: Merci")
        val report = repo.vintedImports.cleanUpImportedData()
        assertEquals(1, report.salesCreated)
        assertEquals(VintedEventKind.MESSAGE, repo.notices.first().single().kind)
        assertEquals(0, repo.vintedImports.cleanUpImportedData().salesCreated) // idempotent
    }

    @Test
    fun purchaseOrderLinksCostsAndCreatesDrafts() = runBlocking {
        val purchases = PurchaseRepository(db, photoStore = null, clock = { now })
        val order = ParsedOrder(
            "NH-1", null,
            listOf(ParsedOrderLine("Bracelet trèfle", 120, 3, "", ""), ParsedOrderLine("Collier tennis", 240, 1, "", "")),
            shippingCents = 480, feesCents = 0, totalCents = null, url = "",
        )
        val saved = purchases.saveOrder("Nihaojewelry", order, downloadImages = false, received = true)
        assertTrue(saved.created)
        assertTrue(!purchases.saveOrder("Nihaojewelry", order, downloadImages = false).created) // pas de doublon

        val items = purchases.orders.first().single().items
        val bracelet = items.first { it.name == "Bracelet trèfle" }
        assertEquals(216L, bracelet.landedUnitCents)

        // Fiche Vinted existante, vendue sans date : le coût se reporte sur la vente importée.
        val listing = ImportedListing(9, "https://www.vinted.fr/items/9-bracelet", "Bracelet", 600)
        val articleId = repo.vintedImports.upsertImported(listing, sold = true).articleId
        purchases.link(articleId, bracelet.id)
        assertEquals(216L, repo.getArticle(articleId)!!.costCents)
        assertEquals(216L, repo.sales.first().single().costCents)
        assertEquals(1, purchases.orders.first().single().items.first { it.id == bracelet.id }.linkedCount)

        val draftId = purchases.createDraft(bracelet.id)
        val draft = repo.getArticle(draftId)!!
        assertEquals(ArticleStatus.DRAFT, draft.status)
        assertEquals(216L, draft.costCents)
        assertEquals(2, purchases.orders.first().single().items.first { it.id == bracelet.id }.linkedCount)

        // Le réimport a remplacé la commande : on supprime la commande actuelle.
        purchases.deleteOrder(purchases.orders.first().single().id)
        assertEquals(216L, repo.getArticle(articleId)!!.costCents) // coût conservé
        assertTrue(purchases.orders.first().isEmpty())
    }

    @Test
    fun reimportUpdatesCostsAndKeepsLinks() = runBlocking {
        val purchases = PurchaseRepository(db, photoStore = null, clock = { now })
        // Première lecture erronée : prix d'origine au lieu de 0 €.
        val wrong = ParsedOrder("NH-FREE", null, listOf(ParsedOrderLine("Bracelet trèfle", 270, 1, "", ""), ParsedOrderLine("Collier", 100, 1, "", "")), 879, 0, null, "")
        purchases.saveOrder("Nihaojewelry", wrong, downloadImages = false)
        val item = purchases.orders.first().single().items.first { it.name == "Bracelet trèfle" }
        val articleId = repo.create(fields())
        purchases.link(articleId, item.id)
        assertEquals(item.landedUnitCents, repo.getArticle(articleId)!!.costCents)

        // Relecture correcte : produits offerts, seul le port compte.
        val right = wrong.copy(lines = wrong.lines.map { it.copy(unitPriceCents = 0) })
        val r = purchases.saveOrder("Nihaojewelry", right, downloadImages = false)
        assertTrue(!r.created)
        val order = purchases.orders.first().single()
        assertEquals(1, order.items.first { it.name == "Bracelet trèfle" }.linkedCount)
        assertEquals(440L, repo.getArticle(articleId)!!.costCents) // 8,79 € / 2 pièces, arrondi
    }

    @Test
    fun relaunchCopiesSoldListingOntoOldestFreeLot() = runBlocking {
        val purchases = PurchaseRepository(db, photoStore = null, clock = { now })
        purchases.saveOrder("Nihaojewelry", ParsedOrder("A", 1_000L, listOf(ParsedOrderLine("Cordon rouge", 100, 1, "", "")), 0, 0, null, ""), downloadImages = false, received = true)
        purchases.saveOrder("Nihaojewelry", ParsedOrder("B", 2_000L, listOf(ParsedOrderLine("Cordon rouge", 150, 2, "", "")), 0, 0, null, ""), downloadImages = false, received = true)
        val orders = purchases.orders.first()
        val lotA = orders.first { it.orderRef == "A" }.items.single()
        val lotB = orders.first { it.orderRef == "B" }.items.single()

        val sold = repo.vintedImports.upsertImported(ImportedListing(5, "https://www.vinted.fr/items/5-cordon", "Bracelet cordon rouge", 800, description = "Joli cordon"), sold = true).articleId
        purchases.link(sold, lotA.id)

        val stock = StockLedger.build(purchases.orders.first(), repo.getAllArticles())
        val product = stock.products.single()
        assertEquals(2, product.notListed)
        assertEquals(lotB.id, product.nextLot?.itemId)

        val copyId = purchases.duplicateForSale(sold, product.nextLot!!.itemId)
        val copy = repo.getArticle(copyId)!!
        assertEquals(ArticleStatus.DRAFT, copy.status)
        assertEquals("Bracelet cordon rouge", copy.title)
        assertEquals("Joli cordon", copy.description)
        assertEquals(800L, copy.priceCents)
        assertEquals(150L, copy.costCents)
        assertEquals("", copy.vintedUrl)
        assertEquals(lotB.id, copy.purchaseItemId)
        assertEquals(ArticleStatus.SOLD, repo.getArticle(sold)!!.status) // l'ancienne ne bouge pas
        assertEquals(1, repo.sales.first().size)

        // La copie publiée puis relue dans le dressing n'est pas dupliquée (même titre, sans lien).
        val merged = repo.vintedImports.upsertImported(ImportedListing(6, "https://www.vinted.fr/items/6-cordon", "Bracelet cordon rouge", 800), sold = false)
        assertEquals(copyId, merged.articleId)
        assertTrue(!merged.created)

        purchases.duplicateForSale(sold, lotB.id)
        try {
            purchases.duplicateForSale(sold, lotB.id)
            throw AssertionError("Le lot B n'a plus de pièce libre")
        } catch (e: IllegalStateException) {
            // attendu
        }
        assertEquals(0, StockLedger.build(purchases.orders.first(), repo.getAllArticles()).products.single().notListed)
    }

    @Test
    fun recentOrderIsInTransitAndReimportMatchesBySku() = runBlocking {
        val purchases = PurchaseRepository(db, photoStore = null, clock = { now })
        val first = ParsedOrder(
            "NHFR611", now - 60_000, listOf(
                ParsedOrderLine("Cordon (Rouge | B1)", 84, 11, "", "", sku = "NH59670045"),
                ParsedOrderLine("Croix (Or)", 100, 1, "", "", sku = "NH1111"),
            ), 1005, 0, null, "", deliveryEta = "mer. 25 nov. - mar. 1 déc.",
        )
        purchases.saveOrder("Nihaojewelry", first, downloadImages = false)
        var order = purchases.orders.first().single()
        assertTrue(!order.received)
        assertEquals("mer. 25 nov. - mar. 1 déc.", order.deliveryEta)
        val cordon = order.items.first { it.sku == "NH59670045" }
        val articleId = repo.create(fields())
        purchases.link(articleId, cordon.id) // préparation possible, mise en vente non
        try {
            purchases.createDraft(cordon.id)
            throw AssertionError("Commande pas encore reçue")
        } catch (e: IllegalStateException) {
            // attendu
        }

        purchases.setReceived(order.id, true)
        // Relecture où l'ordre des produits a changé : le rattachement suit le code produit.
        purchases.saveOrder("Nihaojewelry", first.copy(lines = first.lines.reversed()), downloadImages = false)
        order = purchases.orders.first().single()
        assertTrue(order.received) // conservé au réimport
        assertEquals(1, order.items.first { it.sku == "NH59670045" }.linkedCount)
        assertEquals(0, order.items.first { it.sku == "NH1111" }.linkedCount)
        purchases.createDraft(order.items.first { it.sku == "NH59670045" }.id)

        // Relecture qui trouve un produit manqué la première fois, inséré au milieu : les rattachements ne bougent pas.
        val withMissing = first.copy(lines = listOf(first.lines[1], ParsedOrderLine("Pendentif (3)", 74, 1, "", "", sku = "NH57425383"), first.lines[0]))
        purchases.saveOrder("Nihaojewelry", withMissing, downloadImages = false)
        order = purchases.orders.first().single()
        assertEquals(3, order.items.size)
        assertEquals(0, order.items.first { it.sku == "NH57425383" }.linkedCount)
        assertEquals(2, order.items.first { it.sku == "NH59670045" }.linkedCount)

        // Nom corrigé à la relecture (« Order Qty » retiré) : le code produit suffit à garder les rattachements.
        purchases.saveOrder("Nihaojewelry", withMissing.copy(lines = withMissing.lines.map { it.copy(name = it.name + " Order Qty : 1") }), downloadImages = false)
        assertEquals(2, purchases.orders.first().single().items.first { it.sku == "NH59670045" }.linkedCount)

        // Achat saisi à la main : reçu d'office.
        purchases.saveOrder("Saisie manuelle", ParsedOrder("MANUEL-1", null, listOf(ParsedOrderLine("Bague", 300, 1, "", "")), 0, 0, null, ""), downloadImages = false, received = true)
        assertTrue(purchases.orders.first().first { it.orderRef == "MANUEL-1" }.received)
    }

    @Test
    fun htmlExportMergesByItemIdDatesSalesAndAddsMissing() = runBlocking {
        // Fiche déjà importée par le navigateur : vendue, sans date.
        val sold = repo.vintedImports.upsertImported(ImportedListing(201, "https://www.vinted.fr/items/201-croix", "Croix dorée", 500), sold = true).articleId
        // Fiche en ligne liée à une ancienne annonce supprimée (republication).
        val republished = repo.create(fields().copy(title = "Bracelet trèfle noir", vintedUrl = "https://www.vinted.fr/items/150"))
        repo.markPublished(republished)
        val before = repo.articles.first().size

        val listings = listOf(
            ExportListing(201, "Croix dorée", "Belle croix", "Vintage", "", "Neuf sans étiquette", "Doré", 80, 0, 1_000L, 500, emptyList()),
            ExportListing(202, "Bracelet trèfle noir", "Joli", "", "", "", "", 30, 4, 2_000L, 500, emptyList()),
            ExportListing(203, "Collier tennis", "", "", "", "", "", 5, 2, 3_000L, 900, emptyList()),
            ExportListing(204, "Cordon rouge", "", "", "", "", "", 20, 0, 1_500L, 800, emptyList()),
        )
        val orders = listOf(
            ExportOrder(5_000L, "Commande finalisée", 450, listOf(ExportOrderItem("Croix dorée", 450))),
            ExportOrder(6_000L, "Commande envoyée", 800, listOf(ExportOrderItem("Cordon rouge", 800))),
        )
        val report = ExportReport(emptyList(), emptyList(), listings, orders, listOf(ExportListing(150, "Bracelet trèfle noir", "", "", "", "", "", 0, 0, 500L, 500, emptyList())))
        val r = repo.vintedImports.importVintedExport(report) { emptyMap() }

        assertEquals(2, r.updated)
        assertEquals(2, r.created) // collier en ligne, cordon vendu
        assertEquals(1, r.salesDated)
        assertEquals(1, r.salesAdded)
        assertEquals(before + 2, repo.articles.first().size)

        val croix = repo.getArticle(sold)!!
        assertEquals("Vintage", croix.brand) // champ vide complété
        val croixSale = repo.sales.first().first { it.articleId == sold }
        assertTrue(croixSale.dateKnown)
        assertEquals(5_000L, croixSale.soldAt)
        assertEquals(450L, croixSale.salePriceCents)

        val bracelet = repo.getArticle(republished)!!
        assertEquals("https://www.vinted.fr/items/202", bracelet.vintedUrl) // suit la nouvelle annonce
        assertEquals(ArticleStatus.ONLINE, bracelet.status)

        val cordon = repo.articles.first().first { it.title == "Cordon rouge" }
        assertEquals(ArticleStatus.SOLD, cordon.status)
        assertEquals(ShippingStatus.SHIPPED, repo.sales.first().first { it.articleId == cordon.id }.shippingStatus)
        assertEquals(ArticleStatus.ONLINE, repo.articles.first().first { it.title == "Collier tennis" }.status)

        // Deuxième import : rien de nouveau.
        val again = repo.vintedImports.importVintedExport(report) { emptyMap() }
        assertEquals(0, again.created)
        assertEquals(0, again.salesDated + again.salesAdded)
        assertEquals(before + 2, repo.articles.first().size)
    }

    @Test
    fun linksAreRestoredAfterDeleteAndReimport() = runBlocking {
        val purchases = PurchaseRepository(db, photoStore = null, clock = { now })
        val order = ParsedOrder("NHFR608", 1_000L, listOf(
            ParsedOrderLine("Bracelet cœur (Vert)", 0, 1, "", "", sku = "NH53003570"),
            ParsedOrderLine("Bracelet cœur (Rose)", 0, 1, "", "", sku = "NH53003567"),
        ), 879, 0, null, "")
        purchases.saveOrder("Nihaojewelry", order, downloadImages = false)
        assertTrue(purchases.orders.first().single().received) // aucune livraison annoncée : reçue
        val a = repo.create(fields())
        val b = repo.create(fields())
        val items = purchases.orders.first().single().items
        purchases.link(a, items.first { it.sku == "NH53003570" }.id)
        val backup = listOf(
            PurchaseRepository.LinkBackup(a, "NHFR608", "NH53003570", "Bracelet cœur (Vert) Order Qty : 1"),
            PurchaseRepository.LinkBackup(b, "NHFR608", "NH53003567", "Bracelet cœur (Rose)"),
            PurchaseRepository.LinkBackup(b, "NHFR608", "NH53003567", "Bracelet cœur (Rose)"), // doublon : ignoré
        )
        purchases.deleteOrder(purchases.orders.first().single().id)
        purchases.saveOrder("Nihaojewelry", order, downloadImages = false)
        assertEquals(2, purchases.restoreLinks(backup))
        val restored = purchases.orders.first().single().items
        assertEquals(1, restored.first { it.sku == "NH53003570" }.linkedCount)
        assertEquals(1, restored.first { it.sku == "NH53003567" }.linkedCount)
        assertEquals(440L, repo.getArticle(a)!!.costCents) // nouveau coût de revient : 8,79 € / 2
        assertEquals(0, purchases.restoreLinks(backup)) // déjà fait
    }

    @Test
    fun manualOrderDateSurvivesReimportWhenPageDateIsUnreadable() = runBlocking {
        val purchases = PurchaseRepository(db, photoStore = null, clock = { now })
        val order = ParsedOrder("NHFR608", null, listOf(ParsedOrderLine("Bracelet (Vert)", 0, 1, "", "", sku = "NH1")), 879, 0, null, "")
        purchases.saveOrder("Nihaojewelry", order, downloadImages = false)
        val id = purchases.orders.first().single().id
        purchases.setOrderedAt(id, 123_456L)
        purchases.saveOrder("Nihaojewelry", order, downloadImages = false)
        assertEquals(123_456L, purchases.orders.first().single().orderedAt)
        // Date lisible : elle l'emporte.
        purchases.saveOrder("Nihaojewelry", order.copy(orderedAt = 999L), downloadImages = false)
        assertEquals(999L, purchases.orders.first().single().orderedAt)
    }

    @Test
    fun correctionsFileIsCheckedThenApplied() = runBlocking {
        val purchases = PurchaseRepository(db, photoStore = null, clock = { now })
        val corrections = Corrections(repo, purchases)
        purchases.saveOrder("Nihaojewelry", ParsedOrder("AOUT", 1_000L, listOf(
            ParsedOrderLine("Romain (Or)", 0, 1, "", "", sku = "NH76"),
            ParsedOrderLine("Romain (Argent)", 0, 1, "", "", sku = "NH75"),
            ParsedOrderLine("Tennis (18 pouces)", 0, 1, "", "", sku = "NH25"),
        ), 879, 0, null, ""), downloadImages = false, received = true)
        purchases.saveOrder("Nihaojewelry", ParsedOrder("OCT", 2_000L, listOf(
            ParsedOrderLine("Tennis (18 pouces)", 50, 5, "", "", sku = "NH25"),
        ), 922, 0, null, ""), downloadImages = false, received = true)
        val items = purchases.orders.first().flatMap { o -> o.items.map { o.orderRef to it } }
        fun item(ref: String, sku: String) = items.first { it.first == ref && it.second.sku == sku }.second.id
        val argente = repo.create(fields().copy(title = "Gourmette argentée"))
        val draft = repo.create(fields().copy(title = "Romain brouillon"))
        val tennis = repo.create(fields().copy(title = "Tennis vendu en novembre"))
        val dore = repo.create(fields().copy(title = "Gourmette dorée"))
        val tennis2 = repo.create(fields().copy(title = "Tennis de septembre"))
        purchases.link(argente, item("AOUT", "NH76"))
        purchases.link(draft, item("AOUT", "NH75"))
        purchases.link(tennis, item("AOUT", "NH25"))

        val json = """{"format":"vinted-assistant-corrections","version":1,
          "orderDates":[{"ref":"AOUT","date":"2026-08-20"}],
          "deleteArticles":[{"id":$draft,"title":"Romain brouillon","status":"Brouillon"},{"id":$dore,"title":"Pas ce titre"}],
          "links":[
            {"articleId":$argente,"title":"Gourmette argentée","orderRef":"AOUT","sku":"NH75"},
            {"articleId":$dore,"title":"Gourmette dorée","orderRef":"AOUT","sku":"NH76"},
            {"articleId":$tennis,"title":"Tennis vendu","orderRef":"OCT","sku":"NH25"},
            {"articleId":$tennis2,"title":"Tennis de septembre","orderRef":"AOUT","sku":"NH25"}
          ]}"""
        val steps = corrections.plan(json)
        assertEquals(listOf(true, true, false, true, true, true, true), steps.map { it.ok }) // titre différent : écarté
        assertEquals(6, corrections.apply(steps))

        assertNull(repo.getArticle(draft))
        assertTrue(repo.getArticle(dore) != null) // non supprimée : titre différent
        assertEquals(item("AOUT", "NH75"), repo.getArticle(argente)!!.purchaseItemId)
        assertEquals(item("AOUT", "NH76"), repo.getArticle(dore)!!.purchaseItemId)
        assertEquals(item("OCT", "NH25"), repo.getArticle(tennis)!!.purchaseItemId)
        assertEquals(item("AOUT", "NH25"), repo.getArticle(tennis2)!!.purchaseItemId)
        val aout = purchases.orders.first().first { it.orderRef == "AOUT" }
        assertEquals(8, java.time.Instant.ofEpochMilli(aout.orderedAt).atZone(java.time.ZoneId.systemDefault()).monthValue)
        assertTrue(corrections.plan(json).none { it.ok && it.label.contains("→") }) // tout est déjà fait
    }

    @Test
    fun saleNotificationRecordsTheSaleToShip() = runBlocking {
        val id = repo.create(fields(price = 900).copy(title = "Collier Chaîne Tennis Strass Argenté 45cm 4mm Unisexe Iced Out"))
        repo.markPublished(id)
        val auto = repo.handleNotification("k1", now, "Vinted", "Collier Chaîne Tennis Strass Argenté 45cm… s'est vendu pour 7,50 €")
        assertEquals(id, auto?.articleId)
        assertEquals(750L, auto?.priceCents)
        assertEquals(ArticleStatus.SOLD, repo.getArticle(id)!!.status)
        val sale = repo.sales.first().single()
        assertEquals(ShippingStatus.TO_SHIP, sale.shippingStatus)
        assertEquals(750L, sale.salePriceCents)
        assertTrue(repo.notices.first().single().handled)
        // Même notification reçue deux fois : rien de plus.
        assertNull(repo.handleNotification("k1", now, "Vinted", "Collier Chaîne Tennis Strass Argenté 45cm… s'est vendu pour 7,50 €"))
        assertEquals(1, repo.sales.first().size)
    }

    @Test
    fun dressingImportOfAnOnlineListingNowSoldCreatesASaleToShip() = runBlocking {
        val url = "https://www.vinted.fr/items/555-collier"
        val created = repo.vintedImports.upsertImported(ImportedListing(555, url, "Collier", 900), sold = false).articleId
        repo.vintedImports.upsertImported(ImportedListing(555, url, "Collier", 900), sold = true)
        val sale = repo.sales.first().single { it.articleId == created }
        assertEquals(ShippingStatus.TO_SHIP, sale.shippingStatus)
        assertTrue(sale.dateKnown)
    }

    @Test
    fun fullBackupContainsDatabaseAndIsAcceptedForRestore() = runBlocking {
        val id = repo.create(fields())
        repo.recordSale(id, SaleValidation.Valid(2000, 0, ""))
        val prefs = context.getSharedPreferences("settings-test-${UUID.randomUUID()}", Context.MODE_PRIVATE)
        prefs.edit().putInt("contribution_rate_bp", 1230).putBoolean("reminder_enabled", true).commit()
        val backup = Backup(context, db, prefs, closeDatabase = {})
        val out = java.io.ByteArrayOutputStream()
        val written = backup.writeTo(out, "test")
        assertEquals(1, written.articles)
        assertEquals(1, written.sales)
        val info = backup.prepare(java.io.ByteArrayInputStream(out.toByteArray()))
        assertEquals(1, info.articles)
        assertEquals(1, info.sales)
        assertEquals(VintedBoostDatabase.VERSION, info.schema)
        backup.discardPrepared()
        // Réglages : aller-retour fidèle.
        val json = Backup.prefsToJson(prefs)
        prefs.edit().clear().commit()
        Backup.jsonToPrefs(json, prefs)
        assertEquals(1230, prefs.getInt("contribution_rate_bp", 0))
        assertTrue(prefs.getBoolean("reminder_enabled", false))
    }

    @Test
    fun museImportBacksUpFirstAppliesAllOrNothingAndUndoes() = runBlocking {
        val a = repo.create(fields(price = 2500))
        val b = repo.create(fields(price = 1500))
        var priceAtBackup = 0L
        val importer = fr.vintedassistant.mobile.data.muse.MuseImporter(context, repo, { _ ->
            priceAtBackup = repo.articles.first().first { it.id == a }.priceCents
            "test.zip"
        }, clock = { now })
        // Sauvegarde ratée : rien n'est appliqué.
        val failing = fr.vintedassistant.mobile.data.muse.MuseImporter(context, repo, { _ -> throw java.io.IOException("plein") })
        val refused = try { failing.apply("id;prix\n$a;30\n", "test", "t"); false } catch (e: java.io.IOException) { true }
        assertTrue(refused)
        assertEquals(2500L, repo.articles.first().first { it.id == a }.priceCents)
        // Une ligne fautive : rien n'est appliqué, même la ligne correcte.
        val bad = try { importer.apply("id;prix\n$a;30\n$b;abc\n", "test", "t"); false } catch (e: IllegalArgumentException) { true }
        assertTrue(bad)
        assertEquals(2500L, repo.articles.first().first { it.id == a }.priceCents)
        // Article vendu entre l'aperçu et la confirmation : refusé.
        repo.recordSale(b, SaleValidation.Valid(1500, 0, ""))
        val soldRefused = try { importer.apply("id;prix\n$b;20\n", "test", "t"); false } catch (e: IllegalArgumentException) { true }
        assertTrue(soldRefused)
        // Import correct : sauvegarde faite avant, avec l'ancien prix.
        val imp = importer.apply("id;prix;titre\n$a;30;Pull marin\n", "test", "t")
        assertEquals(2500L, priceAtBackup)
        assertEquals("test.zip", imp.backup)
        assertEquals(3000L, repo.articles.first().first { it.id == a }.priceCents)
        assertTrue(repo.articles.first().any { it.id == b }) // rien de supprimé
        // Annulation fiche par fiche.
        assertTrue(importer.undo(imp.id, a))
        val back = repo.articles.first().first { it.id == a }
        assertEquals(2500L, back.priceCents)
        assertEquals("Pull", back.title)
        assertTrue(importer.journal.value.first().entries.single().undoneAt != null)
        assertTrue(!importer.undo(imp.id, a)) // déjà annulée
    }

    @Test
    fun foreignZipIsRefusedForRestore() = runBlocking {
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(out).use { z ->
            z.putNextEntry(java.util.zip.ZipEntry("donnees.json")); z.write("{}".toByteArray()); z.closeEntry()
        }
        val backup = Backup(context, db, context.getSharedPreferences("x", Context.MODE_PRIVATE), closeDatabase = {})
        val refused = try { backup.prepare(java.io.ByteArrayInputStream(out.toByteArray())); false } catch (e: IllegalArgumentException) { true }
        assertTrue(refused)
    }

    @Test
    fun saleWithoutFicheIsAttachedToTheShippedPiece() = runBlocking {
        val purchases = PurchaseRepository(db, photoStore = null, clock = { now })
        val order = ParsedOrder("NH-9", null, listOf(ParsedOrderLine("Bracelet ange", 120, 2, "", "")),
            shippingCents = 0, feesCents = 0, totalCents = null, url = "")
        purchases.saveOrder("Nihaojewelry", order, downloadImages = false, received = true)
        val item = purchases.orders.first().single().items.single()
        val saleId = db.saleDao().insert(
            fr.vintedassistant.mobile.data.local.SaleEntity(
                articleId = null, title = "Pendentif croix strass", category = "Pendentifs", salePriceCents = 280,
                costCents = 0, feesCents = 0, soldAt = now, listedAt = null, buyer = "", shippingStatus = "Livrée",
                shippedAt = null, labelFile = null, notes = "",
            ),
        )
        val articleId = purchases.attachSaleToPurchase(saleId, item.id)
        val sale = repo.sales.first().single()
        assertEquals(articleId, sale.articleId)
        assertEquals(item.landedUnitCents, sale.costCents)
        assertEquals("Pendentif croix strass", sale.title)
        assertEquals(ArticleStatus.SOLD, repo.getArticle(articleId)!!.status)
        assertEquals(1, purchases.orders.first().single().items.single().linkedCount)
        val again = try { purchases.attachSaleToPurchase(saleId, item.id); false } catch (e: IllegalStateException) { true }
        assertTrue(again)
    }

    @Test
    fun missingPiecesLeaveStockAndShippingIsReallocated() = runBlocking {
        val purchases = PurchaseRepository(db, photoStore = null, clock = { now })
        val order = ParsedOrder("NH-M", null,
            listOf(ParsedOrderLine("Bracelet fleurs", 0, 1, "", "", sku = "NH1"), ParsedOrderLine("Collier tennis", 0, 1, "", "", sku = "NH2")),
            shippingCents = 800, feesCents = 0, totalCents = null, url = "")
        purchases.saveOrder("Nihaojewelry", order, downloadImages = false, received = true)
        val items = purchases.orders.first().single().items
        assertEquals(400L, items.first { it.sku == "NH2" }.landedUnitCents)
        purchases.setMissing(items.first { it.sku == "NH1" }.id, 1)
        val after = purchases.orders.first().single().items
        assertEquals(0, after.first { it.sku == "NH1" }.delivered)
        assertEquals(800L, after.first { it.sku == "NH2" }.landedUnitCents)
        // Relecture de la commande : la pièce manquante reste signalée.
        purchases.saveOrder("Nihaojewelry", order, downloadImages = false, received = true)
        assertEquals(1, purchases.orders.first().single().items.first { it.sku == "NH1" }.missing)
    }

    @Test
    fun expressDraftsCopyTemplateOrStartFromSupplierName() = runBlocking {
        val purchases = PurchaseRepository(db, photoStore = null, clock = { now })
        val order = ParsedOrder("NH-E", null,
            listOf(ParsedOrderLine("Bracelet cœur (Vert)", 100, 2, "", "", sku = "NH1"), ParsedOrderLine("Collier tennis strass doré", 100, 1, "", "", sku = "NH3")),
            shippingCents = 0, feesCents = 0, totalCents = null, url = "")
        purchases.saveOrder("Nihaojewelry", order, downloadImages = false, received = true)
        val items = purchases.orders.first().single().items
        val templateId = repo.create(fields(price = 700).copy(title = "Bracelet cœur vert", description = "Joli bracelet"))
        purchases.link(templateId, items.first { it.sku == "NH1" }.id)
        val stock = StockLedger.build(purchases.orders.first(), repo.articles.first())
        val plan = fr.vintedassistant.mobile.domain.ExpressListing.plan(stock)
        assertEquals(2, plan.size)
        val sales = listOf(fr.vintedassistant.mobile.domain.Sale(1, null, "Collier tennis strass argenté", "Colliers", 800, 0, 0, 0, null))
        val ids = plan.map { purchases.prepareExpress(it, sales) }
        val copy = repo.getArticle(ids[plan.indexOfFirst { it.templateId != null }])!!
        assertEquals("Joli bracelet", copy.description)
        assertEquals(ArticleStatus.DRAFT, copy.status)
        val fresh = repo.getArticle(ids[plan.indexOfFirst { it.templateId == null }])!!
        assertEquals(800L, fresh.priceCents)
        assertEquals("Colliers", fresh.category)
    }

    @Test
    fun registerCorrections() = runBlocking {
        val purchases = PurchaseRepository(db, photoStore = null, clock = { now })
        val order = ParsedOrder("NH-R", null, listOf(ParsedOrderLine("Collier tennis (16 pouces (41 cm))", 100, 2, "", "", sku = "NH1")),
            shippingCents = 0, feesCents = 0, totalCents = null, url = "")
        purchases.saveOrder("Nihaojewelry", order, downloadImages = false, received = true)
        val item = purchases.orders.first().single().items.single()
        val draftId = purchases.createDraft(item.id, supplierPhoto = false)
        val saleId = db.saleDao().insert(
            fr.vintedassistant.mobile.data.local.SaleEntity(
                articleId = null, title = "Collier tennis 40 cm", category = "", salePriceCents = 700, costCents = 0, feesCents = 0,
                soldAt = now, listedAt = null, buyer = "", shippingStatus = "Livrée", shippedAt = null, labelFile = null, notes = "",
            ),
        )
        // La vente sans fiche est rattachée au brouillon : il devient « Vendu » et la vente prend son coût.
        purchases.attachSaleToArticle(saleId, draftId)
        assertEquals(ArticleStatus.SOLD, repo.getArticle(draftId)!!.status)
        assertEquals(item.landedUnitCents, repo.sales.first().single().costCents)
        // La seconde pièce, sans fiche, est absente : elle passe manquante, puis retrouvée.
        purchases.pieceAbsent(item.id, null)
        assertEquals(1, purchases.orders.first().single().items.single().missing)
        purchases.pieceFound(item.id)
        assertEquals(0, purchases.orders.first().single().items.single().missing)
        // Les deux gestes sont au journal ; « Retrouvée » s'annule, puis « Absente ».
        val journal = purchases.journal.first()
        assertEquals(listOf(fr.vintedassistant.mobile.domain.StockJournal.Kind.FOUND, fr.vintedassistant.mobile.domain.StockJournal.Kind.ABSENT), journal.take(2).map { it.kind })
        purchases.undo(journal[0].id)
        assertEquals(1, purchases.orders.first().single().items.single().missing)
        purchases.undo(journal[1].id)
        assertEquals(0, purchases.orders.first().single().items.single().missing)
        // Déjà annulée : refusée.
        assertTrue(runCatching { purchases.undo(journal[1].id) }.isFailure)
        // Ligne fantôme « Items Total:7 » retirée, commande vide supprimée.
        purchases.saveOrder("Nihaojewelry", ParsedOrder("NH-F", null, listOf(ParsedOrderLine("Items Total:7", 1450, 1, "", "")),
            shippingCents = 0, feesCents = 0, totalCents = null, url = ""), downloadImages = false, received = true)
        assertEquals(1, purchases.removeSuspiciousLines())
        assertEquals(listOf("NH-R"), purchases.orders.first().map { it.orderRef })
    }

    /** Coffre#21, cas 1 : variante signalée manquante dont la pièce arrive, et dont la fiche existe déjà « en trop ». */
    @Test
    fun missingPieceReceivedAfterAllTakesExtraListingWithoutDuplicate() = runBlocking {
        val purchases = PurchaseRepository(db, photoStore = null, clock = { now })
        val order = ParsedOrder("NH-M", null, listOf(
            ParsedOrderLine("Bague étoile (doré)", 300, 1, "", "", sku = "NH7"),
            ParsedOrderLine("Bague étoile (argenté)", 300, 1, "", "", sku = "NH8"),
        ), shippingCents = 200, feesCents = 0, totalCents = null, url = "")
        purchases.saveOrder("Nihaojewelry", order, downloadImages = false, received = true)
        val items = purchases.orders.first().single().items
        val gold = items.first { it.sku == "NH7" }
        val silver = items.first { it.sku == "NH8" }
        val silverDraft = purchases.createDraft(silver.id, supplierPhoto = false)
        purchases.setMissing(gold.id, 1)
        // La fiche argentée est la pièce reçue de sa ligne : la prendre ferait un doublon.
        assertTrue(runCatching { purchases.pieceReceivedAfterAll(gold.id, silverDraft) }.isFailure)
        assertEquals(1, purchases.orders.first().single().items.first { it.sku == "NH7" }.missing)
        // Fiche créée à part pour la pièce dorée, rattachée par erreur à la ligne argentée : fiche « en trop ».
        val goldDraft = repo.create(fields().copy(title = "Bague étoile dorée", costCents = 999))
        purchases.link(goldDraft, silver.id)
        // La fiche en trop est reprise : plus de manquante, port réparti sur les deux pièces.
        purchases.pieceReceivedAfterAll(gold.id, goldDraft)
        val after = purchases.orders.first().single().items
        assertEquals(0, after.first { it.sku == "NH7" }.missing)
        assertEquals(gold.id, repo.getArticle(goldDraft)!!.purchaseItemId)
        assertEquals(400L, repo.getArticle(goldDraft)!!.costCents)
        assertEquals(400L, repo.getArticle(silverDraft)!!.costCents)
        // Annulation : la fiche revient sur la ligne argentée, la pièce dorée redevient manquante.
        purchases.undo(purchases.journal.first().first().id)
        assertEquals(1, purchases.orders.first().single().items.first { it.sku == "NH7" }.missing)
        assertEquals(silver.id, repo.getArticle(goldDraft)!!.purchaseItemId)
        assertEquals(500L, repo.getArticle(silverDraft)!!.costCents)
    }

    /** Coffre#21, étape 2 : pièce en main sans fiche, sur une ligne sans pièce libre puis sans achat ; création annulable. */
    @Test
    fun loosePieceTakesMissingSlotOrNoPurchaseAndUndoes() = runBlocking {
        val purchases = PurchaseRepository(db, photoStore = null, clock = { now })
        val order = ParsedOrder("NH-L", null, listOf(
            ParsedOrderLine("Bague lune (doré)", 300, 2, "", "", sku = "NH5"),
            ParsedOrderLine("Bague lune (argenté)", 300, 1, "", "", sku = "NH6"),
        ), shippingCents = 300, feesCents = 0, totalCents = null, url = "")
        purchases.saveOrder("Nihaojewelry", order, downloadImages = false, received = true)
        val gold = purchases.orders.first().single().items.first { it.sku == "NH5" }
        purchases.createDraft(gold.id, supplierPhoto = false)
        purchases.setMissing(gold.id, 1)
        val draft = fr.vintedassistant.mobile.domain.LoosePiece.Draft("Bague lune dorée", "Texte", "Bagues", 1200, null)
        // La ligne dorée n'a plus de pièce libre : la pièce manquante est finalement reçue et prend la fiche.
        val id = purchases.createForLoosePiece(gold.id, draft)
        val after = purchases.orders.first().single().items.first { it.sku == "NH5" }
        assertEquals(0, after.missing)
        val created = repo.getArticle(id)!!
        assertEquals(gold.id, created.purchaseItemId)
        assertEquals(after.landedUnitCents, created.costCents)
        assertEquals(ArticleStatus.DRAFT, created.status)
        assertEquals(1200L, created.priceCents)
        // Plus aucune pièce libre ni manquante : refus, rien ne change.
        assertTrue(runCatching { purchases.createForLoosePiece(gold.id, draft) }.isFailure)
        // Annulation : la fiche passe « Retiré », détachée, et la pièce redevient manquante.
        purchases.undo(purchases.journal.first().first().id)
        assertEquals(1, purchases.orders.first().single().items.first { it.sku == "NH5" }.missing)
        val undone = repo.getArticle(id)!!
        assertEquals(ArticleStatus.WITHDRAWN, undone.status)
        assertEquals(null, undone.purchaseItemId)
        // Sans achat connu : coût 0, aucune ligne ; publiée entre-temps, l'annulation est refusée.
        val loose = purchases.createForLoosePiece(null, draft.copy(title = "Bague soleil"))
        assertEquals(0L, repo.getArticle(loose)!!.costCents)
        assertEquals(null, repo.getArticle(loose)!!.purchaseItemId)
        repo.setStatus(loose, ArticleStatus.ONLINE)
        assertTrue(runCatching { purchases.undo(purchases.journal.first().first().id) }.isFailure)
        assertEquals(ArticleStatus.ONLINE, repo.getArticle(loose)!!.status)
    }

    /** 19 novembre : vente enregistrée sur la mauvaise fiche ; l'import la déplace au lieu d'en créer une seconde. */
    @Test
    fun importMovesMisattributedSaleInsteadOfDuplicating() = runBlocking {
        val t = "Bracelet Ange Gardien Argenté"
        val scanBoth = setOf(100L, 200L)
        val a = repo.vintedImports.upsertImported(ImportedListing(100, "https://www.vinted.fr/items/100-ange", t, 600), sold = false, scan = scanBoth).articleId
        val b = repo.vintedImports.upsertImported(ImportedListing(200, "https://www.vinted.fr/items/200-ange", t, 600), sold = false, scan = scanBoth).articleId
        assertTrue(a != b)
        repo.recordSale(a, SaleValidation.Valid(500, 0, ""))
        now += 6 * 24 * 3600 * 1000L
        // Import suivant : l'annonce 200 est vendue, l'annonce 100 n'existe plus.
        repo.vintedImports.upsertImported(ImportedListing(200, "https://www.vinted.fr/items/200-ange", t, 600), sold = true,
            scan = setOf(200L), taken = HashSet(), createSold = false, soldScan = setOf(200L))
        val sales = repo.sales.first()
        assertEquals(1, sales.size)
        assertEquals(b, sales.single().articleId)
        assertEquals(ArticleStatus.SOLD, repo.getArticle(b)!!.status)
        assertEquals(ArticleStatus.DRAFT, repo.getArticle(a)!!.status)
    }

    /** Annonce republiée : le doublon créé par l'import est fusionné dans la vraie fiche. */
    @Test
    fun reconcileMergesRepublishedDuplicate() = runBlocking {
        val t = "Bracelet trèfle argenté et noir 18 cm"
        val k = repo.create(fields().copy(title = t))
        repo.vintedImports.upsertImported(ImportedListing(300, "https://www.vinted.fr/items/300-trefle", t, 500), sold = false)
        val d = repo.vintedImports.upsertImported(ImportedListing(400, "https://www.vinted.fr/items/400-trefle", t, 500, favorites = 6, views = 73),
            sold = false, scan = setOf(300L, 400L)).articleId
        assertTrue(d != k)
        val fix = repo.vintedImports.reconcileImport(active = setOf(400L), sold = emptySet(), reliable = true)
        assertEquals(1, fix.merged)
        assertEquals(null, repo.getArticle(d))
        val kept = repo.getArticle(k)!!
        assertTrue(kept.vintedUrl.contains("/items/400"))
        assertEquals(73, kept.viewsCount)
    }

    @Test
    fun deleteDuplicateSale() = runBlocking {
        val id = repo.create(fields())
        val saleId = repo.recordSale(id, SaleValidation.Valid(2000, 0, ""))
        repo.deleteSale(saleId)
        assertTrue(repo.sales.first().isEmpty())
        // 6 décembre : la pièce de la vente supprimée revient en stock (elle restait « Vendu »).
        assertEquals(ArticleStatus.DRAFT, repo.getArticle(id)!!.status)
    }

    /** Vente en double supprimée : la pièce revient en vente là où elle était, sauf si une autre vente la tient. */
    @Test
    fun deletedSaleGivesThePieceBackWhereItWasListed() = runBlocking {
        val id = repo.create(fields())
        repo.publishOn(id, "Leboncoin", 2500, "https://www.leboncoin.fr/ad/bijoux/1")
        val first = repo.recordSale(id, SaleValidation.Valid(2000, 0, "lea", platform = "Leboncoin"))
        assertEquals(ArticleStatus.SOLD, repo.getArticle(id)!!.status)
        val out = repo.deleteSale(first)!!
        assertEquals(ArticleStatus.ONLINE, repo.getArticle(id)!!.status)
        assertEquals(listOf("Leboncoin"), out.livePlatforms)
        // Deux ventes sur la même fiche : en supprimer une laisse la pièce vendue.
        repo.recordSale(id, SaleValidation.Valid(2000, 0, "lea", platform = "Leboncoin"))
        val second = db.saleDao().insert(db.saleDao().getAll().first().copy(id = 0, buyer = "zoe"))
        assertTrue(repo.deleteSale(second)!!.stillSold)
        assertEquals(ArticleStatus.SOLD, repo.getArticle(id)!!.status)
    }

    /** Annulation, puis rétablissement ; impossible de rétablir une vente dont la pièce a été revendue. */
    @Test
    fun cancelledSaleCanBeRestoredUnlessResold() = runBlocking {
        val id = repo.create(fields())
        repo.markPublished(id)
        val s1 = repo.recordSale(id, SaleValidation.Valid(2000, 0, "lea"))
        repo.setShippingStatus(s1, ShippingStatus.CANCELLED)
        assertEquals(ArticleStatus.ONLINE, repo.getArticle(id)!!.status)
        repo.setShippingStatus(s1, ShippingStatus.TO_SHIP)
        assertEquals(ArticleStatus.SOLD, repo.getArticle(id)!!.status)
        repo.setShippingStatus(s1, ShippingStatus.CANCELLED)
        repo.recordSale(id, SaleValidation.Valid(2100, 0, "zoe"))
        val refused = try { repo.setShippingStatus(s1, ShippingStatus.TO_SHIP); false } catch (e: IllegalStateException) { true }
        assertTrue(refused)
        assertEquals(ShippingStatus.CANCELLED, repo.sales.first().first { it.id == s1 }.shippingStatus)
        assertEquals(ArticleStatus.SOLD, repo.getArticle(id)!!.status)
    }

    /** « Ce n'est pas la bonne pièce » : la vente passe sur l'autre fiche, avec son coût ; l'ancienne revient en vente. */
    @Test
    fun wrongPieceMovesTheSaleAndGivesTheFormerBack() = runBlocking {
        val a = repo.create(fields().copy(title = "Bracelet Ange Gardien 304 Doré Ajustable", costCents = 61))
        repo.markPublished(a)
        val b = repo.create(fields().copy(title = "Bracelet Ange Gardien Doré Ajustable Neuf", costCents = 77))
        repo.markPublished(b)
        val s = repo.recordSale(a, SaleValidation.Valid(500, 0, "mushu42"))
        repo.moveSale(s, b)
        val sale = repo.sales.first().single()
        assertEquals(b, sale.articleId)
        assertEquals(77L, sale.costCents)
        assertEquals(ArticleStatus.SOLD, repo.getArticle(b)!!.status)
        assertEquals(ArticleStatus.ONLINE, repo.getArticle(a)!!.status)
        assertTrue(repo.platformListings.first().any { it.articleId == a && it.platform == "Vinted" && it.live })
        // Une pièce déjà vendue ne peut pas recevoir la vente.
        val c = repo.create(fields())
        repo.recordSale(c, SaleValidation.Valid(900, 0, "zoe"))
        val refused = try { repo.moveSale(s, c); false } catch (e: IllegalStateException) { true }
        assertTrue(refused)
    }

    /** Colis perdu : la pièce reste sortie, la vente compte pour ce qui a été touché ; colis anciens livrés d'office. */
    @Test
    fun lostParcelAndOldShipments() = runBlocking {
        val id = repo.create(fields())
        val s = repo.recordSale(id, SaleValidation.Valid(2000, 0, "lea"))
        repo.setShippingStatus(s, ShippingStatus.SHIPPED)
        repo.markLost(s, 0)
        val lost = repo.sales.first().single()
        assertEquals(ShippingStatus.LOST, lost.shippingStatus)
        assertEquals(0L, lost.salePriceCents)
        assertTrue(lost.counted)
        assertTrue(lost.notes.contains("20,00"))
        assertEquals(ArticleStatus.SOLD, repo.getArticle(id)!!.status)

        val other = repo.create(fields())
        val shipped = repo.recordSale(other, SaleValidation.Valid(1500, 0, "zoe"))
        repo.setShippingStatus(shipped, ShippingStatus.SHIPPED)
        assertEquals(0, repo.settleDeliveries())
        now += 11 * 24 * 3600 * 1000L
        assertEquals(1, repo.settleDeliveries())
        assertEquals(ShippingStatus.DELIVERED, repo.sales.first().first { it.id == shipped }.shippingStatus)
        assertEquals(ShippingStatus.LOST, repo.sales.first().first { it.id == s }.shippingStatus)
    }

    /** Le moteur d'expressions régulières d'Android n'est pas celui de Java : le titre au bon coloris y est vérifié. */
    @Test
    fun retitleWorksWithAndroidRegex() {
        val line = "Bracelet femme luxueux motif Cœur porte-bonheur (Argent + Rose)"
        assertEquals(
            "Bracelet trèfle strass argenté et rose 17 cm style joaillerie vintage chic",
            fr.vintedassistant.mobile.domain.ExpressListing.retitle("Bracelet trèfle strass rose poudré et or 17 cm style joaillerie vintage chic", line),
        )
    }

    /** Coloris inversés entre deux fiches : l'échange donne à chacune la ligne (et le coût) de l'autre. */
    @Test
    fun swapPurchaseLinks() = runBlocking {
        val purchases = PurchaseRepository(db, photoStore = null, clock = { now })
        purchases.saveOrder("Nihaojewelry", ParsedOrder("T", 1_000L, listOf(
            ParsedOrderLine("Bracelet trèfle (Noir Doré)", 40, 1, "", "", sku = "NH65"),
            ParsedOrderLine("Bracelet trèfle (Argent + bleu)", 60, 1, "", "", sku = "NH64"),
        ), 0, 0, null, ""), downloadImages = false, received = true)
        val items = purchases.orders.first().single().items
        val noir = items.first { it.sku == "NH65" }
        val bleu = items.first { it.sku == "NH64" }
        val a = repo.create(fields().copy(title = "Bracelet trèfle argenté et bleu"))
        val b = repo.create(fields().copy(title = "Bracelet trèfle doré et noir"))
        purchases.link(a, noir.id)
        purchases.link(b, bleu.id)
        val sold = repo.recordSale(b, SaleValidation.Valid(500, 0, "lea"))
        purchases.swapLinks(a, b)
        assertEquals(bleu.id, repo.getArticle(a)!!.purchaseItemId)
        assertEquals(noir.id, repo.getArticle(b)!!.purchaseItemId)
        assertEquals(bleu.landedUnitCents, repo.getArticle(a)!!.costCents)
        // La pièce déjà vendue change de lot : sa vente prend le coût de son vrai lot.
        assertEquals(noir.landedUnitCents, repo.sales.first().first { it.id == sold }.costCents)
    }

    /** Liste « À acheter plus tard » : un même lien n'est gardé qu'une fois ; acheté puis retiré. */
    @Test
    fun wishlistKeepsOnceThenBoughtThenRemoved() = runBlocking {
        val wishes = WishRepository(db, photoStore = null, clock = { now })
        val w = fr.vintedassistant.mobile.data.local.WishEntity(
            title = "Bracelet trèfle", url = "https://www.nihaojewelry.com/p/1", priceCents = 45, costCents = 50,
            saleCents = 700, multiple = 14.0, savedAt = 0,
        )
        assertTrue(wishes.keep(w))
        assertTrue(!wishes.keep(w))
        val saved = wishes.items.first().single()
        wishes.setBought(saved.id, true)
        assertEquals(now, wishes.items.first().single().boughtAt)
        wishes.remove(saved.id)
        assertTrue(wishes.items.first().isEmpty())
    }

    /** Fournitures : enregistrées, modifiées, supprimées ; la quantité et le montant sont gardés tels quels. */
    @Test
    fun suppliesSaveEditDelete() = runBlocking {
        val supplies = SupplyRepository(db, clock = { now })
        val s = fr.vintedassistant.mobile.domain.Supply(
            0, now, "Pochettes à bulles 13×15", fr.vintedassistant.mobile.domain.SupplyKind.PACKAGING, "Nihaojewelry", 30, 284, perParcel = true,
        )
        val id = supplies.save(s)
        val saved = supplies.items.first().single()
        assertEquals(30, saved.quantity)
        assertEquals(284L, saved.amountCents)
        assertEquals(9L, saved.unitCents)
        supplies.save(saved.copy(quantity = 40))
        assertEquals(40, supplies.items.first().single().quantity)
        supplies.delete(id)
        assertTrue(supplies.items.first().isEmpty())
    }

    /** Une pièce en vente sur Vinted et Leboncoin, vendue sur Leboncoin : l'annonce Vinted reste à retirer. */
    @Test
    fun saleOnOnePlatformLeavesTheOtherToRemove() = runBlocking {
        val id = repo.add(fr.vintedassistant.mobile.domain.NewArticle("Collier tennis", 81, 900))
        repo.markPublished(id)
        repo.publishOn(id, "Leboncoin", 1000, "")
        assertEquals(setOf("Vinted", "Leboncoin"), fr.vintedassistant.mobile.domain.MultiListing.liveOn(repo.platformListings.first(), id).toSet())
        repo.recordSale(id, fr.vintedassistant.mobile.domain.SaleValidation.Valid(1000, 0, "", platform = "Leboncoin"))
        val left = fr.vintedassistant.mobile.domain.MultiListing.toRemove(repo.platformListings.first(), id, "Leboncoin")
        assertEquals(listOf("Vinted"), left.map { it.platform })
        repo.removeFrom(id, "Vinted")
        assertTrue(fr.vintedassistant.mobile.domain.MultiListing.liveOn(repo.platformListings.first(), id).isEmpty())
        assertEquals("Leboncoin", repo.sales.first().single().platform)
    }

    /** Vitrine (Coffre#40) : hors des annonces de vente, à retirer après la vente même si un exemplaire identique reste. */
    @Test
    fun showcasePostStaysOnTheSoldPieceUntilRemoved() = runBlocking {
        val facebook = fr.vintedassistant.mobile.domain.SalePlatform.FACEBOOK
        val a = repo.create(fields())
        val b = repo.create(fields())
        val sale = "https://www.leboncoin.fr/ad/bijoux/1000001"
        repo.publishOn(a, "Leboncoin", 2500, sale)
        repo.publishShowcase(a, facebook, "https://www.facebook.com/boutique.test/posts/1", sale, 2500)
        assertEquals(listOf("Leboncoin"), repo.platformListings.first().filter { it.live }.map { it.platform })
        repo.recordSale(a, SaleValidation.Valid(2500, 0, "", platform = "Leboncoin"))
        val post = repo.allListings.first().single { it.live && it.platform == "Facebook" }
        assertEquals(a, post.articleId)
        assertEquals(sale, post.externalId)
        repo.removeFrom(a, "Facebook")
        assertTrue(repo.allListings.first().none { it.live && it.platform == "Facebook" })
        assertEquals(ArticleStatus.SOLD, repo.getArticle(a)!!.status)
        // Retirer la vitrine ne change pas la fiche ; retirer la dernière annonce de vente la repasse en brouillon.
        repo.publishOn(b, "Leboncoin", 2500, sale)
        repo.publishShowcase(b, facebook, "https://www.facebook.com/boutique.test/posts/2", sale, 2500)
        repo.removeFrom(b, "Leboncoin")
        assertEquals(ArticleStatus.DRAFT, repo.getArticle(b)!!.status)
        repo.setStatus(b, ArticleStatus.WITHDRAWN)
        repo.removeFrom(b, "Facebook")
        assertEquals(ArticleStatus.WITHDRAWN, repo.getArticle(b)!!.status)
    }

    /** eBay : deux fiches identiques en une annonce ; une vente eBay n'est enregistrée qu'une fois, sur une seule fiche. */
    @Test
    fun ebayGroupedListingAndSaleOnce() = runBlocking {
        val a = repo.add(fr.vintedassistant.mobile.domain.NewArticle("Collier tennis", 81, 900))
        val b = repo.add(fr.vintedassistant.mobile.domain.NewArticle("Collier tennis", 81, 900))
        repo.ebayPublished(listOf(a, b), "ETAL-$a", "offer1", "https://www.ebay.fr/itm/123456789012", 900)
        val rows = repo.ebayRows()
        assertEquals(2, rows.count { it.live && it.sku == "ETAL-$a" && it.externalId == "offer1" })
        assertTrue(repo.recordEbaySale(a, 900, "ewa", "eBay commande 1/1#1", now))
        assertTrue(!repo.recordEbaySale(a, 900, "ewa", "eBay commande 1/1#1", now))
        assertEquals("eBay", repo.sales.first().single().platform)
        assertEquals(1, repo.ebayRows().count { it.live })
    }

    /**
     * Relevé du 6 décembre : commande eBay « Paiement en attente », invisible pour l'API, notée à la main sur une
     * fiche du lot. Une fois payée, la commande reçoit le repère de la vente manuelle : pas de seconde vente.
     */
    @Test
    fun ebayOrderAdoptsTheSaleNotedByHand() = runBlocking {
        val ids = (1..3).map { repo.add(fr.vintedassistant.mobile.domain.NewArticle("Collier tennis", 81, 1384)) }
        repo.ebayPublished(ids, "ETAL-94", "offer94", "https://www.ebay.fr/itm/801000829647", 1384)
        val ordered = now
        now += 3_600_000
        repo.recordSale(ids[1], SaleValidation.Valid(925, 0, "joseph laranjeira", platform = "eBay"))
        val group = repo.ebayRows().filter { it.sku == "ETAL-94" }.map { it.articleId }.toSet()
        assertTrue(repo.adoptEbaySale(group, "eBay commande 9/9#1", ordered, 925))
        assertTrue(repo.sales.first().single().notes.contains("eBay commande 9/9#1"))
        // Synchronisation suivante : déjà connue, rien de neuf ; la vente reste unique, sur la fiche choisie à la main.
        assertTrue(repo.adoptEbaySale(group, "eBay commande 9/9#1", ordered, 925))
        assertTrue(!repo.recordEbaySale(ids[0], 925, "josephangelo.laranje", "eBay commande 9/9#1", ordered))
        assertEquals(1, repo.sales.first().size)
        assertEquals(ids[1], repo.sales.first().single().articleId)
        assertEquals(2, repo.articles.first().count { it.status == ArticleStatus.ONLINE })
        // Une autre commande du même lot, jamais notée : elle est à enregistrer.
        assertTrue(!repo.adoptEbaySale(group, "eBay commande 10/10#1", ordered, 1384))
    }

    /** Pièce vendue sur eBay : son annonce Vinted passe sur un collier identique en stock, rien à retirer. */
    @Test
    fun soldPieceHandsItsVintedListingToAnIdenticalPiece() = runBlocking {
        val a = repo.add(fr.vintedassistant.mobile.domain.NewArticle("Collier tennis", 81, 1000))
        val b = repo.add(fr.vintedassistant.mobile.domain.NewArticle("Collier tennis", 81, 1000))
        repo.publishOn(a, "Vinted", 1000, "https://www.vinted.fr/items/11096582228-collier")
        repo.ebayPublished(listOf(a, b), "ETAL-$a", "offer", "https://www.ebay.fr/itm/801000829647", 1384)
        repo.recordSale(a, SaleValidation.Valid(925, 0, "acheteur", platform = "eBay"))
        val live = repo.platformListings.first().filter { it.live }
        assertTrue(live.none { it.articleId == a && it.platform == "Vinted" })
        assertTrue(live.any { it.articleId == b && it.platform == "Vinted" })
        assertEquals("https://www.vinted.fr/items/11096582228-collier", repo.getArticle(b)!!.vintedUrl)
        assertEquals("", repo.getArticle(a)!!.vintedUrl)
        assertEquals(ArticleStatus.SOLD, repo.getArticle(a)!!.status)
    }

    /** Même annonce Vinted sur deux fiches (relevé du 4 décembre) : la vendue la garde, l'autre reste sur eBay seulement. */
    @Test
    fun sharedVintedLinkIsRepairedWithoutLosingOtherListings() = runBlocking {
        val url = "https://www.vinted.fr/items/11078206804-collier-tennis"
        val live = repo.add(fr.vintedassistant.mobile.domain.NewArticle("Collier tennis", 81, 1000))
        val sold = repo.add(fr.vintedassistant.mobile.domain.NewArticle("Collier tennis", 81, 1000))
        repo.markPublished(live)
        repo.setVintedUrl(live, url)
        repo.setVintedUrl(sold, url)
        repo.ebayPublished(listOf(live), "ETAL-$live", "offer1", "https://www.ebay.fr/itm/123456789012", 1000)
        repo.recordSale(sold, fr.vintedassistant.mobile.domain.SaleValidation.Valid(800, 0, "", platform = "Vinted"))
        assertEquals(1, repo.fixSharedVintedLinks())
        val after = repo.getArticle(live)!!
        assertEquals("", after.vintedUrl)
        assertEquals(fr.vintedassistant.mobile.domain.ArticleStatus.ONLINE, after.status)
        assertEquals(listOf("eBay"), fr.vintedassistant.mobile.domain.MultiListing.liveOn(
            fr.vintedassistant.mobile.domain.MultiListing.withVinted(repo.platformListings.first(), repo.getAllArticles()), live))
        assertEquals(url, repo.getArticle(sold)!!.vintedUrl)
        // Plus rien sur aucune plateforme : la fiche redevient brouillon, jamais supprimée.
        repo.forgetVinted(listOf(sold))
        val only = repo.add(fr.vintedassistant.mobile.domain.NewArticle("Bague", 50, 500))
        repo.markPublished(only)
        repo.setVintedUrl(only, "https://www.vinted.fr/items/42-bague")
        repo.forgetVinted(listOf(only))
        assertEquals(fr.vintedassistant.mobile.domain.ArticleStatus.DRAFT, repo.getArticle(only)!!.status)
        assertEquals(fr.vintedassistant.mobile.domain.ArticleStatus.SOLD, repo.getArticle(sold)!!.status)
    }
}

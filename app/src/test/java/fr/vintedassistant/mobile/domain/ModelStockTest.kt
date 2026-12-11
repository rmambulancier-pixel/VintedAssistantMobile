package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Vue par modèle, statuts par exemplaire et alerte après vente (issue #5, étapes 1, 2 et 4). Données inventées. */
class ModelStockTest {
    private val now = 100L * DAY_MS
    private val name = "Collier test étoile"
    private fun order(id: Long, itemId: Long, qty: Int, received: Boolean = true) =
        PurchaseOrder(id, "Fournisseur", "R$id", 1_000, 0, 0, 0, listOf(PurchaseItem(itemId, id, name, null, 100, qty, 150, 0, sku = "SKU1")), received = received)
    private fun article(id: Long, status: ArticleStatus, itemId: Long? = 10, title: String = "Collier Test Étoile", price: Long = 1000) =
        Article(id, title, 150, price, status, id, purchaseItemId = itemId)
    private fun row(articleId: Long, platform: String, price: Long? = null, removed: Long? = null) =
        PlatformListing(articleId * 10, articleId, platform, "", price, 0, removed)
    private fun sale(articleId: Long, status: ShippingStatus, daysAgo: Long = 1) =
        Sale(articleId, articleId, name, "", 1000, 150, 0, now - daysAgo * DAY_MS, null, shippingStatus = status)

    @Test
    fun groupsPiecesByModelAndCountsEachState() {
        val articles = listOf(
            article(1, ArticleStatus.ONLINE), article(2, ArticleStatus.DRAFT), article(3, ArticleStatus.SOLD),
            // Sans achat lié, même titre : rejoint le modèle acheté.
            article(4, ArticleStatus.ONLINE, itemId = null, title = "collier test etoile"),
            article(5, ArticleStatus.DRAFT, itemId = null, title = "Bague test lune"),
        )
        val stock = StockLedger.build(listOf(order(1, 10, 4)), articles)
        val listings = listOf(row(1, "Vinted"), row(4, "Leboncoin"), row(3, "Vinted", removed = now))
        val models = ModelStock.build(stock, listings, listOf(sale(3, ShippingStatus.TO_SHIP)), now)

        assertEquals(2, models.size)
        val m = models.first()
        assertEquals(listOf(1L, 2L, 3L, 4L), m.pieces.map { it.id }.sorted())
        assertEquals(1, m.unlisted)
        assertEquals(2, m.reserve) // une pièce sans fiche + un brouillon
        assertEquals(2, m.listed)
        assertEquals(listOf("Vinted" to 1, "Leboncoin" to 1), m.listedOn)
        assertEquals(1, m.sold)
        assertEquals(1, m.recentSales)
        assertEquals(120, m.coverageDays) // 4 vendables, 1 vente en 30 jours

        val loose = models.last()
        assertEquals("titre:bague test lune", loose.key)
        assertEquals(1, loose.reserve)
        assertNull(loose.coverageDays)
    }

    @Test
    fun deducesPieceStateWithoutNewColumn() {
        assertEquals(PieceState.RESERVE, ModelStock.stateOf(article(1, ArticleStatus.DRAFT), null))
        assertEquals(PieceState.LISTED, ModelStock.stateOf(article(1, ArticleStatus.ONLINE), null))
        assertEquals(PieceState.HELD, ModelStock.stateOf(article(1, ArticleStatus.RESERVED), null))
        assertEquals(PieceState.SOLD, ModelStock.stateOf(article(1, ArticleStatus.SOLD), sale(1, ShippingStatus.TO_SHIP)))
        assertEquals(PieceState.SHIPPED, ModelStock.stateOf(article(1, ArticleStatus.SOLD), sale(1, ShippingStatus.SHIPPED)))
        assertEquals(PieceState.SHIPPED, ModelStock.stateOf(article(1, ArticleStatus.SOLD), null))
        assertEquals("Réservé acheteur", ArticleStatus.RESERVED.display)
        assertEquals("Réservé", ArticleStatus.RESERVED.label) // valeur en base inchangée
    }

    @Test
    fun flagsListingsWithoutPriceOrWithDivergentPrices() {
        val articles = listOf(article(1, ArticleStatus.ONLINE, price = 1000), article(2, ArticleStatus.ONLINE, price = 1200), article(3, ArticleStatus.ONLINE, price = 0))
        val stock = StockLedger.build(listOf(order(1, 10, 3)), articles)
        val listings = listOf(row(1, "Vinted"), row(2, "Vinted"), row(3, "Opla"))
        val issues = ModelStock.build(stock, listings, emptyList(), now).single().priceIssues
        assertEquals(2, issues.size)
        assertTrue(issues[0].startsWith("1 annonce(s) sans prix (Opla)"))
        assertTrue(issues[1].startsWith("Prix différents sur Vinted"))
    }

    @Test
    fun asksToRelistAfterSaleOnlyWhenNoOtherPieceIsListedThere() {
        // La pièce 1 vient de se vendre sur Vinted ; la 2 est en brouillon, la 3 en ligne sur Leboncoin.
        val articles = listOf(article(1, ArticleStatus.SOLD), article(2, ArticleStatus.DRAFT), article(3, ArticleStatus.ONLINE))
        val stock = StockLedger.build(listOf(order(1, 10, 3)), articles)
        val sales = listOf(sale(1, ShippingStatus.TO_SHIP, 0))
        val listings = listOf(row(1, "Vinted", removed = now), row(3, "Leboncoin"))
        val text = ModelStock.afterSale(stock, listings, sales, 1, "Vinted", now)
        assertTrue(text!!.contains("1 en réserve"))
        assertTrue(text.contains("sur Vinted"))

        // Un autre exemplaire est déjà en annonce sur Vinted : rien à remettre (pas de doublon).
        assertNull(ModelStock.afterSale(stock, listings + row(3, "Vinted"), sales, 1, "Vinted", now))

        // Plus rien en réserve, mais une commande en route.
        val last = listOf(article(1, ArticleStatus.SOLD))
        val stock2 = StockLedger.build(listOf(order(1, 10, 1), order(2, 20, 2, received = false)), last)
        val text2 = ModelStock.afterSale(stock2, listOf(row(1, "Vinted", removed = now)), sales, 1, "Vinted", now)
        assertTrue(text2!!.contains("2 en réassort"))
    }
}

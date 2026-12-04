package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StockWhereTest {
    private val name = "Bracelet cordon rouge croix"
    private fun order(id: Long, itemId: Long, qty: Int, at: Long) =
        PurchaseOrder(id, "Nihao", "R$id", at, 0, 0, 0, listOf(PurchaseItem(itemId, id, name, null, 100, qty, 150, 0, sku = "NH1")))
    private fun article(id: Long, status: ArticleStatus, itemId: Long) =
        Article(id, "Bracelet Cordon Rouge Croix", 150, 1000, status, id, description = "Texte", purchaseItemId = itemId)
    private fun row(articleId: Long, platform: String, sku: String = "", removed: Long? = null) =
        PlatformListing(0, articleId, platform, "", if (platform == "eBay") 1080 else null, 0, removed, if (sku.isBlank()) "" else "offer", sku)

    @Test
    fun saysWhereEachPieceIsOnSaleAndWhichPiecesWait() {
        // Commande 1 : 2 pièces, toutes avec fiche. Commande 2 : 3 pièces, une avec fiche, deux sans.
        val articles = listOf(
            article(1, ArticleStatus.SOLD, 10), article(2, ArticleStatus.ONLINE, 10), article(3, ArticleStatus.ONLINE, 20),
        )
        val stock = StockLedger.build(listOf(order(1, 10, 2, 1_000), order(2, 20, 3, 2_000)), articles)
        val product = stock.products.single()
        val live = listOf(
            row(2, "eBay", "ETAL-2"), row(3, "eBay", "ETAL-2"), row(3, "Leboncoin"),
            row(1, "Vinted", removed = 5), // vendue : plus en ligne
        )
        val where = StockWhere.of(product.articles, live)
        assertEquals(2, where.onSale)
        assertEquals(listOf(SalePlatform.LEBONCOIN to 1, SalePlatform.EBAY to 2), where.perPlatform)
        assertEquals("Leboncoin 1 · eBay 2", where.label)
        assertEquals(1, where.multi)
        assertEquals(0, where.nowhere)
        assertEquals("ETAL-2", where.ebaySku)
        assertEquals(2, where.ebayPieces)
        assertEquals(1080L, where.ebayPriceCents)

        val free = StockWhere.freeLots(product)
        assertEquals(listOf(20L to 2), free.map { it.lot.itemId to it.pieces })
        assertEquals(listOf(20L, 20L), StockWhere.freePieces(product))
        assertEquals(listOf("Bracelet Cordon Rouge Croix" to 2), StockWhere.waiting(stock))

        // Mise en vente express : une fiche par pièce sans fiche, plus une par bijou.
        assertEquals(listOf(20L, 20L), ExpressListing.plan(stock).map { it.itemId })
    }

    @Test
    fun onlineFicheWithoutListingIsFlagged() {
        val articles = listOf(article(1, ArticleStatus.ONLINE, 10))
        val where = StockWhere.of(articles, emptyList())
        assertEquals(1, where.nowhere)
        assertNull(where.ebaySku)
        assertEquals("", where.label)
    }
}

package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Mise en vente d'une commande (1.76.6), d'après l'état réel du collier tennis au 21 déc. (titres raccourcis). */
class OrderLaunchTest {
    private val name = "Collier chaîne de tennis argent (4mm Argent | 18 pouces (46 cm))"
    private fun item(id: Long, orderId: Long, qty: Int, n: String = name, sku: String = "NH53575025") =
        PurchaseItem(id, orderId, n, null, 56, qty, 96, 0, "https://img/$sku.jpg", sku)
    private val nov = PurchaseOrder(1, "Nihaojewelry", "R1", 1_000, 0, 0, 0, listOf(item(10, 1, 2)))
    private val dec = PurchaseOrder(2, "Nihaojewelry", "R2", 2_000, 0, 0, 0, listOf(item(20, 2, 12), item(30, 2, 10, "Bracelet hip hop (Acier)", "NH45668039")))
    private fun art(id: Long, itemId: Long, status: ArticleStatus, desc: String = "Collier tennis 45 cm, strass", price: Long = 1000, vinted: String = "") =
        Article(id = id, title = "Collier tennis 45 cm", costCents = 96, priceCents = price, status = status, createdAt = id,
            purchaseItemId = itemId, description = desc, vintedUrl = vinted)
    private fun row(a: Long, platform: String, live: Boolean, sku: String = "") =
        PlatformListing(a * 10 + platform.length, a, platform, publishedAt = 1, removedAt = if (live) null else 5, sku = sku)

    private fun plan(arts: List<Article>, rows: List<PlatformListing>): List<OrderLaunch.Step> {
        val stock = StockLedger.build(listOf(nov, dec), arts)
        return OrderLaunch.plan(stock, 2, rows, ExpressListing.plan(stock))
    }

    @Test
    fun bijouConnuUneFicheParPiece() {
        val arts = listOf(art(1, 10, ArticleStatus.SOLD), art(2, 10, ArticleStatus.SOLD, vinted = "https://v/2"))
        val rows = listOf(row(2, "Vinted", false), row(2, "Leboncoin", false), row(2, "eBay", false, "ETAL-94"))
        val tennis = plan(arts, rows).first { it.known }
        assertEquals(12, tennis.items.size)
        assertTrue(tennis.items.all { it.templateId == 2L })
        assertEquals(listOf("Vinted", "Leboncoin"), tennis.publishOn)
        assertTrue(tennis.ebayEnded)
    }

    @Test
    fun bijouNouveauUneSeuleFicheExpress() {
        val hip = plan(listOf(art(1, 10, ArticleStatus.SOLD)), emptyList()).first { !it.known }
        assertEquals(1, hip.items.size)
        assertEquals(30L, hip.items.single().itemId)
    }

    @Test
    fun bijouNouveauCompleteDevientConnu() {
        val arts = listOf(art(1, 10, ArticleStatus.SOLD), art(5, 30, ArticleStatus.DRAFT, desc = "Bracelet hip hop acier", price = 900))
        val hip = plan(arts, emptyList()).first { it.product.lots.any { l -> l.itemId == 30L } }
        assertTrue(hip.known)
        assertEquals(9, hip.items.size)
        // Pas encore complété : on attend, rien n'est créé.
        val waiting = plan(listOf(art(1, 10, ArticleStatus.SOLD), art(5, 30, ArticleStatus.DRAFT, desc = "", price = 0)), emptyList())
        assertFalse(waiting.any { it.product.lots.any { l -> l.itemId == 30L } })
    }

    @Test
    fun annonceEbayEnLigneEtVintedDejaPris() {
        val arts = listOf(art(1, 10, ArticleStatus.SOLD), art(2, 10, ArticleStatus.ONLINE, vinted = "https://v/2"))
        val tennis = plan(arts, listOf(row(2, "eBay", true, "ETAL-94"), row(2, "Vinted", true))).first { it.known }
        assertEquals("ETAL-94", tennis.ebaySku)
        assertTrue(tennis.publishOn.isEmpty())
        assertFalse(tennis.firstForOnePiece)
        assertEquals(12, tennis.items.size)
    }

    @Test
    fun brouillonFournisseurRempli() {
        val arts = listOf(art(1, 10, ArticleStatus.SOLD), art(2, 10, ArticleStatus.SOLD), art(113, 20, ArticleStatus.DRAFT, desc = "", price = 0))
        val tennis = plan(arts, emptyList()).first { it.known }
        assertEquals(listOf(113L), tennis.refill)
        assertEquals(11, tennis.items.size)
        assertEquals(2L, tennis.templateId)
    }
}

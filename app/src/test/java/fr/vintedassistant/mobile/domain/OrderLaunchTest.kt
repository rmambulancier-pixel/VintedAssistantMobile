package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Mise en vente d'une commande (1.76.5), d'après l'état réel du collier tennis au 21 déc. (titres raccourcis). */
class OrderLaunchTest {
    private val name = "Collier chaîne de tennis argent (4mm Argent | 18 pouces (46 cm))"
    private fun item(id: Long, orderId: Long, qty: Int) = PurchaseItem(id, orderId, name, null, 56, qty, 96, 0, "https://img/t.jpg", "NH53575025")
    private val nov = PurchaseOrder(1, "Nihaojewelry", "R1", 1_000, 0, 0, 0, listOf(item(10, 1, 2)))
    private val dec = PurchaseOrder(2, "Nihaojewelry", "R2", 2_000, 0, 0, 0, listOf(item(20, 2, 12)))
    private fun art(id: Long, itemId: Long, status: ArticleStatus, desc: String = "Collier tennis 45 cm, strass", price: Long = 1000, vinted: String = "") =
        Article(id = id, title = "Collier tennis 45 cm", costCents = 96, priceCents = price, status = status, createdAt = id,
            purchaseItemId = itemId, description = desc, vintedUrl = vinted)
    private fun row(a: Long, platform: String, live: Boolean, sku: String = "") =
        PlatformListing(a * 10 + platform.length, a, platform, publishedAt = 1, removedAt = if (live) null else 5, sku = sku)

    @Test
    fun toutVenduUneFichePreteLeResteEnReserve() {
        val arts = listOf(art(1, 10, ArticleStatus.SOLD), art(2, 10, ArticleStatus.SOLD, vinted = "https://v/2"))
        val rows = listOf(row(2, "Vinted", false), row(2, "Leboncoin", false), row(2, "eBay", false, "ETAL-94"))
        val stock = StockLedger.build(listOf(nov, dec), arts)
        val step = OrderLaunch.plan(stock, 2, rows, ExpressListing.plan(stock)).single()
        assertEquals(20L, step.draft?.itemId)
        assertEquals(listOf("Vinted", "Leboncoin"), step.publishOn)
        assertTrue(step.ebayEnded)
        assertTrue(step.ebayItemIds.isEmpty())
    }

    @Test
    fun annonceEbayEnLigneRecoitLesAutresPieces() {
        val arts = listOf(art(1, 10, ArticleStatus.SOLD), art(2, 10, ArticleStatus.ONLINE))
        val rows = listOf(row(2, "eBay", true, "ETAL-94"))
        val stock = StockLedger.build(listOf(nov, dec), arts)
        val step = OrderLaunch.plan(stock, 2, rows, ExpressListing.plan(stock)).single()
        assertEquals(20L, step.draft?.itemId)
        assertEquals(11, step.ebayItemIds.size)
        assertEquals("ETAL-94", step.ebaySku)
        assertEquals(2L, step.ebayTemplateId)
    }

    @Test
    fun exemplaireDejaEnLigneSurVintedPasDeNouvelleFiche() {
        val arts = listOf(art(1, 10, ArticleStatus.SOLD), art(2, 10, ArticleStatus.ONLINE, vinted = "https://v/2"))
        val stock = StockLedger.build(listOf(nov, dec), arts)
        assertTrue(OrderLaunch.plan(stock, 2, listOf(row(2, "Vinted", true)), ExpressListing.plan(stock)).isEmpty())
    }

    @Test
    fun brouillonFournisseurIgnoreEtSignale() {
        val arts = listOf(art(1, 10, ArticleStatus.SOLD), art(2, 10, ArticleStatus.SOLD), art(113, 20, ArticleStatus.DRAFT, desc = "", price = 0))
        val stock = StockLedger.build(listOf(nov, dec), arts)
        val step = OrderLaunch.plan(stock, 2, emptyList(), ExpressListing.plan(stock)).single()
        assertEquals(listOf(113L), step.incompleteDrafts)
        assertEquals(20L, step.draft?.itemId)
        assertNull(step.ebaySku)
    }
}

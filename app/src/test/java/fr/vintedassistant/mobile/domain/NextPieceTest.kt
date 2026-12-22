package fr.vintedassistant.mobile.domain

import fr.vintedassistant.mobile.data.NextPieceRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Exemplaire suivant (1.76.4) : une annonce par exemplaire sur Vinted, Opla, Leboncoin, Depop ; quantité sur eBay. */
class NextPieceTest {
    private val name = "Collier chaîne de tennis argent (4mm Argent | 18 pouces (46 cm))"
    private fun item(id: Long, orderId: Long, qty: Int) = PurchaseItem(id, orderId, name, null, 56, qty, 96, 0, "https://img/t.jpg", "NH53575025")
    private val nov = PurchaseOrder(1, "Nihaojewelry", "R1", 1_000, 0, 0, 0, listOf(item(10, 1, 2)))
    private val dec = PurchaseOrder(2, "Nihaojewelry", "R2", 2_000, 0, 0, 0, listOf(item(20, 2, 12)))
    private fun art(id: Long, item: Long, status: ArticleStatus, vinted: String = "") =
        Article(id = id, title = "Collier tennis 45 cm", costCents = 96, priceCents = 1000, status = status, createdAt = id, description = "Collier tennis",
            purchaseItemId = item, vintedUrl = vinted)
    private fun row(article: Long, platform: String, live: Boolean, sku: String = "") =
        PlatformListing(article * 10 + platform.length, article, platform, publishedAt = 1, removedAt = if (live) null else 5, sku = sku)

    @Test
    fun venduSurPlusieursPlateformes() {
        val sold = art(1, 10, ArticleStatus.SOLD, vinted = "https://www.vinted.fr/items/1")
        val onEbay = art(2, 10, ArticleStatus.ONLINE)
        val stock = StockLedger.build(listOf(nov, dec), listOf(sold, onEbay))
        val rows = listOf(row(1, "Vinted", false), row(1, "Opla", true), row(1, "eBay", false, "TEN46"), row(2, "eBay", true, "TEN46"))
        val p = NextPiece.plan(sold, stock, rows)!!
        assertEquals(listOf("Vinted", "Opla"), p.prepare)
        assertEquals("TEN46", p.ebaySku)
        assertEquals(20L, p.lot?.itemId)
    }

    @Test
    fun plateformeDejaOccupeeParUnAutreExemplaire() {
        val sold = art(1, 10, ArticleStatus.SOLD, vinted = "https://www.vinted.fr/items/1")
        val other = art(2, 10, ArticleStatus.ONLINE, vinted = "https://www.vinted.fr/items/2")
        val stock = StockLedger.build(listOf(nov, dec), listOf(sold, other))
        val p = NextPiece.plan(sold, stock, listOf(row(1, "Leboncoin", false)))!!
        assertEquals(listOf("Leboncoin"), p.prepare)
        assertNull(p.ebaySku)
    }

    @Test
    fun brouillonDejaPretOuPlusDeReserve() {
        val sold = art(1, 10, ArticleStatus.SOLD, vinted = "x")
        // 1.76.6 : brouillon complet en attente = exemplaire suivant, sans nouvelle fiche.
        val waiting = NextPiece.plan(sold, StockLedger.build(listOf(nov, dec), listOf(sold, art(2, 20, ArticleStatus.DRAFT))), emptyList())!!
        assertEquals(2L, waiting.reuse?.id)
        assertNull(waiting.lot)
        assertEquals(listOf("Vinted"), waiting.prepare)
        val full = StockLedger.build(listOf(nov), listOf(sold, art(2, 10, ArticleStatus.SOLD)))
        assertNull(NextPiece.plan(sold, full, emptyList()))
    }

    @Test
    fun ebaySeulSansAnnonceEnLigneAPreparer() {
        val sold = art(1, 10, ArticleStatus.SOLD)
        val p = NextPiece.plan(sold, StockLedger.build(listOf(nov, dec), listOf(sold)), listOf(row(1, "eBay", false, "TEN46")))!!
        assertEquals(listOf("eBay"), p.prepare)
        assertNull(p.ebaySku)
    }

    @Test
    fun seulesLesVentesNouvellesEtComptees() {
        fun sale(id: Long, status: ShippingStatus) = Sale(id, id, "Collier", "Bijoux", 1000, 96, 0, soldAt = 1, listedAt = null, shippingStatus = status)
        val all = listOf(sale(5, ShippingStatus.DELIVERED), sale(6, ShippingStatus.CANCELLED), sale(7, ShippingStatus.SHIPPED))
        assertEquals(listOf(7L), NextPieceRunner.fresh(all, 5).map { it.id })
    }

    @Test
    fun pieceVendueEncoreSurEbayRienAjoute() {
        val sold = art(1, 10, ArticleStatus.SOLD, vinted = "x")
        val onEbay = art(2, 10, ArticleStatus.ONLINE)
        val rows = listOf(row(1, "eBay", true, "TEN46"), row(2, "eBay", true, "TEN46"))
        val p = NextPiece.plan(sold, StockLedger.build(listOf(nov, dec), listOf(sold, onEbay)), rows)!!
        assertNull(p.ebaySku)
        assertEquals(listOf("Vinted"), p.prepare)
    }
}

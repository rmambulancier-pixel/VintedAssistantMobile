package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Une fiche par bijou (1.77.0) : fusion des brouillons en double et coût moyen pondéré. */
class DraftMergeTest {
    private val name = "Collier chaîne de tennis argent (4mm Argent | 18 pouces (46 cm))"
    private fun item(id: Long, orderId: Long, qty: Int, landed: Long) = PurchaseItem(id, orderId, name, null, 56, qty, landed, 0, "https://img/t.jpg", "NH53575025")
    private val nov = PurchaseOrder(1, "Nihaojewelry", "R1", 1_000, 0, 0, 0, listOf(item(10, 1, 2, 81)))
    private val dec = PurchaseOrder(2, "Nihaojewelry", "R2", 2_000, 0, 0, 0, listOf(item(20, 2, 12, 96)))
    private fun art(id: Long, itemId: Long, status: ArticleStatus, desc: String = "texte", price: Long = 1000, cost: Long = 96) =
        Article(id = id, title = "Collier tennis 45 cm", costCents = cost, priceCents = price, status = status, createdAt = id,
            purchaseItemId = itemId, description = desc)

    @Test
    fun brouillonsEnDoubleReduitsAUnSeulEtIdempotent() {
        // Ce que la 1.76.6 a créé : une fiche par pièce, plus le brouillon fournisseur n° 113.
        val arts = listOf(art(1, 10, ArticleStatus.SOLD), art(113, 20, ArticleStatus.DRAFT, desc = "", price = 0)) +
            (200L..210L).map { art(it, 20, ArticleStatus.DRAFT) }
        val stock = StockLedger.build(listOf(nov, dec), arts)
        val g = DraftMerge.plan(stock, emptyList(), emptySet()).single()
        assertEquals(200L, g.keep.id)
        assertEquals(11, g.drop.size)
        assertTrue(113L in g.drop.map { it.id })
        // Après suppression : plus rien à fusionner.
        val after = StockLedger.build(listOf(nov, dec), arts.filter { it.id !in g.drop.map { d -> d.id } })
        assertTrue(DraftMerge.plan(after, emptyList(), emptySet()).isEmpty())
        // Les lots n'ont pas bougé : 11 pièces de décembre redeviennent libres.
        assertEquals(11, after.products.single().lots.first { it.itemId == 20L }.free)
    }

    @Test
    fun brouillonPublieOuVenduJamaisFusionne() {
        val arts = listOf(art(1, 20, ArticleStatus.DRAFT), art(2, 20, ArticleStatus.DRAFT), art(3, 20, ArticleStatus.DRAFT))
        val stock = StockLedger.build(listOf(dec), arts)
        val rows = listOf(PlatformListing(1, 2, "Opla", publishedAt = 1, removedAt = 2))
        val g = DraftMerge.plan(stock, rows, saleArticleIds = setOf(3L)).isEmpty()
        assertTrue(g)
    }

    @Test
    fun coutMoyenPondereDuStockRestant() {
        // 1 pièce libre à 0,81 € (novembre), 11 libres à 0,96 € et une fiche en ligne à 0,96 € (décembre).
        val arts = listOf(art(1, 10, ArticleStatus.SOLD, cost = 81), art(2, 20, ArticleStatus.ONLINE))
        val p = StockLedger.build(listOf(nov, dec), arts).products.single()
        assertEquals((81L + 12 * 96 + 6) / 13, p.weightedCostCents)
    }
}

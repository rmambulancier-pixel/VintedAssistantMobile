package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Coffre#21, étape 3 : inventaire guidé par modèle et finition, en lecture seule. Données inventées. */
class GuidedInventoryTest {

    private fun item(id: Long, variant: String, qty: Int, missing: Int = 0) =
        PurchaseItem(id, 1, "Collier lune test ($variant)", null, 300, qty, 340, 0, "https://img.example/lune-$id.jpg", "NH0000000$id", missing)

    private fun order(vararg items: PurchaseItem) =
        PurchaseOrder(1, "Fournisseur", "CMD-1", 1_000, 0, 0, 0, items.toList(), received = true)

    private fun article(id: Long, title: String, status: ArticleStatus, itemId: Long?) =
        Article(id = id, title = title, costCents = 340, priceCents = 1500, status = status, createdAt = id, purchaseItemId = itemId)

    private fun sale(id: Long, articleId: Long, status: ShippingStatus) =
        Sale(id, articleId, "Collier lune test", "Colliers", 1500, 340, 0, soldAt = 1_000 + id, listedAt = null, shippingStatus = status)

    private fun models(items: List<PurchaseItem>, articles: List<Article>, sales: List<Sale> = emptyList()): List<GuidedInventory.Model> {
        val stock = StockLedger.build(listOf(order(*items.toTypedArray())), articles)
        return GuidedInventory.models(StockRegister.build(stock, sales), stock.unlinked, sales, emptyList())
    }

    @Test
    fun oneModelPerJewelOneRowPerFinishWithUnlinkedListingsJoiningTheirFinish() {
        val m = models(
            listOf(item(1, "Doré", 2), item(2, "Argent", 1)),
            listOf(
                article(1, "Collier lune test doré", ArticleStatus.ONLINE, 1),
                article(2, "Collier lune test argenté", ArticleStatus.DRAFT, null),
            ),
        ).single()
        assertEquals(2, m.rows.size)
        val gold = m.rows.single { it.label == "Doré" }
        val silver = m.rows.single { it.label == "Argent" }
        // Doré : une en vente, une reçue sans fiche. Argent : une reçue sans fiche, plus le brouillon sans achat.
        assertEquals(2, gold.expected)
        assertEquals(2, silver.expected)
        assertEquals(listOf(2L), silver.listings.map { it.id })
    }

    @Test
    fun piecesInOneFinishAndListingsInTheOtherGiveAFinishGap() {
        val m = models(
            listOf(item(1, "Doré", 1), item(2, "Argent", 1, missing = 1)),
            listOf(article(1, "Collier lune test doré", ArticleStatus.ONLINE, 1)),
        )
        val gold = m.single().rows.single { it.label == "Doré" }
        val silver = m.single().rows.single { it.label == "Argent" }
        // Cas B : rien en doré, une en argent (aucune attendue : la seule pièce argent est marquée manquante).
        val gaps = GuidedInventory.gaps(m, mapOf(gold.key to 0, silver.key to 1))
        val finish = gaps.single() as GuidedInventory.Gap.Finish
        assertEquals(gold, finish.listed)
        assertEquals(silver, finish.inHand)
        assertEquals(1, finish.count)
    }

    @Test
    fun twoUnsoldListingsForOnePieceAreFlaggedAsDuplicate() {
        val m = models(
            listOf(item(1, "Doré", 2)),
            listOf(article(1, "Collier lune test doré", ArticleStatus.ONLINE, 1), article(2, "Collier lune test doré", ArticleStatus.DRAFT, 1)),
        )
        val row = m.single().rows.single()
        val gap = GuidedInventory.gaps(m, mapOf(row.key to 1)).single() as GuidedInventory.Gap.NoPiece
        assertTrue(gap.duplicate)
        // Le brouillon d'abord : c'est lui qu'on soupçonne en trop.
        assertEquals(listOf(2L, 1L), gap.row.listings.map { it.id })
    }

    @Test
    fun extraPieceHintsCheckMissingAndReturnsBeforeAnyCreation() {
        val m = models(
            listOf(item(1, "Doré", 2, missing = 1)),
            listOf(article(1, "Collier lune test doré", ArticleStatus.SOLD, 1)),
            listOf(sale(1, 1, ShippingStatus.DELIVERED)),
        )
        // Tout vendu : attendu 0, mais le modèle reste proposé (cas 1 et cas C).
        val row = m.single().rows.single()
        assertEquals(0, row.expected)
        val gap = GuidedInventory.gaps(m, mapOf(row.key to 1)).single() as GuidedInventory.Gap.NoListing
        assertEquals(3, gap.hints.size)
        assertTrue(gap.hints[0].contains("Finalement reçue"))
        assertTrue(gap.hints[1].contains("retour"))
        assertTrue(gap.hints[2].contains("jamais fichée"))
    }

    @Test
    fun uncountedRowsAreIgnoredAndProgressRoundTrips() {
        val m = models(listOf(item(1, "Doré", 2)), emptyList())
        assertTrue(GuidedInventory.gaps(m, emptyMap()).isEmpty())
        val counts = mapOf(m.single().rows.single().key to 3, "n:autre|argent" to 0)
        assertEquals(counts, GuidedInventory.decode(GuidedInventory.encode(counts)))
        assertEquals(emptyMap<String, Int>(), GuidedInventory.decode("abîmé\nsans nombre\t?"))
    }
}

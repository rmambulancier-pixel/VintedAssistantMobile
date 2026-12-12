package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Coffre#21, étape 2 : pièce en main sans fiche trouvée. Données inventées. */
class LoosePieceTest {

    private fun item(id: Long, orderId: Long, qty: Int, missing: Int = 0) =
        PurchaseItem(id, orderId, "Collier lune test (Doré)", null, 300, qty, 340, 0, "https://img.example/lune.jpg", "NH00000009", missing)

    private fun order(id: Long, at: Long, vararg items: PurchaseItem) =
        PurchaseOrder(id, "Fournisseur", "CMD-$id", at, 0, 0, 0, items.toList(), received = true)

    private fun article(id: Long, status: ArticleStatus, itemId: Long?, modelId: Long? = null) =
        Article(id = id, title = "Collier lune doré", costCents = 340, priceCents = 1500, status = status, createdAt = id,
            purchaseItemId = itemId, description = "Texte de la fiche", category = "Colliers", modelId = modelId)

    private fun sale(id: Long, articleId: Long, status: ShippingStatus) =
        Sale(id, articleId, "Collier lune doré", "Colliers", 1500, 340, 0, soldAt = 1_000 + id, listedAt = null, shippingStatus = status)

    private fun sheet(orders: List<PurchaseOrder>, articles: List<Article>, sales: List<Sale>) =
        StockRegister.build(StockLedger.build(orders, articles), sales).single()

    @Test
    fun optionsCheckExistingListingsAndSalesBeforeAnyCreation() {
        val orders = listOf(order(1, 1_000, item(10, 1, qty = 4)), order(2, 2_000, item(20, 2, qty = 2, missing = 1)))
        val articles = listOf(
            article(1, ArticleStatus.ONLINE, 10),
            article(2, ArticleStatus.SOLD, 10),
            article(3, ArticleStatus.SOLD, 10),
        )
        val sales = listOf(sale(1, 2, ShippingStatus.DELIVERED), sale(2, 3, ShippingStatus.TO_SHIP))
        val options = LoosePiece.options(sheet(orders, articles, sales))
        assertEquals(
            listOf(
                LoosePiece.Option.HasListing::class, LoosePiece.Option.AwaitingShipment::class, LoosePiece.Option.Returned::class,
                LoosePiece.Option.FreeSlot::class, LoosePiece.Option.FreeSlot::class, LoosePiece.Option.MissingSlot::class,
                LoosePiece.Option.NoPurchase::class,
            ),
            options.map { it::class },
        )
        // Les trois premières ne créent rien : fiche déjà là, colis à préparer, retour.
        assertTrue(options.take(3).none { it.createsListing })
        assertEquals(1L, (options[0] as LoosePiece.Option.HasListing).article.id)
        assertEquals(3L, (options[1] as LoosePiece.Option.AwaitingShipment).article.id)
        assertEquals(2L, (options[2] as LoosePiece.Option.Returned).article.id)
        assertEquals(20L, (options[5] as LoosePiece.Option.MissingSlot).lot.itemId)
    }

    @Test
    fun soldModelWithoutFreeLineOffersReturnThenNeverListed() {
        // Cas C : la seule fiche du modèle est vendue et livrée, la ligne d'achat n'a plus de pièce.
        val orders = listOf(order(1, 1_000, item(10, 1, qty = 1)))
        val articles = listOf(article(1, ArticleStatus.SOLD, 10, modelId = 7))
        val s = sheet(orders, articles, listOf(sale(1, 1, ShippingStatus.SHIPPED)))
        val options = LoosePiece.options(s)
        assertEquals(listOf(LoosePiece.Option.Returned::class, LoosePiece.Option.NoPurchase::class), options.map { it::class })
        assertEquals(1L, (options.last() as LoosePiece.Option.NoPurchase).template?.id)
    }

    @Test
    fun cancelledSaleIsNotOfferedAsReturn() {
        val orders = listOf(order(1, 1_000, item(10, 1, qty = 1)))
        val articles = listOf(article(1, ArticleStatus.DRAFT, 10))
        val options = LoosePiece.options(sheet(orders, articles, listOf(sale(1, 1, ShippingStatus.CANCELLED))))
        assertTrue(options.none { it is LoosePiece.Option.Returned })
        assertTrue(options.first() is LoosePiece.Option.HasListing)
    }

    @Test
    fun draftPrefersValidatedModelThenTemplate() {
        val model = ParentModel(7, "Collier lune", "Texte du modèle", "Bijoux", referencePriceCents = 1800)
        val template = article(1, ArticleStatus.SOLD, 10, modelId = 7)
        val fromModel = LoosePiece.draft(model, template, "Nom fournisseur")
        assertEquals(LoosePiece.Draft("Collier lune", "Texte du modèle", "Bijoux", 1800, 7), fromModel)
        val fromTemplate = LoosePiece.draft(null, template, "Nom fournisseur")
        assertEquals(LoosePiece.Draft("Collier lune doré", "Texte de la fiche", "Colliers", 1500, 7), fromTemplate)
        val bare = LoosePiece.draft(null, null, "  Bague soleil  ")
        assertEquals("Bague soleil", bare.title)
        assertEquals(0L, bare.priceCents)
        assertNull(bare.modelId)
    }

    @Test
    fun searchFindsByWordOrLabelCode() {
        val s = sheet(listOf(order(1, 1_000, item(10, 1, qty = 1))), emptyList(), emptyList())
        assertEquals(1, LoosePiece.search(listOf(s), "lune").size)
        assertEquals(1, LoosePiece.search(listOf(s), "nh00000009").size)
        assertTrue(LoosePiece.search(listOf(s), "bracelet").isEmpty())
        assertTrue(LoosePiece.search(listOf(s), "  ").isEmpty())
    }
}

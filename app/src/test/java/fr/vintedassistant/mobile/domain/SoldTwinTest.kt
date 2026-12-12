package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Coffre#18 : une pièce achetée en un exemplaire, vendue et partie, comptée en plus « reçue sans fiche » sous une
 * seconde ligne de la même commande (même bijou, même prix, autre code étiquette). Données inventées.
 */
class SoldTwinTest {

    private fun item(id: Long, name: String, sku: String, qty: Int = 1, price: Long = 250) =
        PurchaseItem(id, 1, name, null, price, qty, price + 40, 0, "https://img.example/$id.jpg", sku)

    private fun order(vararg items: PurchaseItem, received: Boolean = true) =
        PurchaseOrder(1, "Fournisseur", "CMD-TEST", 1_000, 0, 0, 0, items.toList(), received = received)

    private fun article(id: Long, status: ArticleStatus, itemId: Long) =
        Article(id = id, title = "Bracelet perles test", costCents = 290, priceCents = 1200, status = status, createdAt = id, purchaseItemId = itemId)

    private val soldLine = item(10, "Bracelet perles test (Bleu)", "NH00000001")
    private val twinLine = item(11, "Bracelet perles test (Bleu clair)", "NH00000002")

    @Test
    fun pieceOfASoldTwinIsNotCountedAsReadyToList() {
        val stock = StockLedger.build(listOf(order(soldLine, twinLine)), listOf(article(1, ArticleStatus.SOLD, 10)))
        val twin = stock.products.single { p -> p.lots.any { it.itemId == 11L } }
        assertEquals(0, twin.notListed)
        assertEquals(1, twin.toCheck)
        assertNull(twin.nextLot)
        assertEquals(10L, twin.lots.single().soldTwinId)
        assertTrue(StockWhere.freeLots(twin).isEmpty())
        assertEquals(0, stock.notListed)
        assertEquals(0L, stock.notListedValueCents)
        assertEquals(1, stock.toCheck)
        // Aucune fiche proposée pour cette pièce, ni à l'unité ni d'un coup.
        assertTrue(ExpressListing.plan(stock).isEmpty())
    }

    @Test
    fun registerAsksToCheckTheTwinAndKeepsTheBalance() {
        val stock = StockLedger.build(listOf(order(soldLine, twinLine)), listOf(article(1, ArticleStatus.SOLD, 10)))
        val sheets = StockRegister.build(stock, emptyList())
        val sold = sheets.single { s -> s.product.lots.any { it.itemId == 10L } }
        assertTrue(sold.issues.none { it.kind == StockRegister.IssueKind.SOLD_TWIN })
        val twin = sheets.single { s -> s.product.lots.any { it.itemId == 11L } }
        val issue = twin.issues.single { it.kind == StockRegister.IssueKind.SOLD_TWIN }
        assertEquals(11L, issue.itemId)
        assertTrue(issue.text, issue.text.contains("NH00000001"))
        assertTrue(twin.balanced)
    }

    @Test
    fun ordinaryStockIsUnchanged() {
        // Ligne jumelle encore en vente : rien n'est vendu, la pièce libre reste prête à mettre en vente.
        val online = StockLedger.build(listOf(order(soldLine, twinLine)), listOf(article(1, ArticleStatus.ONLINE, 10)))
        assertEquals(1, online.notListed)
        assertEquals(0, online.toCheck)
        // Prix différent : autre bijou, pas une relecture.
        val other = item(11, "Bracelet perles test (Rouge)", "NH00000002", price = 300)
        assertEquals(1, StockLedger.build(listOf(order(soldLine, other)), listOf(article(1, ArticleStatus.SOLD, 10))).notListed)
        // Ligne vendue pas entièrement rattachée : ses propres pièces libres suffisent à expliquer le stock.
        val two = item(10, "Bracelet perles test (Bleu)", "NH00000001", qty = 2)
        val partial = StockLedger.build(listOf(order(two, twinLine)), listOf(article(1, ArticleStatus.SOLD, 10)))
        assertEquals(2, partial.notListed)
        assertEquals(0, partial.toCheck)
        // La pièce jumelle a déjà une fiche : elle a été vue en main, rien à vérifier.
        val listed = StockLedger.build(
            listOf(order(soldLine, item(11, "Bracelet perles test (Bleu clair)", "NH00000002", qty = 2))),
            listOf(article(1, ArticleStatus.SOLD, 10), article(2, ArticleStatus.ONLINE, 11)),
        )
        assertEquals(1, listed.notListed)
        assertEquals(0, listed.toCheck)
    }
}

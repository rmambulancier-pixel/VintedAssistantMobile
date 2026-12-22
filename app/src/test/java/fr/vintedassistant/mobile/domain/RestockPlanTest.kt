package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Réassort par référence (1.76.2). Cas inspiré du collier tennis 46 cm : même code dans plusieurs commandes. */
class RestockPlanTest {
    private val tennis46 = "Collier chaîne de tennis argent (4mm Argent | 18 pouces (46 cm))"
    private val tennis41 = "Collier chaîne de tennis argent (4mm Argent | 16 pouces (41 cm))"

    private fun item(id: Long, orderId: Long, name: String, qty: Int, landed: Long, sku: String) =
        PurchaseItem(id, orderId, name, null, landed - 10, qty, landed, 0, "https://img/tennis.jpg", sku)

    private fun order(id: Long, at: Long, vararg items: PurchaseItem, received: Boolean = true) =
        PurchaseOrder(id, "Nihaojewelry", "REF$id", at, 0, 0, 0, items.toList()).copy(received = received)

    private fun art(id: Long, itemId: Long?, title: String = "Collier tennis 45 cm rivière", status: ArticleStatus = ArticleStatus.SOLD) =
        Article(id = id, title = title, costCents = 81, priceCents = 1000, status = status, createdAt = id, purchaseItemId = itemId)

    private val nov = order(1, 1_000, item(10, 1, tennis46, 2, 81, "NH53575025"))
    private val dec = order(2, 2_000, item(20, 2, tennis46, 12, 96, "NH53575025"))
    private val short = order(3, 500, item(30, 3, tennis41, 1, 42, "NH53575024"))

    @Test
    fun fichesSansPieceRattacheesALaNouvelleCommandeDansLOrdre() {
        val arts = listOf(art(1, 10), art(2, 10), art(3, null), art(4, null, status = ArticleStatus.ONLINE), art(5, 30, "Collier tennis 40 cm"))
        val moves = RestockPlan.plan(StockLedger.build(listOf(nov, dec, short), arts), orderId = 2)
        assertEquals(listOf(3L, 4L), moves.map { it.article.id })
        assertTrue(moves.all { it.lot.itemId == 20L })
    }

    @Test
    fun ficheEnTropSurUnLotEpuiseDeplacee() {
        val arts = listOf(art(1, 10), art(2, 10), art(3, 10))
        val moves = RestockPlan.plan(StockLedger.build(listOf(nov, dec), arts))
        assertEquals(listOf(3L), moves.map { it.article.id })
        assertEquals(10L, moves.single().fromItemId)
        assertEquals(20L, moves.single().lot.itemId)
    }

    @Test
    fun lotLePlusAncienDAbord() {
        val arts = listOf(art(1, 10), art(3, null))
        val moves = RestockPlan.plan(StockLedger.build(listOf(nov, dec), arts))
        assertEquals(10L, moves.single().lot.itemId)
    }

    @Test
    fun autreLongueurNiTitreInconnuJamaisRattaches() {
        val arts = listOf(art(1, 10), art(2, 10), art(5, 30, "Collier tennis 40 cm"), art(6, null, "Collier tennis 40 cm"), art(7, null, "Bague"))
        val stock = StockLedger.build(listOf(nov, dec, short), arts)
        val moves = RestockPlan.plan(stock)
        // La fiche 40 cm sans pièce vise le lot 41 cm, épuisé : rien ; la bague : aucun bijou reconnu.
        assertTrue(moves.isEmpty())
        assertNull(RestockPlan.productForTitle(stock, "Bague"))
    }

    @Test
    fun commandePasEncoreRecueNeDonneRien() {
        val arts = listOf(art(1, 10), art(2, 10), art(3, null))
        val moves = RestockPlan.plan(StockLedger.build(listOf(nov, dec.copy(received = false)), arts))
        assertTrue(moves.isEmpty())
    }

    @Test
    fun titreAmbiguEntreDeuxBijouxIgnore() {
        val arts = listOf(art(1, 10, "Collier tennis"), art(5, 30, "Collier tennis"), art(6, null, "Collier tennis"))
        assertNull(RestockPlan.productForTitle(StockLedger.build(listOf(nov, dec, short), arts), "Collier tennis"))
    }

    /** État relevé le 21 déc. (chiffres réels, titres raccourcis) : fiche du 7 nov. sur la commande du 4 déc. */
    @Test
    fun ficheCreeeAvantSaCommandeRevientAuLotAnterieurLibre() {
        val day = 86_400_000L
        val aug = order(1, 230 * day, item(358, 1, tennis46, 1, 40, "NH53575025"))
        val oct = order(2, 286 * day, item(306, 2, tennis46, 5, 71, "NH53575025"))
        val nov = order(3, 314 * day, item(347, 3, tennis46, 12, 81, "NH53575025"))
        val dec = order(4, 338 * day, item(374, 4, tennis46, 12, 96, "NH53575025"))
        val arts = listOf(art(33, 358)) + listOf(1L, 13, 41, 42, 75).map { art(it, 306) } +
            (77L..87L).map { art(it, 347) } + listOf(art(30, 374).copy(createdAt = 311 * day))
        val fixed = arts.map { if (it.id in 77L..87L) it.copy(createdAt = 328 * day) else if (it.id != 30L) it.copy(createdAt = 300 * day) else it }
        val stock = StockLedger.build(listOf(aug, oct, nov, dec), fixed)
        val moves = RestockPlan.plan(stock, orderId = 4)
        assertEquals(listOf(30L), moves.map { it.article.id })
        assertEquals(347L, moves.single().lot.itemId)
        assertEquals(RestockPlan.Reason.BEFORE_ORDER, moves.single().reason)
        // Bilan : 30 pièces en 4 commandes, 18 fiches, 12 en réserve dont 11 de la commande de décembre.
        val k = RestockPlan.summaries(stock, 4).single()
        assertEquals(listOf(4, 30, 18, 12, 11), listOf(k.orders, k.bought, k.fiches, k.reserve, k.reserveHere))
    }

    @Test
    fun ficheBienPlaceeNeBougePas() {
        val arts = listOf(art(1, 10), art(2, 20).copy(createdAt = 3_000))
        assertTrue(RestockPlan.plan(StockLedger.build(listOf(nov, dec), arts)).isEmpty())
    }
}

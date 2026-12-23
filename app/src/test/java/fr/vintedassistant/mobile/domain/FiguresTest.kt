package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Contrôle des chiffres, colis en route, mentions et origine des pochettes. Données inventées. */
class FiguresTest {
    private val item = PurchaseItem(1, 1, "Bague test", null, 80, 4, 100, 3, missing = 1)
    private val order = PurchaseOrder(1, "Fournisseur", "T1", 0, 320, 80, 0, listOf(item))
    private fun article(id: Long, status: ArticleStatus) =
        Article(id = id, title = "Bague test", costCents = 100, priceCents = 1_000, status = status, createdAt = 0, purchaseItemId = 1)
    private fun sale(id: Long, article: Long, status: ShippingStatus = ShippingStatus.DELIVERED, platform: String = "Vinted", paid: Long? = null, price: Long = 1_333) =
        Sale(id, article, "Bague test", "", price, 100, 0, DAY_MS, null, shippingStatus = status, platform = platform, payoutReceivedAt = paid)
    private val articles = listOf(article(1, ArticleStatus.SOLD), article(2, ArticleStatus.SOLD), article(3, ArticleStatus.ONLINE))
    private val params = NetMargin.Params(acre = true, taxRateBp = 170)

    @Test fun `accueil, Ventes et audit au meme centime`() {
        val sales = listOf(sale(1, 1), sale(2, 2, ShippingStatus.SHIPPED, price = 777))
        val s = Figures.compute(articles, sales, emptyList(), listOf(order), emptyList(), params, 40 * DAY_MS)
        assertEquals(emptyList<Figures.Mismatch>(), s.mismatches)
        // Une pièce en ligne à 10,00 € ; la pièce manquante n'y est pas : 10,00 − 1,00 − 1,10.
        assertEquals(790L, s.upcomingCents)
    }

    @Test fun `ecart sur l'argent bloquant, sur les pieces signale`() {
        val sales = listOf(sale(1, 1), sale(2, 2))
        val s = Figures.compute(articles, sales, emptyList(), listOf(order), emptyList(), params, 40 * DAY_MS)
        val rate = params.effectiveContributionBp + params.effectiveTaxBp
        val stats = computeDashboard(articles, sales, DashboardSettings(rate, 21, 10), 40 * DAY_MS)
        val board = StockBoard.build(StockLedger.build(listOf(order), articles), sales)
        val wrong = Figures.check(stats.copy(totalNetCents = stats.totalNetCents + 1), board.copy(shipping = 9), sales, s.audit, emptyList(), params)
        assertEquals(listOf("Bénéfice après charges" to true, "Colis en route" to false), wrong.map { it.label to it.blocking })
    }

    @Test fun `en route, un colis Vinted deja paye est arrive, pas un colis eBay`() {
        assertTrue(sale(1, 1, ShippingStatus.SHIPPED).onTheWay)
        assertFalse(sale(1, 1, ShippingStatus.SHIPPED, paid = 5).onTheWay)
        assertTrue(sale(1, 1, ShippingStatus.SHIPPED, "eBay", paid = 5).onTheWay)
    }

    @Test fun `mentions a verifier`() {
        fun terms(t: String) = WordingCheck.hits(t).map { it.term }
        assertEquals(listOf("Plaqué Or", "14K"), terms("Bracelet croix Plaqué Or 14K ajustable"))
        assertEquals(listOf("émeraude"), terms("Pierre vert émeraude"))
        assertTrue(terms("Pierre imitation émeraude, coloris argent").isEmpty())
        assertTrue(terms("Collier acier inoxydable doré 50 cm, port offert").isEmpty())
        assertTrue(terms("Garanti hypoallergénique").isNotEmpty())
        assertTrue(terms("Convient aux peaux sensibles").isNotEmpty())
        // Mention niée : rien à signaler, sauf si elle est affirmée ailleurs dans le texte.
        assertTrue(terms("Non résistant à l'eau. Ce n'est pas de l'argent massif, ni du plaqué or.").isEmpty())
        assertEquals(1, terms("Non résistant à l'eau. Le fermoir résiste à l'eau.").size)
        assertEquals(2, terms("Ne ternit pas et résiste à l'eau").size)
        val a = article(1, ArticleStatus.ONLINE).copy(title = "Bague plaqué or")
        assertTrue(WordingCheck.open(a, setOf(WordingCheck.key(a))).isEmpty())
        // Texte modifié : contrôlé de nouveau.
        assertTrue(WordingCheck.open(a.copy(description = "Neuve"), setOf(WordingCheck.key(a))).isNotEmpty())
    }

    @Test fun `pochette offerte a zero, achetee a son prix`() {
        fun lot(id: Long, at: Long, amount: Long) = Supply(id, at, "Pochette", SupplyKind.PACKAGING, "", 2, amount, perParcel = true)
        val offered = listOf(lot(1, 0, 0))
        assertEquals(0L, Supplies.packagingCents(offered, emptyList(), "Vinted"))
        assertTrue(Supplies.origin(offered, emptyList(), "Vinted").contains("offerte"))
        val both = offered + lot(2, 10, 20)
        assertEquals(0L, Supplies.packagingCents(both, emptyList(), "Vinted"))
        // Les deux pochettes offertes parties : la suivante est achetée.
        assertEquals(10L, Supplies.packagingCents(both, listOf(sale(1, 1), sale(2, 2)), "Vinted"))
    }

    @Test fun `anciennete minimale de sept jours`() = assertEquals(7, RepublishPlanner.MIN_AGE_DAYS)
}

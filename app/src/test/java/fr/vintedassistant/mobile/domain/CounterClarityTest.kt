package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** Ce que comptent les cases et les totaux des écrans. Données inventées. */
class CounterClarityTest {
    private val zone = ZoneId.of("Europe/Paris")
    private val now = LocalDate.of(2026, 6, 20).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
    private fun ago(days: Int) = now - days * DAY_MS
    private fun online(id: Long, days: Int) = Article(id, "Bague $id", 100, 900, ArticleStatus.ONLINE, 0, firstPublishedAt = ago(days))
    private fun plan(articles: List<Article>, done: Int = 0, cap: Int = 10, advise: ((Article) -> ListingHygiene.Advice)? = null) =
        RepublishPlanner.plan(articles, List(done) { now }, RepublishSettings(7, cap), now, zone, advise = advise)

    @Test fun `annonces trop recentes, raison et date de la prochaine`() {
        val p = plan(listOf(online(1, 5), online(2, 1), online(3, 6)), done = 1)
        assertEquals(3, p.waiting)
        val text = p.emptyReason(7, zone)
        assertTrue(text, "3 annonces Vinted en ligne depuis moins de 7 jours" in text && "dimanche 21 juin" in text && "Plafond" !in text)
    }

    @Test fun `au-dela du plafond, les annonces repoussees sont dites`() {
        val p = plan(listOf(online(1, 20), online(2, 15)), done = 2, cap = 2)
        assertEquals(0 to 2, p.today.size to p.beyondCap)
        assertTrue(p.emptyReason(7, zone).let { "Plafond du jour atteint" in it && "2 annonces Vinted à republier un autre jour" in it })
    }

    @Test fun `attente apres mise a jour comptee a part, et aucune annonce`() {
        val until = now + 3 * DAY_MS
        val p = plan(listOf(online(1, 20)), advise = { ListingHygiene.Advice(it, ListingHygiene.Route.WAIT, until = until) })
        assertEquals(listOf(1, 1), listOf(p.waiting, p.afterUpdate))
        assertEquals(until, p.nextAt)
        assertFalse("moins de" in p.emptyReason(7, zone))
        assertTrue("Aucune annonce Vinted en ligne" in plan(emptyList()).emptyReason(7, zone))
        val real = ListingHygiene.advise(online(1, 20), emptyMap(), listOf(ListingEvent(1, ListingEvent.Kind.UPDATED, ago(2))), 7, 60, 10, now)
        assertEquals(ListingHygiene.Route.WAIT to ago(2) + 7 * DAY_MS, real.route to real.until)
    }

    @Test fun `toutes les annonces en ligne tombent dans une case et une seule`() {
        val routes = ListingHygiene.Route.entries
        val articles = (1L..12L).map { online(it, if (it % 4 == 0L) 2 else 20) }
        val p = plan(articles, done = 1, cap = 3, advise = { ListingHygiene.Advice(it, routes[(it.id % 3).toInt()]) })
        assertEquals(articles.size, p.today.size + p.beyondCap + p.updates.size + p.waiting)
    }

    private fun sale(id: Long, day: Int, pack: Long, platform: String = "Vinted", fees: Long = 0, cost: Long = 100) =
        Sale(id, id, "Bague", "", 1_000, cost, fees, ago(day), null, platform = platform, packagingCents = pack)

    @Test fun `pochettes offertes avant le premier emballage paye, zero est le vrai cout`() {
        val sales = listOf(sale(1, 40, 0), sale(2, 35, 0), sale(3, 20, 9), sale(4, 10, 0), sale(5, 5, 9, platform = "eBay"))
        assertEquals(listOf("2 vente(s) sur 5 (emballage (0 € noté) 1, étiquette eBay 1)"), MarginFacts.gaps(sales))
        // Le mois seul : la date du premier emballage payé vient de toutes les ventes.
        assertTrue(MarginFacts.gaps(sales.take(2), sales).isEmpty())
        assertEquals("aucun emballage noté : rien n'est supposé gratuit", 1, MarginFacts.gaps(sales.take(2)).size)
        assertTrue(NetMarginAlerts.subjects(sales, emptyList(), NetMargin.Params()).map { it.estimated } == listOf(false, false, false, true, true))
    }

    @Test fun `argent recu ce mois, ventes conclues plus tot`() {
        val month = YearMonth.of(2026, 6)
        fun s(id: Long, sold: LocalDate?) = FundsTracking.FundsSale(id, "Vinted", 900, 1_000, sold)
        val all = listOf(s(1, LocalDate.of(2026, 5, 30)), s(2, LocalDate.of(2026, 6, 2)), s(3, null), s(4, LocalDate.of(2026, 5, 1)))
        assertEquals(2, FundsTracking.soldBefore(all, listOf(1, 2, 3), month))
    }

    @Test fun `stock, en main egale en vente plus a mettre en vente, les jamais recues a part`() {
        fun a(id: Long, s: ArticleStatus) = Article(id, "Bague $id", 100, 900, s, 0)
        val board = StockBoard.build(StockOverview(emptyList(), listOf(a(1, ArticleStatus.ONLINE), a(2, ArticleStatus.ONLINE), a(3, ArticleStatus.DRAFT)), ), emptyList())
        assertEquals(board.inHand, board.online + board.toPutOnline)
        assertEquals(board.inHand, board.copy(neverReceived = 5).inHand)
    }

    @Test fun `une piece sur deux plateformes, les cases ne s'additionnent pas`() {
        fun a(id: Long) = Article(id, "Bague $id", 100, 900, ArticleStatus.ONLINE, 0)
        fun l(id: Long, article: Long, p: String) = PlatformListing(id, article, p, "https://x/$id", 900, 1, null)
        val articles = listOf(a(1), a(2))
        assertNull(PlatformTally.overlap(PlatformTally.of(articles, listOf(l(1, 1, "Vinted"), l(2, 2, "eBay")))))
        assertTrue(PlatformTally.overlap(PlatformTally.of(articles, listOf(l(1, 1, "Vinted"), l(2, 1, "eBay"), l(3, 2, "eBay"))))!!.startsWith("1 pièce est"))
    }

    @Test fun `pilote ebay, port facture et etiquette vide, la raison est dite`() {
        val p = NetMargin.Params(floorBp = 5_000)
        val why = EbayAutopilot.paused(EbayShipping(0, 350, 0), p)!!
        assertTrue(why, "étiquette" in why && "3,50" in why && "recette" in why)
        assertNull(EbayAutopilot.paused(EbayShipping(0, 350, 300), p))
        assertNull("livraison offerte : le coût d'envoi est déjà connu", EbayAutopilot.paused(EbayShipping(300, 350, 0), p))
        assertTrue("plancher" in EbayAutopilot.paused(EbayShipping(0, 350, 300), NetMargin.Params())!!)
    }

    @Test fun `reglages, taux et montants affiches, seuil DAC7 aux ventes`() {
        val s = fr.vintedassistant.mobile.data.AppSettings(netFloorBp = 5_000, netTargetBp = 5_500)
        assertEquals("12,40 %", Finance.formatRate(s.netMargin.effectiveContributionBp).replace('\u00A0', ' '))
        assertEquals("9,30 %", Finance.formatRate(s.copy(netAcre = true).netMargin.effectiveContributionBp).replace('\u00A0', ' '))
        assertEquals("0,09", Money.formatPlain(s.packagingDefaultCents))
        assertEquals("3,50", Money.formatPlain(s.ebayChargedCents))
        assertEquals(0L, OfferTerms(s.netMargin, 10, 0, 500, 9).shippingOn("Vinted"))
        fun year(n: Int) = Fiscal.year((1L..n).map { sale(it, 1, 9) } + sale(99, 1, 9, platform = "eBay"), 2026)
        assertFalse(year(29).reached)
        assertTrue(year(30).let { it.reached && it.sales == 30 && "atteint" in Fiscal.text(it) })
    }
}

package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import kotlin.random.Random

class FavoriteOfferTest {
    private val none = NetMargin.Params(contributionRateBp = 0, taxRateBp = 0)
    private fun costs(buy: Long = 200, pack: Long = 30, ship: Long = 0, fee: Int = 0, min: Int = 0, p: NetMargin.Params = none) = OfferGuard.Costs(buy, pack, ship, fee, min, p)

    @Test fun `plancher sans charges, calcul a la main`() {
        assertEquals(230L, OfferGuard.floor(costs()))
        // 230 / (1 - 0,50) = 460.
        assertEquals(460L, OfferGuard.floor(costs(min = 5_000)))
        // (200 + 30 + 120) / (1 - 0,10 - 0,40) = 700.
        assertEquals(700L, OfferGuard.floor(costs(ship = 120, fee = 1_000, min = 4_000)))
    }

    @Test fun `le plancher est le plus petit prix permis, au centime`() {
        val random = Random(7)
        repeat(3_000) {
            val c = costs(
                random.nextLong(1, 5_000), random.nextLong(0, 200), random.nextLong(0, 600), random.nextInt(0, 2_000), random.nextInt(0, 6_500),
                NetMargin.Params(contributionRateBp = random.nextInt(0, 2_500), taxRateBp = random.nextInt(0, 300)),
            )
            val f = OfferGuard.floor(c) ?: return@repeat
            assertTrue("$c $f", OfferGuard.allowed(f, c))
            (1L..60L).forEach { d -> if (f - d > 0) assertFalse("$c $f -$d", OfferGuard.allowed(f - d, c)) }
        }
    }

    @Test fun `aucun plancher si les charges prennent tout`() {
        assertNull(OfferGuard.floor(costs(fee = 3_000, min = 7_000)))
        assertNotNull(OfferGuard.decide(1_000, 900, null, costs(fee = 3_000, min = 7_000)).blocked)
    }

    @Test fun `offre au-dessus du plancher gardee, en dessous ramenee au plancher`() {
        val c = costs(min = 5_000) // plancher 4,60 €
        assertEquals(OfferGuard.Result(720, 460, false, null), OfferGuard.decide(800, 720, null, c))
        val capped = OfferGuard.decide(800, 300, null, c)
        assertEquals(500L, capped.amountCents)
        assertTrue(capped.capped)
        assertTrue(OfferGuard.allowed(capped.amountCents, c))
    }

    @Test fun `le prix plancher de la fiche compte aussi`() {
        assertEquals(650L, OfferGuard.decide(800, 500, 640, costs()).amountCents)
    }

    @Test fun `bloquee si le plancher ne laisse aucune remise, ou si le cout est inconnu`() {
        val r = OfferGuard.decide(450, 400, null, costs(min = 5_000))
        assertEquals(0L, r.amountCents)
        assertNotNull(r.blocked)
        assertNotNull(OfferGuard.decide(800, 700, null, costs(buy = 0)).blocked)
        assertNotNull(OfferGuard.decide(800, 800, null, costs()).blocked)
    }

    @Test fun `aucune offre proposee ne passe jamais sous le minimum`() {
        val random = Random(11)
        repeat(3_000) {
            val c = costs(random.nextLong(1, 2_000), 30, random.nextLong(0, 400), random.nextInt(0, 1_500), random.nextInt(0, 6_000), NetMargin.Params(contributionRateBp = 1_230, taxRateBp = 100))
            val listed = random.nextLong(100, 6_000)
            val r = OfferGuard.decide(listed, random.nextLong(1, 6_000), null, c)
            if (r.blocked == null) assertTrue("$c $listed $r", OfferGuard.allowed(r.amountCents, c) && r.amountCents in r.floorCents!! until listed)
        }
    }

    @Test fun `minimum de la fiche avant le reglage general`() {
        val terms = OfferTerms(none.copy(floorBp = 5_000), 10, 0, 0, 30)
        val a = Article(1, "Bague", 200, 800, ArticleStatus.ONLINE, 0)
        assertEquals(460L, terms.evaluate(a).floorCents)
        assertEquals(230L, terms.evaluate(a.copy(minNetBp = 0)).floorCents)
        assertEquals(700L, terms.evaluate(a).amountCents)
    }

    @Test fun `plancher general vide, offre bloquee sauf minimum propre a la fiche`() {
        val terms = OfferTerms(none, 10, 0, 0, 30)
        val a = Article(1, "Bague", 200, 800, ArticleStatus.ONLINE, 0)
        assertTrue(terms.evaluate(a).blocked!!.contains("non réglé"))
        assertNull(terms.evaluate(a.copy(minNetBp = 1_000)).blocked)
    }

    @Test fun `port vendeur jamais compte sur Vinted, compte ailleurs`() {
        val terms = OfferTerms(none.copy(floorBp = 5_000), 10, 0, 120, 30)
        val a = Article(1, "Bague", 200, 1_500, ArticleStatus.ONLINE, 0)
        assertEquals(460L, terms.evaluate(a, platform = "Vinted").floorCents)
        assertEquals(700L, terms.evaluate(a, platform = "Leboncoin").floorCents)
    }

    @Test fun `favori rattache a la fiche en ligne, jamais a un autre bijou`() {
        fun a(id: Long, title: String, s: ArticleStatus) = Article(id, title, 100, 800, s, 0)
        val sold = a(1, "Bague serpent dorée", ArticleStatus.SOLD)
        val online = a(2, "Bague serpent dorée", ArticleStatus.ONLINE)
        val text = "lea a ajouté Bague serpent dorée à ses favoris"
        assertEquals(2L, Favorites.onlineArticle(text, sold, listOf(sold, online))!!.id)
        assertEquals(2L, Favorites.onlineArticle(text, null, listOf(sold, online))!!.id)
        assertNull(Favorites.onlineArticle(text, sold, listOf(sold)))
        // Titre plus court contenu dans celui de la fiche vendue : autre bijou.
        val longer = a(3, "Bague serpent dorée réglable", ArticleStatus.SOLD)
        assertNull(Favorites.onlineArticle("lea a ajouté Bague serpent dorée réglable à ses favoris", longer, listOf(longer, online)))
    }

    @Test fun `pseudo lu, ou vide au moindre doute`() {
        assertEquals("lea", Favorites.buyer("Vinted", "lea a ajouté Robe à ses favoris"))
        assertEquals("test_user12", Favorites.buyer("test_user12", "Ton article Robe est dans ses favoris"))
        assertEquals("", Favorites.buyer("Vinted", "Quelqu'un a ajouté ton article à ses favoris"))
        assertEquals("", Favorites.buyer("Nouveau favori !", "Ton article a été ajouté en favori"))
    }

    @Test fun `meme acheteur et meme article, une seule offre`() {
        val old = FavoriteOffer(1, 5, "Lea", "Vinted", 100 * DAY_MS, FavoriteOffer.Status.SKIPPED, 800, 700, 400, false, "", null, null)
        assertTrue(Favorites.isDuplicate(listOf(old), " lea ", 5, 101 * DAY_MS))
        assertFalse(Favorites.isDuplicate(listOf(old), "lea", 6, 101 * DAY_MS))
        assertFalse(Favorites.isDuplicate(listOf(old), "tom", 5, 101 * DAY_MS))
        assertFalse(Favorites.isDuplicate(listOf(old), "lea", 5, 115 * DAY_MS))
    }

    @Test fun `la file respecte les plages, l'ecart et le plafond du jour`() {
        val config = HumanScheduler.Config()
        val start = Instant.parse("2026-12-27T10:00:00Z").toEpochMilli()
        val random = Random(3)
        val planned = mutableListOf<Long>()
        val state = HumanScheduler.State(HumanScheduler.Action.OFFER, dayKey = "")
        repeat(70) { planned += HumanScheduler.nextSlot(config, state, planned, start, random) }
        assertTrue(planned.all { HumanScheduler.inWindow(config, it) })
        planned.zipWithNext().forEach { (a, b) -> assertTrue("${b - a}", b - a >= 20_000) }
        val cap = config.dailyCap.getValue(HumanScheduler.Action.OFFER)
        val perDay = planned.groupingBy { Instant.ofEpochMilli(it).atZone(config.zone).toLocalDate() }.eachCount()
        assertTrue("$perDay", perDay.values.all { it <= cap } && perDay.size >= 3)
    }
}

package fr.vintedassistant.mobile.domain

import fr.vintedassistant.mobile.domain.NetMargin.Level
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Exemples inventés uniquement (Coffre#25). */
class NetMarginAlertsTest {
    /** Seuils d'exemple, sans rapport avec les réglages réels. */
    private val params = NetMargin.Params(floorBp = 5_500, targetBp = 5_700)

    /** Vente de 10 € : frais 1,30 €, emballage 0,20 €, cotisations 1,24 € ; le coût fixe le niveau. */
    private fun sale(id: Long, costCents: Long, status: ShippingStatus = ShippingStatus.TO_SHIP) =
        Sale(id, articleId = 100 + id, title = "Bague test $id", category = "", salePriceCents = 1_000, costCents = costCents,
            feesCents = 130, soldAt = 0, listedAt = null, packagingCents = 20, shippingStatus = status)

    private fun article(id: Long, costCents: Long, priceCents: Long = 1_000, status: ArticleStatus = ArticleStatus.ONLINE) =
        Article(id, "Collier test $id", costCents, priceCents, status, 0)

    // Niveaux de la vente : coût 1,50 € donne 57,6 % (vert), 1,70 € 55,6 % (orange), 2,00 € 52,6 % (rouge).
    private val green = 150L
    private val orange = 170L
    private val red = 200L

    private fun plan(sales: List<Sale> = emptyList(), articles: List<Article> = emptyList(), memory: Map<String, Level> = emptyMap()) =
        NetMarginAlerts.plan(NetMarginAlerts.subjects(sales, articles, params), memory)

    @Test fun `vente orange et vente rouge notifiees, verte sans notification`() {
        val p = plan(listOf(sale(1, green), sale(2, orange), sale(3, red)))
        assertEquals(listOf("vente:3", "vente:2"), p.single.map { it.alert.key })
        assertTrue(p.grouped.isEmpty())
        assertEquals(mapOf("vente:2" to Level.ORANGE, "vente:3" to Level.RED), p.memory)
        val redAlert = p.single.first().alert
        assertEquals("Bénéfice net sous le plancher : 52,6 %", redAlert.title)
        assertTrue(redAlert.text, redAlert.text.contains("Vente « Bague test 3 »"))
        assertTrue(redAlert.text, redAlert.text.contains("plancher de 55,0 % franchi"))
        val orangeAlert = p.single.last().alert
        assertEquals("Bénéfice net sous la cible : 55,6 %", orangeAlert.title)
        assertTrue(orangeAlert.text, orangeAlert.text.contains("entre 55,0 % et 57,0 %"))
    }

    @Test fun `vente verte seule, aucune alerte ni memoire`() {
        val p = plan(listOf(sale(1, green)))
        assertTrue(p.all.isEmpty())
        assertTrue(p.memory.isEmpty())
    }

    @Test fun `anti-doublon, meme niveau sans nouvelle alerte, aggravation alerte`() {
        val first = plan(listOf(sale(2, orange)))
        assertEquals(1, first.single.size)
        val again = plan(listOf(sale(2, orange)), memory = first.memory)
        assertTrue(again.all.isEmpty())
        assertEquals(first.memory, again.memory)
        // Recalcul ou correction qui fait passer sous le plancher : nouvelle alerte.
        val worse = plan(listOf(sale(2, red)), memory = again.memory)
        assertEquals(Level.RED, worse.single.single().alert.level)
        // Retour au vert : souvenir effacé, puis nouvelle dégradation alertée de nouveau.
        val back = plan(listOf(sale(2, green)), memory = worse.memory)
        assertTrue(back.all.isEmpty())
        assertTrue(back.memory.isEmpty())
        assertEquals(1, plan(listOf(sale(2, orange)), memory = back.memory).single.size)
    }

    @Test fun `vente annulee et fiche vendue ou retiree ignorees, souvenir oublie`() {
        val p = plan(
            listOf(sale(1, red, ShippingStatus.CANCELLED)),
            listOf(article(5, 450, status = ArticleStatus.SOLD), article(6, 450, status = ArticleStatus.WITHDRAWN), article(7, 450, priceCents = 0)),
            memory = mapOf("vente:1" to Level.RED, "fiche:5" to Level.ORANGE),
        )
        assertTrue(p.all.isEmpty())
        assertTrue(p.memory.isEmpty())
    }

    @Test fun `fiche en vente a son prix, estimation sans frais vendeur`() {
        // 10 € affichés, coût 3,00 € : 10 − 3,00 − 1,24 = 5,76 €, 57,6 %, vert.
        assertEquals(Level.GREEN, NetMarginAlerts.ofArticle(article(1, 300), params).level)
        // Coût 3,20 € : 55,6 %, orange ; brouillon et réservé surveillés aussi.
        val p = plan(articles = listOf(article(2, 320), article(3, 320, status = ArticleStatus.DRAFT), article(4, 300)))
        assertEquals(listOf("fiche:2", "fiche:3"), p.single.map { it.alert.key })
        assertEquals(2L, p.single.first().subject.articleId)
        assertTrue(p.single.first().alert.text.contains("Fiche « Collier test 2 »"))
    }

    @Test fun `baisse de prix d'une fiche, offre acceptee, alerte`() {
        val before = plan(articles = listOf(article(1, 300)))
        assertTrue(before.all.isEmpty())
        val after = plan(articles = listOf(article(1, 300, priceCents = 900)), memory = before.memory)
        assertEquals(Level.RED, after.single.single().alert.level)
    }

    @Test fun `ACRE recalcul, l'orange redevient vert`() {
        val subjects = NetMarginAlerts.subjects(listOf(sale(2, orange)), emptyList(), params.copy(acre = true))
        // 10 − 1,70 − 1,30 − 0,20 − 0,93 = 5,87 € : 58,7 %, vert.
        assertEquals(5_870, subjects.single().breakdown.percentBp)
        assertTrue(NetMarginAlerts.plan(subjects, mapOf("vente:2" to Level.ORANGE)).memory.isEmpty())
    }

    @Test fun `au-dela de trois alertes, une notification groupee sans en perdre`() {
        val sales = (1L..4L).map { sale(it, orange) } + sale(9, red)
        val p = plan(sales)
        assertTrue(p.single.isEmpty())
        assertEquals(5, p.grouped.size)
        assertEquals("vente:9", p.grouped.first().alert.key)
        assertEquals(5, p.memory.size)
        val (title, text) = NetMarginAlerts.groupedText(p.grouped)
        assertEquals("Bénéfice net : 5 alertes (1 sous le plancher, 4 sous la cible)", title)
        assertTrue(text, text.startsWith("Bague test 9 52,6 %"))
        // Trois alertes : envoyées une par une.
        assertEquals(3, plan(sales.take(3)).single.size)
    }

    @Test fun `memoire encodee puis relue, lignes invalides ignorees`() {
        val m = mapOf("vente:2" to Level.ORANGE, "fiche:7" to Level.RED)
        assertEquals(m, NetMarginAlerts.decode(NetMarginAlerts.encode(m)))
        assertEquals(mapOf("vente:1" to Level.RED), NetMarginAlerts.decode("vente:1=RED\nn'importe quoi\nfiche:3=BLEU\n=RED"))
        assertTrue(NetMarginAlerts.decode(null).isEmpty())
    }
}

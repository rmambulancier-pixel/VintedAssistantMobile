package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkAuditTest {
    private val nom = "Bracelet en acier inoxydable 304 plaqué or 0.03µm avec impression de chaînes, finition brillante pour femme"
    private fun item(id: Long, v: String, sku: String, linked: Int) = PurchaseItem(id, 21, "$nom ($v)", null, 74, 1, 106, linked, sku = sku)
    // Commande du 13 octobre : quatre variantes, une pièce chacune. La 2 (grain de café 14 mm) n'a plus de fiche.
    private val items = listOf(item(304, "6", "NH57549748", 1), item(305, "7", "NH57549749", 1), item(309, "4", "NH57549746", 1), item(310, "2", "NH55451057", 0))
    private val fiche2 = Article(2, "Bracelet Jonc Ouvert Maille Grain de Café Acier Inoxydable 304 Doré", 106, 400, ArticleStatus.SOLD, 1, purchaseItemId = 304)
    private val fiche64 = Article(64, "Bracelet Jonc Ouvert Maillons Géométriques", 106, 850, ArticleStatus.ONLINE, 2, purchaseItemId = 309)
    private val fiche78 = Article(78, "Bracelet Jonc Ouvert Maillons Géométriques", 105, 800, ArticleStatus.SOLD, 3, purchaseItemId = 305)

    @Test
    fun variantsAreSiblings() {
        assertEquals(LinkAudit.baseName("$nom (6)"), LinkAudit.baseName("$nom (2)"))
        assertEquals("2", LinkAudit.variant("$nom (2)"))
        assertEquals("variante 2, NH55451057", LinkAudit.label(items[3]))
        val cases = LinkAudit.cases(listOf(fiche2, fiche64, fiche78), items)
        assertEquals(setOf(2L, 64L, 78L), cases.map { it.articleId }.toSet())
        assertEquals(listOf(304L, 305L, 309L, 310L), cases.first { it.articleId == 2L }.candidates)
    }

    @Test
    fun clearVerdictMovesToTheFreeVariant() {
        val cases = LinkAudit.cases(listOf(fiche2, fiche64, fiche78), items)
        // La variante 4 ressemble aussi (grain de café 12 mm) mais n'a pas de pièce libre ; la 2 si.
        val scores = mapOf(2L to mapOf(304L to 10, 305L to 5, 309L to 80, 310L to 92), 64L to mapOf(309L to 30, 304L to 40))
        val fixes = LinkAudit.fixes(cases, scores, items)
        assertEquals(listOf(LinkAudit.Fix.Move(2, 304, 310, 10, 92)), fixes)
    }

    @Test
    fun doubtfulVerdictsChangeNothing() {
        val cases = LinkAudit.cases(listOf(fiche2), items)
        // Écart trop faible, ou meilleur score pas assez haut.
        assertTrue(LinkAudit.fixes(cases, mapOf(2L to mapOf(304L to 60, 310L to 85)), items).isEmpty())
        assertTrue(LinkAudit.fixes(cases, mapOf(2L to mapOf(304L to 10, 310L to 70)), items).isEmpty())
        // Meilleure ligne sans pièce libre : rien.
        assertTrue(LinkAudit.fixes(cases, mapOf(2L to mapOf(304L to 10, 309L to 95)), items).isEmpty())
        // Pas de score pour la ligne actuelle : rien.
        assertNull(LinkAudit.best(cases.first(), mapOf(310L to 99)))
    }

    @Test
    fun twoFichesOnEachOthersLineAreSwapped() {
        val its = listOf(item(1, "A", "", 1), item(2, "B", "", 1))
        val a = Article(10, "A", 1, 5, ArticleStatus.ONLINE, 1, purchaseItemId = 2)
        val b = Article(11, "B", 1, 5, ArticleStatus.ONLINE, 2, purchaseItemId = 1)
        val cases = LinkAudit.cases(listOf(a, b), its)
        val fixes = LinkAudit.fixes(cases, mapOf(10L to mapOf(2L to 5, 1L to 90), 11L to mapOf(1L to 10, 2L to 88)), its)
        assertEquals(listOf(LinkAudit.Fix.Swap(10, 11, 2, 1)), fixes)
    }

    @Test
    fun scoreIsReadFromTheAnswer() {
        assertEquals(85, LinkAudit.parseScore("85"))
        assertEquals(100, LinkAudit.parseScore("Score: 100."))
        assertEquals(0, LinkAudit.parseScore("0 - different"))
        assertNull(LinkAudit.parseScore("je ne sais pas"))
    }

    @Test fun `premier rattachement seulement si un produit se detache nettement`() {
        assertEquals(2L, LinkAudit.newLink(listOf(1, 2), mapOf(1L to 40, 2L to 90)))
        assertEquals(null, LinkAudit.newLink(listOf(1, 2), mapOf(1L to 80, 2L to 92)))
        assertEquals(null, LinkAudit.newLink(listOf(1, 2), mapOf(2L to 95)))
        assertEquals(null, LinkAudit.newLink(listOf(1), mapOf(1L to 80)))
    }

    @Test fun `candidats du meme type avec une piece libre, un lot par produit`() {
        fun item(id: Long, name: String, linked: Int = 0, sku: String = "") =
            PurchaseItem(id, 1, name, "p$id", 100, 1, 120, linked, sku = sku)
        val fiche = fr.vintedassistant.mobile.domain.Article(id = 1, title = "Bracelet rouge", createdAt = 0, photos = listOf("a"), costCents = 0, priceCents = 500, status = fr.vintedassistant.mobile.domain.ArticleStatus.ONLINE)
        val found = LinkAudit.candidates(
            fiche,
            listOf(item(1, "Red Bracelet", sku = "X"), item(2, "Red Bracelet", sku = "X"), item(3, "Pendant Necklace"), item(4, "Bangle", linked = 1)),
        )
        assertEquals(listOf(1L), found.map { it.id })
        assertEquals(true, LinkAudit.needsCost(fiche))
    }
}

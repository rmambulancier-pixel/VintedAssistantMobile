package fr.vintedassistant.mobile.domain

import fr.vintedassistant.mobile.ai.AiPrompts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Données inventées. */
class TextProposalsTest {
    private val ring = Article(1, "Bague feuille", 60, 900, ArticleStatus.DRAFT, 1, category = "Bagues", condition = "Neuf sans étiquette", color = "Doré",
        size = "réglable, 18 mm", description = "Motif feuille ajouré.\n#bague #dore", keywords = "bijou nature, #femme", material = "acier inoxydable", brand = "Sans marque")
    private fun template(p: TextProposal, id: Long = 1) = ListingTemplate(id, "k", p.title, p.description, id.toInt())
    private fun norm(s: String) = StockLedger.normalize(s)

    @Test fun `plusieurs textes tous differents, tires de la fiche seulement`() {
        val list = TextProposals.local(ring, emptyList())
        assertTrue("${list.size}", list.size >= 3)
        assertEquals(list.size, list.map { norm(it.title) }.toSet().size)
        assertEquals(list.size, list.map { norm(it.description) }.toSet().size)
        list.forEach { p ->
            assertEquals(p.toString(), emptyList<String>(), TextProposals.unsupported(p.title + "\n" + p.description, ring))
            assertEquals(null, ListingRenewal.problem(p.title, p.description))
            assertFalse(p.toString(), "#" in p.title + p.description || "Sans marque" in p.description)
            assertTrue(norm(p.title) != norm(ring.title) && norm(p.description) != norm(ring.description))
        }
        assertTrue(list.any { "acier inoxydable" in it.title })
        assertTrue(list.all { "acier inoxydable" in it.description })
    }

    @Test fun `un texte deja dans la rotation n'est pas repropose`() {
        val first = TextProposals.local(ring, emptyList())
        val again = TextProposals.local(ring, first.mapIndexed { i, p -> template(p, i + 1L) })
        assertTrue(again.none { a -> first.any { norm(it.title) == norm(a.title) || norm(it.description) == norm(a.description) } })
    }

    @Test fun `sans attribut, aucune proposition`() =
        assertEquals(emptyList<TextProposal>(), TextProposals.local(Article(2, "Bague", 0, 0, ArticleStatus.DRAFT, 1), emptyList()))

    @Test fun `type inconnu, pas de type invente`() {
        val list = TextProposals.local(Article(2, "Objet doré", 0, 0, ArticleStatus.DRAFT, 1, material = "laiton", size = "4 cm"), emptyList())
        assertTrue(list.isNotEmpty())
        assertTrue(list.none { "Tu cherches" in it.description })
    }

    @Test fun `chiffres et matieres absents de la fiche sont signales`() {
        assertEquals(listOf("925", "argent"), TextProposals.unsupported("Bague en argent 925, acier inoxydable, 18 mm", ring))
        assertEquals(emptyList<String>(), TextProposals.unsupported("Bague dorée orientale", ring))
        assertEquals(listOf("4,5"), TextProposals.unsupported("Largeur 4,5 mm", ring))
        assertEquals(emptyList<String>(), TextProposals.unsupported("Largeur 4,5 mm", ring.copy(size = "4.5 mm")))
    }

    @Test fun `reponses de l'IA, doublons et vides ecartes`() {
        val shown = listOf(TextProposal("Déjà là", "Texte affiché"))
        val drafts = listOf(
            ListingDraft("BAGUE feuille", "Nouveau", ""), ListingDraft("Titre neuf", "", ""), ListingDraft("deja la", "Autre", ""),
            ListingDraft("Bague dorée feuille", "Jolie bague.", "#x"), ListingDraft("Encore un titre", "jolie bague", ""),
        )
        val out = TextProposals.fromAi(drafts, ring, emptyList(), shown)
        assertEquals(listOf(TextProposal("Bague dorée feuille", "Jolie bague.", byAi = true)), out)
    }

    @Test fun `consigne de l'IA avec matiere, ton et titres a eviter`() {
        val prompt = AiPrompts.variant(ring, AiPrompts.TONES.first(), listOf("Titre connu"))
        listOf("material: acier inoxydable", "Never invent", "Motif feuille", "- Titre connu", AiPrompts.TONES.first()).forEach { assertTrue(it, it in prompt) }
    }

    @Test fun `le bilan compte les exemplaires et ignore les lots vides`() {
        fun piece(id: Long, status: ArticleStatus) = Article(id, "Bague", 0, 900, status, id, purchaseItemId = 7)
        val order = PurchaseOrder(1, "F", "R", 1, 0, 0, 0, listOf(PurchaseItem(7, 1, "Bague (Or)", null, 50, 6, 60, 0, "", "NH1")))
        val stock = StockLedger.build(listOf(order), listOf(piece(1, ArticleStatus.SOLD), piece(2, ArticleStatus.DRAFT), piece(3, ArticleStatus.DRAFT)))
        val key = stock.products.single().key
        fun lot(id: Long, photos: Int, article: Long? = null, ref: String = key) = PhotoLot(id, ref, id.toInt(), List(photos) { "$it" }, article)
        val counts = LibraryCounts.of(key, listOf(template(TextProposal("a", "b")).copy(refKey = key)), listOf(lot(1, 2, 2), lot(2, 1), lot(3, 0), lot(4, 3, ref = "autre")), stock)
        // Six pièces : une vendue, un brouillon déjà servi, un brouillon sans lot, trois en réserve.
        assertEquals(LibraryCounts(toCome = 4, templates = 1, freeLots = 1, emptyLots = 1, usedLots = 1), counts)
        assertEquals(3, counts.withoutLot)
        assertEquals(0, LibraryCounts(1, 0, 3, 0, 0).withoutLot)
    }
}

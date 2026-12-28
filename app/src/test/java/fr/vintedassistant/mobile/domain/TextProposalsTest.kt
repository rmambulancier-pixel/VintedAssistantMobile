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
        assertEquals(TextStructure.entries.toSet(), list.map { it.structure }.toSet())
        assertEquals(list.size, list.map { norm(it.title) }.toSet().size)
        assertEquals(list.size, list.map { norm(it.description) }.toSet().size)
        list.forEach { p ->
            assertEquals(p.toString(), emptyList<String>(), TextProposals.unsupported(p.title + "\n" + p.description, ring))
            assertEquals(null, ListingRenewal.problem(p.title, p.description))
            assertFalse(p.toString(), "#" in p.title + p.description || "Sans marque" in p.description)
            assertTrue(norm(p.title) != norm(ring.title) && norm(p.description) != norm(ring.description))
        }
        assertTrue(list.any { "acier inoxydable" in it.title })
        assertTrue(list.all { norm(it.description).contains("acier inoxydable") })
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
        assertTrue(list.none { "Vous cherchez" in it.description })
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
        val prompt = AiPrompts.variant(ring, TextStructure.SECTIONS, listOf("Titre connu"))
        listOf("material: acier inoxydable", "Never invent", "Motif feuille", "- Titre connu", TextStructure.SECTIONS.hint).forEach { assertTrue(it, it in prompt) }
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

    @Test fun `les structures ont vraiment des formes distinctes`() {
        val shapes = TextProposals.local(ring, emptyList()).associate { it.structure to TextShape.of(it.description) }
        assertEquals(TextShape.Opening.LIST, shapes.getValue(TextStructure.SPECS).opening)
        assertEquals(TextShape.Opening.QUESTION, shapes.getValue(TextStructure.QUESTION).opening)
        assertEquals(TextShape.Opening.HEADING, shapes.getValue(TextStructure.SECTIONS).opening)
        assertEquals(TextShape.Opening.SENTENCE, shapes.getValue(TextStructure.SHORT).opening)
        assertFalse(shapes.getValue(TextStructure.STORY).listed)
        assertEquals(TextShape.Opening.SENTENCE, shapes.getValue(TextStructure.STORY).opening)
    }

    @Test fun `une structure deja dans la rotation passe son tour et se signale`() {
        val list = "Matière : or\nCouleur : bleu\nTexte sans rapport."
        val known = listOf(ListingTemplate(1, "k", "x", list, 0))
        assertFalse(TextStructure.SPECS in TextProposals.local(ring.copy(description = ""), known).map { it.structure })
        assertEquals(1L, TextProposals.sameShape("Poids : 3\nTaille : 4", known)!!.id)
        assertEquals(null, TextProposals.sameShape("Une phrase.", known))
    }

    @Test fun `matiere, dimensions et etat face a la fiche`() {
        fun statuses(text: String, a: Article = ring) = TextProposals.check(text, a).associate { it.label to it.status }
        val ok = AttributeCheck.Status.OK; val missing = AttributeCheck.Status.MISSING; val conflict = AttributeCheck.Status.CONFLICT
        assertEquals(mapOf("Matière" to ok, "Dimensions" to ok, "État" to ok), statuses("Acier inoxydable, réglable, 18 mm, neuf sans étiquette"))
        assertEquals(mapOf("Matière" to conflict, "Dimensions" to conflict, "État" to missing), statuses("Bague en argent, 20 mm"))
        assertEquals(conflict, statuses("Très bon état")["État"])
        assertEquals(conflict, statuses("Bague neuve", ring.copy(condition = "Bon état"))["État"])
        assertTrue(TextProposals.blocks(TextProposals.check("Neuf avec étiquette", ring)))
        assertFalse(TextProposals.blocks(TextProposals.check("Bague en argent", ring)))
        assertEquals(emptyMap<String, Any>(), statuses("Jolie bague", Article(2, "Bague", 0, 0, ArticleStatus.DRAFT, 1)))
        TextProposals.local(ring, emptyList()).forEach { p -> assertTrue(p.toString(), TextProposals.check(p.description, ring).none { it.status == conflict }) }
    }

    @Test fun `peu de titres possibles, toutes les structures restent proposees`() {
        val plain = Article(3, "Bague", 0, 0, ArticleStatus.DRAFT, 1, category = "Bagues", material = "acier")
        val list = TextProposals.local(plain, emptyList())
        assertEquals(TextStructure.entries.size - 1, list.size) // sans description, pas de « Description d'abord »
        assertTrue(list.any { it.title.isEmpty() })
        list.forEach { assertEquals(null, ListingRenewal.problem(it.title, it.description)) }
    }
}

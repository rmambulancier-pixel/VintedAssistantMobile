package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OplaChoicesTest {
    private val base = Article(1, "Bracelet Cordon Rouge Protection Croix", 100, 700, ArticleStatus.ONLINE, 1)

    @Test
    fun categoryPathFollowsTheFiche() {
        assertEquals("Bracelets", OplaChoices.leaf(base))
        assertEquals("Bracelets de cheville", OplaChoices.leaf(base.copy(title = "Chaîne de cheville dorée")))
        assertEquals("Colliers", OplaChoices.leaf(base.copy(title = "Collier tennis zircon")))
        assertEquals("Boucles d'oreilles", OplaChoices.leaf(base.copy(title = "Créoles argentées")))
        assertEquals("Autres bijoux", OplaChoices.leaf(base.copy(title = "Joli bijou")))
        assertEquals("Hommes", OplaChoices.gender(base.copy(category = "Hommes > Accessoires > Bijoux")))
        val cat = OplaChoices.pickers(base).first()
        assertEquals("Catégorie", cat.label)
        assertEquals(listOf("^Femmes$", "^Accessoires$", "^Bijoux$", "^Bracelets$"), cat.levels.map { it.first() })
        assertEquals("^Boucles d'oreilles$", OplaChoices.pickers(base.copy(title = "Boucles d'oreilles")).first().levels[3][0])
        assertEquals("a\\.b\\(c\\)", OplaChoices.jsEscape("a.b(c)"))
    }

    @Test
    fun conditionTriesTheFicheFirst() {
        val etat = OplaChoices.pickers(base.copy(condition = "Neuf avec étiquette")).first { it.label == "État" }
        assertEquals("^neuf avec [ée]tiquette", etat.levels[0][0])
        assertTrue(Regex(etat.levels[0][0], RegexOption.IGNORE_CASE).containsMatchIn("Neuf avec étiquette Jamais porté"))
        assertTrue(OplaChoices.pickers(base).last().firstIfNone)
    }

    @Test
    fun colourAndMaterialComeFromTheFiche() {
        val a = base.copy(title = "Bracelet Cordon Rouge Croix Dorée", description = "Acier inoxydable plaqué or 14K", color = "Rouge")
        assertEquals("^rouge", OplaChoices.colors(a).first())
        assertTrue(OplaChoices.colors(a).contains("^(dor[ée]|or)"))
        assertEquals("^acier", OplaChoices.materials(a).first())
        val pk = OplaChoices.pickers(a).first { it.label == "Matière" }
        assertTrue(pk.optional)
        assertTrue(Regex(pk.levels[0][0], RegexOption.IGNORE_CASE).containsMatchIn("Acier inoxydable"))
    }
}

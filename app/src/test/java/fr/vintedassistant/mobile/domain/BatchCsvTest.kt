package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatchCsvTest {
    private val a = Article(1, "Collier \"tennis\" ; zircon", 150, 990, ArticleStatus.ONLINE, 1, floorPriceCents = 700,
        description = "Ligne 1\nLigne 2, avec virgule", category = "Bijoux", condition = "Neuf sans étiquette", photos = listOf("p1.jpg", "p2.jpg"))
    private val b = Article(2, "Bague", 100, 500, ArticleStatus.DRAFT, 2)

    @Test
    fun exportThenImportChangesNothing() {
        val csv = BatchCsv.export(listOf(a, b))
        val rows = BatchCsv.parse(csv)
        assertEquals(3, rows.size)
        assertEquals("Collier \"tennis\" ; zircon", rows[1][1])
        assertEquals("Ligne 1\nLigne 2, avec virgule", rows[1][2])
        assertEquals("9,90", rows[1][3])
        val plan = BatchCsv.plan(csv, listOf(a, b))
        assertTrue(plan.isEmpty)
        assertEquals(2, plan.unchanged)
        assertTrue(plan.problems.isEmpty())
    }

    @Test
    fun importChangesCreatesAndReportsProblems() {
        val csv = "id,titre,prix,etat\n1,Collier tennis,12,Neuf avec étiquette\n,Nouvelle bague,\"7,50\",\n9,Inconnu,5,\n2,Bague,abc,\n"
        val plan = BatchCsv.plan(csv, listOf(a, b))
        assertEquals(1, plan.changes.size)
        assertEquals(listOf("titre", "prix", "etat"), plan.changes[0].columns)
        assertEquals(1200L, plan.changes[0].fields.priceCents)
        assertEquals("Ligne 1\nLigne 2, avec virgule", plan.changes[0].fields.description) // colonne absente : inchangée
        assertEquals(1, plan.creations.size)
        assertEquals(750L, plan.creations[0].fields.priceCents)
        assertEquals(listOf(4, 5), plan.problems.map { it.line })
    }

    @Test
    fun moneyAndBulk() {
        assertEquals(990L, BatchCsv.parseMoney("9,90 €"))
        assertEquals(1200L, BatchCsv.parseMoney("12"))
        assertNull(BatchCsv.parseMoney("-3"))
        val f = BatchCsv.fieldsOf(a)
        val down = BatchCsv.apply(f, BatchCsv.Bulk.PricePercent(-10))
        assertEquals(890L, down.priceCents) // 891 arrondi aux 10 centimes
        assertEquals(700L, down.floorPriceCents)
        val low = BatchCsv.apply(f, BatchCsv.Bulk.PriceSet(600))
        assertNull(low.floorPriceCents) // plancher au-dessus du nouveau prix : retiré
        assertEquals("Argent", BatchCsv.apply(f, BatchCsv.Bulk.Text("couleur", "Argent")).color)
    }
}

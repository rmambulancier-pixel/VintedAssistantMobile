package fr.vintedassistant.mobile.ui.opla

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OplaFillTest {
    @Test
    fun summarySaysWhatWasFilledKeptAndMissing() {
        val r = JSONObject().put("title", "filled").put("titleCut", 60).put("description", "kept").put("price", "missing")
        assertEquals(
            "Rempli : 5 photos, titre (coupé à 60 caractères). Déjà rempli, pas touché : description. " +
                "Pas trouvé ici : prix (à l'étape suivante, « Remplir » encore ; sinon les boutons de copie). " +
                "Vérifie, complète catégorie et état, puis publie dans Opla.",
            OplaFill.summary(listOf(OplaFill.photos(5, "5", 5)), r, "9.90"),
        )
        val all = JSONObject().put("title", "filled").put("description", "filled").put("price", "filled")
        assertTrue(OplaFill.summary(emptyList(), all, "9.90").startsWith("Rempli : titre, description, prix 9.90."))
    }

    @Test
    fun nothingFoundPointsToTheSellPageAndTheSurvey() {
        val r = JSONObject().put("title", "missing").put("description", "missing").put("price", "missing")
        assertTrue(OplaFill.summary(emptyList(), r, "9.90").startsWith("Aucun champ de vente reconnu"))
        assertEquals("Remplissage impossible sur cette page.", OplaFill.summary(emptyList(), null, "9.90"))
        assertEquals("photos envoyées (3), vérifie qu'elles s'affichent", OplaFill.photos(3, "3", 0))
        assertEquals("photos non déposées (touche l'ajout de photos dans Opla)", OplaFill.photos(3, "absent", 0))
    }
}

package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Test

/** Forme relevée sur l'écran des notifications Vinted, pseudos et titres inventés. */
class VintedActivityTest {
    private val now = 1_000 * DAY_MS
    private val hour = 3_600_000L

    @Test fun `favoris lus avec leur age, lignes coupees comprises`() {
        val page = """
            Notifications
            alice.test a ajouté ton article Bague
            serpent dorée à ses favoris.
            Il y a 2 heures
            bruno_test a ajouté ton article Collier 6 mm 50 cm à ses favoris.
            Il y a 6 jours
            carla-test a ajouté votre article Pendentif à ses favoris.
            Hier
            dora_test a ajouté ton article Jonc à ses favoris.
        """
        assertEquals(
            listOf(
                VintedActivity.Favorite("alice.test", "Bague serpent dorée", now - 2 * hour),
                VintedActivity.Favorite("bruno_test", "Collier 6 mm 50 cm", now - 6 * DAY_MS),
                VintedActivity.Favorite("carla-test", "Pendentif", now - DAY_MS),
                VintedActivity.Favorite("dora_test", "Jonc", now),
            ),
            VintedActivity.parse(page, now),
        )
    }

    @Test fun `doublon de la page et autre texte ignores`() {
        val line = "alice_test a ajouté ton article Jonc à ses favoris. Il y a 1 heure "
        assertEquals(1, VintedActivity.parse(line + line + "bruno_test t'a envoyé un message", now).size)
        assertEquals(emptyList<VintedActivity.Favorite>(), VintedActivity.parse("Ton article s'est vendu", now))
    }
}

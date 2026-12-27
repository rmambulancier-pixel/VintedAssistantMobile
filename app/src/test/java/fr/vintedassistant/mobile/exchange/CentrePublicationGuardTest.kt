package fr.vintedassistant.mobile.exchange

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Garde de la publication pour Centre (1.76.0). Échoue si un report ou une fusion fait disparaître ce que Centre lit :
 * fournisseur déclaré, adresse, réservation au paquet et au certificat de Centre, diffusion à chaque changement,
 * bénéfice net dans le document ; et si l'ancien widget du centre de commandement revient dans Étal.
 * Constaté le 20 déc. : la 1.75.4, partie de la 1.73.1, avait perdu tout cela sans qu'aucun test ne le signale.
 */
class CentrePublicationGuardTest {
    private val main = File("src/main")
    private fun text(path: String) = File(main, path).readText()

    @Test
    fun fournisseurDeclareDansLeManifeste() {
        val manifest = text("AndroidManifest.xml")
        val provider = Regex("""<provider[^>]*CentreProvider[^>]*>""", RegexOption.DOT_MATCHES_ALL).find(manifest)?.value
        assertTrue("CentreProvider absent du manifeste", provider != null)
        assertTrue(provider!!.contains("""android:authorities="fr.vintedassistant.mobile.resume""""))
        assertTrue(provider.contains("""android:exported="true""""))
        assertEquals("fr.vintedassistant.mobile.exchange.CentreProvider", Class.forName("fr.vintedassistant.mobile.exchange.CentreProvider").name)
    }

    @Test
    fun adresseEtReservationACentre() {
        assertEquals("fr.vintedassistant.mobile.resume", CentreExchange.AUTHORITY)
        assertEquals("fr.centre.app", CentreExchange.CENTRE_PACKAGE)
        assertEquals("fr.centre.app.action.REFRESH", CentreExchange.CENTRE_ACTION)
        assertEquals("C67076FD165E1AE765CA0247A96CB2677C80CC564584C7105E153B48F1CADF49", CentreExchange.CENTRE_CERT_SHA256)
        val src = text("java/fr/vintedassistant/mobile/exchange/CentreExchange.kt")
        // La requête passe par trusted() (paquet et certificat), le document contient le bénéfice net.
        assertTrue(Regex("""fun query\(.*?trusted\(""", RegexOption.DOT_MATCHES_ALL).containsMatchIn(src))
        assertTrue(src.contains("EtalLine.netProfit("))
        // « estime » suit la même règle que Ventes et l'accueil (1.91.3).
        assertTrue(src.contains("MarginFacts.gaps(sales, all)") && src.contains("details, estimated)"))
        // Date des données : jamais l'heure de la réponse.
        assertTrue(src.contains("Freshness.last("))
        assertTrue("sans empreinte, personne ne lit", src.contains("CENTRE_CERT_SHA256.isBlank()) return false"))
        assertTrue(src.contains("/ligne") || src.contains("\"ligne\""))
    }

    @Test
    fun centrePrevenuAChaqueChangement() {
        val app = text("java/fr/vintedassistant/mobile/VintedBoostApp.kt")
        assertTrue("notifyCentre n'est plus appelé quand les données changent", app.contains("CentreExchange.notifyCentre("))
    }

    @Test
    fun ancienWidgetRetire() {
        assertFalse(File(main, "java/fr/vintedassistant/mobile/widget/CommandCenterWidget.kt").exists())
        assertFalse(File(main, "res/xml/command_center_widget_info.xml").exists())
        assertFalse(text("AndroidManifest.xml").contains("CommandCenterWidget"))
    }
}

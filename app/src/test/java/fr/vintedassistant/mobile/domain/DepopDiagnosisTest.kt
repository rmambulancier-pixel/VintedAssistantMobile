package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DepopDiagnosisTest {
    private fun facts(url: String, events: List<DepopDiagnosis.Event> = emptyList(), body: Int? = 500, loading: Boolean = false, since: Long = 0) =
        DepopDiagnosis.Facts(url, loading, since, body, desktop = true, events = events)

    @Test fun cleanDropsTokens() {
        assertTrue(DepopDiagnosis.clean("https://accounts.google.com/o/oauth2/auth?client_id=x&state=secret#a") == "https://accounts.google.com/o/oauth2/auth")
    }

    @Test fun googleSignInPointsToEmail() {
        val v = DepopDiagnosis.verdict(facts("https://accounts.google.com/v3/signin/accountchooser"))
        assertTrue(v.first().contains("Continue with email"))
    }

    @Test fun refusalIsNeverBypassed() {
        val v = DepopDiagnosis.verdict(facts("https://www.depop.com/products/create/", listOf(DepopDiagnosis.Event(1, "http", "403 /products/create/"))))
        assertTrue(v.first().contains("n'essaie pas de passer outre"))
    }

    @Test fun blankPageAndLogin() {
        assertTrue(DepopDiagnosis.verdict(facts("https://www.depop.com/", body = 0)).first().startsWith("Page blanche"))
        assertTrue(DepopDiagnosis.verdict(facts("https://www.depop.com/login/")).any { it.contains("pas connecté") })
        val report = DepopDiagnosis.report("1.65.0", facts("https://www.depop.com/?token=abc"), listOf("ok"))
        assertFalse(report.contains("abc"))
    }

    @Test fun magicLinkPage() {
        val f = DepopDiagnosis.Facts("https://www.depop.com/magic-link/", false, 0, 121, true, emptyList())
        assertTrue(DepopDiagnosis.verdict(f).first().contains("Coller un lien"))
        assertTrue(DepopSite.consoleNoise("%c%d font-size:0;color:transparent NaN"))
        assertFalse(DepopSite.consoleNoise("TypeError: x is undefined"))
        assertTrue(DepopSite.linkIn("Log in: https://www.depop.com/magic-link/?token=abc.") == "https://www.depop.com/magic-link/?token=abc")
        assertTrue(DepopSite.linkIn("<https://u123.ct.sendgrid.net/ls/click?upn=xyz>") == "https://u123.ct.sendgrid.net/ls/click?upn=xyz")
    }

    @Test fun securityCheckFailedIsExplainedNotBypassed() {
        val e = listOf(DepopDiagnosis.Event(1, "vérification", "échec"))
        val desk = DepopDiagnosis.verdict(DepopDiagnosis.Facts("https://www.depop.com/login/", false, 0, 300, true, e)).first()
        assertTrue(desk.contains("ne la contourne pas") && desk.contains("désactive-la"))
        val mob = DepopDiagnosis.verdict(DepopDiagnosis.Facts("https://www.depop.com/login/", false, 0, 300, false, e)).first()
        assertFalse(mob.contains("désactive-la"))
    }
}

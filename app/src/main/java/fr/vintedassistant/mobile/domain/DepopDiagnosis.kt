package fr.vintedassistant.mobile.domain

/**
 * Diagnostic de Depop intégré quand ça coince (page blanche, connexion qui ne revient pas, refus du site).
 * Le journal ne garde que l'adresse sans ses paramètres (ni jeton, ni code, ni cookie) et les erreurs de la page.
 * Le verdict dit quoi faire ; il ne propose jamais de passer outre un refus de Depop.
 */
object DepopDiagnosis {
    data class Event(val at: Long, val kind: String, val text: String)
    data class Facts(
        val url: String,
        val loading: Boolean,
        val loadingSinceMs: Long,
        val bodyChars: Int?,
        val desktop: Boolean,
        val events: List<Event>,
    )

    /** Lit seulement si la page affiche l'échec de la vérification de sécurité de Depop (Cloudflare). */
    const val CHECK_FAILED_JS = "(function(){var t=document.body?document.body.innerText:'';" +
        "return /verification failed|échec de la vérification/i.test(t)?'1':'0';})();"

    /** Adresse sans paramètres ni ancre : schéma, domaine et chemin. */
    fun clean(url: String?): String = url.orEmpty().substringBefore('#').substringBefore('?').take(120)

    private fun host(url: String) = url.substringAfter("://").substringBefore('/').lowercase()

    fun verdict(f: Facts): List<String> {
        val h = host(f.url)
        val last = f.events.lastOrNull { it.kind == "http" || it.kind == "réseau" }
        val out = mutableListOf<String>()
        when {
            h.endsWith("accounts.google.com") || h.endsWith("appleid.apple.com") ->
                out += "Connexion Google ou Apple en cours dans la vue intégrée. Google refuse souvent ces vues et la page peut " +
                    "rester blanche après le choix du compte. Reviens en arrière et choisis « Continue with email » : Depop envoie " +
                    "un code ou un lien par e-mail, qui marche dans Étal."
            f.events.any { it.kind == "vérification" } ->
                out += "La vérification de sécurité de Depop (Cloudflare) a refusé la vue intégrée. Étal ne la contourne pas. " +
                    (if (f.desktop) "La « Version ordinateur » fait passer Étal pour un ordinateur alors que c'est un téléphone, ce qui peut " +
                        "faire échouer la vérification : désactive-la, touche « Recharger » et recommence la connexion. "
                    else "Touche « Recharger » et recommence une fois. ") +
                    "Si l'échec revient, Depop intégré n'est pas utilisable pour la connexion : publie depuis l'appli Depop et relie " +
                    "les annonces avec « Reprendre des annonces »."
            Regex("depop\\.com/magic-link").containsMatchIn(f.url) -> out += DepopSite.MAGIC_HINT
            last?.kind == "http" && (last.text.startsWith("403") || last.text.startsWith("429")) ->
                out += "Depop refuse l'accès (${last.text}). Étal n'essaie pas de passer outre : attends quelques minutes, " +
                    "repasse en version mobile, ou publie depuis l'appli Depop."
            last?.kind == "réseau" -> out += "Erreur réseau (${last.text}). Vérifie la connexion puis touche « Recharger »."
            f.loading && f.loadingSinceMs > 20_000 ->
                out += "La page charge depuis ${f.loadingSinceMs / 1000} s. Touche « Recharger » ; si ça recommence, change de réseau (wifi / 5G)."
            f.bodyChars == 0 ->
                out += "Page blanche : le site n'a rien affiché. Touche « Recharger », puis essaie l'autre mode (version " +
                    (if (f.desktop) "mobile" else "ordinateur") + ")."
        }
        if (h.endsWith("depop.com") && Regex("/(login|signup)").containsMatchIn(f.url))
            out += "Tu n'es pas connecté à Depop dans Étal. Connecte-toi par « Continue with email » ; la connexion reste ensuite."
        if (f.events.any { it.kind == "console" }) out += "La page signale des erreurs de script (détail dans le rapport)."
        if (out.isEmpty()) out += "Rien d'anormal relevé. Si ça coince quand même, copie le rapport et envoie-le-moi."
        return out
    }

    fun report(version: String, f: Facts, verdict: List<String>): String = buildString {
        appendLine("Étal $version · Depop intégré · diagnostic")
        appendLine("Page : ${clean(f.url)}")
        appendLine("Mode : ${if (f.desktop) "ordinateur" else "mobile"} · chargement : ${if (f.loading) "en cours (${f.loadingSinceMs / 1000} s)" else "terminé"}")
        appendLine("Texte affiché : ${f.bodyChars?.let { "$it caractères" } ?: "non lu"}")
        appendLine("Verdict :")
        verdict.forEach { appendLine("· $it") }
        appendLine("Journal (récent en bas) :")
        f.events.takeLast(30).forEach { e ->
            appendLine("${java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.FRANCE).format(java.util.Date(e.at))} ${e.kind} ${e.text}")
        }
    }
}

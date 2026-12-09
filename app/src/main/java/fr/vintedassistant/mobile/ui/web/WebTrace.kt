package fr.vintedassistant.mobile.ui.web

import android.webkit.ConsoleMessage
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import org.json.JSONArray
import org.json.JSONObject

/**
 * Trace d'une page intégrée (Vinted, Opla…) : pages ouvertes, erreurs JavaScript et avertissements de la console,
 * chargements refusés ou en erreur (page et ressources), avec l'heure. Gardée en mémoire (80 lignes), jointe aux
 * relevés. Adresses sans paramètres ; textes de console coupés à 300 caractères.
 */
class WebTrace(private val max: Int = 80) {
    private val lines = ArrayDeque<JSONObject>()

    @Synchronized
    private fun add(kind: String, text: String) {
        lines.addLast(JSONObject().put("t", System.currentTimeMillis()).put("kind", kind).put("text", text.take(300)))
        while (lines.size > max) lines.removeFirst()
    }

    fun page(event: String, url: String?) = add("page", "$event ${pathOf(url)}")

    /** Erreurs et avertissements seulement : le reste de la console n'aide pas et peut être bavard. */
    fun console(m: ConsoleMessage) {
        val level = m.messageLevel()
        if (level == ConsoleMessage.MessageLevel.ERROR || level == ConsoleMessage.MessageLevel.WARNING) {
            add("console ${level.name.lowercase()}", "${m.message()} @ ${pathOf(m.sourceId())}:${m.lineNumber()}")
        }
    }

    fun http(request: WebResourceRequest, status: Int) {
        if (status >= 400) add("http $status", (if (request.isForMainFrame) "page " else "") + request.method + " " + pathOf(request.url.toString()))
    }

    fun error(request: WebResourceRequest, error: WebResourceError) =
        add("erreur ${error.errorCode}", (if (request.isForMainFrame) "page " else "") + "${error.description} · " + pathOf(request.url.toString()))

    fun note(text: String) = add("note", text)

    @Synchronized
    fun json(): JSONArray = JSONArray().apply { lines.forEach { put(it) } }

    companion object {
        /** Hôte et chemin, sans paramètres ni ancre. */
        fun pathOf(url: String?): String = url.orEmpty().substringBefore('?').substringBefore('#').replace(Regex("^https?://"), "").take(160)
    }
}

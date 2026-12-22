package fr.vintedassistant.mobile.data

import android.content.SharedPreferences
import fr.vintedassistant.mobile.domain.RelistQueue
import fr.vintedassistant.mobile.domain.SalePlatform
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** File et journal de la vitrine Facebook et Instagram, gardés sur le téléphone. Aucun identifiant ni jeton Meta. */
class ShowcaseStore(private val prefs: SharedPreferences) {
    private val _state = MutableStateFlow(decode(prefs.getString(KEY, null), System.currentTimeMillis()))
    val state: StateFlow<RelistQueue.State> = _state

    @Synchronized
    fun update(change: (RelistQueue.State) -> RelistQueue.State) {
        val next = change(_state.value)
        prefs.edit().putString(KEY, encode(next)).apply()
        _state.value = next
    }

    companion object {
        const val PREFS_NAME = "vitrine"
        private const val KEY = "etat"

        fun encode(s: RelistQueue.State): String = JSONObject()
            .put("items", JSONArray(s.items.map { i ->
                JSONObject().put("id", i.articleId).put("platform", i.platform.name).put("title", i.draft.title)
                    .put("text", i.draft.description).put("price", i.draft.priceCents).put("ok", i.textValidated)
            }))
            .put("published", JSONArray(s.published.map { JSONObject().put("id", it.articleId).put("platform", it.platform.name).put("at", it.at) }))
            .put("journal", JSONArray(s.journal.map { e ->
                JSONObject().put("at", e.at).put("step", e.step.name).put("id", e.articleId ?: 0).put("platform", e.platform?.name.orEmpty())
                    .put("url", e.url).put("detail", e.detail)
            }))
            .apply { s.halt?.let { put("halt", JSONObject().put("platform", it.platform.name).put("signal", it.signal.name).put("at", it.at)) } }
            .toString()

        /** Fichier illisible : la file repart arrêtée, car un signal de restriction a pu être perdu. */
        fun decode(text: String?, now: Long): RelistQueue.State {
            if (text == null) return RelistQueue.State()
            return try {
                val o = JSONObject(text)
                fun list(key: String) = o.getJSONArray(key).let { a -> List(a.length()) { a.getJSONObject(it) } }
                fun JSONObject.platform() = SalePlatform.valueOf(getString("platform"))
                RelistQueue.State(
                    items = list("items").map {
                        val d = RelistQueue.Draft(it.getString("title"), it.getString("text"), it.getLong("price"))
                        RelistQueue.Item(it.getLong("id"), it.platform(), d, d.takeIf { _ -> it.getBoolean("ok") })
                    },
                    published = list("published").map { RelistQueue.Published(it.getLong("id"), it.platform(), it.getLong("at")) },
                    halt = o.optJSONObject("halt")?.let { RelistQueue.Halt(it.platform(), RelistQueue.Signal.valueOf(it.getString("signal")), it.getLong("at")) },
                    journal = list("journal").map {
                        RelistQueue.Entry(it.getLong("at"), RelistQueue.Step.valueOf(it.getString("step")), it.getLong("id").takeIf { id -> id > 0 },
                            it.getString("platform").ifBlank { null }?.let(SalePlatform::valueOf), it.getString("url"), it.getString("detail"))
                    },
                )
            } catch (e: Exception) {
                RelistQueue.halt(RelistQueue.State(), SalePlatform.FACEBOOK, RelistQueue.Signal.VERIFICATION, now)
            }
        }
    }
}

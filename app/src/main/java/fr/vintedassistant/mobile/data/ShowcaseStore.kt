package fr.vintedassistant.mobile.data

import android.content.SharedPreferences
import fr.vintedassistant.mobile.domain.Showcase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Publications Facebook et Instagram encore en ligne, gardées avec les réglages : la sauvegarde d'Étal les contient. */
class ShowcaseStore(private val prefs: SharedPreferences) {
    private val state = MutableStateFlow(decode(prefs.getString(KEY, null)))
    val posts: StateFlow<List<Showcase.Post>> = state.asStateFlow()

    /** Une seule publication par canal pour une même annonce : la nouvelle remplace l'ancienne. */
    @Synchronized
    fun add(p: Showcase.Post) = save(state.value.filterNot { it.channel == p.channel && it.saleUrl == p.saleUrl } + p)

    @Synchronized
    fun remove(p: Showcase.Post) = save(state.value - p)

    private fun save(list: List<Showcase.Post>) {
        prefs.edit().putString(KEY, encode(list)).apply()
        state.value = list
    }

    companion object {
        private const val KEY = "vitrine_publications"

        fun encode(list: List<Showcase.Post>): String = JSONArray().apply {
            list.forEach { put(JSONObject().put("at", it.at).put("fiche", it.articleId).put("titre", it.title).put("canal", it.channel.name)
                .put("url", it.url).put("annonce", it.saleUrl).put("prix", it.priceCents)) }
        }.toString()

        /** Une ligne illisible est ignorée, les autres sont gardées. */
        fun decode(text: String?): List<Showcase.Post> {
            val a = runCatching { JSONArray(text.orEmpty()) }.getOrNull() ?: return emptyList()
            return (0 until a.length()).mapNotNull { i ->
                runCatching {
                    a.getJSONObject(i).let { Showcase.Post(it.getLong("at"), it.getLong("fiche"), it.getString("titre"), Showcase.Channel.valueOf(it.getString("canal")),
                        it.getString("url"), it.getString("annonce"), it.getLong("prix")) }
                }.getOrNull()
            }
        }
    }
}

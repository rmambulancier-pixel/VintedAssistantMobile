package fr.vintedassistant.mobile.data

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray

/**
 * Paiements lus dans MoneyPilot que l'utilisateur dit ne pas être des achats de stock. Gardés en texte avec les
 * réglages, pour que la sauvegarde d'Étal les contienne ; rien n'est modifié dans MoneyPilot ni dans la base.
 */
class BankChoices(private val prefs: SharedPreferences) {
    private val state = MutableStateFlow(decode(prefs.getString(KEY, null)))
    val notStock: StateFlow<List<String>> = state.asStateFlow()

    @Synchronized
    fun setAside(key: String) = save(state.value + key)

    @Synchronized
    fun restoreAll() = save(emptyList())

    private fun save(list: List<String>) {
        prefs.edit().putString(KEY, JSONArray(list).toString()).apply()
        state.value = list
    }

    private fun decode(text: String?): List<String> = runCatching {
        val a = JSONArray(text.orEmpty())
        (0 until a.length()).map(a::getString)
    }.getOrDefault(emptyList())

    private companion object {
        const val KEY = "banque_pas_achat"
    }
}

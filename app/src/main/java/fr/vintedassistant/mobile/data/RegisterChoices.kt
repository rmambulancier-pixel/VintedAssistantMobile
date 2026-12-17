package fr.vintedassistant.mobile.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Réponses données dans le registre du stock et qui n'ont pas de place dans la base : « cette vente sans fiche ne
 * vient pas de ce bijou, il est chez moi ». Gardées dans les préférences de l'appli ; rien d'autre n'est modifié.
 */
class RegisterChoices(context: Context) {
    private val prefs = context.getSharedPreferences("registre", Context.MODE_PRIVATE)
    private val _notHere = MutableStateFlow(prefs.getStringSet("pas_ici", emptySet()).orEmpty().toSet())
    val notHere: StateFlow<Set<String>> = _notHere

    fun notHere(key: String) {
        val next = _notHere.value + key
        prefs.edit().putStringSet("pas_ici", next).apply()
        _notHere.value = next
    }
}

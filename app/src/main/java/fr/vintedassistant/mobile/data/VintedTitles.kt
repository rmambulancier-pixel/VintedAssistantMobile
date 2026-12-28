package fr.vintedassistant.mobile.data

import android.content.Context

/**
 * Titres d'annonces Vinted rattachés à la main à une fiche, quand ils diffèrent du titre de la fiche. Gardé sur le
 * téléphone seulement, hors sauvegarde : un rattachement perdu se refait en un geste.
 */
class VintedTitles(context: Context) {
    private val prefs = context.getSharedPreferences("vinted_titles", Context.MODE_PRIVATE)

    fun articleId(key: String): Long? = prefs.getLong(key, 0L).takeIf { it > 0 }

    fun link(key: String, articleId: Long) {
        prefs.edit().putLong(key, articleId).apply()
    }
}

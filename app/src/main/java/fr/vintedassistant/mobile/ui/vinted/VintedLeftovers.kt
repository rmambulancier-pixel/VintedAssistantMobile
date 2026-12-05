package fr.vintedassistant.mobile.ui.vinted

import android.content.Context

/**
 * Anciennes annonces Vinted peut-être restées en ligne après une republication : « Suivante » touché sans que la
 * suppression ait été vue (relevé du 5 décembre : une ancienne annonce « Bracelet ange gardien doré » passée ainsi).
 * Ce sont des doublons à supprimer, pas des annonces à importer : l'import et le contrôle les écartent, et le
 * contrôle des annonces retire de la liste celles qui ne sont plus en ligne.
 */
internal object VintedLeftovers {
    data class Entry(val id: Long, val title: String, val at: Long) {
        val url: String get() = "https://www.vinted.fr/items/$id"
    }

    private fun prefs(c: Context) = c.getSharedPreferences("vinted_leftovers", Context.MODE_PRIVATE)

    fun list(c: Context): List<Entry> = prefs(c).getString("list", "").orEmpty().lineSequence().mapNotNull { line ->
        val p = line.split('|', limit = 3)
        if (p.size < 3) return@mapNotNull null
        Entry(p[0].toLongOrNull() ?: return@mapNotNull null, p[2], p[1].toLongOrNull() ?: 0L)
    }.toList()

    fun ids(c: Context): Set<Long> = list(c).map { it.id }.toSet()

    private fun save(c: Context, entries: List<Entry>) =
        prefs(c).edit().putString("list", entries.joinToString("\n") { "${it.id}|${it.at}|${it.title.replace('\n', ' ')}" }).apply()

    fun add(c: Context, id: Long, title: String) = save(c, list(c).filter { it.id != id } + Entry(id, title.take(80), System.currentTimeMillis()))

    fun remove(c: Context, id: Long) = save(c, list(c).filter { it.id != id })

    /** Après une lecture fiable des annonces actives : garde seulement celles encore en ligne, et les renvoie. */
    fun keepActive(c: Context, active: Set<Long>): List<Entry> = list(c).filter { it.id in active }.also { save(c, it) }
}

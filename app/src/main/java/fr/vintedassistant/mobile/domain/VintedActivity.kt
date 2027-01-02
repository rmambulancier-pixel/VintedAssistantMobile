package fr.vintedassistant.mobile.domain

/**
 * Favoris lus dans le texte de la page de notifications Vinted, quand le téléphone n'en a pas été averti. Seul le texte
 * affiché est lu, à la demande de l'utilisateur.
 */
object VintedActivity {
    data class Favorite(val buyer: String, val title: String, val at: Long)

    private const val HOUR = 3_600_000L

    private val ENTRY = Regex(
        "([A-Za-z0-9][A-Za-z0-9._-]{1,39}) a ajouté (?:ton|votre) article ((?:(?! a ajouté ).){1,160}?) à (?:ses|tes|vos) favoris\\s?\\.?" +
            "(?: ?(Il y a (\\d+|une?|quelques) (seconde|minute|heure|jour|semaine|mois|an)s?|Hier|À l'instant))?",
        RegexOption.IGNORE_CASE,
    )

    /** Âge annoncé par Vinted ; absent ou illisible : à l'instant. */
    private fun age(whole: String, count: String, unit: String): Long {
        if (whole.equals("Hier", ignoreCase = true)) return DAY_MS
        val n = count.toLongOrNull() ?: 1L
        return n * when (unit.lowercase()) {
            "minute" -> 60_000L
            "heure" -> HOUR
            "jour" -> DAY_MS
            "semaine" -> 7 * DAY_MS
            "mois" -> 30 * DAY_MS
            "an" -> 365 * DAY_MS
            else -> 0L
        }
    }

    /** Un favori par couple pseudo et titre, le plus récent d'abord lu gardé. */
    fun parse(pageText: String, now: Long): List<Favorite> =
        ENTRY.findAll(pageText.replace(Regex("[\\s\u00a0\u202f]+"), " ")).map { m ->
            val (buyer, title, whole, count, unit) = m.destructured
            Favorite(buyer, title.trim(), now - age(whole, count, unit))
        }.distinctBy { it.buyer.lowercase() to it.title.lowercase() }.toList()

    fun titleKey(title: String): String = title.trim().lowercase().replace(Regex("\\s+"), " ")
}

package fr.vintedassistant.mobile.domain

/**
 * Photos d'une fiche données au formulaire de vente d'un site quand l'utilisateur y touche l'ajout de photos, comme
 * s'il les choisissait dans sa galerie. Si la page n'en prend qu'une à la fois, elles partent une par une, dans
 * l'ordre de la fiche ; une fois toutes parties, la série recommence au début.
 */
class PhotoHandout<T>(val articleId: Long, private val photos: List<T>) {
    private var next = 0

    val total: Int get() = photos.size

    /** Rang de la prochaine photo donnée (1 pour la première). */
    val nextRank: Int get() = (if (next >= photos.size) 0 else next) + 1

    /** Photos pour ce choix : toutes celles qui restent si la page en accepte plusieurs, sinon la suivante. */
    fun take(multiple: Boolean): List<T> {
        if (photos.isEmpty()) return emptyList()
        if (next >= photos.size) next = 0
        val out = if (multiple) photos.drop(next) else listOf(photos[next])
        next += out.size
        return out
    }
}

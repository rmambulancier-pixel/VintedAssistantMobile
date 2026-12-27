package fr.vintedassistant.mobile.domain

/**
 * Empreinte visuelle d'une photo, calculée sur le téléphone : sens des écarts de lumière entre 81 zones. Elle résiste
 * à une compression, à un réglage de lumière et à un léger recadrage. Elle sert à prévenir l'utilisateur qu'il réutilise
 * ses photos ; une photo retouchée garde l'empreinte de son original, la retouche ne fait donc pas disparaître l'alerte.
 */
@JvmInline
value class PhotoPrint(val hex: String) {
    private fun bits(): List<Int> = hex.map { it.digitToInt(16) }

    /** Photo trop unie pour être comparée. */
    val isPlain: Boolean get() = bits().sumOf { it.countOneBits() } < MIN_BITS

    /** Ressemblance de 0 à 1 ; null si l'une des deux ne se compare pas. */
    fun similarity(other: PhotoPrint): Double? {
        if (isPlain || other.isPlain || hex.length != other.hex.length) return null
        val pairs = bits().zip(other.bits())
        return pairs.sumOf { (a, b) -> (a and b).countOneBits() }.toDouble() / pairs.sumOf { (a, b) -> (a or b).countOneBits() }
    }

    companion object {
        const val SAME = 0.9
        const val CLOSE = 0.6
        private const val GRID = 9
        private const val MIN_BITS = 12

        fun parse(text: String): PhotoPrint? =
            text.takeIf { it.length == GRID * (GRID - 1) && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }?.let(::PhotoPrint)

        /** [lum] : luminance (0 à 255), ligne par ligne, d'une image de [w] × [h] pixels (au moins 9 × 9). */
        fun of(lum: IntArray, w: Int, h: Int): PhotoPrint? {
            if (w < GRID || h < GRID || lum.size < w * h) return null
            val zones = Array(GRID) { gy ->
                IntArray(GRID) { gx ->
                    var sum = 0L
                    var n = 0
                    for (y in gy * h / GRID until (gy + 1) * h / GRID) for (x in gx * w / GRID until (gx + 1) * w / GRID) { sum += lum[y * w + x]; n++ }
                    (sum * 16 / n).toInt()
                }
            }
            val flat = zones.flatMap { it.toList() }
            val quiet = maxOf(24, (flat.max() - flat.min()) / 16)
            fun sign(d: Int) = if (d > quiet) 1 else if (d < -quiet) 2 else 0
            return PhotoPrint(buildString {
                for (a in 0 until GRID) for (b in 0 until GRID - 1) {
                    append((sign(zones[a][b + 1] - zones[a][b]) or (sign(zones[b + 1][a] - zones[b][a]) shl 2)).toString(16))
                }
            })
        }
    }
}

/** Photos d'un exemplaire comparées à celles d'une fiche du même bijou mise en ligne récemment. */
object LotReuse {
    const val WINDOW_DAYS = 30

    data class Use(val articleId: Long, val at: Long, val photos: List<String>)

    data class Finding(val use: Use, val same: Int, val close: Int, val total: Int) {
        val all: Boolean get() = same == total
    }

    /** Fiches du même bijou mises en ligne depuis moins de [WINDOW_DAYS] jours, vendues comprises. */
    fun recent(refKey: String, except: Long?, articles: List<Article>, stock: StockOverview, listings: List<PlatformListing>, now: Long): List<Use> {
        val published = listings.groupBy { it.articleId }.mapValues { (_, l) -> l.maxOf { it.publishedAt } }
        return articles.filter { it.id != except && it.photos.isNotEmpty() && ListingRenewal.refKey(it, stock) == refKey }
            .mapNotNull { a -> listOfNotNull(a.lastVisibleAt, published[a.id]).maxOrNull()?.let { Use(a.id, it, a.photos) } }
            .filter { it.at in (now - WINDOW_DAYS * DAY_MS)..now }
    }

    /** La fiche récente qui partage le plus de photos avec [photos], ou null si aucune ne se ressemble. */
    fun check(photos: List<String>, uses: List<Use>, prints: Map<String, PhotoPrint>): Finding? = uses.map { use ->
        val scores = photos.map { p -> use.photos.mapNotNull { u -> prints[p]?.let { a -> prints[u]?.let(a::similarity) } }.maxOrNull() ?: 0.0 }
        Finding(use, scores.count { it >= PhotoPrint.SAME }, scores.count { it >= PhotoPrint.CLOSE && it < PhotoPrint.SAME }, photos.size)
    }.filter { it.same + it.close > 0 }.maxWithOrNull(compareBy({ it.same }, { it.close }, { it.use.at }))

    fun text(f: Finding, now: Long): String {
        val days = ((now - f.use.at) / DAY_MS).toInt()
        val what = if (f.all) "Mêmes photos" else listOfNotNull(
            "${f.same} photo(s) déjà utilisée(s)".takeIf { f.same > 0 }, "${f.close} cadrage(s) très proche(s)".takeIf { f.close > 0 },
        ).joinToString(" et ") + " sur ${f.total},"
        return "$what que la fiche n° ${f.use.articleId}, mise en ligne ${if (days == 0) "aujourd'hui" else "il y a $days jour(s)"}. " +
            "Photographie l'exemplaire que tu vends, sous un autre angle ou sur un autre support. Une retouche ne change pas ce constat."
    }
}

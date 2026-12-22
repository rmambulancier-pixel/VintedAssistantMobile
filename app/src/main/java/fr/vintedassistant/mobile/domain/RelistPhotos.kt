package fr.vintedassistant.mobile.domain

/**
 * Photos d'une remise en vente (Coffre#39) : au moins trois photos réelles du nouvel exemplaire, dont le fermoir et un
 * détail, et une portée si le bijou s'y prête ; nettes, sans doublon, jamais reprises d'une annonce précédente.
 */
object RelistPhotos {
    enum class Role(val label: String) { WORN("portée"), CLASP("fermoir"), DETAIL("détail"), OTHER("autre") }

    /**
     * Empreinte de 256 bits : comparaison de chaque point d'une grille réduite avec son voisin de droite. Résiste à la
     * recompression et au changement de taille, contrairement à une somme de contrôle du fichier.
     */
    class Fingerprint internal constructor(private val bits: LongArray) {
        fun distance(o: Fingerprint): Int = bits.indices.sumOf { java.lang.Long.bitCount(bits[it] xor o.bits[it]) }
    }

    private const val SIDE = 16
    /** Écart de luminance ignoré : le bruit d'un fond uni ne compte pas. */
    private const val NOISE = 2.0
    /** Écarts sur 256 : au plus [COPY], même photo ; au plus [SIMILAR], ressemblance signalée sans bloquer. */
    const val COPY = 10
    const val SIMILAR = 26
    const val MIN_PHOTOS = 3

    /** [lum] : luminance (0 à 255) d'une copie réduite de [w] × [h] pixels ; null si l'image est trop petite. */
    fun fingerprint(lum: IntArray, w: Int, h: Int): Fingerprint? {
        val cols = SIDE + 1
        if (w < cols || h < SIDE || lum.size < w * h) return null
        val cells = Array(SIDE) { r -> DoubleArray(cols) { c -> mean(lum, w, c * w / cols, (c + 1) * w / cols, r * h / SIDE, (r + 1) * h / SIDE) } }
        val bits = LongArray(SIDE * SIDE / 64)
        for (r in 0 until SIDE) for (c in 0 until SIDE) {
            val i = r * SIDE + c
            if (cells[r][c] - cells[r][c + 1] > NOISE) bits[i / 64] = bits[i / 64] or (1L shl (i % 64))
        }
        return Fingerprint(bits)
    }

    private fun mean(lum: IntArray, w: Int, x0: Int, x1: Int, y0: Int, y1: Int): Double {
        var sum = 0L
        for (y in y0 until y1) for (x in x0 until x1) sum += lum[y * w + x]
        return sum.toDouble() / ((x1 - x0) * (y1 - y0))
    }

    /** Sujet décentré ou coupé : le détail de l'image est surtout hors de la moitié centrale. Simple indice. */
    fun offCentre(lum: IntArray, w: Int, h: Int): Boolean {
        if (w < 8 || h < 8 || lum.size < w * h) return false
        var all = 0L; var centre = 0L
        for (y in 0 until h - 1) for (x in 0 until w - 1) {
            val g = kotlin.math.abs(lum[y * w + x] - lum[y * w + x + 1]) + kotlin.math.abs(lum[y * w + x] - lum[(y + 1) * w + x])
            all += g
            if (x in w / 4 until w * 3 / 4 && y in h / 4 until h * 3 / 4) centre += g
        }
        return all > 0 && centre * 5 < all
    }

    data class Photo(val name: String, val role: Role, val fingerprint: Fingerprint?, val quality: PhotoQuality.Verdict, val offCentre: Boolean = false)

    /** [blocking] : publication refusée ; [warnings] : à regarder, sans bloquer. */
    data class Report(val blocking: List<String>, val warnings: List<String>) {
        val ready: Boolean get() = blocking.isEmpty()
    }

    /** [previous] : empreintes des photos de toutes les annonces précédentes du bijou, pièce vendue comprise. */
    fun check(photos: List<Photo>, previous: List<Fingerprint>, wornExpected: Boolean): Report {
        val blocking = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        if (photos.size < MIN_PHOTOS) blocking += "Il faut au moins $MIN_PHOTOS photos du nouvel exemplaire (${photos.size} pour l'instant)."
        val needed = listOfNotNull(Role.CLASP, Role.DETAIL, Role.WORN.takeIf { wornExpected })
        needed.filter { r -> photos.none { it.role == r } }.forEach { blocking += "Photo manquante : ${it.label}." }
        photos.forEachIndexed { i, p ->
            val print = p.fingerprint
            if (print == null) blocking += "${p.name} : photo illisible, à reprendre."
            else {
                val nearest = previous.minOfOrNull { it.distance(print) } ?: Int.MAX_VALUE
                if (nearest <= COPY) blocking += "${p.name} : photo déjà utilisée dans une annonce précédente."
                else if (nearest <= SIMILAR) warnings += "${p.name} : ressemble à une photo d'une annonce précédente."
                val twin = photos.take(i).firstOrNull { q -> q.fingerprint?.let { it.distance(print) <= COPY } == true }
                if (twin != null) blocking += "${p.name} : même photo que ${twin.name}."
            }
            if (p.quality.blurry || p.quality.tooSmall) blocking += "${p.name} : ${p.quality.labels().joinToString(", ")}, à reprendre."
            else if (!p.quality.ok) warnings += "${p.name} : ${p.quality.labels().joinToString(", ")}."
            if (p.offCentre) warnings += "${p.name} : cadrage à vérifier."
        }
        return Report(blocking, warnings)
    }
}

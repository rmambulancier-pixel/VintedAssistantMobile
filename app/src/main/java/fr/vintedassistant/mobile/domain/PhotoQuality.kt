package fr.vintedassistant.mobile.domain

/**
 * Contrôle d'une photo, calculé sur le téléphone, sans service extérieur : taille (eBay refuse sous 500 pixels sur le
 * grand côté), netteté (variance du laplacien, zone par zone : un fond uni ne rend pas une photo « floue »), et
 * luminosité. Seuils prudents : on ne signale que ce qui se voit.
 */
object PhotoQuality {
    data class Verdict(val tooSmall: Boolean, val small: Boolean, val blurry: Boolean, val dark: Boolean, val sharpness: Double, val brightness: Double) {
        val ok: Boolean get() = !tooSmall && !small && !blurry && !dark

        /** Mots courts affichés sous la photo. */
        fun labels(): List<String> = buildList {
            if (tooSmall) add("trop petite pour eBay") else if (small) add("petite")
            if (blurry) add("floue")
            if (dark) add("sombre")
        }
    }

    const val EBAY_MIN = 500
    const val GOOD_MIN = 800
    const val BLUR_LIMIT = 30.0
    const val DARK_LIMIT = 60.0

    /**
     * [width] × [height] : taille réelle de la photo. [lum] : luminance (0 à 255) d'une copie réduite de [w] × [h]
     * pixels (environ 512 sur le grand côté).
     */
    fun assess(width: Int, height: Int, lum: IntArray, w: Int, h: Int): Verdict {
        val longest = maxOf(width, height)
        val sharp = sharpness(lum, w, h)
        val bright = if (lum.isEmpty()) 0.0 else lum.average()
        return Verdict(
            tooSmall = longest in 1 until EBAY_MIN,
            small = longest in EBAY_MIN until GOOD_MIN,
            blurry = lum.isNotEmpty() && sharp < BLUR_LIMIT,
            dark = lum.isNotEmpty() && bright < DARK_LIMIT,
            sharpness = sharp,
            brightness = bright,
        )
    }

    /**
     * Netteté : variance du laplacien sur une grille de 8 × 8 zones ; on garde la zone au 90e centile (le sujet net
     * suffit, même entouré d'un fond uni).
     */
    fun sharpness(lum: IntArray, w: Int, h: Int): Double {
        if (w < 3 || h < 3 || lum.size < w * h) return 0.0
        val tiles = 8
        val values = ArrayList<Double>(tiles * tiles)
        for (ty in 0 until tiles) for (tx in 0 until tiles) {
            val x0 = maxOf(1, tx * w / tiles); val x1 = minOf(w - 1, (tx + 1) * w / tiles)
            val y0 = maxOf(1, ty * h / tiles); val y1 = minOf(h - 1, (ty + 1) * h / tiles)
            var n = 0; var sum = 0.0; var sq = 0.0
            for (y in y0 until y1) for (x in x0 until x1) {
                val i = y * w + x
                val lap = (lum[i - 1] + lum[i + 1] + lum[i - w] + lum[i + w] - 4 * lum[i]).toDouble()
                sum += lap; sq += lap * lap; n++
            }
            if (n > 0) { val mean = sum / n; values += sq / n - mean * mean }
        }
        if (values.isEmpty()) return 0.0
        values.sort()
        return values[((values.size - 1) * 0.9).toInt()]
    }
}

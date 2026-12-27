package fr.vintedassistant.mobile.domain

import kotlin.math.roundToInt

/** Cadre de recadrage, en fraction (0 à 1) de l'image déjà tournée. */
data class CropRect(val left: Float = 0f, val top: Float = 0f, val right: Float = 1f, val bottom: Float = 1f) {
    enum class Handle { TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT, MOVE }

    val width: Float get() = right - left
    val height: Float get() = bottom - top

    /** Glisse un coin, ou tout le cadre, sans sortir de l'image ni descendre sous [MIN]. */
    fun drag(handle: Handle, dx: Float, dy: Float): CropRect {
        fun low(v: Float, high: Float) = v.coerceIn(0f, high - MIN)
        fun high(v: Float, low: Float) = v.coerceIn(low + MIN, 1f)
        return when (handle) {
            Handle.TOP_LEFT -> copy(left = low(left + dx, right), top = low(top + dy, bottom))
            Handle.TOP_RIGHT -> copy(right = high(right + dx, left), top = low(top + dy, bottom))
            Handle.BOTTOM_LEFT -> copy(left = low(left + dx, right), bottom = high(bottom + dy, top))
            Handle.BOTTOM_RIGHT -> copy(right = high(right + dx, left), bottom = high(bottom + dy, top))
            Handle.MOVE -> {
                val x = dx.coerceIn(-left, 1f - right)
                val y = dy.coerceIn(-top, 1f - bottom)
                CropRect(left + x, top + y, right + x, bottom + y)
            }
        }
    }

    /** Même zone après un quart de tour à droite. */
    fun turned() = CropRect(1f - bottom, left, 1f - top, right)

    /** Pixels de la zone dans une image de [w] × [h], toujours dans l'image et jamais vide. */
    fun pixels(w: Int, h: Int): PhotoLayout.Box {
        val l = (left * w).roundToInt().coerceIn(0, w - 1)
        val t = (top * h).roundToInt().coerceIn(0, h - 1)
        return PhotoLayout.Box(l, t, (right * w).roundToInt().coerceIn(l + 1, w), (bottom * h).roundToInt().coerceIn(t + 1, h))
    }

    companion object {
        const val MIN = 0.1f

        /** Plus grand cadre centré de proportion [ratio] (largeur sur hauteur) dans une image de [w] × [h]. */
        fun centered(w: Int, h: Int, ratio: Float): CropRect {
            val image = w.toFloat() / h
            val cw = if (image > ratio) ratio / image else 1f
            val ch = if (image > ratio) 1f else image / ratio
            return CropRect((1 - cw) / 2, (1 - ch) / 2, (1 + cw) / 2, (1 + ch) / 2)
        }
    }
}

/** Retouche simple d'une photo : quarts de tour à droite, recadrage, puis lumière et contraste. */
data class PhotoEdit(val turns: Int = 0, val crop: CropRect = CropRect(), val light: Int = 0, val contrast: Int = 0) {
    val isNone: Boolean get() = this == PhotoEdit()

    fun turned() = copy(turns = (turns + 1) % 4, crop = crop.turned())

    /** Taille de l'image tournée, avant recadrage. */
    fun turnedSize(w: Int, h: Int): Pair<Int, Int> = if (turns % 2 == 0) w to h else h to w

    /** Matrices de couleur à appliquer dans l'ordre ([PhotoMacro.matrix], les mêmes réglages que les macros). */
    fun matrices(): List<FloatArray> = listOfNotNull(
        PhotoMacro.Step.Light(light).takeIf { light != 0 }, PhotoMacro.Step.Contrast(contrast).takeIf { contrast != 0 },
    ).mapNotNull { PhotoMacro.matrix(it) }
}

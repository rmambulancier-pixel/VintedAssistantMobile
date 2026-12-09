package fr.vintedassistant.mobile.domain

import org.json.JSONArray
import org.json.JSONObject

/**
 * Macros de préparation des photos, entièrement dans Étal : une suite d'étapes enregistrée en retouchant une photo
 * (lumière, chaleur, contraste, recadrage carré), puis un rangement (remplacer la photo de la fiche, ou en copier une
 * version dans un album de la galerie). Déclenchées à la main, exécutées pas à pas avec validation à chaque étape.
 * Les retouches sont des matrices de couleur pures, testables sans Android.
 */
object PhotoMacro {
    sealed class Step {
        abstract val label: String

        /** Lumière : −100 à +100 (décalage de −80 à +80 sur 255). */
        data class Light(val amount: Int) : Step() { override val label get() = "Lumière ${sign(amount)}" }
        /** Chaleur : −100 (bleu) à +100 (jaune). */
        data class Warmth(val amount: Int) : Step() { override val label get() = "Chaleur ${sign(amount)}" }
        /** Contraste : −50 à +100 %. */
        data class Contrast(val amount: Int) : Step() { override val label get() = "Contraste ${sign(amount)} %" }
        object Square : Step() { override val label get() = "Recadrer 1:1" }
        object ReplaceInFiche : Step() { override val label get() = "Remplacer la photo de la fiche" }
        data class SaveGallery(val album: String) : Step() { override val label get() = "Copier dans l'album « $album »" }
    }

    data class Macro(val name: String, val category: String, val steps: List<Step>)

    private fun sign(v: Int) = if (v > 0) "+$v" else "$v"

    /** Matrice de couleur Android (4 × 5) d'une étape de retouche ; null pour les autres étapes. */
    fun matrix(step: Step): FloatArray? = when (step) {
        is Step.Light -> {
            val d = step.amount.coerceIn(-100, 100) * 0.8f
            floatArrayOf(1f, 0f, 0f, 0f, d, 0f, 1f, 0f, 0f, d, 0f, 0f, 1f, 0f, d, 0f, 0f, 0f, 1f, 0f)
        }
        is Step.Warmth -> {
            val w = step.amount.coerceIn(-100, 100) * 0.3f
            floatArrayOf(1f, 0f, 0f, 0f, w, 0f, 1f, 0f, 0f, w * 0.3f, 0f, 0f, 1f, 0f, -w, 0f, 0f, 0f, 1f, 0f)
        }
        is Step.Contrast -> {
            val c = 1f + step.amount.coerceIn(-50, 100) / 100f
            val t = 128f * (1f - c)
            floatArrayOf(c, 0f, 0f, 0f, t, 0f, c, 0f, 0f, t, 0f, 0f, c, 0f, t, 0f, 0f, 0f, 1f, 0f)
        }
        else -> null
    }

    /** Applique une matrice à un pixel ARGB (calcul de référence, pour les tests). */
    fun applyToPixel(m: FloatArray, argb: Int): Int {
        val r = (argb shr 16) and 0xFF; val g = (argb shr 8) and 0xFF; val b = argb and 0xFF; val a = (argb ushr 24) and 0xFF
        fun ch(row: Int) = (m[row * 5] * r + m[row * 5 + 1] * g + m[row * 5 + 2] * b + m[row * 5 + 3] * a + m[row * 5 + 4]).toInt().coerceIn(0, 255)
        return (ch(3) shl 24) or (ch(0) shl 16) or (ch(1) shl 8) or ch(2)
    }

    /** Carré centré : (x, y, côté). */
    fun squareCrop(w: Int, h: Int): Triple<Int, Int, Int> {
        val s = minOf(w, h)
        return Triple((w - s) / 2, (h - s) / 2, s)
    }

    // ---------- Stockage ----------

    fun toJson(m: Macro): JSONObject = JSONObject().put("name", m.name).put("category", m.category).put("steps", JSONArray(m.steps.map { s ->
        when (s) {
            is Step.Light -> JSONObject().put("t", "light").put("v", s.amount)
            is Step.Warmth -> JSONObject().put("t", "warmth").put("v", s.amount)
            is Step.Contrast -> JSONObject().put("t", "contrast").put("v", s.amount)
            Step.Square -> JSONObject().put("t", "square")
            Step.ReplaceInFiche -> JSONObject().put("t", "replace")
            is Step.SaveGallery -> JSONObject().put("t", "gallery").put("album", s.album)
        }
    }))

    fun fromJson(o: JSONObject): Macro? {
        val name = o.optString("name").takeIf { it.isNotBlank() } ?: return null
        val arr = o.optJSONArray("steps") ?: return null
        val steps = (0 until arr.length()).mapNotNull { i ->
            val s = arr.optJSONObject(i) ?: return@mapNotNull null
            when (s.optString("t")) {
                "light" -> Step.Light(s.optInt("v"))
                "warmth" -> Step.Warmth(s.optInt("v"))
                "contrast" -> Step.Contrast(s.optInt("v"))
                "square" -> Step.Square
                "replace" -> Step.ReplaceInFiche
                "gallery" -> Step.SaveGallery(s.optString("album").ifBlank { "Étal" })
                else -> null
            }
        }
        return if (steps.isEmpty()) null else Macro(name, o.optString("category"), steps)
    }

    fun listToJson(list: List<Macro>): String = JSONArray(list.map { toJson(it) }).toString(2)
    fun listFromJson(text: String): List<Macro> = runCatching {
        val a = JSONArray(text); (0 until a.length()).mapNotNull { fromJson(a.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    /** Nom de dossier d'album sûr pour la galerie. */
    fun albumName(s: String): String = s.replace(Regex("[\\\\/:*?\"<>|]"), " ").trim().take(40).ifBlank { "Étal" }
}

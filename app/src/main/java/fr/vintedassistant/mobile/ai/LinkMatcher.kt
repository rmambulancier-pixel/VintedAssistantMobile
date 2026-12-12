package fr.vintedassistant.mobile.ai

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.ImagePart
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import fr.vintedassistant.mobile.domain.LinkAudit
import kotlinx.coroutines.CancellationException

/**
 * Ressemblance entre la photo d'une fiche et la photo d'un produit du fournisseur, par Gemini Nano sur le téléphone
 * (gratuit, hors ligne, appli au premier plan). Les deux images sont posées côte à côte dans une seule : l'API ne
 * garantit pas plusieurs images par requête.
 */
class LinkMatcher {
    private val model: GenerativeModel by lazy { Generation.getClient() }

    /** Score de 0 (bijoux différents) à 100 (même modèle), null si l'IA n'a pas répondu de façon lisible. */
    suspend fun score(fiche: Bitmap, supplier: Bitmap): Int? = try {
        val pair = sideBySide(fiche, supplier)
        val request = generateContentRequest(ImagePart(pair), TextPart(PROMPT)) { temperature = 0f }
        val text = model.generateContent(request).candidates.firstOrNull()?.text.orEmpty()
        pair.recycle()
        LinkAudit.parseScore(text)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private fun sideBySide(a: Bitmap, b: Bitmap, side: Int = 384): Bitmap {
        val out = Bitmap.createBitmap(side * 2 + 16, side, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(Color.WHITE)
        fun draw(bmp: Bitmap, left: Int) {
            val s = minOf(side.toFloat() / bmp.width, side.toFloat() / bmp.height)
            val w = (bmp.width * s).toInt(); val h = (bmp.height * s).toInt()
            val x = left + (side - w) / 2; val y = (side - h) / 2
            c.drawBitmap(bmp, null, Rect(x, y, x + w, y + h), null)
        }
        draw(a, 0)
        draw(b, side + 16)
        return out
    }

    companion object {
        private const val PROMPT =
            "The image shows two jewelry photos side by side. Left: a seller's own photo of one piece. " +
                "Right: a supplier catalog photo. Is the right one exactly the same jewelry model as the left one " +
                "(same link or chain shape, same pattern, same width, same color)? Similar style is not enough. " +
                "Answer with a single number from 0 (different model) to 100 (same model), nothing else."
    }
}

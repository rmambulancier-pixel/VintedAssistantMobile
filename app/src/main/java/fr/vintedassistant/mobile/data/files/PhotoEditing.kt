package fr.vintedassistant.mobile.data.files

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import fr.vintedassistant.mobile.domain.PhotoEdit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException

/** Applique une retouche sur le téléphone. L'image d'origine n'est pas modifiée. */
object PhotoEditing {
    fun colorMatrix(edit: PhotoEdit): ColorMatrix = ColorMatrix().apply { edit.matrices().forEach { postConcat(ColorMatrix(it)) } }

    fun turn(source: Bitmap, turns: Int): Bitmap =
        if (turns % 4 == 0) source
        else Bitmap.createBitmap(source, 0, 0, source.width, source.height, Matrix().apply { postRotate(90f * turns) }, true)

    fun apply(source: Bitmap, edit: PhotoEdit): Bitmap {
        val turned = turn(source, edit.turns)
        val box = edit.crop.pixels(turned.width, turned.height)
        val out = Bitmap.createBitmap(box.width, box.height, Bitmap.Config.ARGB_8888)
        val paint = Paint().apply { colorFilter = ColorMatrixColorFilter(colorMatrix(edit)) }
        Canvas(out).drawBitmap(turned, -box.left.toFloat(), -box.top.toFloat(), paint)
        return out
    }

    /** Photo retouchée en JPEG, sans métadonnées. */
    suspend fun render(store: PhotoStore, name: String, edit: PhotoEdit): ByteArray = withContext(Dispatchers.Default) {
        val source = BitmapFactory.decodeFile(store.file(name).path) ?: throw IOException("Photo illisible")
        ByteArrayOutputStream().use { stream ->
            if (!apply(source, edit).compress(Bitmap.CompressFormat.JPEG, 95, stream)) throw IOException("Compression JPEG impossible")
            stream.toByteArray()
        }
    }
}

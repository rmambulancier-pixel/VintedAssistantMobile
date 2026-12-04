package fr.vintedassistant.mobile.ui.editor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import fr.vintedassistant.mobile.domain.PhotoQuality
import fr.vintedassistant.mobile.ui.container
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/** Contrôle des photos de fiche, gardé en mémoire par nom de fichier (une photo ne change pas une fois enregistrée). */
object PhotoChecks {
    private val cache = ConcurrentHashMap<String, PhotoQuality.Verdict>()

    suspend fun verdict(context: Context, name: String): PhotoQuality.Verdict? = cache[name] ?: withContext(Dispatchers.Default) {
        val file = context.container().photoStore.file(name)
        if (!file.exists()) return@withContext null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0) return@withContext null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 512) sample *= 2
        val bmp = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return@withContext null
        val small = if (maxOf(bmp.width, bmp.height) > 640) {
            val f = 512.0 / maxOf(bmp.width, bmp.height)
            Bitmap.createScaledBitmap(bmp, (bmp.width * f).toInt().coerceAtLeast(1), (bmp.height * f).toInt().coerceAtLeast(1), true)
        } else bmp
        val w = small.width
        val h = small.height
        val px = IntArray(w * h)
        small.getPixels(px, 0, w, 0, 0, w, h)
        if (small !== bmp) small.recycle()
        bmp.recycle()
        val lum = IntArray(px.size) { i ->
            val c = px[i]
            ((c shr 16 and 0xFF) * 299 + (c shr 8 and 0xFF) * 587 + (c and 0xFF) * 114) / 1000
        }
        PhotoQuality.assess(bounds.outWidth, bounds.outHeight, lum, w, h).also { cache[name] = it }
    }
}

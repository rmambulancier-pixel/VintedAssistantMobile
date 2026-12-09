package fr.vintedassistant.mobile.data.files

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Copie des photos d'une fiche dans la galerie du téléphone (album Images/Étal), pour les choisir dans une appli qui
 * n'apparaît pas dans le menu de partage (l'appli Opla). Les photos d'Étal restent où elles sont ; aucune autorisation
 * n'est demandée (Android 10 et plus).
 */
object Gallery {
    const val ALBUM = "Étal"

    /** Nombre de photos copiées ; 0 avant Android 10. */
    suspend fun save(context: Context, files: List<File>, album: String = ALBUM): Int = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val stamp = System.currentTimeMillis()
            var saved = 0
            files.filter { it.isFile }.forEachIndexed { i, f ->
                val ext = f.extension.lowercase().ifBlank { "jpg" }
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, "etal-$stamp-${i + 1}.$ext")
                    put(MediaStore.MediaColumns.MIME_TYPE, if (ext == "png") "image/png" else if (ext == "webp") "image/webp" else "image/jpeg")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/" + album)
                    // Datées de maintenant, dans l'ordre de la fiche : en tête de la galerie, la première d'abord.
                    put(MediaStore.MediaColumns.DATE_TAKEN, stamp + files.size - i)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val uri = runCatching { resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) }.getOrNull() ?: return@forEachIndexed
                try {
                    val out = resolver.openOutputStream(uri) ?: throw java.io.IOException("Écriture impossible")
                    out.use { o -> f.inputStream().use { it.copyTo(o) } }
                    resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                    saved++
                } catch (e: Exception) {
                    runCatching { resolver.delete(uri, null, null) }
                }
            }
            saved
        } else {
            0
        }
    }
}

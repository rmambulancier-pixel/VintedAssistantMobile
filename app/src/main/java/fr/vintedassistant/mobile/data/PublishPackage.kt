package fr.vintedassistant.mobile.data

import android.content.Context
import android.graphics.Bitmap
import fr.vintedassistant.mobile.domain.Article
import fr.vintedassistant.mobile.domain.BatchCsv
import fr.vintedassistant.mobile.domain.OplaAd
import fr.vintedassistant.mobile.data.files.PhotoStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Paquets de publication : un dossier par fiche dans un ZIP, pour publier soi-même sur n'importe quelle plateforme.
 * Photos renommées dans l'ordre de la fiche, réencodées en JPEG (1600 px) donc sans métadonnées EXIF (lieu, appareil),
 * `annonce.txt` (titre, prix, description ; version Opla sans hashtags), `metadonnees.json`, et une `check-list.txt`
 * pour cocher les plateformes une fois publié.
 */
object PublishPackage {
    fun slug(title: String): String = Normalizer.normalize(title, Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")
        .lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40).ifBlank { "fiche" }

    suspend fun build(context: Context, articles: List<Article>, photos: PhotoStore, now: Long = System.currentTimeMillis()): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.FRANCE).format(Date(now))
        val out = File(dir, "etal-paquets-$stamp.zip")
        ZipOutputStream(out.outputStream().buffered()).use { zip ->
            fun put(name: String, bytes: ByteArray) { zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry() }
            val check = StringBuilder("Check-list de publication (${articles.size} fiches)\n\n")
            articles.forEachIndexed { n, a ->
                val folder = "%03d-%s".format(n + 1, slug(a.title))
                var count = 0
                a.photos.forEachIndexed { i, name ->
                    val bmp = photos.thumbnail(name, 1600) ?: return@forEachIndexed
                    val bytes = java.io.ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
                    put("$folder/%02d-%s.jpg".format(i + 1, slug(a.title)), bytes)
                    count++
                }
                val text = buildString {
                    appendLine(a.title); appendLine()
                    appendLine("Prix : ${BatchCsv.money(a.priceCents)} €"); appendLine()
                    appendLine(a.description.trim()); appendLine()
                    appendLine("----- Version Opla (sans hashtags) -----")
                    appendLine(OplaAd.title(a)); appendLine(OplaAd.description(a))
                }
                put("$folder/annonce.txt", text.toByteArray(Charsets.UTF_8))
                val meta = JSONObject()
                    .put("id", a.id).put("titre", a.title).put("prix", BatchCsv.money(a.priceCents))
                    .put("prix_plancher", BatchCsv.money(a.floorPriceCents)).put("categorie", a.category).put("etat", a.condition)
                    .put("marque", a.brand).put("taille", a.size).put("couleur", a.color).put("mots_cles", a.keywords)
                    .put("photos", JSONArray((1..count).map { "%02d-%s.jpg".format(it, slug(a.title)) }))
                put("$folder/metadonnees.json", meta.toString(2).toByteArray(Charsets.UTF_8))
                check.append("$folder · ${a.title.take(60)} · ${BatchCsv.money(a.priceCents)} €\n  [ ] Vinted  [ ] Opla  [ ] eBay  [ ] Leboncoin\n")
            }
            put("check-list.txt", check.toString().toByteArray(Charsets.UTF_8))
            put("fiches.csv", BatchCsv.export(articles).toByteArray(Charsets.UTF_8))
        }
        out
    }
}

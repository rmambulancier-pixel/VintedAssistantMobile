package fr.vintedassistant.mobile.ui.catalog

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import fr.vintedassistant.mobile.domain.Article
import fr.vintedassistant.mobile.domain.Catalog
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Dessin du catalogue au format A4 (595 × 842 points) : bandeau vert sapin, grille de 2 × 3 vignettes
 * photo + titre + prix, pied de page avec la ligne libre et la pagination. Tout est fait sur le téléphone.
 */
object CatalogPdf {
    private const val W = 595
    private const val H = 842
    private const val M = 32f
    private const val GAP = 14f
    private const val HEADER = 104f
    private const val FOOTER = 34f

    private val SAPIN = Color.rgb(0x14, 0x52, 0x50)
    private val SAPIN_DEEP = Color.rgb(0x0E, 0x3B, 0x3A)
    private val CORAIL = Color.rgb(0xE7, 0x6F, 0x51)
    private val CREME = Color.rgb(0xFF, 0xF4, 0xE0)
    private val PAPER = Color.rgb(0xFB, 0xF8, 0xF3)
    private val INK = Color.rgb(0x1B, 0x1C, 0x1A)
    private val MUTED = Color.rgb(0x6B, 0x67, 0x60)

    /** Écrit le PDF dans [out] et renvoie le nombre de pages. [photo] donne le fichier d'une photo par son nom. */
    fun write(articles: List<Article>, options: Catalog.Options, photo: (String) -> File, out: File): Int {
        val pages = Catalog.pages(articles)
        val doc = PdfDocument()
        val date = SimpleDateFormat("d MMMM yyyy", Locale.FRANCE).format(Date())
        try {
            pages.forEachIndexed { index, items ->
                val page = doc.startPage(PdfDocument.PageInfo.Builder(W, H, index + 1).create())
                val c = page.canvas
                c.drawColor(PAPER)
                header(c, options.title, "$date · ${articles.size} pièce${if (articles.size > 1) "s" else ""}", first = index == 0)
                grid(c, items, options, photo)
                footer(c, options.footer, index + 1, pages.size)
                doc.finishPage(page)
            }
            out.parentFile?.mkdirs()
            out.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
        return pages.size
    }

    private fun paint(color: Int, size: Float, bold: Boolean = false) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        textSize = size
        typeface = Typeface.create(Typeface.SANS_SERIF, if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    private fun header(c: Canvas, title: String, subtitle: String, first: Boolean) {
        val band = Paint().apply { shader = LinearGradient(0f, 0f, W.toFloat(), HEADER, SAPIN_DEEP, SAPIN, Shader.TileMode.CLAMP) }
        c.drawRect(0f, 0f, W.toFloat(), HEADER, band)
        // Petit auvent festonné, rappel du logo.
        val scallop = Paint(Paint.ANTI_ALIAS_FLAG)
        val r = 9f
        var x = 0f
        var i = 0
        while (x < W) {
            scallop.color = if (i % 2 == 0) CORAIL else CREME
            c.drawArc(RectF(x, HEADER - r, x + 2 * r, HEADER + r), 0f, 180f, true, scallop)
            x += 2 * r
            i++
        }
        c.drawText("Étal", M, 34f, paint(CREME, 13f, bold = true).apply { letterSpacing = 0.2f })
        c.drawText(fit(title, paint(Color.WHITE, if (first) 26f else 20f, bold = true), W - 2 * M), M, 68f, paint(Color.WHITE, if (first) 26f else 20f, bold = true))
        c.drawText(subtitle, M, 88f, paint(CREME, 11f))
    }

    private fun grid(c: Canvas, items: List<Article>, options: Catalog.Options, photo: (String) -> File) {
        val top = HEADER + 26f
        val cellW = (W - 2 * M - GAP) / 2
        val cellH = (H - top - FOOTER - 12f - 2 * GAP) / 3
        val photoH = cellH - 46f
        val card = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(18, 0, 0, 0) }
        val titleP = paint(INK, 10.5f, bold = true)
        val priceP = paint(SAPIN, 12f, bold = true)
        val placeholder = Paint().apply { color = Color.rgb(0xF1, 0xEC, 0xE3) }
        items.forEachIndexed { i, a ->
            val col = i % 2
            val row = i / 2
            val left = M + col * (cellW + GAP)
            val t = top + row * (cellH + GAP)
            val rect = RectF(left, t, left + cellW, t + cellH)
            c.drawRoundRect(RectF(rect.left + 1, rect.top + 2, rect.right + 1, rect.bottom + 2), 12f, 12f, shadow)
            c.drawRoundRect(rect, 12f, 12f, card)
            val photoRect = RectF(left, t, left + cellW, t + photoH)
            c.save()
            c.clipPath(Path().apply { addRoundRect(photoRect, floatArrayOf(12f, 12f, 12f, 12f, 0f, 0f, 0f, 0f), Path.Direction.CW) })
            val bmp = a.photos.firstOrNull()?.let { decode(photo(it), 640) }
            if (bmp != null) {
                c.drawBitmap(bmp, centerCrop(bmp, photoRect), photoRect, Paint(Paint.FILTER_BITMAP_FLAG))
                bmp.recycle()
            } else {
                c.drawRect(photoRect, placeholder)
            }
            c.restore()
            val (title, price) = Catalog.caption(a, options.showPrices)
            val textW = cellW - 20f - (price?.let { priceP.measureText(it) + 8f } ?: 0f)
            c.drawText(fit(title, titleP, textW), left + 10f, t + photoH + 27f, titleP)
            if (price != null) {
                val pw = priceP.measureText(price)
                c.drawText(price, left + cellW - 10f - pw, t + photoH + 27f, priceP)
            }
        }
    }

    private fun footer(c: Canvas, text: String, page: Int, total: Int) {
        val p = paint(MUTED, 9f)
        val y = H - 18f
        c.drawLine(M, y - 14f, W - M, y - 14f, Paint().apply { color = Color.rgb(0xE5, 0xDF, 0xD5) })
        if (text.isNotBlank()) c.drawText(fit(text.trim(), p, W - 2 * M - 60f), M, y, p)
        val n = "$page / $total"
        c.drawText(n, W - M - p.measureText(n), y, p)
    }

    /** Raccourcit le texte avec « … » pour qu'il tienne dans [max] points. */
    private fun fit(text: String, p: Paint, max: Float): String {
        if (p.measureText(text) <= max) return text
        var s = text
        while (s.isNotEmpty() && p.measureText("$s…") > max) s = s.dropLast(1)
        return s.trimEnd() + "…"
    }

    private fun centerCrop(b: Bitmap, dst: RectF): Rect {
        val target = dst.width() / dst.height()
        val src = b.width.toFloat() / b.height
        return if (src > target) {
            val w = (b.height * target).toInt()
            val x = (b.width - w) / 2
            Rect(x, 0, x + w, b.height)
        } else {
            val h = (b.width / target).toInt()
            val y = (b.height - h) / 2
            Rect(0, y, b.width, y + h)
        }
    }

    private fun decode(f: File, max: Int): Bitmap? {
        if (!f.exists()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= max && bounds.outHeight / (sample * 2) >= max) sample *= 2
        return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }
}

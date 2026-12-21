package fr.vintedassistant.mobile.data

import android.content.Context
import fr.vintedassistant.mobile.VintedBoostApp
import fr.vintedassistant.mobile.data.local.VintedBoostDatabase
import fr.vintedassistant.mobile.domain.DraftMerge
import fr.vintedassistant.mobile.domain.StockLedger
import kotlinx.coroutines.flow.first
import java.io.File

/**
 * Fusion des brouillons en double (1.77.0), lancée au démarrage et idempotente : rien à faire, rien n'est touché.
 * Avant toute suppression, copie brute de la base dans filesDir/avant-fusion (3 gardées). Les lots ne changent pas.
 */
object DraftMergeRunner {
    private const val PREFS = "fusion_brouillons"
    private const val K_LOG = "derniere_fusion"

    fun lastLog(ctx: Context): String = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(K_LOG, "").orEmpty()

    suspend fun run(ctx: Context): Int {
        val app = ctx.applicationContext
        val c = (app as VintedBoostApp).container
        val stock = StockLedger.build(c.purchaseRepository.orders.first(), c.articleRepository.articles.first())
        val saleIds = c.articleRepository.sales.first().mapNotNull { it.articleId }.toSet()
        val groups = DraftMerge.plan(stock, c.articleRepository.platformListings.first(), saleIds)
        if (groups.isEmpty()) return 0
        backup(app)
        var n = 0
        groups.forEach { g -> g.drop.forEach { a -> n += runCatching { c.articleRepository.delete(a.id) }.getOrDefault(0).coerceAtMost(1) } }
        val text = "Le ${java.text.SimpleDateFormat("d MMM 'à' HH'h'mm", java.util.Locale.FRANCE).format(java.util.Date())} : " +
            groups.joinToString(" ; ") { "« ${(it.keep.title).take(30)} » gardée (n° ${it.keep.id}), ${it.drop.size} brouillon(s) en double retiré(s)" } +
            ". Pièces revenues en réserve, lots inchangés ; copie de la base faite avant."
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(K_LOG, text).apply()
        return n
    }

    private fun backup(ctx: Context) {
        val db = ctx.getDatabasePath(VintedBoostDatabase.FILE_NAME)
        if (!db.isFile) return
        val dir = File(ctx.filesDir, "avant-fusion").apply { mkdirs() }
        val stamp = System.currentTimeMillis()
        db.copyTo(File(dir, "${db.name}-$stamp"), overwrite = true)
        File(db.path + "-wal").takeIf { it.isFile }?.copyTo(File(dir, "${db.name}-$stamp-wal"), overwrite = true)
        dir.listFiles().orEmpty().filter { !it.name.endsWith("-wal") }.sortedByDescending { it.lastModified() }.drop(3)
            .forEach { f -> f.delete(); File(f.path + "-wal").delete() }
    }
}

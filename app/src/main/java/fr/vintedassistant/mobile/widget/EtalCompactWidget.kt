package fr.vintedassistant.mobile.widget

import android.util.SizeF
import android.os.Build
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import fr.vintedassistant.mobile.MainActivity
import fr.vintedassistant.mobile.R
import fr.vintedassistant.mobile.domain.EtalLine
import fr.vintedassistant.mobile.domain.EtalLine.Tone
import fr.vintedassistant.mobile.reminders.RepublishReminder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Étal compact 4 × 1 (Coffre#26), pour les pages 2 à 4 : la ligne Étal du centre de commandement seule. Ventes et net
 * du mois ; colis à déposer en rouge s'il y en a, sinon « Aucun colis à déposer » en vert. Toucher ouvre Étal.
 * Présentation d'une ligne de l'ancien centre de commandement (1.72.0).
 */
class EtalCompactWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        scope.launch {
            try { render(context, manager, ids) } finally { pending.finish() }
        }
    }

    companion object {
        internal fun color(tone: Tone): Int = when (tone) {
            Tone.GREEN -> 0xFF7DD69B.toInt()
            Tone.ORANGE -> 0xFFF5B54A.toInt()
            Tone.RED -> 0xFFF2647A.toInt()
            Tone.DIM -> 0x99FFFFFF.toInt()
            Tone.NORMAL -> 0xFFFFFFFF.toInt()
        }

        /** Détail : premier segment (avant « · ») à la couleur du statut, la suite en gris clair. */
        internal fun detail(status: String, tone: Tone): CharSequence {
            val cut = status.indexOf(" · ").takeIf { it > 0 } ?: status.length
            val out = android.text.SpannableString(status)
            if (tone != Tone.NORMAL) out.setSpan(android.text.style.ForegroundColorSpan(color(tone)), 0, cut, 0)
            return out
        }

        /** Icône d'Étal dessinée en image (une icône adaptative passe mal dans un widget). */
        private fun appIcon(context: Context): android.graphics.Bitmap? = runCatching {
            val d = context.packageManager.getApplicationIcon(context.packageName)
            val size = (36 * context.resources.displayMetrics.density).toInt().coerceAtLeast(48)
            android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888).also { b ->
                d.setBounds(0, 0, size, size); d.draw(android.graphics.Canvas(b))
            }
        }.getOrNull()

        internal fun dotFor(tone: Tone): Int = when (tone) {
            Tone.RED -> R.drawable.widget_dot_red
            Tone.ORANGE -> R.drawable.widget_dot_orange
            else -> R.drawable.widget_dot_green
        }

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, EtalCompactWidget::class.java))
            if (ids.isEmpty()) return
            scope.launch { runCatching { render(context, manager, ids) } }
        }

        private suspend fun render(context: Context, manager: AppWidgetManager, ids: IntArray) {
            val s = try { SalesWidget.summary(context) } catch (e: Exception) { return }
            val icon = appIcon(context)
            val pending = run {
                val intent = Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                if (s.parcelsCount > 0) intent.putExtra(RepublishReminder.EXTRA_OPEN_TAB, RepublishReminder.TAB_SALES)
                PendingIntent.getActivity(context, if (s.parcelsCount > 0) 7301 else 7300, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            }
            // Une rangée : la ligne Étal du centre de commandement.
            val r = EtalLine.etalCompact(s)
            val line = RemoteViews(context.packageName, R.layout.widget_etal_compact)
            icon?.let { line.setImageViewBitmap(R.id.ec_icon, it) }
            line.setTextViewText(R.id.ec_main, r.main)
            line.setTextViewText(R.id.ec_status, detail(r.status, r.tone))
            line.setOnClickPendingIntent(R.id.ec_root, pending)
            // Deux rangées et plus : « Étal · À suivre ».
            val (a, b) = EtalLine.followUp(s)
            val card = RemoteViews(context.packageName, R.layout.widget_etal_suivi)
            icon?.let { card.setImageViewBitmap(R.id.es_icon, it) }
            fun fill(t: EtalLine.FollowTile, count: Int, unit: Int, label: Int, dot: Int) {
                card.setTextViewText(count, t.count)
                card.setTextViewText(unit, t.unit)
                card.setTextViewText(label, t.label)
                card.setTextViewText(dot, t.glyph)
                card.setInt(dot, "setBackgroundResource", dotFor(t.tone))
            }
            fill(a, R.id.es_a_count, R.id.es_a_unit, R.id.es_a_label, R.id.es_a_dot)
            fill(b, R.id.es_b_count, R.id.es_b_unit, R.id.es_b_label, R.id.es_b_dot)
            card.setTextViewText(R.id.es_footer, s.lastSale.ifBlank { "Aucune vente pour l'instant" })
            card.setOnClickPendingIntent(R.id.es_root, pending)
            val rv = if (Build.VERSION.SDK_INT >= 31) RemoteViews(mapOf(SizeF(180f, 40f) to line, SizeF(180f, 120f) to card)) else card
            ids.forEach { manager.updateAppWidget(it, rv) }
        }
    }
}

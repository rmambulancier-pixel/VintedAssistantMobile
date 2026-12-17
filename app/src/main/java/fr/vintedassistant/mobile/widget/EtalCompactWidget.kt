package fr.vintedassistant.mobile.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import fr.vintedassistant.mobile.MainActivity
import fr.vintedassistant.mobile.R
import fr.vintedassistant.mobile.domain.CommandCenter
import fr.vintedassistant.mobile.reminders.RepublishReminder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Étal compact 4 × 1 (Coffre#26), pour les pages 2 à 4 : la ligne Étal du centre de commandement seule. Ventes et net
 * du mois ; colis à déposer en rouge s'il y en a, sinon « Aucun colis à déposer » en vert. Toucher ouvre Étal.
 */
class EtalCompactWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        scope.launch {
            try { render(context, manager, ids) } finally { pending.finish() }
        }
    }

    companion object {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, EtalCompactWidget::class.java))
            if (ids.isEmpty()) return
            scope.launch { runCatching { render(context, manager, ids) } }
        }

        private suspend fun render(context: Context, manager: AppWidgetManager, ids: IntArray) {
            val s = try { SalesWidget.summary(context) } catch (e: Exception) { return }
            val r = CommandCenter.etal(s)
            val rv = RemoteViews(context.packageName, R.layout.widget_etal_compact)
            rv.setTextViewText(R.id.ec_main, r.main)
            rv.setTextViewText(R.id.ec_status, r.status)
            rv.setTextColor(R.id.ec_status, CommandCenterWidget.color(r.tone))
            val intent = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (s.parcelsCount > 0) intent.putExtra(RepublishReminder.EXTRA_OPEN_TAB, RepublishReminder.TAB_SALES)
            rv.setOnClickPendingIntent(R.id.ec_root, PendingIntent.getActivity(
                context, if (s.parcelsCount > 0) 7301 else 7300, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ))
            ids.forEach { manager.updateAppWidget(it, rv) }
        }
    }
}

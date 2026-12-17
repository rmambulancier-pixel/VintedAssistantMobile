package fr.vintedassistant.mobile.notifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import fr.vintedassistant.mobile.MainActivity
import fr.vintedassistant.mobile.domain.ProfitAlert
import fr.vintedassistant.mobile.domain.Sale
import fr.vintedassistant.mobile.reminders.RepublishReminder

/**
 * Notification immédiate quand une vente, ou le mois en cours, passe sous la cible (orange) ou le plancher (rouge).
 * Ce qui a déjà été signalé est gardé sur le téléphone. À la première mise en route (ou quand les seuils changent),
 * les ventes déjà là sont notées sans notification : seules les nouvelles ventes et corrections alertent.
 */
object ProfitWatch {
    private const val CHANNEL_ID = "benefice"
    private const val PREFS = "alerte_benefice"
    private const val K_SEEDED = "seuils"

    fun check(context: Context, sales: List<Sale>, contributionBp: Int, floorBp: Int, targetBp: Int, now: Long = System.currentTimeMillis()) {
        if (!ProfitAlert.enabled(floorBp, targetBp)) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val thresholds = "$contributionBp/$floorBp/$targetBp"
        val notified = prefs.all.filterKeys { it != K_SEEDED }
            .mapNotNull { (k, v) -> runCatching { ProfitAlert.Level.valueOf(v as String) }.getOrNull()?.let { k to it } }.toMap()
        val alerts = ProfitAlert.pending(sales, contributionBp, floorBp, targetBp, notified, now)
        val seeding = prefs.getString(K_SEEDED, null) != thresholds
        val edit = prefs.edit()
        if (seeding) {
            notified.keys.forEach { edit.remove(it) }
            edit.putString(K_SEEDED, thresholds)
        }
        val fresh = if (seeding) ProfitAlert.pending(sales, contributionBp, floorBp, targetBp, emptyMap(), now) else alerts
        fresh.forEach { a ->
            edit.putString(a.key, a.level.name)
            if (!seeding || a.saleId == null) notify(context, a, floorBp, targetBp)
        }
        edit.apply()
    }

    private fun notify(context: Context, a: ProfitAlert.Alert, floorBp: Int, targetBp: Int) {
        if (!RepublishReminder.canNotify(context)) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Alerte bénéfice net", NotificationManager.IMPORTANCE_HIGH),
            )
        }
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(RepublishReminder.EXTRA_OPEN_TAB, RepublishReminder.TAB_SALES)
        val id = 7000 + ((a.saleId ?: 999L) % 1000).toInt()
        val pending = PendingIntent.getActivity(context, id, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val (title, text) = ProfitAlert.text(a, floorBp, targetBp)
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(fr.vintedassistant.mobile.R.drawable.ic_launcher_monochrome)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setColor(if (a.level == ProfitAlert.Level.RED) 0xFFC62828.toInt() else 0xFFEF6C00.toInt())
            .setColorized(false)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        try { NotificationManagerCompat.from(context).notify(id, n) } catch (e: SecurityException) { }
    }
}

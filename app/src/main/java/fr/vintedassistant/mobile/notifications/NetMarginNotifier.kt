package fr.vintedassistant.mobile.notifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import fr.vintedassistant.mobile.MainActivity
import fr.vintedassistant.mobile.domain.Article
import fr.vintedassistant.mobile.domain.NetMargin
import fr.vintedassistant.mobile.domain.NetMarginAlerts
import fr.vintedassistant.mobile.domain.Sale
import fr.vintedassistant.mobile.reminders.RepublishReminder

/**
 * Alerte de bénéfice net (Coffre#25) : notification Android immédiate quand une vente ou une fiche passe orange ou
 * rouge. Canal dédié à importance haute ; le tap ouvre la fiche concernée pour une fiche, l'onglet Ventes pour une
 * vente et pour l'alerte groupée. Mémoire anti-doublon dans les préférences locales. Rien ne sort du téléphone.
 */
object NetMarginNotifier {
    const val CHANNEL_ID = "benefice_net"
    const val EXTRA_OPEN_ARTICLE = "open_article"
    private const val PREFS = "net_margin_alerts"
    private const val K_MEMORY = "memory"
    private const val TAG = "EtalBeneficeNet"
    private const val GROUP_ID = 7999

    private val lock = Any()

    /** Compare l'état actuel au dernier notifié, envoie les alertes et retient les niveaux. Renvoie le plan suivi. */
    fun check(context: Context, sales: List<Sale>, articles: List<Article>, params: NetMargin.Params,
              weighted: Map<Long, Long> = emptyMap(), packagingCents: Long = 0): NetMarginAlerts.Plan {
        val app = context.applicationContext
        synchronized(lock) {
            val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val memory = NetMarginAlerts.decode(prefs.getString(K_MEMORY, null))
            val plan = NetMarginAlerts.plan(NetMarginAlerts.subjects(sales, articles, params, weighted, packagingCents), memory)
            if (plan.memory != memory) prefs.edit().putString(K_MEMORY, NetMarginAlerts.encode(plan.memory)).apply()
            if (plan.all.isEmpty()) return plan
            // Journal local : preuve de l'alerte, même si la permission manque.
            plan.all.forEach { Log.i(TAG, "${it.alert.level.label} ${it.alert.key} : ${it.alert.title}") }
            if (!RepublishReminder.canNotify(app)) {
                Log.w(TAG, "Notifications non autorisées : ${plan.all.size} alerte(s) visibles dans l'application seulement.")
                return plan
            }
            createChannel(app)
            plan.single.forEach { p ->
                post(app, idOf(p.alert.key), p.alert.title, p.alert.text, if (p.subject.isSale) null else p.subject.articleId)
            }
            if (plan.grouped.isNotEmpty()) {
                val (title, text) = NetMarginAlerts.groupedText(plan.grouped)
                post(app, GROUP_ID, title, text, null)
            }
            return plan
        }
    }

    private fun idOf(key: String) = 7000 + Math.floorMod(key.hashCode(), 990)

    private fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Alertes de bénéfice net", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Vente ou fiche sous la cible (orange) ou sous le plancher (rouge) de bénéfice net."
                },
            )
        }
    }

    /** [articleId] : fiche à ouvrir ; null : onglet Ventes. */
    private fun post(context: Context, id: Int, title: String, text: String, articleId: Long?) {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(RepublishReminder.EXTRA_OPEN_TAB, RepublishReminder.TAB_SALES)
        if (articleId != null) intent.putExtra(EXTRA_OPEN_ARTICLE, articleId)
        val pending = PendingIntent.getActivity(context, id, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(fr.vintedassistant.mobile.R.drawable.ic_launcher_monochrome)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(id, notification)
        } catch (e: SecurityException) {
            Log.w(TAG, "Permission retirée : alerte non affichée.")
        }
    }
}

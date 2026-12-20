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
import fr.vintedassistant.mobile.domain.FundsTracking
import fr.vintedassistant.mobile.reminders.RepublishReminder

/**
 * Virements à valider (Coffre#33) : une notification quand le rapprochement trouve une exception qui n'a pas encore
 * été signalée (même montant, virement groupé, écart de frais, remboursement…). Une seule notification groupée, mise
 * à jour ; rien de nouveau, rien n'est envoyé. Le tap ouvre Ventes, liste « À valider ».
 */
object FundsNotifier {
    const val CHANNEL_ID = "virements"
    const val EXTRA_SALES_FILTER = "sales_filter"
    private const val PREFS = "virements_signales"
    private const val K_SEEN = "vus"
    private const val ID = 7350

    /** Clé stable d'une exception : virement et type ; une exception déjà signalée ne l'est pas deux fois. */
    fun keyOf(r: FundsTracking.Review) = "${r.transferId}#${r.issue.name}"

    /** Exceptions pas encore signalées, parmi [reviews], au vu de [seen]. Pur, testé. */
    fun fresh(reviews: List<FundsTracking.Review>, seen: Set<String>): List<FundsTracking.Review> =
        reviews.filter { it.issue != FundsTracking.Issue.LEFT_PENDING && it.issue != FundsTracking.Issue.HISTORY && keyOf(it) !in seen }

    fun text(fresh: List<FundsTracking.Review>, total: Int): Pair<String, String> {
        val title = if (total == 1) "1 virement à valider" else "$total virements à valider"
        val text = fresh.take(3).joinToString(" · ") { it.issue.label } + if (fresh.size > 3) " · …" else ""
        return title to "$text. Étal n'a rien apparié d'office : à confirmer dans Ventes, « À valider »."
    }

    fun reviews(context: Context, reviews: List<FundsTracking.Review>) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val seen = prefs.getStringSet(K_SEEN, emptySet()).orEmpty()
        val open = reviews.filter { it.issue != FundsTracking.Issue.LEFT_PENDING && it.issue != FundsTracking.Issue.HISTORY }
        val new = fresh(reviews, seen)
        // On ne garde en mémoire que les exceptions encore ouvertes : une exception réglée puis revenue sera signalée.
        prefs.edit().putStringSet(K_SEEN, open.map(::keyOf).toSet()).apply()
        if (open.isEmpty()) { NotificationManagerCompat.from(app).cancel(ID); return }
        if (new.isEmpty() || !RepublishReminder.canNotify(app)) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            app.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Virements à valider", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Virement bancaire que le rapprochement n'a pas pu apparier sans doute."
                },
            )
        }
        val (title, text) = text(new, open.size)
        val intent = Intent(app, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(RepublishReminder.EXTRA_OPEN_TAB, RepublishReminder.TAB_SALES)
            .putExtra(EXTRA_SALES_FILTER, "REVIEW")
        val pending = PendingIntent.getActivity(app, ID, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(app, CHANNEL_ID)
            .setSmallIcon(fr.vintedassistant.mobile.R.drawable.ic_launcher_monochrome)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        try { NotificationManagerCompat.from(app).notify(ID, n) } catch (e: SecurityException) { }
    }
}

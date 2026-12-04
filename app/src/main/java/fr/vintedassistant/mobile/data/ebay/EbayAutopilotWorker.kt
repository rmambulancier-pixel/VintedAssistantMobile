package fr.vintedassistant.mobile.data.ebay

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import fr.vintedassistant.mobile.MainActivity
import fr.vintedassistant.mobile.R
import fr.vintedassistant.mobile.VintedBoostApp
import fr.vintedassistant.mobile.domain.EbayAutopilot
import fr.vintedassistant.mobile.domain.StaleListings
import fr.vintedassistant.mobile.reminders.RepublishReminder
import java.util.concurrent.TimeUnit

/** Réglages des automatismes eBay (désactivés par défaut) et dates de suivi, gardés sur ce téléphone. */
object EbayAutopilotPrefs {
    const val OFFERS = "offers"
    const val DROPS = "drops"
    const val PUBLISH = "publish"
    private const val K_REPORT = "report"
    private const val K_REPORT_AT = "report_at"

    private fun prefs(c: Context) = c.getSharedPreferences("ebay_autopilot", Context.MODE_PRIVATE)
    private fun marks(c: Context) = c.getSharedPreferences("stale_listings", Context.MODE_PRIVATE)

    fun isOn(c: Context, key: String): Boolean = prefs(c).getBoolean(key, false)
    fun set(c: Context, key: String, on: Boolean) = prefs(c).edit().putBoolean(key, on).apply()
    fun anyOn(c: Context): Boolean = listOf(OFFERS, DROPS, PUBLISH).any { isOn(c, it) }

    fun lastOffer(c: Context, listingId: String): Long = prefs(c).getLong("offer:$listingId", 0L)
    fun markOffer(c: Context, listingId: String, at: Long) = prefs(c).edit().putLong("offer:$listingId", at).apply()

    fun staleSince(c: Context, l: fr.vintedassistant.mobile.domain.PlatformListing): Long =
        maxOf(l.publishedAt, marks(c).getLong(StaleListings.markKey(l), 0L))
    fun markDrop(c: Context, l: fr.vintedassistant.mobile.domain.PlatformListing, at: Long) =
        marks(c).edit().putLong(StaleListings.markKey(l), at).apply()

    fun saveReport(c: Context, text: String, at: Long = System.currentTimeMillis()) =
        prefs(c).edit().putString(K_REPORT, text).putLong(K_REPORT_AT, at).apply()
    fun lastReport(c: Context): Pair<Long, String>? =
        prefs(c).getLong(K_REPORT_AT, 0L).takeIf { it > 0 }?.let { it to prefs(c).getString(K_REPORT, "").orEmpty() }
}

/**
 * Passage quotidien des automatismes eBay activés (réseau requis). Rien ne se passe tant qu'aucun n'est activé.
 * Une notification résume ce qui a été fait.
 */
class EbayAutopilotWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext
        if (!EbayAutopilotPrefs.anyOn(c)) return Result.success()
        val service = (c as VintedBoostApp).container.ebay
        if (!service.vault.ready) return Result.success()
        return try {
            val report = service.autopilot(
                offers = EbayAutopilotPrefs.isOn(c, EbayAutopilotPrefs.OFFERS),
                drops = EbayAutopilotPrefs.isOn(c, EbayAutopilotPrefs.DROPS),
                publish = EbayAutopilotPrefs.isOn(c, EbayAutopilotPrefs.PUBLISH),
                lastOffer = { EbayAutopilotPrefs.lastOffer(c, it) },
                markOffer = { id, at -> EbayAutopilotPrefs.markOffer(c, id, at) },
                staleSince = { EbayAutopilotPrefs.staleSince(c, it) },
                markDrop = { l, at -> EbayAutopilotPrefs.markDrop(c, l, at) },
            )
            val text = report.lines().joinToString("\n").ifBlank { "Rien à faire aujourd'hui." }
            EbayAutopilotPrefs.saveReport(c, text)
            if (!report.isEmpty) notify(c, text)
            Result.success()
        } catch (e: Exception) {
            EbayAutopilotPrefs.saveReport(c, "Passage interrompu : ${e.message?.take(120)}")
            if (runAttemptCount < 2) Result.retry() else Result.success()
        }
    }

    companion object {
        private const val PERIODIC = "ebay-autopilot"
        private const val NOW = "ebay-autopilot-now"
        private const val CHANNEL = "ebay_autopilot"
        private val net = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        fun schedule(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<EbayAutopilotWorker>(1, TimeUnit.DAYS).setInitialDelay(2, TimeUnit.HOURS).setConstraints(net).build(),
            )
        }

        fun now(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                NOW, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<EbayAutopilotWorker>().setConstraints(net).build(),
            )
        }

        private fun notify(context: Context, text: String) {
            if (!RepublishReminder.canNotify(context)) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
                    NotificationChannel(CHANNEL, "Automatismes eBay", NotificationManager.IMPORTANCE_LOW),
                )
            }
            val open = PendingIntent.getActivity(
                context, 7100, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val n = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle("eBay : passage du jour")
                .setContentText(text.lineSequence().first())
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            try { NotificationManagerCompat.from(context).notify(7100, n) } catch (e: SecurityException) { /* permission retirée */ }
        }
    }
}

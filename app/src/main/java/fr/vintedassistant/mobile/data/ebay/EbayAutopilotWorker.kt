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
    const val RELIST = "relist"
    /** Vrai : le passage quotidien agit seul ; faux : il prépare une liste à valider. */
    private const val K_AUTO = "auto"
    private const val K_RELISTS = "relists"
    private const val K_PENDING = "pending"
    private const val K_REPORT = "report"
    private const val K_REPORT_AT = "report_at"

    private fun prefs(c: Context) = c.getSharedPreferences("ebay_autopilot", Context.MODE_PRIVATE)
    private fun marks(c: Context) = c.getSharedPreferences("stale_listings", Context.MODE_PRIVATE)

    fun auto(c: Context): Boolean = prefs(c).getBoolean(K_AUTO, true)
    fun setAuto(c: Context, on: Boolean) = prefs(c).edit().putBoolean(K_AUTO, on).apply()

    fun isOn(c: Context, key: String): Boolean = prefs(c).getBoolean(key, false)
    fun set(c: Context, key: String, on: Boolean) = prefs(c).edit().putBoolean(key, on).apply()
    fun anyOn(c: Context): Boolean = listOf(OFFERS, DROPS, PUBLISH, RELIST).any { isOn(c, it) }

    /** Annonces relancées automatiquement (baisse ou remise en ligne) : les notifications « qui stagnent » s'en écartent. */
    fun stalePassOn(c: Context): Boolean = isOn(c, DROPS) || isOn(c, RELIST)

    /** Remises en ligne faites par Étal (deux mois gardés) : limite de vente et annonces gratuites du mois. */
    fun relists(c: Context): List<fr.vintedassistant.mobile.domain.EbayBoost.Relist> =
        prefs(c).getString(K_RELISTS, "").orEmpty().lineSequence().mapNotNull { fr.vintedassistant.mobile.domain.EbayBoost.decodeRelist(it) }.toList()

    fun addRelist(c: Context, r: fr.vintedassistant.mobile.domain.EbayBoost.Relist) {
        val keep = (relists(c) + r).filter { it.at > r.at - 62 * fr.vintedassistant.mobile.domain.DAY_MS }
        prefs(c).edit().putString(K_RELISTS, keep.joinToString("\n") { fr.vintedassistant.mobile.domain.EbayBoost.encodeRelist(it) }).apply()
    }

    fun lastRelist(c: Context, sku: String): Long = relists(c).filter { it.sku == sku }.maxOfOrNull { it.at } ?: 0L

    /** Annonces terminées dont la remise en ligne a échoué : republiées au prochain passage. */
    fun pending(c: Context): List<fr.vintedassistant.mobile.domain.EbayBoost.Pending> =
        prefs(c).getString(K_PENDING, "").orEmpty().lineSequence().mapNotNull { fr.vintedassistant.mobile.domain.EbayBoost.Pending.decode(it) }.toList()

    private fun savePending(c: Context, list: List<fr.vintedassistant.mobile.domain.EbayBoost.Pending>) =
        prefs(c).edit().putString(K_PENDING, list.joinToString("\n") { it.encode() }).apply()

    fun addPending(c: Context, p: fr.vintedassistant.mobile.domain.EbayBoost.Pending) = savePending(c, pending(c).filter { it.sku != p.sku } + p)
    fun clearPending(c: Context, sku: String) = savePending(c, pending(c).filter { it.sku != sku })

    /** Dates de suivi lues et notées par le service eBay (offres, baisses, remises en ligne, attentes). */
    fun tracker(c: Context): EbayService.Marks = object : EbayService.Marks {
        override fun lastOffer(listingId: String) = EbayAutopilotPrefs.lastOffer(c, listingId)
        override fun markOffer(listingId: String, at: Long) = EbayAutopilotPrefs.markOffer(c, listingId, at)
        override fun lastDrop(l: fr.vintedassistant.mobile.domain.PlatformListing) = marks(c).getLong(StaleListings.markKey(l), 0L)
        override fun markDrop(l: fr.vintedassistant.mobile.domain.PlatformListing, at: Long) = EbayAutopilotPrefs.markDrop(c, l, at)
        override fun lastRelist(sku: String) = EbayAutopilotPrefs.lastRelist(c, sku)
        override fun relists() = EbayAutopilotPrefs.relists(c)
        override fun markRelist(r: fr.vintedassistant.mobile.domain.EbayBoost.Relist) = addRelist(c, r)
        override fun pending() = EbayAutopilotPrefs.pending(c)
        override fun addPending(p: fr.vintedassistant.mobile.domain.EbayBoost.Pending) = EbayAutopilotPrefs.addPending(c, p)
        override fun clearPending(sku: String) = EbayAutopilotPrefs.clearPending(c, sku)
    }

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
 * Passage quotidien des actions eBay activées (réseau requis). Seul ([EbayAutopilotPrefs.auto], choix de Mickaël du
 * 23 décembre 2026), il agit et rend compte ; sinon il prépare une liste à valider dans Republier › eBay.
 */
class EbayAutopilotWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext
        // Une remise en ligne refusée par eBay est rappelée chaque jour, même sans automatisme activé.
        if (!EbayAutopilotPrefs.anyOn(c) && EbayAutopilotPrefs.pending(c).isEmpty()) return Result.success()
        val service = (c as VintedBoostApp).container.ebay
        if (!service.vault.ready) return Result.success()
        // Cadencement : plages horaires, plafond du jour, pause après erreur ou limite de débit d'eBay.
        val pacer = c.container.pacer
        when (val d = pacer.decide(fr.vintedassistant.mobile.domain.HumanScheduler.Action.PRICE_WATCH)) {
            is fr.vintedassistant.mobile.domain.HumanScheduler.Decision.Wait -> {
                fr.vintedassistant.mobile.scheduler.deferWork<EbayAutopilotWorker>(c, "ebay_autopilot", d)
                return Result.success()
            }
            is fr.vintedassistant.mobile.domain.HumanScheduler.Decision.Go -> pacer.pace(d)
        }
        return try {
            val p = EbayAutopilotPrefs
            val offers = p.isOn(c, p.OFFERS)
            val drops = p.isOn(c, p.DROPS)
            val publish = p.isOn(c, p.PUBLISH)
            val relist = p.isOn(c, p.RELIST)
            if (p.auto(c)) {
                val report = service.autopilot(offers, drops, publish, relist, p.tracker(c), auto = true)
                val lines = report.lines()
                p.saveReport(c, lines.joinToString("\n").ifBlank { "Rien à faire aujourd'hui." })
                if (!report.isEmpty) notify(c, if (report.held.isEmpty()) "eBay : passage du jour" else "eBay : ${report.held.size} point(s) à valider", lines)
            } else {
                val lines = service.preview(offers, drops, publish, relist, p.tracker(c))
                p.saveReport(c, if (lines.isEmpty()) "Rien à valider aujourd'hui." else "À valider, rien n'a été fait :\n" + lines.joinToString("\n"))
                if (lines.isNotEmpty()) notify(c, "eBay : ${lines.size} point(s) à valider", lines)
            }
            pacer.succeeded(fr.vintedassistant.mobile.domain.HumanScheduler.Action.PRICE_WATCH)
            Result.success()
        } catch (e: Exception) {
            pacer.failed(fr.vintedassistant.mobile.domain.HumanScheduler.Action.PRICE_WATCH, (e as? EbayException)?.retryAfterSec, e.message.orEmpty())
            EbayAutopilotPrefs.saveReport(c, "Passage interrompu : ${e.message?.take(120)}")
            fr.vintedassistant.mobile.data.ErrorStore.record(c, fr.vintedassistant.mobile.domain.ErrorLog.Source.EBAY, "Pilote automatique eBay", e, "EbayAutopilotWorker")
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

        private fun notify(context: Context, title: String, lines: List<String>) {
            val text = lines.joinToString("\n")
            if (!RepublishReminder.canNotify(context)) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
                    NotificationChannel(CHANNEL, "Automatismes eBay", NotificationManager.IMPORTANCE_LOW),
                )
            }
            val open = PendingIntent.getActivity(
                context, 7100, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    .putExtra(RepublishReminder.EXTRA_OPEN_TAB, RepublishReminder.TAB_REPUBLISH),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val n = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(title)
                .setContentText(text.lineSequence().first())
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            try { NotificationManagerCompat.from(context).notify(7100, n) } catch (e: SecurityException) { /* permission retirée */ }
        }
    }
}

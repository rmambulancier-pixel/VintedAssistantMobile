package fr.vintedassistant.mobile.reminders

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import fr.vintedassistant.mobile.MainActivity
import fr.vintedassistant.mobile.VintedBoostApp
import fr.vintedassistant.mobile.data.ErrorStore
import fr.vintedassistant.mobile.domain.ErrorLog
import fr.vintedassistant.mobile.domain.FavoriteOffer
import fr.vintedassistant.mobile.ui.EXTRA_SHORTCUT
import fr.vintedassistant.mobile.ui.SHORTCUT_OFFERS
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

/** Prévient quand le tour d'une offre sur favori est venu. Une notification, aucun envoi. */
class OfferReminder(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        val offers = (applicationContext as VintedBoostApp).container.favoriteOffers
        offers.refresh()
        val now = System.currentTimeMillis()
        val pending = offers.offers.first().filter { it.status == FavoriteOffer.Status.PENDING }
        val ready = pending.count { (it.plannedAt ?: Long.MAX_VALUE) <= now }
        val wait = offers.wait()
        if (ready > 0 && wait == null) notify(applicationContext, ready)
        // Prochain tour : fin de l'attente imposée, sinon la première offre à venir.
        val next = if (ready > 0 && wait != null) wait.untilMs else pending.mapNotNull { it.plannedAt }.filter { it > now }.minOrNull()
        next?.let { enqueue(applicationContext, it - now) }
        Result.success()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        ErrorStore.record(applicationContext, ErrorLog.Source.WORKER, "Offres sur favoris", e, "OfferReminder")
        Result.failure()
    }

    companion object {
        private const val CHANNEL = "offres_favoris"
        private const val ID = 1019

        /** Relance le calcul du prochain tour, tout de suite. */
        fun schedule(context: Context) = enqueue(context, 0)

        private fun enqueue(context: Context, delayMs: Long) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                "offer_reminder", if (delayMs == 0L) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.APPEND_OR_REPLACE,
                OneTimeWorkRequestBuilder<OfferReminder>().setInitialDelay(delayMs.coerceAtLeast(0), TimeUnit.MILLISECONDS).build(),
            )
        }

        private fun notify(context: Context, count: Int) {
            if (!RepublishReminder.canNotify(context)) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.getSystemService(NotificationManager::class.java)
                .createNotificationChannel(NotificationChannel(CHANNEL, "Offres sur favoris", NotificationManager.IMPORTANCE_DEFAULT))
            val open = PendingIntent.getActivity(
                context, ID,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP).putExtra(EXTRA_SHORTCUT, SHORTCUT_OFFERS),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val n = NotificationCompat.Builder(context, CHANNEL).setSmallIcon(fr.vintedassistant.mobile.R.drawable.ic_launcher_monochrome)
                .setContentTitle("Offres sur favoris")
                .setContentText(if (count == 1) "1 offre est prête à envoyer." else "$count offres sont prêtes, à envoyer une par une.")
                .setContentIntent(open).setAutoCancel(true).setOnlyAlertOnce(true).build()
            try {
                NotificationManagerCompat.from(context).notify(ID, n)
            } catch (e: SecurityException) {
                // Permission retirée entre-temps : on n'insiste pas.
            }
        }
    }
}

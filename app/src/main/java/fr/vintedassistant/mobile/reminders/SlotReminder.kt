package fr.vintedassistant.mobile.reminders

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import fr.vintedassistant.mobile.MainActivity
import java.util.concurrent.TimeUnit

/** Rappel au début d'un créneau de vente (planification) : une notification, rien d'autre. */
object SlotReminder {
    fun schedule(context: Context, category: String, label: String, atMs: Long, now: Long = System.currentTimeMillis()) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            "slot-$category", ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<SlotReminderWorker>()
                .setInitialDelay((atMs - now).coerceAtLeast(0), TimeUnit.MILLISECONDS)
                .setInputData(workDataOf("category" to category, "label" to label)).build(),
        )
    }
}

class SlotReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext
        RepublishReminder.createChannel(c)
        if (!RepublishReminder.canNotify(c)) return Result.success()
        val cat = inputData.getString("category").orEmpty()
        val label = inputData.getString("label").orEmpty()
        val pending = PendingIntent.getActivity(c, cat.hashCode(), Intent(c, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(c, RepublishReminder.CHANNEL_ID)
            .setSmallIcon(fr.vintedassistant.mobile.R.drawable.ic_launcher_monochrome)
            .setContentTitle("Créneau de vente : ${cat.lowercase()}")
            .setContentText("$label : d'après tes ventes, c'est le meilleur moment pour publier ou republier.")
            .setContentIntent(pending).setAutoCancel(true).build()
        try {
            NotificationManagerCompat.from(c).notify(7300 + (cat.hashCode() and 0xFF), n)
        } catch (e: SecurityException) {
            fr.vintedassistant.mobile.data.ErrorStore.record(c, fr.vintedassistant.mobile.domain.ErrorLog.Source.WORKER, "Rappel de créneau", e, "SlotReminder")
        }
        return Result.success()
    }
}

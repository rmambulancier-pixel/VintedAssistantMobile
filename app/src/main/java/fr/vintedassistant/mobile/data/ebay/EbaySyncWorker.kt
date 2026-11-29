package fr.vintedassistant.mobile.data.ebay

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import fr.vintedassistant.mobile.VintedBoostApp
import java.util.concurrent.TimeUnit

/**
 * Synchronisation eBay en arrière-plan (toutes les 30 minutes, réseau requis), et tout de suite après une vente
 * enregistrée dans l'appli. Ne publie rien : lit les commandes et ajuste les annonces des pièces vendues.
 */
class EbaySyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val service = (applicationContext as VintedBoostApp).container.ebay
        if (!service.vault.connected) return Result.success()
        return try {
            service.sync()
            Result.success()
        } catch (e: Exception) {
            service.vault.lastSyncReport = "eBay : synchronisation impossible (${e.message?.take(120)})."
            if (runAttemptCount < 3) Result.retry() else Result.success()
        }
    }

    companion object {
        private const val PERIODIC = "ebay-sync"
        private const val NOW = "ebay-sync-now"
        private val net = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        fun schedule(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<EbaySyncWorker>(30, TimeUnit.MINUTES).setConstraints(net).build(),
            )
        }

        fun now(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                NOW, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<EbaySyncWorker>().setConstraints(net).build(),
            )
        }
    }
}

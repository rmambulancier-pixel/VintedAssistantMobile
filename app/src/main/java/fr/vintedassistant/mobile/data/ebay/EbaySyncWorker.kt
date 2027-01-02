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
import kotlinx.coroutines.flow.first

/**
 * Synchronisation eBay en arrière-plan (toutes les 30 minutes, réseau requis), et tout de suite après une vente
 * enregistrée dans l'appli. Ne publie rien : lit les commandes et ajuste les annonces des pièces vendues.
 */
class EbaySyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val service = (applicationContext as VintedBoostApp).container.ebay
        if (!service.vault.connected) return Result.success()
        // Synchronisation de ses propres commandes par l'API officielle : pas de plage horaire (une vente doit se voir
        // vite), mais respect de la pause après erreur ou limite de débit (429, Retry-After).
        val pacer = (applicationContext as VintedBoostApp).container.pacer
        // 1.75.2 : plus de decide() ici, qui notait une « attente hors plage » suivie d'une exécution (statistique fausse).
        if (pacer.backoffOnly(fr.vintedassistant.mobile.domain.HumanScheduler.Action.REFRESH) != null) return Result.success()
        return try {
            service.sync()
            // Rapprochement des virements sans ouvrir l'appli ; un échec est déjà noté par FundsSync.
            runCatching { fr.vintedassistant.mobile.data.FundsSync.readAndReconcile(applicationContext) }
            fr.vintedassistant.mobile.exchange.CentreExchange.notifyCentre(applicationContext)
            pacer.succeeded(fr.vintedassistant.mobile.domain.HumanScheduler.Action.REFRESH)
            // Vendu sur eBay : où la pièce est-elle encore en ligne ? Une notification le dit.
            val repo = (applicationContext as VintedBoostApp).container.articleRepository
            if (service.lastNewSaleIds.isNotEmpty()) {
                val articles = repo.articles.first().associateBy { it.id }
                val listings = repo.platformListings.first()
                for (id in service.lastNewSaleIds) {
                    val a = articles[id] ?: continue
                    val elsewhere = fr.vintedassistant.mobile.domain.MultiListing.toRemove(listings, id, "eBay").map { it.platform }.distinct()
                    fr.vintedassistant.mobile.notifications.SaleNotifier.notifyEbay(applicationContext, id, a.title, elsewhere)
                }
            }
            Result.success()
        } catch (e: Exception) {
            service.vault.lastSyncReport = "eBay : synchronisation impossible (${e.message?.take(120)})."
            pacer.failed(fr.vintedassistant.mobile.domain.HumanScheduler.Action.REFRESH, (e as? EbayException)?.retryAfterSec, e.message.orEmpty())
            fr.vintedassistant.mobile.data.ErrorStore.record(applicationContext, fr.vintedassistant.mobile.domain.ErrorLog.Source.EBAY, "Synchronisation eBay", e, "EbaySyncWorker")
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

package fr.vintedassistant.mobile.data.muse

import android.content.Context
import androidx.work.BackoffPolicy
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
import fr.vintedassistant.mobile.domain.MultiListing
import fr.vintedassistant.mobile.domain.SyncEvents
import fr.vintedassistant.mobile.ui.screens.appVersion
import kotlinx.coroutines.flow.first
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Synchronisation vers Drive déclenchée par les changements (vente, achat, ajout, prix, statut, quantité, annonce) :
 * ajoute les événements à `evenements.json` et remplace l'export ZIP. Au moins un export complet par jour, même
 * sans changement. Sans réseau, WorkManager relance plus tard (attente croissante). Ce n'est pas un flux continu.
 */
class MuseSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as VintedBoostApp
        val link = app.container.muse
        if (!link.syncEnabled) return Result.success()
        val zipUri = link.zipUri ?: run { link.setSync(false, "Fichier ZIP Drive pas encore choisi."); return Result.success() }
        val eventsUri = link.eventsUri ?: run { link.setSync(false, "Fichier evenements.json pas encore choisi."); return Result.success() }
        val now = System.currentTimeMillis()
        return try {
            val c = app.container
            val articles = c.articleRepository.articles.first()
            val sales = c.articleRepository.sales.first()
            val orders = c.purchaseRepository.orders.first()
            val listings = MultiListing.withVinted(c.articleRepository.platformListings.first(), articles)
            val dir = MuseLink.dir(app)
            val snapFile = File(dir, "etat.json")
            val eventsFile = File(dir, "evenements.json")
            val old = snapFile.takeIf { it.exists() }?.readText()?.let(SyncEvents::snapshotFrom)
            val snap = SyncEvents.snapshot(articles, sales, orders, listings)
            val added = SyncEvents.diff(old, snap, now, sales, orders, listings)
            val all = SyncEvents.merge(eventsFile.takeIf { it.exists() }?.readText()?.let(SyncEvents::eventsFrom).orEmpty(), added)
            // Les événements sont d'abord gardés ici : un envoi raté ne les perd pas, le suivant les renvoie.
            eventsFile.writeText(SyncEvents.eventsJson(all, appVersion(app), now))
            snapFile.writeText(SyncEvents.snapshotJson(snap))
            val pending = inputData.getBoolean(KEY_FORCE, false) || added.isNotEmpty() || now - link.lastFullAt >= DAY_MS ||
                File(dir, "envoi-en-attente").exists()
            if (!pending) {
                link.setSync(true, "Rien de nouveau.", now)
                return Result.success()
            }
            File(dir, "envoi-en-attente").writeText("$now")
            link.overwrite(eventsUri, eventsFile)
            val zip = c.dataExport.build(appVersion(app), now)
            link.overwrite(zipUri, zip)
            File(dir, "envoi-en-attente").delete()
            link.lastFullAt = now
            link.setSync(true, if (added.isEmpty()) "Export complet du jour envoyé." else "${added.size} événement(s) envoyé(s) avec l'export complet.", now)
            Result.success()
        } catch (e: SecurityException) {
            link.setSync(false, "Accès au fichier Drive perdu : choisis-le de nouveau.", now)
            Result.failure()
        } catch (e: Exception) {
            link.setSync(false, "Envoi en attente (${e.message ?: e.javaClass.simpleName}) ; nouvel essai automatique.", now)
            if (runAttemptCount < 8) Result.retry() else Result.failure()
        }
    }

    companion object {
        private const val ONCE = "muse_sync_now"
        private const val DAILY = "muse_sync_daily"
        private const val KEY_FORCE = "force"
        const val DAY_MS = 24L * 3600_000

        private val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        /** Après un changement (déjà regroupé par l'appelant) ou à la demande. */
        fun now(context: Context, force: Boolean = false) {
            val request = OneTimeWorkRequestBuilder<MuseSyncWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .setInputData(androidx.work.workDataOf(KEY_FORCE to force))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(ONCE, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<MuseSyncWorker>(24, TimeUnit.HOURS).setConstraints(constraints).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(DAILY, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(DAILY)
            WorkManager.getInstance(context).cancelUniqueWork(ONCE)
        }
    }
}

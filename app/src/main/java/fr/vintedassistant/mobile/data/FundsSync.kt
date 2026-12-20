package fr.vintedassistant.mobile.data

import android.content.Context
import fr.vintedassistant.mobile.VintedBoostApp
import fr.vintedassistant.mobile.domain.FundsTracking
import fr.vintedassistant.mobile.exchange.MoneyPilotExchange
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Rapprochement des virements lancé à chaque lecture MoneyPilot (Coffre#33, partie 2). Lit les virements, rapproche
 * avec les ventes, inscrit au journal les appariements sûrs, applique la preuve bancaire (« Virement reçu ») et
 * renvoie les exceptions à valider. Rien n'est touché sans lecture MoneyPilot réussie.
 */
object FundsSync {
    data class State(
        val lecture: MoneyPilotExchange.Lecture,
        val transfers: List<FundsTracking.Transfer> = emptyList(),
        val reviews: List<FundsTracking.Review> = emptyList(),
        /** Appariements ajoutés automatiquement à cette lecture. */
        val added: Int = 0,
        /** Ventes passées ou retirées de « Virement reçu » à cette lecture. */
        val updated: Int = 0,
    )

    private val lock = Mutex()

    fun transfersOf(b: MoneyPilotExchange.Banque): List<FundsTracking.Transfer> =
        FundsTracking.transfers(b.versements.map { FundsTracking.MoneyPilotTransfer(it.date, it.montant, it.plateforme) })

    /** Lecture MoneyPilot puis rapprochement ; à appeler hors du fil principal. */
    suspend fun readAndReconcile(ctx: Context): State = lock.withLock {
        val lecture = MoneyPilotExchange.read(ctx)
        val banque = lecture.banque ?: return@withLock State(lecture)
        val repo = (ctx.applicationContext as VintedBoostApp).container.articleRepository
        val transfers = transfersOf(banque)
        val sales = repo.sales.first().map { FundsTracking.fromSale(it) }
        val journal = repo.fundsJournal()
        val result = FundsTracking.reconcile(sales, transfers, journal, System.currentTimeMillis())
        repo.addFundsDecisions(result.newDecisions)
        val proven = FundsTracking.withBankProof(sales, transfers, result.links)
        val updated = repo.applyBankProof(sales, proven)
        val state = State(lecture, transfers, result.reviews, result.newDecisions.size, updated)
        runCatching { fr.vintedassistant.mobile.notifications.FundsNotifier.reviews(ctx, result.reviews) }
        state
    }

    /** Décision de Mickaël sur une exception (confirmer, choisir, laisser en attente), puis nouveau rapprochement. */
    suspend fun decide(ctx: Context, kind: FundsTracking.Kind, transferId: String, saleIds: List<Long>): State {
        val repo = (ctx.applicationContext as VintedBoostApp).container.articleRepository
        repo.addFundsDecisions(FundsTracking.record(repo.fundsJournal(), kind, transferId, saleIds, System.currentTimeMillis()).takeLast(1))
        return readAndReconcile(ctx)
    }

    /** Annule une décision du journal (on ajoute une annulation), puis nouveau rapprochement. */
    suspend fun undo(ctx: Context, seq: Long): State {
        val repo = (ctx.applicationContext as VintedBoostApp).container.articleRepository
        val journal = repo.fundsJournal()
        repo.addFundsDecisions(FundsTracking.undo(journal, seq, System.currentTimeMillis()).drop(journal.size))
        return readAndReconcile(ctx)
    }
}

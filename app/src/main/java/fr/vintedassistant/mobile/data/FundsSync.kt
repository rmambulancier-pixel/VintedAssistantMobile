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
    private const val PREFS = "rapprochement_virements"
    private const val K_LAST = "derniere_lecture"

    /** Dernière lecture, gardée pour Réglages › Diagnostic et le rapport du suivi des erreurs. */
    data class Status(val at: Long, val ok: Boolean, val bank: Boolean, val transfers: Int, val added: Int, val updated: Int,
                      val reviews: Int, val error: String) {
        fun encode(): String = listOf(at, ok, bank, transfers, added, updated, reviews, error.replace('|', '/')).joinToString("|")

        fun line(stamp: (Long) -> String): String = when {
            !ok -> "Dernier rapprochement en échec le ${stamp(at)} : $error"
            !bank -> "Dernier rapprochement le ${stamp(at)} : MoneyPilot non lu, rien de rapproché."
            else -> "Dernier rapprochement le ${stamp(at)} : $transfers virement(s) lus, $added apparié(s), $updated vente(s) mises à jour, $reviews à valider."
        }

        companion object {
            fun decode(text: String?): Status? = text?.split('|', limit = 8)?.takeIf { it.size == 8 }?.let { p ->
                runCatching {
                    Status(p[0].toLong(), p[1].toBoolean(), p[2].toBoolean(), p[3].toInt(), p[4].toInt(), p[5].toInt(), p[6].toInt(), p[7])
                }.getOrNull()
            }
        }
    }

    private const val K_START = "debut_suivi"
    /** Virements antérieurs à ce nombre de jours avant le premier rapprochement : historique, validé en lot. */
    const val HISTORY_MARGIN_DAYS = 30L

    /** Limite de l'historique, fixée au premier rapprochement (20 déc 2026 pour Mickael : virements avant le 20 nov). */
    fun historyBefore(ctx: Context): java.time.LocalDate {
        val prefs = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val start = prefs.getString(K_START, null)?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
            ?: java.time.LocalDate.now().also { prefs.edit().putString(K_START, it.toString()).apply() }
        return start.minusDays(HISTORY_MARGIN_DAYS)
    }

    fun lastStatus(ctx: Context): Status? =
        Status.decode(ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(K_LAST, null))

    private fun keep(ctx: Context, s: Status) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(K_LAST, s.encode()).apply()

    fun transfersOf(b: MoneyPilotExchange.Banque): List<FundsTracking.Transfer> =
        FundsTracking.transfers(b.versements.map { FundsTracking.MoneyPilotTransfer(it.date, it.montant, it.plateforme) })

    /** Lecture MoneyPilot puis rapprochement ; à appeler hors du fil principal. */
    suspend fun readAndReconcile(ctx: Context): State = lock.withLock {
        val now = System.currentTimeMillis()
        try {
            reconcileLocked(ctx).also { st ->
                keep(ctx, Status(now, true, st.lecture.banque != null, st.transfers.size, st.added, st.updated,
                    st.reviews.count { it.issue != FundsTracking.Issue.LEFT_PENDING && it.issue != FundsTracking.Issue.HISTORY }, ""))
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            keep(ctx, Status(now, false, false, 0, 0, 0, 0, "${e.javaClass.simpleName} : ${e.message.orEmpty().take(120)}"))
            fr.vintedassistant.mobile.data.ErrorStore.record(ctx.applicationContext, fr.vintedassistant.mobile.domain.ErrorLog.Source.ACTION,
                "Rapprochement des virements", e, "FundsSync")
            throw e
        }
    }

    /** Copie de la base avant une validation de virements : si elle échoue, rien n'est appliqué. */
    private fun backupBeforeValidation(ctx: Context) {
        val db = ctx.getDatabasePath(fr.vintedassistant.mobile.data.local.VintedBoostDatabase.FILE_NAME)
        val dir = java.io.File(ctx.filesDir, "avant-validation").apply { mkdirs() }
        val copy = java.io.File(dir, "${db.name}-${System.currentTimeMillis()}")
        db.copyTo(copy, overwrite = true)
        java.io.File(db.path + "-wal").takeIf { it.isFile }?.copyTo(java.io.File(copy.path + "-wal"), overwrite = true)
        dir.listFiles().orEmpty().filter { !it.name.endsWith("-wal") }.sortedByDescending { it.name }.drop(3)
            .forEach { old -> old.delete(); java.io.File(old.path + "-wal").delete() }
    }

    private suspend fun reconcileLocked(ctx: Context): State {
        // Net eBay d'abord : la répartition du solde se calcule sur le coût réel du bordereau.
        val container = (ctx.applicationContext as VintedBoostApp).container
        val settings = container.settingsStore.current()
        val offered = runCatching { container.ebay.vault.freeShippingCents }.getOrDefault(0L)
        container.articleRepository.fixEbayLabels(settings.ebayLabelCents, offered, settings.ebayChargedCents)
        val lecture = MoneyPilotExchange.read(ctx)
        val banque = lecture.banque ?: return State(lecture)
        val repo = (ctx.applicationContext as VintedBoostApp).container.articleRepository
        val transfers = transfersOf(banque)
        val sales = repo.sales.first().map { FundsTracking.fromSale(it) }
        val journal = repo.fundsJournal()
        val result = FundsTracking.reconcile(sales, transfers, journal, System.currentTimeMillis(), historyBefore = historyBefore(ctx))
        // Répartition automatique du solde : copie de la base avant, comme pour une validation à la main.
        if (result.newDecisions.any { it.kind == FundsTracking.Kind.BALANCE }) backupBeforeValidation(ctx)
        repo.addFundsDecisions(result.newDecisions)
        val proven = FundsTracking.withBankProof(sales, transfers, result.links)
        val updated = repo.applyBankProof(sales, proven)
        val state = State(lecture, transfers, result.reviews, result.newDecisions.size, updated)
        runCatching { fr.vintedassistant.mobile.notifications.FundsNotifier.reviews(ctx, result.reviews) }
        return state
    }

    /** Décision de Mickaël sur une exception (confirmer, choisir, laisser en attente), puis nouveau rapprochement. */
    suspend fun decide(ctx: Context, kind: FundsTracking.Kind, transferId: String, saleIds: List<Long>): State {
        if (saleIds.isNotEmpty()) backupBeforeValidation(ctx)
        val repo = (ctx.applicationContext as VintedBoostApp).container.articleRepository
        // Second appui sur « Laisser en attente » : déjà noté, pas de deuxième ligne au journal.
        if (kind == FundsTracking.Kind.LEFT_PENDING && FundsTracking.isParked(repo.fundsJournal(), transferId)) return readAndReconcile(ctx)
        repo.addFundsDecisions(FundsTracking.record(repo.fundsJournal(), kind, transferId, saleIds, System.currentTimeMillis()).takeLast(1))
        return readAndReconcile(ctx)
    }

    /** Validation en lot des anciens virements (une seule touche) : un HISTORY par virement, annulable. */
    suspend fun acceptHistory(ctx: Context, transferIds: List<String>): State {
        backupBeforeValidation(ctx)
        val repo = (ctx.applicationContext as VintedBoostApp).container.articleRepository
        var journal = repo.fundsJournal()
        val before = journal.size
        val at = System.currentTimeMillis()
        transferIds.distinct().forEach { journal = FundsTracking.record(journal, FundsTracking.Kind.HISTORY, it, emptyList(), at) }
        repo.addFundsDecisions(journal.drop(before))
        return readAndReconcile(ctx)
    }

    /** Annule tout un lot d'historique validé au même instant. */
    suspend fun undoHistory(ctx: Context, at: Long): State {
        val repo = (ctx.applicationContext as VintedBoostApp).container.articleRepository
        var journal = repo.fundsJournal()
        val before = journal.size
        val undone = journal.mapNotNull { it.undoes }.toSet()
        journal.filter { it.kind == FundsTracking.Kind.HISTORY && it.at == at && it.seq !in undone }
            .forEach { d -> journal = FundsTracking.undo(journal, d.seq, System.currentTimeMillis()) }
        repo.addFundsDecisions(journal.drop(before))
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

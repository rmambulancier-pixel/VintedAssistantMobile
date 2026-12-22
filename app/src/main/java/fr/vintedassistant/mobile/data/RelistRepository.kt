package fr.vintedassistant.mobile.data

import androidx.room.withTransaction
import fr.vintedassistant.mobile.data.local.RelistEventEntity
import fr.vintedassistant.mobile.data.local.RelistItemEntity
import fr.vintedassistant.mobile.data.local.VintedBoostDatabase
import fr.vintedassistant.mobile.domain.ArticleStatus
import fr.vintedassistant.mobile.domain.RelistQueue
import fr.vintedassistant.mobile.domain.RelistText
import fr.vintedassistant.mobile.domain.SalePlatform
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/**
 * File et journal des remises en vente, enregistrés (Coffre#39). Les règles sont dans [RelistQueue] ; ici, chaque
 * changement est écrit en une transaction. Rien n'est publié : la publication reste un geste de Mickael.
 */
class RelistRepository(private val db: VintedBoostDatabase, private val clock: () -> Long = System::currentTimeMillis) {
    private val dao = db.relistDao()

    val state: Flow<RelistQueue.State> = combine(dao.observeItems(), dao.observeEvents(), ::stateOf)

    /** Brouillon ajouté ou retouché : une retouche efface la validation. La pièce doit être en stock. */
    suspend fun put(articleId: Long, soldArticleId: Long?, platform: SalePlatform, draft: RelistQueue.Draft): RelistQueue.State = change { s, now ->
        val status = db.articleDao().getById(articleId)?.let { ArticleStatus.fromLabel(it.status) }
        require(status != null && status.inStock) { "Cette pièce n'est plus en stock : aucune remise en vente." }
        RelistQueue.put(s, RelistQueue.Item(articleId, platform, draft, soldArticleId = soldArticleId), now)
    }

    /** Validation du titre, de la description, du prix et des photos exacts vus par Mickael ; texte interdit refusé. */
    suspend fun validate(articleId: Long, platform: SalePlatform, seen: RelistQueue.Draft): RelistQueue.State = change { s, now ->
        val supplier = db.articleDao().getById(articleId)?.purchaseItemId?.let { db.purchaseDao().getItem(it)?.name }
        val refusals = RelistText.refusals(seen.title, seen.description, supplier)
        require(refusals.isEmpty()) { refusals.joinToString(" ") }
        RelistQueue.validate(s, articleId, platform, seen, now)
    }

    /** Annonce publiée par Mickael, lien à l'appui. */
    suspend fun published(articleId: Long, platform: SalePlatform, url: String): RelistQueue.State = change { s, now ->
        val item = requireNotNull(s.items.firstOrNull { it.articleId == articleId && it.platform == platform }) { "Remise en vente introuvable" }
        RelistQueue.published(s, item, url, now)
    }

    suspend fun halt(platform: SalePlatform, signal: RelistQueue.Signal): RelistQueue.State = change { s, now -> RelistQueue.halt(s, platform, signal, now) }

    /** À n'appeler que depuis le bouton de reprise, après confirmation. */
    suspend fun resumeConfirmed(): RelistQueue.State = change { s, now -> RelistQueue.resumeConfirmed(s, now) }

    private suspend fun change(f: suspend (RelistQueue.State, Long) -> RelistQueue.State): RelistQueue.State = db.withTransaction {
        val rows = dao.items()
        val before = stateOf(rows, dao.events())
        val after = f(before, clock())
        before.items.filter { b -> after.items.none { it.articleId == b.articleId && it.platform == b.platform } }
            .forEach { dao.deleteItem(it.articleId, it.platform.label) }
        after.items.filter { it !in before.items }.forEach { i ->
            // Même identifiant : une retouche garde sa place dans la file.
            val id = rows.firstOrNull { it.articleId == i.articleId && it.platform == i.platform.label }?.id ?: 0
            dao.upsertItem(entityOf(i).copy(id = id))
        }
        after.journal.drop(before.journal.size).forEach { dao.addEvent(entityOf(it)) }
        after
    }

    companion object {
        fun entityOf(i: RelistQueue.Item) = RelistItemEntity(0, i.articleId, i.soldArticleId, i.platform.label, i.draft.title,
            i.draft.description, i.draft.priceCents, i.draft.photos.joinToString("\n"), i.textValidated)

        fun entityOf(e: RelistQueue.Entry) = RelistEventEntity(0, e.at, e.step.name, e.articleId, e.platform?.label, e.url, e.detail)

        /** Photos toujours à recontrôler après lecture : [RelistQueue.Item.photosReady] n'est jamais enregistré. */
        fun stateOf(items: List<RelistItemEntity>, events: List<RelistEventEntity>): RelistQueue.State = RelistQueue.restore(
            items.map {
                val draft = RelistQueue.Draft(it.title, it.description, it.priceCents, it.photos.split('\n').filter { p -> p.isNotBlank() })
                RelistQueue.Item(it.articleId, SalePlatform.of(it.platform), draft, draft.takeIf { _ -> it.validated }, soldArticleId = it.soldArticleId)
            },
            events.map { e -> RelistQueue.Entry(e.at, RelistQueue.Step.valueOf(e.step), e.articleId, e.platform?.let { SalePlatform.of(it) }, e.url, e.detail) },
        )
    }
}

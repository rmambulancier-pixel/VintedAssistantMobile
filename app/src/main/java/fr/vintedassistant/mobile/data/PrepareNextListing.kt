package fr.vintedassistant.mobile.data

import androidx.room.withTransaction
import fr.vintedassistant.mobile.data.local.RenewalEntity
import fr.vintedassistant.mobile.data.local.VintedBoostDatabase
import fr.vintedassistant.mobile.data.local.toDomain
import fr.vintedassistant.mobile.domain.ArticleStatus
import fr.vintedassistant.mobile.domain.ListingRenewal
import fr.vintedassistant.mobile.domain.ListingTemplate
import fr.vintedassistant.mobile.domain.NextPiece
import fr.vintedassistant.mobile.domain.PhotoLot
import fr.vintedassistant.mobile.domain.Sale
import fr.vintedassistant.mobile.domain.StockLedger
import kotlinx.coroutines.flow.first

/**
 * Cas d'usage (1.88.0) : après une vente, prépare la fiche de l'exemplaire suivant dans « À publier », avec le texte
 * et le lot de photos suivants de la bibliothèque. Local seulement : rien n'est publié ni envoyé.
 */
class PrepareNextListing(
    private val db: VintedBoostDatabase,
    private val articles: ArticleRepository,
    private val purchases: PurchaseRepository,
    private val library: ListingLibrary,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    data class Result(val articleId: Long, val plan: NextPiece.Plan, val template: ListingTemplate?, val lot: PhotoLot?, val lotError: Exception? = null)

    /** Null : plus aucun exemplaire disponible, ou un autre est déjà en ligne partout où la pièce était vendue. */
    suspend operator fun invoke(sale: Sale): Result? {
        val sold = articles.getArticle(sale.articleId ?: return null) ?: return null
        val stock = StockLedger.build(purchases.orders.first(), articles.articles.first())
        val plan = NextPiece.plan(sold, stock, articles.platformListings.first(), soldOn = sale.platform) ?: return null
        val created = plan.reuse == null
        val id = plan.reuse?.id ?: purchases.duplicateForSale(sold.id, plan.lot!!.itemId)
        val refKey = ListingRenewal.refKey(sold, stock) ?: plan.product.key

        // Une fiche déjà en ligne, ou un brouillon au texte retouché à la main, garde son texte.
        val dao = db.renewalDao()
        val template = db.withTransaction {
            val current = db.articleDao().getById(id) ?: return@withTransaction null
            val untouched = current.title == sold.title && current.description == sold.description
            val picked = if (current.status == ArticleStatus.DRAFT.label && (created || untouched) && plan.prepare.isNotEmpty()) {
                ListingRenewal.nextTemplate(library.templatesOf(refKey), dao.renewals().map { it.toDomain() }, sold)
            } else null
            picked?.let { t ->
                val text = ListingRenewal.apply(current.toDomain(), t)
                db.articleDao().update(current.copy(title = text.title, description = text.description, updatedAt = clock()))
            }
            val old = dao.renewal(id)
            dao.saveRenewal(
                RenewalEntity(
                    articleId = id, soldArticleId = sold.id, refKey = refKey, templateId = picked?.id ?: old?.templateId,
                    platforms = (old?.toDomain()?.platforms.orEmpty() + plan.prepare).distinct().joinToString(";"), createdAt = clock(),
                ),
            )
            picked
        }
        // Photos déjà choisies sur un brouillon en attente : jamais remplacées d'office.
        val lot = if (created || articles.getArticle(id)?.photos.isNullOrEmpty()) ListingRenewal.nextLot(library.lotsOf(refKey)) else null
        // Fichier du lot illisible : la fiche reste prête avec les photos reprises, l'erreur est remontée à l'appelant.
        val lotError = lot?.let { l -> try { library.assignLot(id, l.id); null } catch (e: java.io.IOException) { e } catch (e: IllegalStateException) { e } }
        return Result(id, plan, template, lot.takeIf { lotError == null }, lotError)
    }
}

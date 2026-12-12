package fr.vintedassistant.mobile.domain

/**
 * Pièce en main sans fiche trouvée (Coffre#21, étape 2). Avant toute création, le parcours écarte ce qui ne demande
 * pas de nouvelle fiche : une fiche en stock qui est peut-être déjà la sienne (deux fiches pour une pièce, cas A), une
 * vente dont le colis n'est pas parti, une vente partie dont la pièce est revenue (retour, cas C). Viennent ensuite les
 * lignes d'achat qui peuvent porter la fiche, puis « aucun achat connu ». Ce calcul ne modifie rien.
 */
object LoosePiece {

    sealed class Option {
        /** Rien n'est créé : la pièce est déjà comptée. */
        abstract val createsListing: Boolean

        /** Fiche en stock du même bijou (brouillon, en vente, réservée) : c'est peut-être elle. */
        data class HasListing(val article: Article, val extra: Boolean) : Option() {
            override val createsListing = false
        }

        /** Vendue, colis pas encore parti : la pièce est en main normalement, à expédier. */
        data class AwaitingShipment(val article: Article, val sale: Sale) : Option() {
            override val createsListing = false
        }

        /** Vendue et partie : si la pièce est revenue (retour), la vente s'annule et la fiche revient en stock. */
        data class Returned(val article: Article, val sale: Sale) : Option() {
            override val createsListing = false
        }

        /** Ligne d'achat reçue avec une pièce sans fiche ; [toCheck] : peut-être une jumelle déjà vendue. */
        data class FreeSlot(val lot: StockLot, val toCheck: Boolean) : Option() {
            override val createsListing = true
        }

        /** Ligne d'achat où une pièce est marquée manquante : elle est finalement reçue et prend la fiche. */
        data class MissingSlot(val lot: StockLot) : Option() {
            override val createsListing = true
        }

        /** Pièce jamais fichée, sans achat connu : fiche brouillon sans ligne d'achat, coût à saisir. */
        data class NoPurchase(val template: Article?) : Option() {
            override val createsListing = true
        }
    }

    /** Bijoux du registre qui ressemblent à [query] (nom, variante, code étiquette), les plus proches d'abord. */
    fun search(sheets: List<StockRegister.Sheet>, query: String, limit: Int = 12): List<StockRegister.Sheet> {
        val words = StockLedger.normalize(query).split(' ').filter { it.isNotBlank() }
        if (words.isEmpty()) return emptyList()
        return sheets.map { s ->
            val text = StockLedger.normalize(s.title + " " + s.product.name + " " + s.skus.joinToString(" "))
            val hits = words.count { text.contains(it) }
            s to hits + maxOf(StockLedger.similarity(query, s.title), StockLedger.similarity(query, s.product.name))
        }.filter { (s, score) -> score >= 1.0 || s.skus.any { it.equals(query.trim(), ignoreCase = true) } }
            .sortedByDescending { it.second }.take(limit).map { it.first }
    }

    /** Options pour une pièce de [sheet] trouvée sans fiche, dans l'ordre où les vérifier. */
    fun options(sheet: StockRegister.Sheet): List<Option> = buildList {
        val pieces = sheet.pieces
        pieces.filter { it.article != null && it.state in LISTED }.distinctBy { it.article!!.id }
            .sortedByDescending { it.extra }.forEach { add(Option.HasListing(it.article!!, it.extra)) }
        pieces.filter { it.state == StockRegister.State.TO_SHIP && it.sale != null }
            .forEach { add(Option.AwaitingShipment(it.article!!, it.sale!!)) }
        pieces.filter { it.article != null && it.sale != null && it.state in GONE }
            .sortedByDescending { it.sale!!.soldAt }.forEach { add(Option.Returned(it.article!!, it.sale!!)) }
        sheet.product.lots.filter { it.received && it.remaining > 0 }
            .sortedBy { it.toCheck > 0 }.forEach { add(Option.FreeSlot(it, it.toCheck > 0)) }
        sheet.product.lots.filter { it.missing > 0 }.forEach { add(Option.MissingSlot(it)) }
        add(Option.NoPurchase(sheet.product.template))
    }

    private val LISTED = setOf(StockRegister.State.DRAFT, StockRegister.State.ONLINE, StockRegister.State.RESERVED)
    private val GONE = setOf(StockRegister.State.SHIPPING, StockRegister.State.DELIVERED)

    /**
     * Contenu de la fiche créée : le modèle validé d'abord (titre, description, catégorie, prix de référence), puis
     * la fiche modèle du bijou, puis le nom de la ligne d'achat ou ce que Mickaël a tapé.
     */
    data class Draft(val title: String, val description: String, val category: String, val priceCents: Long, val modelId: Long?)

    fun draft(model: ParentModel?, template: Article?, fallbackTitle: String): Draft = Draft(
        title = (model?.title?.takeIf { it.isNotBlank() } ?: template?.title ?: fallbackTitle).trim().take(Article.TITLE_MAX_LENGTH),
        description = model?.description?.takeIf { it.isNotBlank() } ?: template?.description.orEmpty(),
        category = model?.category?.takeIf { it.isNotBlank() } ?: template?.category?.takeIf { it.isNotBlank() }
            ?: JewelryCategory.guess(fallbackTitle) ?: "",
        priceCents = model?.referencePriceCents ?: template?.priceCents ?: 0,
        modelId = model?.id ?: template?.modelId,
    )
}

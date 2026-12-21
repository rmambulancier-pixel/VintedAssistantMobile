package fr.vintedassistant.mobile.domain

/**
 * Mise en vente d'une commande reçue, en une fois (1.76.5). Pour chaque bijou de la commande qui a des pièces libres :
 *
 * Vinted, Opla, Leboncoin, Depop : une annonce = un exemplaire. S'il n'y a ni brouillon ni exemplaire en ligne hors
 * eBay, une seule fiche est préparée (copie de l'annonce connue, sinon fiche express d'après le fournisseur), à publier
 * sur les plateformes où la dernière annonce du bijou était ; les autres pièces restent en réserve et seront relancées
 * une à une après chaque vente (exemplaire suivant).
 *
 * eBay : annonce à quantité. Si le bijou a une annonce eBay en ligne, toutes les autres pièces libres y sont ajoutées.
 */
object OrderLaunch {
    data class Step(
        val product: StockProduct,
        /** Fiche à préparer (une seule), null si un exemplaire est déjà prêt ou en ligne. */
        val draft: ExpressListing.Item?,
        /** Plateformes où publier la fiche préparée (vide : bijou jamais mis en vente, photos à faire). */
        val publishOn: List<String>,
        /** Annonce eBay à compléter, avec la fiche à copier et les lots des pièces ajoutées. */
        val ebaySku: String?,
        val ebayTemplateId: Long?,
        val ebayItemIds: List<Long>,
        /** Le bijou a eu une annonce eBay, plus aucune pièce n'y est en ligne : à relancer depuis « Tout sur eBay ». */
        val ebayEnded: Boolean = false,
        /** Brouillons incomplets (texte ou prix manquant) ignorés : à supprimer, une fiche complète est préparée. */
        val incompleteDrafts: List<Long> = emptyList(),
    ) {
        val isEmpty: Boolean get() = draft == null && ebayItemIds.isEmpty()
    }

    private val ONE_PIECE = listOf("Vinted", "Opla", "Leboncoin", "Depop")

    fun plan(stock: StockOverview, orderId: Long, listings: List<PlatformListing>, express: List<ExpressListing.Item>): List<Step> {
        val byArticle = listings.groupBy { it.articleId }
        return stock.products
            .filter { p -> p.lots.any { it.orderId == orderId && it.received } }
            .mapNotNull { p ->
                val free = StockWhere.freePieces(p).toMutableList()
                if (free.isEmpty()) return@mapNotNull null
                val active = p.articles.filter { it.status == ArticleStatus.DRAFT || it.status == ArticleStatus.ONLINE || it.status == ArticleStatus.RESERVED }
                fun livePlatforms(a: Article) = byArticle[a.id].orEmpty().filter { it.live }.map { SalePlatform.of(it.platform).label } +
                    (if (a.vintedUrl.isNotBlank() && a.status != ArticleStatus.DRAFT) listOf("Vinted") else emptyList())
                val oneOnline = active.any { a -> a.status != ArticleStatus.DRAFT && livePlatforms(a).any { it in ONE_PIECE } }
                // Brouillon tiré du fournisseur (sans texte ni prix) : ne compte pas comme exemplaire prêt.
                fun complete(a: Article) = a.priceCents > 0 && a.description.isNotBlank()
                val drafts = active.filter { it.status == ArticleStatus.DRAFT }
                val draftReady = drafts.any(::complete)
                val incomplete = if (p.template != null) drafts.filterNot(::complete).map { it.id } else emptyList()
                val draft = if (oneOnline || draftReady) null else {
                    val lot = free.removeAt(0)
                    express.firstOrNull { it.itemId == lot }?.copy(itemId = lot)
                        ?: ExpressListing.Item(lot, p.name, p.imageFile, p.template?.id, p.template != null)
                }
                // Plateformes de la dernière annonce du bijou (vendue ou non) : là où l'exemplaire suivant doit aller.
                val last = p.articles.filter { a -> byArticle[a.id].orEmpty().isNotEmpty() || a.vintedUrl.isNotBlank() }
                    .maxWithOrNull(compareBy({ it.createdAt }, { it.id }))
                val publishOn = if (draft == null || last == null) emptyList() else {
                    val on = byArticle[last.id].orEmpty().map { SalePlatform.of(it.platform).label } + (if (last.vintedUrl.isNotBlank()) listOf("Vinted") else emptyList())
                    ONE_PIECE.filter { it in on }
                }
                val ebayRow = active.flatMap { byArticle[it.id].orEmpty() }
                    .firstOrNull { it.live && SalePlatform.of(it.platform) == SalePlatform.EBAY && it.sku.isNotBlank() }
                val ebayEver = p.articles.any { a -> byArticle[a.id].orEmpty().any { SalePlatform.of(it.platform) == SalePlatform.EBAY } }
                val step = Step(p, draft, publishOn, ebayRow?.sku, ebayRow?.articleId, if (ebayRow != null) free.toList() else emptyList(),
                    ebayEnded = ebayRow == null && ebayEver, incompleteDrafts = if (draft != null) incomplete else emptyList())
                step.takeUnless { it.isEmpty }
            }
    }
}

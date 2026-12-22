package fr.vintedassistant.mobile.domain

/**
 * Mise en vente d'une commande reçue, en une fois (1.77.0 : une fiche par bijou, réserve sans fiche).
 *
 * Une fiche par bijou (code fournisseur + variante) : s'il n'a ni brouillon complet ni exemplaire en ligne sur Vinted,
 * Opla, Leboncoin ou Depop, une seule fiche est préparée sur la plus ancienne pièce libre (copie de l'annonce connue,
 * sinon fiche express). Les autres pièces restent des pièces de lot en réserve, sans fiche : l'exemplaire suivant est
 * préparé après chaque vente. Jamais de second brouillon pour un bijou qui en a déjà un.
 *
 * eBay, annonce à quantité : si l'annonce du bijou est en ligne, les pièces en réserve y sont ajoutées (une fiche
 * d'exemplaire par pièce publiée, nécessaire au suivi des ventes eBay).
 */
object OrderLaunch {
    data class Step(
        val product: StockProduct,
        /** Fiche du bijou à préparer (zéro ou une). */
        val items: List<ExpressListing.Item>,
        /** Vrai si les fiches sont des copies d'une annonce connue du même bijou. */
        val known: Boolean,
        /** Plateformes où publier la première fiche ; vide si un exemplaire y est déjà en ligne. */
        val publishOn: List<String>,
        val ebaySku: String?,
        /** Lots des pièces en réserve à ajouter à l'annonce eBay en ligne (une fiche d'exemplaire chacune). */
        val ebayItemIds: List<Long>,
        val ebayEnded: Boolean = false,
        /** Brouillons incomplets (fiche fournisseur sans texte ni prix) à remplir depuis l'annonce connue. */
        val refill: List<Long> = emptyList(),
        val templateId: Long? = null,
        /** Fiche qui porte l'annonce eBay du bijou, copiée pour les pièces ajoutées. */
        val ebayTemplate: Long? = null,
    )

    private val ONE_PIECE = listOf("Vinted", "Opla", "Leboncoin", "Depop")

    fun complete(a: Article) = a.priceCents > 0 && a.description.isNotBlank()

    fun plan(stock: StockOverview, orderId: Long, listings: List<PlatformListing>, express: List<ExpressListing.Item>): List<Step> {
        val byArticle = listings.groupBy { it.articleId }
        return stock.products
            .filter { p -> p.lots.any { it.orderId == orderId && it.received } }
            .mapNotNull { p ->
                val free = StockWhere.freePieces(p)
                val active = p.articles.filter { it.status == ArticleStatus.DRAFT || it.status == ArticleStatus.ONLINE || it.status == ArticleStatus.RESERVED }
                val template = p.articles.filter(::complete).maxWithOrNull(compareBy({ it.createdAt }, { it.id }))
                val refill = if (template != null) active.filter { it.status == ArticleStatus.DRAFT && !complete(it) }.map { it.id } else emptyList()
                if (free.isEmpty() && refill.isEmpty()) return@mapNotNull null
                fun livePlatforms(a: Article) = byArticle[a.id].orEmpty().filter { it.live }.map { SalePlatform.of(it.platform).label } +
                    (if (a.vintedUrl.isNotBlank() && a.status != ArticleStatus.DRAFT) listOf("Vinted") else emptyList())
                val onlineOnePiece = active.filter { it.status != ArticleStatus.DRAFT }.flatMap(::livePlatforms).filter { it in ONE_PIECE }.toSet()
                // Règle 1 : jamais de second brouillon pour un bijou qui en a déjà un (complet, ou à compléter).
                val hasDraft = active.any { it.status == ArticleStatus.DRAFT }
                val items = when {
                    hasDraft || onlineOnePiece.isNotEmpty() || free.isEmpty() -> emptyList()
                    template != null -> listOf(ExpressListing.Item(free.first(), p.name, p.imageFile, template.id, true))
                    else -> listOf(express.firstOrNull { it.itemId == free.first() }
                        ?: ExpressListing.Item(free.first(), p.name, p.imageFile, null, false))
                }
                val last = p.articles.filter { a -> byArticle[a.id].orEmpty().isNotEmpty() || a.vintedUrl.isNotBlank() }
                    .maxWithOrNull(compareBy({ it.createdAt }, { it.id }))
                val lastOn = last?.let { a -> byArticle[a.id].orEmpty().map { SalePlatform.of(it.platform).label } + (if (a.vintedUrl.isNotBlank()) listOf("Vinted") else emptyList()) }.orEmpty()
                val publishOn = ONE_PIECE.filter { it in lastOn && it !in onlineOnePiece }
                val ebayRow = active.flatMap { byArticle[it.id].orEmpty() }
                    .firstOrNull { it.live && SalePlatform.of(it.platform) == SalePlatform.EBAY && it.sku.isNotBlank() }
                val ebayEver = p.articles.any { a -> byArticle[a.id].orEmpty().any { SalePlatform.of(it.platform) == SalePlatform.EBAY } }
                val toEbay = if (ebayRow != null) free.drop(items.size) else emptyList()
                if (items.isEmpty() && refill.isEmpty() && toEbay.isEmpty()) return@mapNotNull null
                Step(p, items, template != null, publishOn, ebayRow?.sku, toEbay,
                    ebayEnded = ebayRow == null && ebayEver, refill = refill, templateId = template?.id, ebayTemplate = ebayRow?.articleId)
            }
    }
}

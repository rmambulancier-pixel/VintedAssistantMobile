package fr.vintedassistant.mobile.domain

/**
 * Mise en vente d'une commande reçue, en une fois (1.76.6, demande de Mickaël : jamais bijou par bijou ni pièce par
 * pièce).
 *
 * Bijou connu (une fiche du même bijou a déjà un texte et un prix) : une fiche par pièce libre, copie de l'annonce
 * connue, rattachée à sa pièce. Les fiches sont des exemplaires, pas des annonces : sur Vinted, Opla, Leboncoin et
 * Depop, un seul exemplaire est publié à la fois (le premier, si aucun n'y est déjà en ligne) ; les autres attendent
 * en brouillon et sont proposés un à un après chaque vente. Sur eBay, annonce à quantité : toutes les autres fiches y
 * sont ajoutées si l'annonce du bijou est en ligne.
 *
 * Bijou nouveau : une seule fiche express (photos et prix à faire). Dès qu'elle a un texte et un prix, le bijou est
 * connu : relancer « Mettre en vente la commande » crée les fiches de toutes ses autres pièces.
 */
object OrderLaunch {
    data class Step(
        val product: StockProduct,
        /** Fiches à créer, une par pièce libre (une seule pour un bijou nouveau). */
        val items: List<ExpressListing.Item>,
        /** Vrai si les fiches sont des copies d'une annonce connue du même bijou. */
        val known: Boolean,
        /** Plateformes où publier la première fiche ; vide si un exemplaire y est déjà en ligne. */
        val publishOn: List<String>,
        val ebaySku: String?,
        /** Vrai si la première fiche est gardée pour Vinted, Opla, Leboncoin, Depop (pas ajoutée à eBay). */
        val firstForOnePiece: Boolean,
        val ebayEnded: Boolean = false,
        /** Brouillons incomplets (fiche fournisseur sans texte ni prix) à remplir depuis l'annonce connue. */
        val refill: List<Long> = emptyList(),
        val templateId: Long? = null,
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
                val items = when {
                    template != null -> free.map { ExpressListing.Item(it, p.name, p.imageFile, template.id, true) }
                    active.isNotEmpty() -> emptyList() // bijou nouveau déjà en brouillon : on attend qu'il soit complété
                    free.isNotEmpty() -> listOf(express.firstOrNull { it.itemId == free.first() }
                        ?: ExpressListing.Item(free.first(), p.name, p.imageFile, null, false))
                    else -> emptyList()
                }
                val last = p.articles.filter { a -> byArticle[a.id].orEmpty().isNotEmpty() || a.vintedUrl.isNotBlank() }
                    .maxWithOrNull(compareBy({ it.createdAt }, { it.id }))
                val lastOn = last?.let { a -> byArticle[a.id].orEmpty().map { SalePlatform.of(it.platform).label } + (if (a.vintedUrl.isNotBlank()) listOf("Vinted") else emptyList()) }.orEmpty()
                val publishOn = ONE_PIECE.filter { it in lastOn && it !in onlineOnePiece }
                val ebayRow = active.flatMap { byArticle[it.id].orEmpty() }
                    .firstOrNull { it.live && SalePlatform.of(it.platform) == SalePlatform.EBAY && it.sku.isNotBlank() }
                val ebayEver = p.articles.any { a -> byArticle[a.id].orEmpty().any { SalePlatform.of(it.platform) == SalePlatform.EBAY } }
                if (items.isEmpty() && refill.isEmpty()) return@mapNotNull null
                Step(p, items, template != null, publishOn, ebayRow?.sku, firstForOnePiece = publishOn.isNotEmpty() || lastOn.isEmpty(),
                    ebayEnded = ebayRow == null && ebayEver, refill = refill, templateId = template?.id)
            }
    }
}

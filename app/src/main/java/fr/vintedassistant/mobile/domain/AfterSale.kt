package fr.vintedassistant.mobile.domain

/**
 * Après une vente Vinted : l'exemplaire identique suivant à mettre en ligne. Rien n'est proposé tant qu'un autre
 * exemplaire du même bijou est déjà en ligne sur Vinted (une seule annonce à la fois).
 */
object AfterSale {
    const val WINDOW_DAYS = 30L

    data class Todo(val saleId: Long, val soldAt: Long, val next: Article)

    fun plan(articles: List<Article>, sales: List<Sale>, listings: List<PlatformListing>, now: Long, renewals: List<Renewal> = emptyList()): List<Todo> {
        val model = ListingRenewal.identity(articles, renewals)
        val byId = articles.associateBy { it.id }
        val onVinted = listings.filter { it.live && SalePlatform.of(it.platform) == SalePlatform.VINTED }.map { it.articleId }.toSet()
        val covered = articles.filter { it.id in onVinted && it.status != ArticleStatus.SOLD }.map(model).toSet()
        val soldIds = sales.filter { it.counted }.mapNotNull { it.articleId }.toSet()
        return sales
            .filter { it.counted && SalePlatform.of(it.platform) == SalePlatform.VINTED && now - it.soldAt <= WINDOW_DAYS * 86_400_000L }
            .sortedByDescending { it.soldAt }
            .mapNotNull { sale ->
                val sold = sale.articleId?.let(byId::get) ?: return@mapNotNull null
                if (model(sold) in covered) return@mapNotNull null
                val next = articles.filter { it.id !in soldIds && it.status != ArticleStatus.SOLD && model(it) == model(sold) }.minByOrNull { it.id }
                next?.let { Todo(sale.id, sale.soldAt, it) }
            }
            .distinctBy { model(it.next) }
    }
}

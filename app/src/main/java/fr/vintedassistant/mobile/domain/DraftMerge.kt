package fr.vintedassistant.mobile.domain

/**
 * Fusion idempotente des brouillons en double (1.77.0) : une fiche par bijou (clé code fournisseur + variante
 * normalisée). Pour chaque bijou, les brouillons jamais publiés et sans vente sont réduits à un seul : le plus complet
 * (texte et prix), puis le plus ancien. Les autres sont supprimés : leurs pièces redeviennent des pièces de lot en
 * réserve. Les lots, leurs coûts et leur historique ne sont pas touchés. Relancée, la fusion ne trouve plus rien.
 */
object DraftMerge {
    data class Group(val product: StockProduct, val keep: Article, val drop: List<Article>)

    fun plan(stock: StockOverview, listings: List<PlatformListing>, saleArticleIds: Set<Long>): List<Group> {
        val listed = listings.map { it.articleId }.toSet()
        fun mergeable(a: Article) = a.status == ArticleStatus.DRAFT && a.firstPublishedAt == null && a.vintedUrl.isBlank() &&
            a.id !in listed && a.id !in saleArticleIds
        return stock.products.mapNotNull { p ->
            val drafts = p.articles.filter(::mergeable)
            if (drafts.size < 2) return@mapNotNull null
            val keep = drafts.sortedWith(compareByDescending<Article> { it.priceCents > 0 && it.description.isNotBlank() }
                .thenByDescending { it.photos.size }.thenBy { it.createdAt }.thenBy { it.id }).first()
            Group(p, keep, drafts.filter { it.id != keep.id })
        }
    }
}

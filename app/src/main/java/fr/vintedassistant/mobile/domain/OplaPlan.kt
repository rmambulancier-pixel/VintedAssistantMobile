package fr.vintedassistant.mobile.domain

/**
 * Ce qu'« Opla intégré » montre : les bijoux en stock pas encore sur Opla (une annonce par modèle, les pièces
 * identiques suivent), les annonces Opla en ligne, et celles dont la pièce est vendue (à retirer d'Opla).
 */
object OplaPlan {
    /** Un bijou à publier : la pièce qui portera l'annonce ([lead]) et ses pièces identiques en stock. */
    data class Model(val key: String, val lead: Article, val pieces: List<Article>)

    data class Plan(
        val toPublish: List<Model>,
        val live: List<PlatformTally.Entry>,
        val toRemove: List<PlatformTally.Entry>,
    )

    private fun inStock(a: Article) = a.status == ArticleStatus.ONLINE || a.status == ArticleStatus.DRAFT

    fun of(articles: List<Article>, listings: List<PlatformListing>, renewals: List<Renewal> = emptyList()): Plan {
        val model = ListingRenewal.identity(articles, renewals)
        val opla = PlatformTally.of(articles, listings).firstOrNull { it.platform == SalePlatform.OPLA }?.entries.orEmpty()
        val byId = articles.associateBy { it.id }
        // Modèles déjà sur Opla (par n'importe laquelle de leurs pièces) : une annonce par bijou suffit.
        val onOpla = opla.filter { it.pieces > 0 }.flatMap { e -> e.articleIds.mapNotNull { byId[it] } }
            .map(model).toSet()
        val toPublish = articles.filter(::inStock).groupBy(model)
            .filterKeys { it.isNotBlank() && it !in onOpla }
            .map { (key, pieces) ->
                val sorted = pieces.sortedWith(compareBy<Article> { if (it.status == ArticleStatus.ONLINE) 0 else 1 }.thenBy { it.id })
                Model(key, sorted.first(), sorted)
            }
            .sortedWith(compareByDescending<Model> { it.pieces.size }.thenBy { it.lead.title.lowercase() })
        return Plan(toPublish, opla.filter { it.pieces > 0 }, opla.filter { it.pieces == 0 })
    }
}

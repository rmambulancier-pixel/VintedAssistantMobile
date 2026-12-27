package fr.vintedassistant.mobile.domain

/** Texte d'annonce préparé pour un bijou ; un champ vide laisse celui de la fiche. */
data class ListingTemplate(val id: Long, val refKey: String, val title: String, val description: String, val position: Int)

/** Lot de photos d'un exemplaire physique ; [articleId] : la fiche qui l'utilise, null tant qu'il est libre. */
data class PhotoLot(val id: Long, val refKey: String, val position: Int, val photos: List<String>, val articleId: Long? = null)

/** Fiche préparée après la vente de [soldArticleId] ; [platforms] : où il reste à la publier. */
data class Renewal(
    val articleId: Long,
    val soldArticleId: Long,
    val refKey: String,
    val templateId: Long?,
    val platforms: List<String>,
    val at: Long,
)

/** Renouvellement d'une fiche après une vente (1.88.0) : règles pures, sans base ni réseau. */
object ListingRenewal {
    data class Draft(val article: Article, val platforms: List<String>)

    /** Référence du bijou : code fournisseur et variante, sinon modèle parent validé. Null : aucun des deux. */
    fun refKey(article: Article, stock: StockOverview): String? =
        stock.productOf(article)?.key ?: article.modelId?.let { "model:$it" }

    /**
     * Texte suivant : le premier jamais utilisé dans l'ordre de la liste, puis le plus anciennement utilisé. Un texte
     * identique à celui de la fiche vendue compte comme déjà utilisé. Null sans texte enregistré.
     */
    fun nextTemplate(templates: List<ListingTemplate>, renewals: List<Renewal>, sold: Article): ListingTemplate? {
        val lastUse = renewals.filter { it.templateId != null }.groupBy { it.templateId }.mapValues { (_, l) -> l.maxOf { it.at } }
        fun usedAt(t: ListingTemplate): Long = lastUse[t.id] ?: if (apply(sold, t) == sold) 0L else -1L
        return templates.minWithOrNull(compareBy({ usedAt(it) }, { it.position }, { it.id }))
    }

    fun nextLot(lots: List<PhotoLot>): PhotoLot? =
        lots.filter { it.articleId == null && it.photos.isNotEmpty() }.minWithOrNull(compareBy({ it.position }, { it.id }))

    fun apply(article: Article, template: ListingTemplate): Article = article.copy(
        title = template.title.ifBlank { article.title },
        description = template.description.ifBlank { article.description },
    )

    /** Message d'erreur, ou null si le texte est enregistrable. */
    fun problem(title: String, description: String): String? = when {
        title.isBlank() && description.isBlank() -> "Indique un titre ou une description."
        title.trim().length > Article.TITLE_MAX_LENGTH -> "Le titre ne doit pas dépasser ${Article.TITLE_MAX_LENGTH} caractères."
        description.trim().length > Article.TEXT_MAX_LENGTH -> "La description ne doit pas dépasser ${Article.TEXT_MAX_LENGTH} caractères."
        else -> null
    }

    /**
     * Clé d'un bijou quand on compare des titres. Deux exemplaires liés par un renouvellement gardent la même clé même
     * si leurs titres diffèrent : c'est le titre de la plus ancienne fiche de la chaîne, passé par [normalize].
     */
    fun identity(articles: List<Article>, renewals: List<Renewal>, normalize: (String) -> String = StockLedger::normalize): (Article) -> String {
        val parent = HashMap<Long, Long>()
        fun root(id: Long): Long {
            var r = id
            while (true) r = parent[r] ?: return r
        }
        renewals.forEach { r ->
            val a = root(r.articleId)
            val b = root(r.soldArticleId)
            if (a != b) parent[maxOf(a, b)] = minOf(a, b)
        }
        val titles = articles.associate { it.id to it.title }
        return { a -> normalize(titles[root(a.id)] ?: a.title) }
    }

    /** Fiches préparées encore à publier, la plus récente d'abord, avec les plateformes où elles ne sont pas en ligne. */
    fun toPublish(articles: List<Article>, renewals: List<Renewal>, listings: List<PlatformListing>): List<Draft> {
        val byId = articles.associateBy { it.id }
        val live = listings.filter { it.live }.map { it.articleId to SalePlatform.of(it.platform).label }.toSet()
        return renewals.sortedByDescending { it.at }.mapNotNull { r ->
            val a = byId[r.articleId]?.takeIf { it.status == ArticleStatus.DRAFT || it.status == ArticleStatus.ONLINE } ?: return@mapNotNull null
            val left = r.platforms.filter { (a.id to it) !in live }
            if (left.isEmpty()) null else Draft(a, left)
        }
    }
}

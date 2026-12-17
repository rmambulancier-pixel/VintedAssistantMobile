package fr.vintedassistant.mobile.domain

/**
 * Mise en vente d'une fiche sur une plateforme (Vinted, Leboncoin…). Une même pièce peut
 * être en ligne sur plusieurs plateformes : dès qu'elle se vend sur l'une, il faut la retirer des autres.
 */
data class PlatformListing(
    val id: Long,
    val articleId: Long,
    val platform: String,
    val url: String = "",
    /** Prix affiché sur cette plateforme (null : celui de la fiche). */
    val priceCents: Long? = null,
    val publishedAt: Long,
    /** Retirée (ou vendue sur cette plateforme) ; null tant qu'elle est en ligne. */
    val removedAt: Long? = null,
    val externalId: String = "",
    val sku: String = "",
) {
    val live: Boolean get() = removedAt == null
}

object MultiListing {
    /** Plateformes proposées dans la fiche, dans l'ordre d'affichage. */
    val PLATFORMS = listOf(SalePlatform.VINTED, SalePlatform.LEBONCOIN, SalePlatform.EBAY, SalePlatform.OPLA, SalePlatform.DEPOP)

    /**
     * Fiche en ligne sur Vinted d'après ses propres champs (publiée ou reliée à une annonce, statut en ligne ou
     * réservé). Sert pour les fiches publiées sur Vinted avant le suivi par plateforme.
     */
    fun vintedFromArticle(a: Article): Boolean =
        (a.status == ArticleStatus.ONLINE || a.status == ArticleStatus.RESERVED) && (a.vintedUrl.isNotBlank() || a.firstPublishedAt != null)

    /** Lignes enregistrées, complétées d'une ligne Vinted pour les fiches en ligne sur Vinted sans ligne Vinted. */
    fun withVinted(rows: List<PlatformListing>, articles: List<Article>): List<PlatformListing> {
        val hasVinted = rows.filter { SalePlatform.of(it.platform) == SalePlatform.VINTED }.map { it.articleId }.toSet()
        val virtual = articles.filter { it.id !in hasVinted && vintedFromArticle(it) }.map { a ->
            PlatformListing(0, a.id, SalePlatform.VINTED.label, a.vintedUrl, null, a.lastVisibleAt ?: a.createdAt)
        }
        return rows + virtual
    }

    /** Plateformes où la fiche est en ligne. */
    fun liveOn(listings: List<PlatformListing>, articleId: Long): List<String> =
        listings.filter { it.articleId == articleId && it.live }.map { it.platform }.distinct()

    /** Après une vente sur [soldOn] : annonces encore en ligne ailleurs, à retirer pour ne pas vendre deux fois. */
    fun toRemove(listings: List<PlatformListing>, articleId: Long, soldOn: String): List<PlatformListing> =
        listings.filter { it.articleId == articleId && it.live && SalePlatform.of(it.platform) != SalePlatform.of(soldOn) }

    /** Description adaptée : Leboncoin sans hashtags (inutiles), Vinted tel quel, Opla : voir [OplaAd], Depop : voir [DepopAd]. */
    fun description(platform: SalePlatform, article: Article, vintedText: String): String = when (platform) {
        SalePlatform.VINTED -> vintedText
        SalePlatform.OPLA -> OplaAd.description(article.copy(description = vintedText))
        SalePlatform.DEPOP -> DepopAd.description(vintedText)
        else -> LeboncoinAd.from(article.copy(description = vintedText), platform = platform).description
    }

    /** Prix proposé à la publication : euros entiers hors Vinted (Leboncoin n'affiche pas les centimes). */
    fun suggestedPriceCents(platform: SalePlatform, article: Article): Long = when (platform) {
        SalePlatform.VINTED, SalePlatform.EBAY, SalePlatform.OPLA, SalePlatform.DEPOP -> article.priceCents
        else -> LeboncoinAd.euros(article.priceCents) * 100
    }
}

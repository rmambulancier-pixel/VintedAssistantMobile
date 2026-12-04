package fr.vintedassistant.mobile.domain

/**
 * Remise d'aplomb des annonces Vinted et Leboncoin, qui n'ont pas d'accès officiel : Étal ne sait d'elles que ce
 * qu'on lui dit (publication, notification, lien). Ce qui dérive est repéré ici, et seulement les liens et les
 * annonces sont corrigés : jamais une fiche supprimée, jamais une vente inventée.
 */
object ListingCheck {
    /**
     * Même annonce Vinted reliée à plusieurs fiches (relevé du 4 décembre : une annonce publiée depuis la fiche #95,
     * puis reliée aussi à #97 pendant une série ; la vente Vinted a été enregistrée sur #97). Une seule fiche garde le
     * lien : celle qui est vendue (la vente vient de cette annonce), sinon la plus anciennement publiée. Renvoie les
     * fiches à délier.
     */
    fun sharedVintedToClear(articles: List<Article>): List<Long> =
        articles.filter { VintedLinks.itemId(it.vintedUrl) != null }
            .groupBy { VintedLinks.itemId(it.vintedUrl)!! }
            .values.filter { it.size > 1 }
            .flatMap { same ->
                val keep = same.firstOrNull { it.status == ArticleStatus.SOLD }
                    ?: same.minWith(compareBy<Article> { it.firstPublishedAt ?: Long.MAX_VALUE }.thenBy { it.id })
                same.filter { it.id != keep.id && it.status != ArticleStatus.SOLD }.map { it.id }
            }

    /** Ce que l'appli croit en vente sur Vinted, comparé au dressing lu. */
    data class VintedGap(
        /** Fiches que l'appli croit en vente sur Vinted, absentes de la liste « Actifs » du dressing. */
        val missing: List<Article>,
        /** Annonces actives du dressing qu'aucune fiche ne connaît. */
        val unknown: Int,
        /** Annonces actives du dressing reconnues. */
        val matched: Int,
    )

    /**
     * Comparaison avec la liste des annonces actives lue dans le dressing ([activeIds]). Une fiche « sur Vinted »
     * d'après Étal : annonce Vinted en ligne (ligne enregistrée ou lien de la fiche). Sans identifiant d'annonce, elle
     * compte comme absente si son titre ne figure pas dans [activeTitles].
     */
    fun vintedGap(articles: List<Article>, listings: List<PlatformListing>, activeIds: Set<Long>, activeTitles: List<String>): VintedGap {
        val byId = articles.associateBy { it.id }
        val onVinted = MultiListing.withVinted(listings, articles)
            .filter { it.live && SalePlatform.of(it.platform) == SalePlatform.VINTED }
            .mapNotNull { byId[it.articleId] }
            .filter { it.status != ArticleStatus.SOLD }
            .distinctBy { it.id }
        val titles = activeTitles.map { StockLedger.normalize(it) }.toMutableList()
        val missing = onVinted.filter { a ->
            val item = VintedLinks.itemId(a.vintedUrl)
            if (item != null) item !in activeIds
            else !titles.remove(StockLedger.normalize(a.title))
        }
        val known = articles.mapNotNull { VintedLinks.itemId(it.vintedUrl) }.toSet()
        return VintedGap(missing, activeIds.count { it !in known }, activeIds.count { it in known })
    }
}

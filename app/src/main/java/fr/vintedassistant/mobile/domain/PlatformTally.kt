package fr.vintedassistant.mobile.domain

/**
 * Annonces en ligne par plateforme, comptées comme chaque plateforme les compte : une annonce eBay à plusieurs
 * pièces compte une fois, deux fiches reliées à la même annonce Vinted aussi. Le bilan du stock montre ces nombres
 * (ceux que l'appli de la plateforme affiche) ; la comparaison liste chaque annonce, pour la retrouver dans l'appli
 * de la plateforme ou constater qu'elle n'y est plus.
 */
object PlatformTally {
    /** Une annonce telle qu'Étal la croit en ligne, avec ses fiches (plusieurs pour une annonce eBay groupée). */
    data class Entry(
        val platform: SalePlatform,
        val key: String,
        val articleIds: List<Long>,
        val title: String,
        val photo: String?,
        val url: String,
        val priceCents: Long?,
        /** Mise en ligne de l'annonce (la plus ancienne de ses lignes). */
        val since: Long,
        /** Offre eBay (vide ailleurs). */
        val offerId: String,
        val sku: String,
        /** Fiches de l'annonce déjà vendues : l'annonce est à retirer (ou sa quantité à baisser). */
        val soldIds: List<Long>,
    ) {
        /** Pièces encore à vendre sur cette annonce. */
        val pieces: Int get() = articleIds.size - soldIds.size
    }

    data class Tally(val platform: SalePlatform, val entries: List<Entry>) {
        val listings: Int get() = entries.size
        val pieces: Int get() = entries.sumOf { it.pieces }
        val toRemove: Int get() = entries.count { it.soldIds.isNotEmpty() }
    }

    /**
     * Une entrée par plateforme où au moins une annonce est en ligne, dans l'ordre Vinted, Leboncoin, eBay ; les
     * annonces de chacune de la plus récente à la plus ancienne. Les fiches retirées de la vente ne comptent pas.
     */
    fun of(articles: List<Article>, listings: List<PlatformListing>): List<Tally> {
        val byId = articles.associateBy { it.id }
        // Lignes enregistrées seulement (comme le bilan et le rapport) : une ligne Vinted « déduite » de la fiche
        // compterait une annonce retirée dont la fiche garde son lien.
        val rows = listings.filter { it.live && byId[it.articleId]?.status?.let { s -> s != ArticleStatus.WITHDRAWN } == true }
        val platforms = (MultiListing.PLATFORMS + rows.map { SalePlatform.of(it.platform) }).distinct()
        return platforms.mapNotNull { p ->
            val mine = rows.filter { SalePlatform.of(it.platform) == p }
            if (mine.isEmpty()) return@mapNotNull null
            val entries = mine.groupBy { keyOf(it, byId.getValue(it.articleId)) }.map { (key, group) ->
                val pieces = group.map { byId.getValue(it.articleId) }.distinctBy { it.id }
                val lead = pieces.firstOrNull { it.status != ArticleStatus.SOLD } ?: pieces.first()
                val first = group.minBy { it.publishedAt }
                Entry(
                    platform = p,
                    key = key,
                    articleIds = pieces.map { it.id },
                    title = lead.title,
                    photo = pieces.firstNotNullOfOrNull { it.photos.firstOrNull() },
                    url = urlOf(group.first(), lead),
                    priceCents = group.firstNotNullOfOrNull { it.priceCents } ?: lead.priceCents,
                    since = first.publishedAt,
                    offerId = group.firstOrNull { it.externalId.isNotBlank() }?.externalId.orEmpty(),
                    sku = group.firstOrNull { it.sku.isNotBlank() }?.sku.orEmpty(),
                    soldIds = pieces.filter { it.status == ArticleStatus.SOLD }.map { it.id },
                )
            }.sortedWith(compareByDescending<Entry> { it.soldIds.isNotEmpty() }.thenByDescending { it.since })
            Tally(p, entries)
        }
    }

    /** « Vinted 7 · Leboncoin 9 · eBay 11 » : annonces par plateforme. */
    fun label(tallies: List<Tally>): String = tallies.joinToString(" · ") { "${it.platform.label} ${it.listings}" }

    private fun keyOf(row: PlatformListing, a: Article): String = when (SalePlatform.of(row.platform)) {
        SalePlatform.EBAY -> row.externalId.ifBlank { row.sku }.ifBlank { row.url }.ifBlank { "fiche-${a.id}" }
        // Le lien de la fiche est celui que Vinted intégré met à jour à chaque republication : il prime.
        SalePlatform.VINTED -> VintedLinks.itemId(a.vintedUrl.ifBlank { row.url })?.let { "vinted-$it" } ?: "fiche-${a.id}"
        else -> row.url.ifBlank { "fiche-${a.id}" }
    }

    private fun urlOf(row: PlatformListing, a: Article): String = when (SalePlatform.of(row.platform)) {
        SalePlatform.VINTED -> a.vintedUrl.ifBlank { row.url }
        else -> row.url
    }
}

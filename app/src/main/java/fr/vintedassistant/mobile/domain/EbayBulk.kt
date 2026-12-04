package fr.vintedassistant.mobile.domain

/**
 * Mise en vente groupée sur eBay : quelles fiches peuvent partir, comment elles se regroupent (pièces identiques
 * en une annonce à quantité), et ce qu'il reste à faire après une vente. Calculs sans réseau, testés à part.
 */
object EbayBulk {
    /**
     * Une annonce eBay à créer : la fiche de tête et ses jumelles (même modèle), vendues au même prix [priceCents].
     * Sur eBay, un même objet ne doit pas figurer dans plusieurs annonces à prix fixe : un modèle = une annonce.
     */
    data class Group(val lead: Article, val members: List<Article>, val priceCents: Long = lead.priceCents) {
        val quantity: Int get() = members.size + 1
        val ids: List<Long> get() = listOf(lead.id) + members.map { it.id }
        val pieces: List<Article> get() = listOf(lead) + members
        /** Prix des fiches (Vinted, Leboncoin) : plus bas et plus haut, pour montrer l'écart. */
        val priceRange: LongRange get() = pieces.minOf { it.priceCents }..pieces.maxOf { it.priceCents }
    }

    /** Prix proposé pour l'annonce : celui que portent le plus de pièces du modèle ; à égalité, le plus haut. */
    fun defaultPrice(pieces: List<Article>): Long =
        pieces.groupingBy { it.priceCents }.eachCount()
            .entries.sortedWith(compareByDescending<Map.Entry<Long, Int>> { it.value }.thenByDescending { it.key })
            .first().key

    private fun norm(s: String) = java.text.Normalizer.normalize(s.lowercase().trim(), java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").replace(Regex("\\s+"), " ")

    /**
     * Fiches publiables : brouillon ou en ligne ailleurs (pas réservée, vendue ni retirée), avec au moins une photo
     * et un prix, et pas déjà en ligne sur eBay. [only] limite aux fiches données (fin de mise en vente express).
     */
    fun eligible(articles: List<Article>, listings: List<PlatformListing>, only: Set<Long>? = null): List<Article> {
        val onEbay = listings.filter { it.live && SalePlatform.of(it.platform) == SalePlatform.EBAY }.map { it.articleId }.toSet()
        return articles.filter {
            (it.status == ArticleStatus.DRAFT || it.status == ArticleStatus.ONLINE) &&
                it.photos.isNotEmpty() && it.priceCents > 0 && it.id !in onEbay && (only == null || it.id in only)
        }
    }

    /**
     * Annonces à créer : une par modèle (même titre), quel que soit le prix de chaque fiche ailleurs ; en tête, la
     * fiche qui a le plus de photos ; prix commun proposé par [defaultPrice], modifiable avant publication.
     */
    fun plan(articles: List<Article>, listings: List<PlatformListing>, only: Set<Long>? = null): List<Group> =
        eligible(articles, listings, only)
            .groupBy { norm(it.title) }
            .values
            .map { same ->
                val sorted = same.sortedWith(compareByDescending<Article> { it.photos.size }.thenBy { it.id })
                Group(sorted.first(), sorted.drop(1), defaultPrice(same))
            }
            .sortedBy { norm(it.lead.title) }

    /** Plateformes où la pièce de tête est déjà en ligne (affichées à côté de l'annonce eBay prévue). */
    fun elsewhere(group: Group, listings: List<PlatformListing>): List<String> =
        MultiListing.liveOn(listings, group.lead.id).filter { SalePlatform.of(it) != SalePlatform.EBAY }

    /** Message d'erreur d'eBay qui signale une limite de vente atteinte : inutile de continuer la série. */
    fun isLimit(message: String?): Boolean =
        message != null && Regex("limit|limite|plafond|quota|allocation", RegexOption.IGNORE_CASE).containsMatchIn(message)

    /** Caractéristiques obligatoires encore vides. */
    fun missing(aspects: List<Ebay.Aspect>, values: Map<String, String>): List<String> =
        aspects.filter { it.required && values[it.name].isNullOrBlank() }.map { it.name }

    /** Annonce encore en ligne sur une plateforme alors que la pièce est vendue : à retirer par l'utilisateur. */
    data class Removal(val article: Article, val listing: PlatformListing)

    /**
     * Pièces vendues encore en ligne ailleurs. Les annonces eBay publiées par l'API (avec SKU) n'y figurent pas
     * quand eBay est connecté : la synchronisation baisse la quantité ou retire l'annonce toute seule.
     */
    fun removals(articles: List<Article>, listings: List<PlatformListing>, ebayAutomatic: Boolean): List<Removal> {
        val byId = articles.associateBy { it.id }
        return listings.filter { it.live }
            .mapNotNull { l -> byId[l.articleId]?.takeIf { it.status == ArticleStatus.SOLD }?.let { Removal(it, l) } }
            .filterNot { ebayAutomatic && SalePlatform.of(it.listing.platform) == SalePlatform.EBAY && it.listing.sku.isNotBlank() }
            .sortedBy { it.listing.platform }
    }
}

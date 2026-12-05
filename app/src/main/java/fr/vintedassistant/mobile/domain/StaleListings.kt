package fr.vintedassistant.mobile.domain

/**
 * Annonces qui stagnent, plateforme par plateforme (Leboncoin, eBay) : depuis combien de temps elles sont en ligne
 * sans vendre, et une baisse de prix raisonnable. Uniquement des leviers que la plateforme propose elle-même
 * (prix, option de remontée) ; jamais de recréation ni de maquillage d'annonce.
 */
object StaleListings {
    data class Item(
        val article: Article,
        val listing: PlatformListing,
        val days: Int,
        val priceCents: Long,
        val suggestedCents: Long?,
        val hint: String,
    )

    /** Délai au-delà duquel une annonce est considérée comme stagnante. */
    fun thresholdDays(p: SalePlatform): Int = when (p) {
        SalePlatform.LEBONCOIN -> 14
        SalePlatform.EBAY -> 21
        else -> 30
    }

    /**
     * Baisse proposée : environ 10 %, à l'euro inférieur (50 centimes sous 5 €), jamais sous le prix plancher de la
     * fiche ni sous le coût d'achat plus 1 €. Null si aucune baisse n'est possible.
     */
    fun suggest(priceCents: Long, costCents: Long, floorCents: Long?): Long? {
        val min = maxOf(floorCents ?: 0, costCents + 100)
        val target = if (priceCents >= 500) ((priceCents * 9 / 10) / 100) * 100 else priceCents - 50
        val s = if (target >= priceCents) priceCents - 100 else target
        return s.takeIf { it >= min && it < priceCents }
    }

    fun hint(p: SalePlatform): String = when (p) {
        SalePlatform.LEBONCOIN -> "Changez le prix dans l'appli Leboncoin (puis notez-le ici), ou utilisez son option « Remonter »."
        SalePlatform.EBAY -> "Le nouveau prix est appliqué directement sur eBay."
        else -> "Changez le prix sur la plateforme, puis notez-le ici."
    }

    /**
     * Clé de suivi d'une annonce (« Plus tard », dernière baisse) : une annonce eBay groupée se suit par son SKU, pour
     * que toutes ses pièces partagent la même date ; les autres, par plateforme et fiche.
     */
    fun markKey(l: PlatformListing): String =
        if (SalePlatform.of(l.platform) == SalePlatform.EBAY && l.sku.isNotBlank()) "eBay:${l.sku}" else "${l.platform}:${l.articleId}"

    /**
     * [since] : date de départ par annonce (publication, ou dernière action notée), par identifiant de ligne.
     * [extraCost] : ce qui s'ajoute au coût sur une plateforme (l'envoi, quand eBay est en livraison offerte).
     */
    fun find(
        articles: List<Article>,
        listings: List<PlatformListing>,
        now: Long,
        extraCost: (SalePlatform) -> Long = { 0L },
        since: (PlatformListing) -> Long = { it.publishedAt },
    ): List<Item> {
        val byId = articles.associateBy { it.id }
        return listings.asSequence()
            .filter { it.live && SalePlatform.of(it.platform) != SalePlatform.VINTED }
            .mapNotNull { l ->
                val a = byId[l.articleId]?.takeIf { it.status != ArticleStatus.SOLD } ?: return@mapNotNull null
                val p = SalePlatform.of(l.platform)
                val days = ((now - since(l)) / DAY_MS).toInt()
                if (days < thresholdDays(p)) return@mapNotNull null
                val price = l.priceCents ?: a.priceCents
                Item(a, l, days, price, suggest(price, a.costCents + extraCost(p), a.floorPriceCents), hint(p))
            }
            .distinctBy { it.listing.platform to (it.listing.sku.ifBlank { it.article.id.toString() }) }
            .sortedByDescending { it.days }
            .toList()
    }
}

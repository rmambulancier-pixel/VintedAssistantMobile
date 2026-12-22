package fr.vintedassistant.mobile.domain

/**
 * Remise en vente après une vente (Coffre#39) : règles de choix de l'exemplaire, de retrait des autres annonces et de
 * prix par canal. Rien n'est exécuté ici : chaque résultat est une proposition, confirmée par Mickael. Calcul pur.
 */
object Relist {
    sealed interface Choice {
        /** Exemplaire à remettre en vente : fiche brouillon [draft] déjà créée, sinon pièce libre du lot [lot]. */
        data class Propose(val draft: Article?, val lot: StockLot?, val physicalStock: Int) : Choice
        /** Toutes les pièces restantes ont déjà leur annonce : rien à publier. */
        data class AllListed(val physicalStock: Int) : Choice
        /** Alerte de rupture ; [toCheck] : pièces peut-être déjà vendues, à vérifier avant toute mise en vente. */
        data class OutOfStock(val toCheck: Int) : Choice
        /** Stock impossible à établir (fiche non vendue, ou sans achat rattaché) : aucune proposition. */
        data class Unknown(val reason: String) : Choice
    }

    /**
     * Prochain exemplaire physique du bijou vendu : brouillon le plus ancien, sinon plus ancien lot reçu qui a une
     * pièce libre. Pièces en transit ou à vérifier jamais proposées. [taken] : fiches déjà dans la file.
     */
    fun choose(sold: Article, overview: StockOverview, taken: Set<Long> = emptySet()): Choice {
        if (sold.status != ArticleStatus.SOLD) return Choice.Unknown("la pièce n'est pas vendue")
        val product = overview.productOf(sold) ?: return Choice.Unknown("fiche sans achat rattaché, stock physique inconnu")
        val inStock = product.articles.filter { it.id != sold.id && it.status.inStock }
        val physical = inStock.size + product.notListed
        if (physical == 0) return Choice.OutOfStock(product.toCheck)
        val draft = inStock.filter { it.status == ArticleStatus.DRAFT && it.id !in taken }.minWithOrNull(compareBy({ it.createdAt }, { it.id }))
        if (draft != null) return Choice.Propose(draft, null, physical)
        val lot = product.nextLot ?: return Choice.AllListed(physical)
        return Choice.Propose(null, lot, physical)
    }

    /** Annonce de la pièce vendue encore en ligne ailleurs : une confirmation par ligne, risque nommé. */
    data class Withdrawal(val listing: PlatformListing, val action: String, val risk: String)

    fun withdrawals(sold: Article, soldOn: String, listings: List<PlatformListing>): List<Withdrawal> =
        MultiListing.toRemove(listings, sold.id, soldOn).map { l ->
            val p = SalePlatform.of(l.platform)
            val action = when (p) {
                SalePlatform.LEBONCOIN -> "Mettre en pause sur Leboncoin"
                SalePlatform.OPLA -> "Repasser en brouillon sur Opla"
                else -> "Retirer de ${p.label}"
            }
            Withdrawal(l, action, "Tant que l'annonce ${p.label} reste en ligne, la pièce vendue peut être achetée une seconde fois.")
        }

    /** Prix d'un canal ; [breakdown] null : frais du canal non confirmés, aucun niveau affiché. */
    data class ChannelPrice(
        val platform: SalePlatform,
        val priceCents: Long,
        val breakdown: NetMargin.Breakdown?,
        /** Plus petit prix au plancher, et plus petit prix strictement au-dessus de la cible (vert) ; null : inconnu ou hors d'atteinte. */
        val floorPriceCents: Long?,
        val targetPriceCents: Long?,
    ) {
        val level: NetMargin.Level get() = breakdown?.level ?: NetMargin.Level.NONE

        /** Alerte à afficher et à confirmer avant de continuer ; null si le prix est au plancher ou au-dessus. */
        val alert: String? get() = when {
            breakdown == null -> "Frais ${platform.label} non confirmés : bénéfice net impossible à calculer."
            breakdown.floorBp <= 0 -> "Plancher de bénéfice net non réglé sur le téléphone."
            level == NetMargin.Level.RED -> "Prix sous le plancher de bénéfice net sur ${platform.label}." +
                (floorPriceCents?.let { " Il faudrait au moins ${Money.formatEuros(it)}." } ?: "")
            else -> null
        }
    }

    /**
     * Frais à la charge du vendeur pour un prix, ou null si le canal n'est pas confirmé. Vinted : rien pour le vendeur.
     * Depop : commission et PayPal. eBay, Leboncoin et Opla : taux à saisir ([ratesBp]), jamais supposés nuls.
     */
    fun feesCents(platform: SalePlatform, priceCents: Long, ratesBp: Map<SalePlatform, Int> = emptyMap()): Long? = when {
        platform in ratesBp -> Finance.contributionsCents(priceCents, ratesBp.getValue(platform))
        platform == SalePlatform.VINTED -> 0L
        platform == SalePlatform.DEPOP -> DepopFees.estimateCents(priceCents)
        else -> null
    }

    /** Seuils et taux viennent de [params] (réglages du téléphone) : cotisations 12,4 % et impôt nul par défaut. */
    fun channelPrice(
        platform: SalePlatform, priceCents: Long, costCents: Long, packagingCents: Long, params: NetMargin.Params,
        ratesBp: Map<SalePlatform, Int> = emptyMap(),
    ): ChannelPrice {
        fun at(price: Long): NetMargin.Breakdown? =
            feesCents(platform, price, ratesBp)?.let { NetMargin.compute(price, costCents, it, packagingCents, params = params) }
        if (at(priceCents) == null) return ChannelPrice(platform, priceCents, null, null, null)
        // Frais et cotisations arrondis au centime : le seuil doit tenir aussi aux prix juste au-dessus.
        fun lowest(ok: (NetMargin.Breakdown) -> Boolean): Long? =
            (1..MAX_PRICE_CENTS).firstOrNull { p -> (0..ROUNDING_CENTS).all { ok(at(p + it)!!) } }
        val floor = if (params.floorBp <= 0) null else lowest { it.netCents * 10_000 >= params.floorBp.toLong() * it.revenueCents }
        val target = if (params.targetBp <= 0) null else lowest { it.netCents * 10_000 > params.targetBp.toLong() * it.revenueCents }
        return ChannelPrice(platform, priceCents, at(priceCents), floor, target)
    }

    /** Recherche bornée à 1 000 € : au-delà, le seuil est considéré hors d'atteinte. */
    private const val MAX_PRICE_CENTS = 100_000L
    private const val ROUNDING_CENTS = 12L
}

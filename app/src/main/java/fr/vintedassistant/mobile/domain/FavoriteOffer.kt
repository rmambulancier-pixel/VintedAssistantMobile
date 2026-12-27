package fr.vintedassistant.mobile.domain

/** Offre préparée pour une personne qui a mis un article en favori. L'envoi est toujours fait par l'utilisateur. */
data class FavoriteOffer(
    val id: Long,
    val articleId: Long,
    /** Pseudo lu dans la notification ; vide s'il n'y figure pas. */
    val buyer: String,
    val platform: String,
    val favoritedAt: Long,
    val status: Status,
    val listedCents: Long,
    /** Montant à proposer ; 0 pour une offre bloquée. */
    val amountCents: Long,
    /** Montant le plus bas autorisé ; null s'il n'existe pas (coût inconnu, charges trop fortes). */
    val floorCents: Long?,
    /** Le montant voulu était sous le plancher : il y a été ramené. */
    val capped: Boolean,
    val reason: String,
    /** Moment choisi par le cadencement ; null hors file. */
    val plannedAt: Long?,
    val sentAt: Long?,
) {
    enum class Status(val label: String) {
        PENDING("À envoyer"), BLOCKED_MARGIN("Bloquée, marge insuffisante"), SENT_MANUAL("Envoyée"), SKIPPED("Écartée")
    }
}

/**
 * Garde-fou de marge : prix d'offre le plus bas qui laisse le bénéfice net voulu, toutes charges comprises, avec le même
 * calcul que le reste d'Étal ([NetMargin], cotisations et impôt inclus).
 */
object OfferGuard {
    /** [minNetBp] : bénéfice net minimum en points de base du prix ; 0 : l'offre ne doit simplement pas perdre d'argent. */
    data class Costs(
        val purchaseCents: Long, val packagingCents: Long, val shippingCents: Long, val feeBp: Int,
        val minNetBp: Int, val params: NetMargin.Params = NetMargin.Params(),
    )

    data class Result(val amountCents: Long, val floorCents: Long?, val capped: Boolean, val blocked: String?)

    private const val STEP = 50L

    /** Frais arrondis au centime supérieur : l'estimation ne doit pas flatter la marge. */
    private fun feeCents(price: Long, bp: Int) = (price * bp + 9_999) / 10_000

    fun net(priceCents: Long, c: Costs): NetMargin.Breakdown =
        NetMargin.compute(priceCents, c.purchaseCents, feeCents(priceCents, c.feeBp), c.packagingCents, c.shippingCents, c.params)

    fun allowed(priceCents: Long, c: Costs): Boolean =
        priceCents > 0 && net(priceCents, c).netCents.let { it >= 0 && it * 10_000 >= c.minNetBp.toLong() * priceCents }

    /** Plus petit prix, au centime, qui respecte le minimum ; null si aucun prix ne le peut. */
    fun floor(c: Costs): Long? {
        val share = 10_000L - c.feeBp - c.params.effectiveContributionBp - c.params.effectiveTaxBp - c.minNetBp
        if (share <= 0) return null
        val fixed = c.purchaseCents + c.packagingCents + c.shippingCents
        // Les arrondis (cotisations, impôt, frais) décalent le résultat exact de quelques centimes au plus.
        var price = (fixed * 10_000 / share - 1 - 30_000 / share).coerceAtLeast(1)
        while (!allowed(price, c)) price++
        return price
    }

    /**
     * Offre à proposer : [wantedCents], ramenée au plancher si elle est dessous. Bloquée quand le coût est inconnu,
     * qu'aucun prix ne tient la marge, ou que le plancher ne laisse aucune remise sur le prix affiché.
     */
    fun decide(listedCents: Long, wantedCents: Long, manualFloorCents: Long?, c: Costs): Result {
        if (c.purchaseCents <= 0) return Result(0, null, false, "coût d'achat inconnu, marge incalculable")
        val net = floor(c) ?: return Result(0, null, false, "aucun prix ne laisse ce bénéfice net")
        val floor = maxOf(net, manualFloorCents ?: 0)
        if (wantedCents >= listedCents) return Result(0, floor, false, "aucune remise réglée")
        var amount = wantedCents.coerceAtLeast(1)
        if (amount < floor || !allowed(amount, c)) {
            amount = (floor + STEP - 1) / STEP * STEP
            while (!allowed(amount, c)) amount += STEP
        }
        if (amount >= listedCents) return Result(0, floor, false, "le plancher de ${Money.formatEuros(floor)} ne permet aucune remise")
        return Result(amount, floor, amount > wantedCents, null)
    }

    /** Remise en pourcentage, arrondie à 0,50 € inférieur. */
    fun wanted(listedCents: Long, percent: Int): Long =
        if (percent <= 0) listedCents else (listedCents * (100 - percent.coerceAtMost(90)) / 100).let { (it - it % STEP).coerceAtLeast(1) }
}

/** Réglages et charges du moment, pour évaluer l'offre de n'importe quelle fiche. */
data class OfferTerms(
    val params: NetMargin.Params, val discountPercent: Int, val feeBp: Int,
    /** Envoi à la charge du vendeur hors Vinted ; sur Vinted, l'acheteur paie le port. */
    val shippingCents: Long, val packagingCents: Long, val packedWeightGrams: Int = 0,
) {
    fun shippingOn(platform: String): Long = if (SalePlatform.of(platform) == SalePlatform.VINTED) 0 else shippingCents

    fun costs(a: Article, platform: String = SalePlatform.VINTED.label) =
        OfferGuard.Costs(a.costCents, packagingCents, shippingOn(platform), feeBp, a.minNetBp ?: params.floorBp, params)

    fun evaluate(a: Article, listedCents: Long = a.priceCents, wantedCents: Long = OfferGuard.wanted(listedCents, discountPercent), platform: String = SalePlatform.VINTED.label): OfferGuard.Result =
        if (a.minNetBp == null && params.floorBp <= 0) OfferGuard.Result(0, null, false, "bénéfice net plancher non réglé (Réglages › Argent)")
        else OfferGuard.decide(listedCents, wantedCents, a.floorPriceCents, costs(a, platform))
}

/** Lecture et déduplication des favoris annoncés par les notifications. */
object Favorites {
    /** Un même couple acheteur et article n'ouvre pas deux offres dans cette durée. */
    const val DEDUP_DAYS = 14

    private val NAME = Regex("[A-Za-z0-9][A-Za-z0-9._-]{1,39}")
    private val ACTION = Regex("^\"?([A-Za-z0-9][A-Za-z0-9._-]{1,39})\"?\\s+(?:a |aime |vient )", RegexOption.IGNORE_CASE)
    private val NOT_NAMES = setOf("vinted", "leboncoin", "opla", "depop", "favori", "favoris", "quelqu", "membre", "ton", "votre", "un", "une", "nouveau", "on", "il", "elle", "qui")

    private fun name(s: String): String? = s.takeIf { NAME.matches(it) && it.lowercase() !in NOT_NAMES && !it.all(Char::isDigit) }

    /** Pseudo de l'acheteur : début du texte (« lea a ajouté … »), sinon titre d'un seul mot. Vide au moindre doute. */
    fun buyer(title: String, text: String): String =
        listOf(text, title).firstNotNullOfOrNull { ACTION.find(it.trim())?.groupValues?.get(1)?.let(::name) } ?: name(title.trim()).orEmpty()

    /**
     * Fiche en ligne concernée par un favori. [recorded] est la fiche reconnue à la réception : gardée si elle est en ligne.
     * Sinon, une fiche en ligne reconnue au moins aussi bien (même titre, autre exemplaire), jamais un titre plus court.
     */
    fun onlineArticle(text: String, recorded: Article?, articles: List<Article>): Article? {
        if (recorded?.status == ArticleStatus.ONLINE) return recorded
        val least = recorded?.let { VintedNotificationClassifier.matchScored(text, listOf(it)).firstOrNull()?.second ?: Int.MAX_VALUE } ?: 0
        return VintedNotificationClassifier.matchScored(text, articles.filter { it.status == ArticleStatus.ONLINE }).firstOrNull { it.second >= least }?.first
    }

    fun key(buyer: String, articleId: Long) = "${buyer.trim().lowercase()}|$articleId"

    /** Vrai si une offre, quel que soit son état, existe déjà pour ce couple autour de [at]. */
    fun isDuplicate(existing: List<FavoriteOffer>, buyer: String, articleId: Long, at: Long): Boolean =
        existing.any { key(it.buyer, it.articleId) == key(buyer, articleId) && kotlin.math.abs(at - it.favoritedAt) <= DEDUP_DAYS * DAY_MS }
}

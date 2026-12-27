package fr.vintedassistant.mobile.domain

/**
 * Automatismes eBay, tous facultatifs et désactivés tant que l'utilisateur ne les active pas : offres aux acheteurs
 * intéressés, relance des annonces qui stagnent (baisse, remise en ligne : voir [EbayBoost]), publication des fiches
 * complètes. Rien que des fonctions officielles d'eBay (Negotiation API, Inventory API). Ici, les décisions sans
 * réseau, testées à part.
 */
object EbayAutopilot {
    /** Une offre par annonce au plus une fois par semaine (l'offre eBay dure 2 jours en France). */
    const val OFFER_EVERY_DAYS = 7

    /** Identifiant d'annonce eBay tiré du lien (« …/itm/123456789012 » ou « …/itm/titre/123456789012 »). */
    fun listingIdOf(url: String): String? = Regex("""/itm/(?:[^/?#]+/)?(\d{9,})""").find(url)?.groupValues?.get(1)

    data class OfferPlan(val listingId: String, val sku: String, val articleId: Long, val title: String, val priceCents: Long, val offerCents: Long, val costCents: Long = 0)

    /**
     * Un prix baissé sans validation doit garder la marge plancher réglée sur le téléphone, cotisations, emballage et envoi
     * offert compris ([costCents] : achat et envoi). Plancher non réglé : rien ne baisse sans validation.
     */
    fun keepsMargin(priceCents: Long, costCents: Long, packagingCents: Long, params: NetMargin.Params): Boolean {
        if (params.floorBp <= 0 || priceCents <= 0 || costCents <= 0) return false
        val net = NetMargin.compute(priceCents, costCents, 0, packagingCents, 0, params).netCents
        return net * 10_000 >= params.floorBp * priceCents
    }

    /**
     * Réglage manquant qui met en pause les baisses et les offres automatiques de toutes les annonces, ou null. Les remises
     * en ligne, les publications et ce que l'utilisateur valide à la main n'en dépendent pas.
     */
    fun paused(shipping: EbayShipping, params: NetMargin.Params): String? = when {
        shipping.paidCents == null -> "le coût moyen d'une étiquette eBay n'est pas renseigné. " +
            (if (shipping.chargedCents > 0) "Les ${Money.formatEuros(shipping.chargedCents)} facturés à l'acheteur sont une recette, pas ce que tu paies" else "Aucun port n'est facturé ni compté dans le prix") +
            " : sans ce coût, ton bénéfice net ne peut pas être vérifié."
        params.floorBp <= 0 -> "aucun bénéfice net plancher n'est réglé (Réglages › Argent)."
        else -> null
    }

    /**
     * Pourquoi un prix ne peut pas baisser seul, ou null si la marge plancher tient. [costCents] comprend l'envoi quand la
     * livraison est offerte ; l'étiquette et le port facturé sont comptés à part ([EbayShipping]).
     */
    fun marginProblem(priceCents: Long, costCents: Long, packagingCents: Long, shipping: EbayShipping, params: NetMargin.Params): String? {
        val purchase = costCents - shipping.offeredCents
        return when {
            params.floorBp <= 0 -> "marge plancher non réglée"
            purchase <= 0 || priceCents <= 0 -> "coût d'achat inconnu"
            else -> {
                val net = shipping.net(priceCents, purchase, packagingCents, params) ?: return "coût de l'étiquette eBay à renseigner"
                "sous ta marge plancher".takeIf { net.netCents * 10_000 < params.floorBp * net.revenueCents }
            }
        }
    }

    /**
     * Offres à envoyer : annonces signalées par eBay comme ayant des acheteurs intéressés (favoris, panier
     * abandonné), connues d'Étal, sans offre depuis [OFFER_EVERY_DAYS] jours. Prix de l'offre : la baisse habituelle
     * (environ 10 %), jamais sous le plancher ni sous le coût le plus élevé du groupe plus 1 €, et au moins 5 % sous le
     * prix affiché (minimum exigé par eBay).
     */
    fun offers(eligible: List<String>, articles: List<Article>, rows: List<PlatformListing>, lastOffer: (String) -> Long, now: Long): List<OfferPlan> {
        val byId = articles.associateBy { it.id }
        val live = rows.filter { it.live && SalePlatform.of(it.platform) == SalePlatform.EBAY }
        return eligible.distinct().mapNotNull { lid ->
            val group = live.filter { listingIdOf(it.url) == lid }
            if (group.isEmpty() || now - lastOffer(lid) < OFFER_EVERY_DAYS * DAY_MS) return@mapNotNull null
            val pieces = group.mapNotNull { byId[it.articleId] }.filter { it.status != ArticleStatus.SOLD }
            if (pieces.isEmpty()) return@mapNotNull null
            val price = group.firstNotNullOfOrNull { it.priceCents } ?: pieces.first().priceCents
            val offer = StaleListings.suggest(price, pieces.maxOf { it.costCents }, pieces.mapNotNull { it.floorPriceCents }.maxOrNull())
                ?: return@mapNotNull null
            if (offer * 100 > price * 95) return@mapNotNull null
            OfferPlan(lid, group.first().sku, pieces.first().id, pieces.first().title, price, offer, pieces.maxOf { it.costCents })
        }
    }

    /** Message joint à l'offre (texte simple, sans HTML, 2 000 caractères au plus). */
    fun message(offerCents: Long): String =
        "Bonjour, ce bijou vous intéresse : je vous le propose à ${Money.formatEuros(offerCents)} pendant 2 jours. " +
            "Envoi soigné sous pochette à bulles."

    /** Annonces eBay qui stagnent et peuvent baisser (même règle que la carte de l'Accueil). */
    fun drops(articles: List<Article>, rows: List<PlatformListing>, now: Long, since: (PlatformListing) -> Long): List<StaleListings.Item> =
        StaleListings.find(articles, rows.filter { SalePlatform.of(it.platform) == SalePlatform.EBAY }, now, since = since)
            .filter { it.suggestedCents != null }

    /** Compte rendu d'un passage, en phrases courtes ; vide si rien ne s'est passé. */
    data class Report(
        val offers: Int = 0,
        val offerBuyers: Int = 0,
        val drops: List<String> = emptyList(),
        val published: Int = 0,
        val added: Int = 0,
        val toComplete: Int = 0,
        val errors: List<String> = emptyList(),
        val limitReached: Boolean = false,
        val relisted: List<String> = emptyList(),
        val restored: Int = 0,
        val pendingLeft: Int = 0,
        /** Ce que le passage automatique a laissé à valider, et pourquoi. */
        val held: List<String> = emptyList(),
    ) {
        val isEmpty: Boolean get() = offers == 0 && drops.isEmpty() && published == 0 && added == 0 && toComplete == 0 &&
            errors.isEmpty() && relisted.isEmpty() && restored == 0 && held.isEmpty()

        fun lines(): List<String> = buildList {
            if (offers > 0) add("$offers offre(s) envoyée(s)" + (if (offerBuyers > 0) " à $offerBuyers acheteur(s) intéressé(s)" else "") + ".")
            if (relisted.isNotEmpty()) add("${relisted.size} annonce(s) remise(s) en ligne : " + relisted.joinToString(" ; ") + ".")
            if (restored > 0) add("$restored annonce(s) en attente republiée(s).")
            if (pendingLeft > 0) add("$pendingLeft annonce(s) toujours en attente de remise en ligne (Republier › eBay).")
            if (drops.isNotEmpty()) add("${drops.size} prix baissé(s) : " + drops.joinToString(" ; ") + ".")
            if (published > 0) add("$published annonce(s) publiée(s).")
            if (added > 0) add("$added pièce(s) ajoutée(s) à des annonces existantes.")
            if (toComplete > 0) add("$toComplete fiche(s) à compléter avant publication (Stock › Tout sur eBay).")
            if (limitReached) add("Limite de vente eBay atteinte : la suite attend.")
            if (held.isNotEmpty()) add("À valider dans Republier › eBay : " + held.joinToString(" ; ") + ".")
            errors.take(3).forEach { add(it) }
        }
    }
}

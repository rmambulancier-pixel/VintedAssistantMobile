package fr.vintedassistant.mobile.domain

/**
 * Annonce Depop. Depop n'a pas de champ titre : la première ligne de la description en tient lieu, d'où un titre
 * court proposé en tête. Description : celle de Vinted, au plus [MAX_HASHTAGS] hashtags (au-delà, Depop les refuse),
 * coupée à [DESCRIPTION_MAX] caractères. Prix : celui de la fiche ; l'envoi est payé par l'acheteur.
 */
object DepopAd {
    const val TITLE_MAX = 60
    const val DESCRIPTION_MAX = 1000
    const val MAX_HASHTAGS = 5
    private val HASHTAG = Regex("""#[\p{L}\p{N}_]+""")

    fun title(article: Article): String = PlatformFormats.fit(article.title, TITLE_MAX)

    /** Description Vinted ramenée aux règles de Depop : hashtags au-delà du cinquième retirés, longueur bornée. */
    fun description(vintedText: String): String {
        var kept = 0
        val text = HASHTAG.replace(vintedText) { m -> if (++kept <= MAX_HASHTAGS) m.value else "" }
            .lines().joinToString("\n") { it.replace(Regex(" {2,}"), " ").trimEnd() }
            .replace(Regex("\n{3,}"), "\n\n").trim()
        if (text.length <= DESCRIPTION_MAX) return text
        return text.take(DESCRIPTION_MAX).substringBeforeLast(' ').trimEnd()
    }
}

/**
 * Frais d'une vente Depop payée par PayPal, à la charge du vendeur : commission Depop de 10 % et frais PayPal
 * d'environ 2,9 % plus 0,35 €, calculés sur le total payé par l'acheteur (prix et envoi). C'est une estimation
 * proposée à l'enregistrement de la vente ; le montant réel se corrige dans la vente.
 */
object DepopFees {
    /** Taux en points de base : 1000 = 10 %. */
    const val DEPOP_BP = 1000
    const val PAYPAL_BP = 290
    const val PAYPAL_FIXED_CENTS = 35L

    fun depopCents(totalCents: Long): Long = Finance.contributionsCents(totalCents, DEPOP_BP)

    fun paypalCents(totalCents: Long): Long =
        if (totalCents <= 0) 0 else Finance.contributionsCents(totalCents, PAYPAL_BP) + PAYPAL_FIXED_CENTS

    /** Frais estimés pour un prix [priceCents] et un envoi payé par l'acheteur [shippingCents]. */
    fun estimateCents(priceCents: Long, shippingCents: Long = 0): Long {
        val total = (priceCents + shippingCents).coerceAtLeast(0)
        return depopCents(total) + paypalCents(total)
    }

    /** Ce qui revient au vendeur : prix et envoi payés, moins les frais. */
    fun netCents(priceCents: Long, shippingCents: Long = 0): Long = priceCents + shippingCents - estimateCents(priceCents, shippingCents)

    const val HINT = "Depop : 10 % de commission et PayPal environ 2,9 % + 0,35 €, sur le prix et l'envoi payé par l'acheteur. " +
        "Frais proposés sur le prix seul : ajoute ceux de l'envoi si tu le connais."
}

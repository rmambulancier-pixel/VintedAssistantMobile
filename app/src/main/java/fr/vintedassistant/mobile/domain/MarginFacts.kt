package fr.vintedassistant.mobile.domain

/**
 * Ce qui manque pour affirmer une marge : un pourcentage n'est jamais présenté comme acquis tant qu'une charge est
 * inconnue. Avant la vente, le calcul reste une estimation ; après, il l'est encore si une charge n'a pas été notée.
 */
object MarginFacts {
    const val COST = "coût d'achat"

    /** Avant la vente : les frais réels ne sont connus qu'une fois la vente faite. */
    fun forecast(costCents: Long, packedWeightGrams: Int): List<String> = listOfNotNull(
        COST.takeIf { costCents <= 0 }, "poids emballé".takeIf { packedWeightGrams <= 0 }, "frais réels",
    )

    /**
     * Première vente avec un emballage payé. Avant elle, les pochettes étaient offertes : 0 € est leur coût réel (même
     * règle que [Supplies.stocks] et l'audit de marge). Null : aucun emballage n'a jamais été noté, on ne peut rien conclure.
     */
    fun paidPackagingFrom(sales: List<Sale>): Long? = sales.filter { it.counted && it.packagingCents > 0 }.minOfOrNull { it.soldAt }

    /** Vente enregistrée ; [paidFrom] : voir [paidPackagingFrom]. L'envoi payé par le vendeur sur eBay est noté dans ses frais ; Depop prend une commission. */
    fun ofSale(s: Sale, paidFrom: Long? = null): List<String> {
        val platform = SalePlatform.of(s.platform)
        return listOfNotNull(
            COST.takeIf { s.costCents <= 0 },
            "emballage (0 € noté)".takeIf { s.packagingCents <= 0 && platform != SalePlatform.DIRECT && (paidFrom == null || s.soldAt >= paidFrom) },
            "étiquette eBay".takeIf { platform == SalePlatform.EBAY && s.feesCents <= 0 },
            "frais réels".takeIf { platform == SalePlatform.DEPOP && s.feesCents <= 0 },
        )
    }

    /**
     * Ce qui manque sur plusieurs ventes, en une ligne : « 3 ventes sur 20 (emballage 2, étiquette eBay 1) ». Une vente peut
     * manquer de plusieurs charges. [all] : toutes les ventes, pour dater le premier emballage payé.
     */
    fun gaps(sales: List<Sale>, all: List<Sale> = sales): List<String> {
        val from = paidPackagingFrom(all)
        val counted = sales.filter { it.counted }
        val missing = counted.map { ofSale(it, from) }.filter { it.isNotEmpty() }
        if (missing.isEmpty()) return emptyList()
        val why = missing.flatten().groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.joinToString(", ") { "${it.key} ${it.value}" }
        return listOf("${missing.size} vente(s) sur ${counted.size} ($why)")
    }

    /** Pourcentage à afficher : absent sans coût d'achat, « estimé » s'il manque autre chose. */
    fun percent(b: NetMargin.Breakdown, missing: List<String>): String? =
        if (COST in missing) null else b.percentText?.let { if (missing.isEmpty()) it else "$it estimé" }
}

/**
 * Port sur eBay : ce que l'acheteur paie et ce que coûte l'étiquette sont deux montants. [offeredCents] : envoi inclus
 * dans le prix (livraison offerte), 0 si le port est facturé. [labelCents] : coût moyen d'une étiquette, 0 si inconnu.
 */
data class EbayShipping(val offeredCents: Long, val chargedCents: Long, val labelCents: Long) {
    /** Port encaissé en plus du prix : du chiffre d'affaires, donc soumis aux cotisations. */
    val incomeCents: Long get() = if (offeredCents > 0) 0 else chargedCents

    /** Étiquette payée par le vendeur ; null si elle n'est pas renseignée. */
    val paidCents: Long? get() = labelCents.takeIf { it > 0 } ?: offeredCents.takeIf { it > 0 }

    fun net(priceCents: Long, purchaseCents: Long, packagingCents: Long, params: NetMargin.Params): NetMargin.Breakdown? =
        paidCents?.let { NetMargin.compute(priceCents + incomeCents, purchaseCents, 0, packagingCents, it, params) }
}

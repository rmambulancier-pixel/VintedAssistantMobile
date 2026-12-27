package fr.vintedassistant.mobile.domain

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Bénéfice net en pourcentage du chiffre d'affaires, toutes charges comprises (Coffre#25) : coût d'achat, frais de
 * plateforme et de paiement, envoi non refacturé, emballage, cotisations sociales (micro-entreprise, vente de
 * marchandises) et impôt éventuel. Plancher et cible sont des réglages du téléphone (jamais dans le dépôt) : vert
 * au-dessus de la cible, orange du plancher à la cible inclus, rouge sous le plancher ; non réglés, aucune couleur
 * ni alerte. Calcul pur, sans Android : l'affichage et la notification s'appuient dessus.
 */
object NetMargin {
    /** Cotisations vente de marchandises, taux prudent : 12,4 % du chiffre d'affaires. */
    const val NORMAL_RATE_BP = 1240
    /** Cotisations avec l'ACRE, première année (création après le 1er juillet 2026) : 9,3 %. */
    const val ACRE_RATE_BP = 930
    /** Abattement forfaitaire micro-fiscal des ventes : 71 %. */
    const val SALES_ABATEMENT_BP = 7100

    /**
     * Paramètres modifiables. [taxRateBp] : impôt appliqué au chiffre d'affaires (0 par défaut : aucun versement
     * libératoire). [acre] : taux ACRE au lieu du taux normal, sauf si [contributionRateBp] est donné.
     */
    data class Params(
        val acre: Boolean = false,
        val contributionRateBp: Int? = null,
        val taxRateBp: Int = 0,
        /** Seuils en points de base, saisis sur le téléphone ; 0 : non réglés. */
        val floorBp: Int = 0,
        val targetBp: Int = 0,
        val abatementBp: Int = SALES_ABATEMENT_BP,
        /** Chiffre d'affaires annuel approximatif sans impôt, estimation saisie sur le téléphone ; 0 : non renseigné. */
        val taxFreeRevenueEstimateCents: Long = 0,
    ) {
        val effectiveContributionBp: Int get() = (contributionRateBp ?: if (acre) ACRE_RATE_BP else NORMAL_RATE_BP).coerceIn(0, Finance.MAX_RATE_BP)
        val effectiveTaxBp: Int get() = taxRateBp.coerceIn(0, Finance.MAX_RATE_BP)
    }

    enum class Level(val label: String) {
        GREEN("vert"), ORANGE("orange"), RED("rouge"),
        /** Chiffre d'affaires nul : pas de pourcentage. */
        NONE("sans objet"),
    }

    /** Détail du calcul, en centimes. */
    data class Breakdown(
        val revenueCents: Long,
        val costCents: Long,
        val feesCents: Long,
        val shippingCents: Long,
        val packagingCents: Long,
        val contributionsCents: Long,
        val taxCents: Long,
        val floorBp: Int,
        val targetBp: Int,
    ) {
        val chargesCents: Long get() = costCents + feesCents + shippingCents + packagingCents + contributionsCents + taxCents
        val netCents: Long get() = revenueCents - chargesCents

        /** Pourcentage en points de base (6270 = 62,70 %), arrondi au plus proche ; null sans chiffre d'affaires. */
        val percentBp: Int? get() = if (revenueCents <= 0) null else BigDecimal.valueOf(netCents).multiply(BigDecimal.valueOf(10_000))
            .divide(BigDecimal.valueOf(revenueCents), 0, RoundingMode.HALF_UP).toInt()

        /** Pourcentage affiché, arrondi une seule fois sur les montants exacts : 25,647 % donne « 25,6 % ». */
        val percentText: String? get() = if (revenueCents <= 0) null else tenthsText(
            BigDecimal.valueOf(netCents).multiply(BigDecimal.valueOf(1_000)).divide(BigDecimal.valueOf(revenueCents), 0, RoundingMode.HALF_UP).toLong(),
        )

        /** Seuils comparés sur les montants exacts, sans arrondi : 59,99 % reste rouge. */
        val level: Level get() = when {
            revenueCents <= 0 -> Level.NONE
            floorBp <= 0 && targetBp <= 0 -> Level.NONE
            netCents * 10_000 < floorBp.toLong() * revenueCents -> Level.RED
            netCents * 10_000 > targetBp.toLong() * revenueCents -> Level.GREEN
            else -> Level.ORANGE
        }

        /** Lignes du détail, à afficher sous le pourcentage. */
        fun lines(): List<String> = buildList {
            add("Chiffre d'affaires : ${Money.formatEuros(revenueCents)}")
            add("Coût d'achat : −${Money.formatEuros(costCents)}")
            add("Frais plateforme et paiement : −${Money.formatEuros(feesCents)}")
            if (shippingCents > 0) add("Envoi non refacturé : −${Money.formatEuros(shippingCents)}")
            add("Emballage : −${Money.formatEuros(packagingCents)}")
            add("Cotisations sociales : −${Money.formatEuros(contributionsCents)}")
            add("Impôt : −${Money.formatEuros(taxCents)}")
            add("Bénéfice net : ${Money.formatEuros(netCents)}" + (percentText?.let { " ($it)" } ?: ""))
        }
    }

    fun compute(
        revenueCents: Long, costCents: Long, feesCents: Long, packagingCents: Long = 0, shippingCents: Long = 0,
        params: Params = Params(),
    ): Breakdown = Breakdown(
        revenueCents = revenueCents,
        costCents = costCents,
        feesCents = feesCents,
        shippingCents = shippingCents,
        packagingCents = packagingCents,
        contributionsCents = Finance.contributionsCents(revenueCents, params.effectiveContributionBp),
        // Même arrondi que Finance.netCents (un seul taux) : l'accueil, Ventes et l'audit tombent au même centime.
        taxCents = Finance.contributionsCents(revenueCents, params.effectiveContributionBp + params.effectiveTaxBp) -
            Finance.contributionsCents(revenueCents, params.effectiveContributionBp),
        floorBp = params.floorBp,
        targetBp = params.targetBp,
    )

    /** Une vente : son prix, son coût et ses frais copiés à la vente ; [shippingCents] : envoi payé et non refacturé. */
    fun ofSale(sale: Sale, params: Params = Params(), shippingCents: Long = 0): Breakdown =
        compute(sale.salePriceCents, sale.costCents, sale.feesCents, sale.packagingCents, shippingCents, params)

    /** Synthèse d'une période : ventes annulées exclues, montants additionnés avant le pourcentage. */
    fun ofPeriod(sales: List<Sale>, params: Params = Params()): Breakdown {
        val list = sales.filter { it.counted }.map { ofSale(it, params) }
        return Breakdown(
            list.sumOf { it.revenueCents }, list.sumOf { it.costCents }, list.sumOf { it.feesCents }, list.sumOf { it.shippingCents },
            list.sumOf { it.packagingCents }, list.sumOf { it.contributionsCents }, list.sumOf { it.taxCents }, params.floorBp, params.targetBp,
        )
    }

    /** « 62,7 % » : une décimale, virgule française. */
    fun formatPercent(bp: Int): String =
        tenthsText(BigDecimal.valueOf(bp.toLong()).divide(BigDecimal.TEN, 0, RoundingMode.HALF_UP).toLong())

    /** « 62,7 % » de deux montants, arrondi une seule fois ; null sans chiffre d'affaires. */
    fun percentOf(netCents: Long, revenueCents: Long): String? = Breakdown(revenueCents, revenueCents - netCents, 0, 0, 0, 0, 0, 0, 0).percentText

    private fun tenthsText(tenths: Long): String {
        val sign = if (tenths < 0) "-" else ""
        val abs = kotlin.math.abs(tenths)
        return "$sign${abs / 10},${abs % 10} %"
    }

    /** Repère de l'impôt, affiché comme une estimation paramétrable. */
    fun taxNote(params: Params): String =
        "Impôt : ${Finance.formatRate(params.effectiveTaxBp)} du chiffre d'affaires (aucun versement libératoire par défaut). " +
            "Abattement micro-fiscal ventes : ${Finance.formatRate(params.abatementBp)}." +
            (if (params.taxFreeRevenueEstimateCents > 0) " Estimation sans impôt jusqu'à environ ${Money.formatEuros(params.taxFreeRevenueEstimateCents)} " +
                "de chiffre d'affaires annuel : estimation à vérifier, pas une garantie." else "")

    /** Alerte à envoyer : titre et texte explicites (pourcentage, seuil franchi, article). */
    data class Alert(val key: String, val level: Level, val title: String, val text: String)

    /**
     * Anti-doublon : [lastNotified] est le dernier niveau notifié pour [key] (une vente, un article, une annonce).
     * Orange ou rouge : alerte si le niveau diffère du dernier notifié, donc toujours la première fois.
     * Vert : pas d'alerte, et le souvenir est effacé pour qu'une nouvelle dégradation alerte de nouveau.
     * Renvoie l'alerte éventuelle et le niveau à retenir.
     */
    fun decide(key: String, subject: String, b: Breakdown, lastNotified: Level?, estimated: Boolean = false): Pair<Alert?, Level?> {
        val level = b.level
        if (level != Level.ORANGE && level != Level.RED) return null to null
        if (level == lastNotified) return null to lastNotified
        val pct = b.percentText ?: "?"
        val name = if (estimated) "Bénéfice net estimé" else "Bénéfice net"
        val title = if (level == Level.RED) "$name sous le plancher : $pct" else "$name sous la cible : $pct"
        val threshold = if (level == Level.RED) "plancher de ${formatPercent(b.floorBp)} franchi"
            else "entre ${formatPercent(b.floorBp)} et ${formatPercent(b.targetBp)}, sous la cible"
        val text = "${subject.take(60)} : ${name.replaceFirstChar(Char::lowercase)} $pct du prix, ${if (estimated) "charges connues déduites" else "toutes charges comprises"} ($threshold). " +
            "Bénéfice ${Money.formatEuros(b.netCents)} sur ${Money.formatEuros(b.revenueCents)}."
        return Alert(key, level, title, text) to level
    }
}

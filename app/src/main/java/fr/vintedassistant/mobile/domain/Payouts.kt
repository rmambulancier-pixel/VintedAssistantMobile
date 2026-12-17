package fr.vintedassistant.mobile.domain

/**
 * Suivi des virements des plateformes, vente par vente (1.61.0).
 *
 * Honnêteté du modèle : Étal ne connaît ni les délais de libération des plateformes ni
 * l'appariement réel entre un virement bancaire et les ventes qu'il couvre. Les dates
 * (livraison, libération des fonds, virement reçu) sont donc celles que Mickael constate
 * et saisit, ou qu'il marque d'un geste. Aucune date n'est prédite.
 * Le rapprochement avec les virements lus chez MoneyPilot reste global par plateforme ;
 * la proposition FIFO ci-dessous est une suggestion d'appariement, à confirmer, jamais
 * présentée comme un fait.
 */
object Payouts {

    enum class Status(val label: String) {
        WAITING("En attente"),
        RELEASED("Fonds libérés"),
        PAID("Viré reçu"),
    }

    /** Montant net attendu d'une vente : prix moins frais de plateforme. */
    fun netExpectedCents(sale: Sale): Long = sale.salePriceCents - sale.feesCents

    /** Statut de paiement dérivé des dates constatées. Null pour une vente non comptée (annulée, remboursée). */
    fun status(sale: Sale): Status? = when {
        !sale.counted -> null
        sale.payoutReceivedAt != null -> Status.PAID
        sale.fundsReleasedAt != null -> Status.RELEASED
        else -> Status.WAITING
    }

    /** Ventes concernées par le suivi : comptées, sur une plateforme qui encaisse puis vire. */
    fun tracked(sales: List<Sale>): List<Sale> = sales.filter {
        it.counted && SalePlatform.of(it.platform) in ONLINE_PLATFORMS
    }

    private val ONLINE_PLATFORMS = setOf(
        SalePlatform.VINTED, SalePlatform.EBAY, SalePlatform.LEBONCOIN, SalePlatform.OPLA, SalePlatform.DEPOP,
    )

    /**
     * Sens des étapes quand la plateforme ne vire pas elle-même (1.62.0). Depop paie sur PayPal :
     * « Fonds libérés » quand l'argent est disponible sur PayPal, « Viré reçu » quand il est
     * transféré de PayPal sur le compte. Null pour les plateformes qui virent elles-mêmes.
     */
    fun stepsNote(platform: String): String? = when (SalePlatform.of(platform)) {
        SalePlatform.DEPOP -> "Depop paie sur PayPal : « Fonds libérés » quand l'argent est disponible sur PayPal, " +
            "« Viré reçu » quand tu l'as transféré de PayPal sur ton compte. Les virements lus en banque " +
            "apparaissent au nom de PayPal, pas de Depop : pas de proposition d'appariement pour Depop, coche vente par vente."
        else -> null
    }

    /**
     * Jours d'attente d'une vente non virée : depuis la livraison constatée, sinon depuis
     * la vente si sa date est connue. Null si aucune base honnête (date inconnue, déjà virée).
     */
    fun waitingDays(sale: Sale, now: Long): Long? {
        if (status(sale) == null || status(sale) == Status.PAID) return null
        val from = sale.deliveredAt ?: sale.soldAt.takeIf { sale.dateKnown } ?: return null
        return ((now - from) / DAY_MS).coerceAtLeast(0)
    }

    data class PlatformTotals(
        val platform: String,
        /** Net des ventes marquées « viré reçu ». */
        val receivedCents: Long,
        /** Net des ventes en attente (fonds non libérés). */
        val waitingCents: Long,
        /** Net des ventes dont les fonds sont libérés mais pas encore marqués virés. */
        val releasedCents: Long,
        val waitingCount: Int,
        val releasedCount: Int,
        val paidCount: Int,
    ) {
        val pendingCents: Long get() = waitingCents + releasedCents
    }

    fun totalsByPlatform(sales: List<Sale>): List<PlatformTotals> =
        tracked(sales).groupBy { it.platform }.map { (platform, list) ->
            fun sum(s: Status) = list.filter { status(it) == s }.sumOf { netExpectedCents(it) }
            fun count(s: Status) = list.count { status(it) == s }
            PlatformTotals(
                platform = platform,
                receivedCents = sum(Status.PAID),
                waitingCents = sum(Status.WAITING),
                releasedCents = sum(Status.RELEASED),
                waitingCount = count(Status.WAITING),
                releasedCount = count(Status.RELEASED),
                paidCount = count(Status.PAID),
            )
        }.sortedBy { it.platform }

    /** Ventes non virées, plus anciennes d'abord (livraison constatée, sinon date de vente). */
    fun pending(sales: List<Sale>): List<Sale> =
        tracked(sales).filter { status(it) != Status.PAID }
            .sortedWith(compareBy({ it.deliveredAt ?: it.soldAt }, { it.id }))

    /**
     * Proposition d'appariement FIFO, à confirmer par Mickael : pour une plateforme, si le
     * total des virements bancaires lus chez MoneyPilot dépasse le net des ventes déjà
     * marquées virées, les ventes non virées les plus anciennes dont le net cumulé tient
     * dans cet excédent sont proposées comme « sans doute couvertes ». Ce n'est pas un
     * appariement prouvé : un virement peut couvrir d'autres ventes, ou de l'argent
     * dépensé sur la plateforme peut fausser le solde. Rien n'est marqué sans confirmation.
     */
    fun fifoProposal(sales: List<Sale>, platform: String, bankTransfersCents: Long): List<Sale> {
        val alreadyMarked = tracked(sales)
            .filter { it.platform == platform && status(it) == Status.PAID }
            .sumOf { netExpectedCents(it) }
        var available = bankTransfersCents - alreadyMarked
        if (available <= 0) return emptyList()
        val proposed = mutableListOf<Sale>()
        for (sale in pending(sales).filter { it.platform == platform }) {
            val net = netExpectedCents(sale)
            if (net <= 0 || net > available) continue
            proposed += sale
            available -= net
        }
        return proposed
    }
}

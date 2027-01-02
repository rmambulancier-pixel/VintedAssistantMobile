package fr.vintedassistant.mobile.domain

/**
 * Ce qu'une vente eBay rapporte vraiment : le prix de la pièce, plus le port payé par l'acheteur, moins le bordereau.
 * Chaque correction n'est faite qu'une fois (repère dans la note), pour ne jamais écraser une retouche à la main.
 */
object EbayNet {
    const val DELIVERY_MARK = "port acheteur compté"
    const val LABEL_MARK = "bordereau compté"

    data class Fix(val priceCents: Long, val feesCents: Long, val notes: String)

    /**
     * [itemCents] et [deliveryCents] viennent de la commande eBay ; [labelCents] : coût moyen d'une étiquette (Réglages),
     * à défaut [offeredCents], le port inclus dans le prix en livraison offerte. [chargedCents] : tarif du port demandé à
     * l'acheteur (Réglages), parfois noté à tort comme coût du bordereau. Null si rien à changer.
     */
    fun fix(price: Long, fees: Long, notes: String, itemCents: Long, deliveryCents: Long, labelCents: Long, offeredCents: Long, chargedCents: Long = 0): Fix? {
        var p = price
        var f = fees
        val tags = mutableListOf<String>()
        if (deliveryCents > 0 && DELIVERY_MARK !in notes) {
            if (p == itemCents) {
                p += deliveryCents
                tags += "$DELIVERY_MARK (+${Money.formatEuros(deliveryCents)})"
            } else if (p == itemCents + deliveryCents) tags += DELIVERY_MARK
        }
        // Bordereau : un frais égal au tarif du port n'est qu'une estimation, remplacée par le coût réel connu.
        val estimate = fees > 0 && labelCents > 0 && fees != labelCents &&
            (fees == offeredCents || fees == chargedCents || fees == deliveryCents)
        val missing = fees == 0L && (deliveryCents > 0 || offeredCents > 0)
        val label = labelCents.takeIf { it > 0 } ?: offeredCents
        if (LABEL_MARK !in notes && label > 0 && (estimate || missing)) {
            f = label
            tags += "$LABEL_MARK (-${Money.formatEuros(label)})"
        }
        if (p == price && f == fees && tags.isEmpty()) return null
        return Fix(p, f, (listOf(notes) + tags).filter { it.isNotBlank() }.joinToString(" • "))
    }
}

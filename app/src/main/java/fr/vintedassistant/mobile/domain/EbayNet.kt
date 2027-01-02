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
     * à défaut [offeredCents], le port inclus dans le prix en livraison offerte. Null si rien à changer.
     */
    fun fix(price: Long, fees: Long, notes: String, itemCents: Long, deliveryCents: Long, labelCents: Long, offeredCents: Long): Fix? {
        var p = price
        var f = fees
        val tags = mutableListOf<String>()
        if (deliveryCents > 0 && DELIVERY_MARK !in notes) {
            if (p == itemCents) {
                p += deliveryCents
                tags += "$DELIVERY_MARK (+${Money.formatEuros(deliveryCents)})"
            } else if (p == itemCents + deliveryCents) tags += DELIVERY_MARK
        }
        val label = labelCents.takeIf { it > 0 } ?: offeredCents
        if ((deliveryCents > 0 || offeredCents > 0) && label > 0 && LABEL_MARK !in notes) {
            if (f == 0L) {
                f = label
                tags += "$LABEL_MARK (-${Money.formatEuros(label)})"
            }
        }
        if (p == price && f == fees && tags.isEmpty()) return null
        return Fix(p, f, (listOf(notes) + tags).filter { it.isNotBlank() }.joinToString(" • "))
    }
}

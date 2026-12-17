package fr.vintedassistant.mobile.domain

/**
 * Parcours retour d'une vente : cliente mécontente (litige, renvoi) ou colis non récupéré au point relais.
 * La vente compte tant que le remboursement n'est pas fait ; elle ne s'annule qu'à la réception du retour,
 * quand la pièce est constatée et remise en stock, revendue en l'état ou passée en perte.
 */
object ReturnFlow {
    const val DISPUTE = "DISPUTE"
    const val UNCLAIMED = "UNCLAIMED"

    /** Décision à la réception du retour. */
    enum class Decision(val label: String) {
        RESTOCK("Remettre en stock"),
        RESTOCK_AS_IS("Remettre en stock en l'état, avec mention"),
        LOSS("Perte, ne pas remettre en vente"),
    }

    /** État après signalement, ou null si le signalement n'a pas de sens depuis [from]. */
    fun reported(kind: String, from: ShippingStatus): ShippingStatus? = when (kind) {
        DISPUTE -> if (from == ShippingStatus.SHIPPED || from == ShippingStatus.DELIVERED) ShippingStatus.RETURN_DISPUTE else null
        UNCLAIMED -> if (from == ShippingStatus.SHIPPED) ShippingStatus.UNCLAIMED else null
        else -> null
    }

    /** La cliente a expédié le retour. */
    fun transit(from: ShippingStatus): ShippingStatus? =
        if (from == ShippingStatus.RETURN_DISPUTE) ShippingStatus.RETURN_TRANSIT else null

    /** Litige rejeté par la plateforme : la vente est maintenue, la pièce reste chez la cliente. */
    fun disputeRejected(from: ShippingStatus): ShippingStatus? =
        if (from == ShippingStatus.RETURN_DISPUTE || from == ShippingStatus.RETURN_TRANSIT) ShippingStatus.DELIVERED else null

    /** Réception constatée : la vente s'annule et le remboursement part. */
    fun received(from: ShippingStatus): ShippingStatus? =
        if (from == ShippingStatus.RETURN_DISPUTE || from == ShippingStatus.RETURN_TRANSIT ||
            from == ShippingStatus.UNCLAIMED
        ) ShippingStatus.CANCELLED else null

    fun kindLabel(kind: String): String = when (kind) {
        DISPUTE -> "Retour cliente mécontente"
        UNCLAIMED -> "Colis non récupéré"
        else -> ""
    }
}

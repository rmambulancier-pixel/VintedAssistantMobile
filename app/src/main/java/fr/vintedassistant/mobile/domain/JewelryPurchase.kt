package fr.vintedassistant.mobile.domain

import fr.vintedassistant.mobile.data.importer.ParsedOrder

/**
 * Seuls les bijoux d'une commande fournisseur sont importés : le reste (peluche, jouet…) est un achat personnel.
 * Noms français ou anglais. Au moindre doute, le produit est écarté et nommé à l'utilisateur.
 */
object JewelryPurchase {
    private val NOT_JEWELRY = Regex(
        "\\b(plush|peluches?|toys?|jouets?|dolls?|poupees?|figurines?|key ?chains?|key ?rings?|porte[ -]?cles?|phone|telephone|coque|" +
            "stickers?|autocollants?|bags?|sacs?|wallets?|portefeuilles?|hair|cheveux|display|presentoirs?|stand|packaging|emballage|tools?|outils?|pliers?)\\b",
    )
    private val ENGLISH = Regex(
        "\\b(necklaces?|bracelets?|bangles?|earrings?|ear ?studs?|ear ?clips?|ear ?cuffs?|rings?|pendants?|anklets?|brooch(es)?|" +
            "chokers?|chains?|watch(es)?|piercings?|nose studs?|jewelry sets?|jewellery sets?|parures?|piercing)\\b",
    )

    fun isJewelry(name: String): Boolean {
        val n = StockLedger.normalize(name)
        return !NOT_JEWELRY.containsMatchIn(n) && (JewelryCategory.guess(name) != null || ENGLISH.containsMatchIn(n))
    }

    /** [order] : null quand la commande ne contient aucun bijou. [excluded] : noms des produits écartés. */
    data class Filtered(val order: ParsedOrder?, val excluded: List<String>)

    /** Les produits écartés emportent leur part du port et des frais, au prorata de la valeur (sinon des pièces). */
    fun filter(order: ParsedOrder): Filtered {
        val (kept, other) = order.lines.partition { isJewelry(it.name) }
        if (other.isEmpty()) return Filtered(order, emptyList())
        val excluded = other.map { it.name }
        if (kept.isEmpty()) return Filtered(null, excluded)
        val allValue = order.itemsTotalCents
        val keptValue = kept.sumOf { it.unitPriceCents * it.quantity }
        val (part, whole) = if (allValue > 0) keptValue to allValue
        else kept.sumOf { it.quantity }.toLong() to order.lines.sumOf { it.quantity }.toLong()
        fun share(cents: Long) = (cents * part + whole / 2) / whole
        return Filtered(
            order.copy(
                lines = kept, shippingCents = share(order.shippingCents), feesCents = share(order.feesCents), totalCents = null,
                expectedPieces = order.expectedPieces?.let { it - other.sumOf { l -> l.quantity } }?.takeIf { it > 0 },
            ),
            excluded,
        )
    }
}

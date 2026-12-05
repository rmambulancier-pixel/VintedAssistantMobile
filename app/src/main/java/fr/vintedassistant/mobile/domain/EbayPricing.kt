package fr.vintedassistant.mobile.domain

/**
 * Prix vus par l'acheteur sur eBay.fr, et livraison offerte.
 *
 * Depuis le 1er septembre 2026, un particulier vend sans commission ; l'acheteur paie des frais de protection :
 * 0,10 € par objet, plus 7 % du prix jusqu'à 20 €, 4 % de 20 à 300 €, 2 % de 300 à 4 000 €. Calcul vérifié sur les
 * prix affichés de la boutique le 5 décembre (3,50 € donne 3,84 € ; 8,50 € donne 9,19 € : centimes tronqués).
 * Un port payant échappe à ces frais ; inclus dans le prix (livraison gratuite), il les subit.
 */
object EbayPricing {
    /** Frais de protection acheteur pour un prix d'objet, en centimes (tronqués au centime). */
    fun buyerFee(itemCents: Long): Long {
        val first = minOf(itemCents, 2_000).coerceAtLeast(0) * 7
        val second = (itemCents.coerceIn(2_000, 30_000) - 2_000) * 4
        val third = (itemCents.coerceIn(30_000, 400_000) - 30_000) * 2
        return 10 + (first + second + third) / 100
    }

    /** Prix affiché à l'acheteur (objet + frais de protection), hors port. */
    fun buyerPrice(itemCents: Long): Long = itemCents + buyerFee(itemCents)

    /**
     * Prix d'objet à saisir pour que l'acheteur voie [total] : le plus grand prix dont le prix affiché ne dépasse pas
     * [total] (pile [total] presque toujours ; un centime de moins quand les frais sautent un centime).
     */
    fun itemFor(total: Long): Long {
        var y = ((total - 10) * 100 / 107).coerceAtLeast(1)
        while (y > 1 && buyerPrice(y) > total) y--
        while (buyerPrice(y + 1) <= total) y++
        return y
    }

    /** Plus petit prix en « ,90 » supérieur ou égal à [cents] (8,95 € donne 9,90 € ; 7,90 € reste 7,90 €). */
    fun tierAtOrAbove(cents: Long): Long {
        val euros = Math.floorDiv(cents - 90 + 99, 100L)
        return euros * 100 + 90
    }

    /** Une annonce eBay et son prix en livraison offerte. */
    data class Line(
        val sku: String,
        val lead: Article,
        val quantity: Int,
        /** Prix d'objet actuel (ce que tu touches, hors port). */
        val itemCents: Long,
        /** Total payé aujourd'hui par l'acheteur : prix affiché + port facturé. */
        val totalNow: Long,
        /** Total visé, port compris (palier en « ,90 »). */
        val target: Long,
        /** Prix d'objet à saisir pour ce total. */
        val newItemCents: Long,
        /** Ce qui te reste par vente une fois l'envoi payé : aujourd'hui, puis en livraison offerte. */
        val netNow: Long,
        val netAfter: Long,
        /** Prix minimal sûr : coût le plus élevé + envoi + 1 €. */
        val floorCents: Long,
    ) {
        val belowFloor: Boolean get() = newItemCents < floorCents

        /** Même annonce, total visé changé (palier voisin). */
        fun retarget(total: Long, shipCost: Long): Line {
            val item = itemFor(total)
            return copy(target = buyerPrice(item), newItemCents = item, netAfter = item - shipCost)
        }
    }

    /**
     * Livraison offerte pour chaque annonce eBay en ligne ([groups] : pièces par SKU, prix actuel) : total visé au
     * palier « ,90 » au-dessus de ce que l'acheteur paie aujourd'hui ([shipCharged] facturé en plus), prix d'objet
     * correspondant, et ce qu'il te reste une fois l'envoi ([shipCost]) payé.
     */
    fun plan(groups: List<Triple<String, List<Article>, Long>>, shipCharged: Long, shipCost: Long): List<Line> =
        groups.filter { it.second.isNotEmpty() }.map { (sku, pieces, item) ->
            val now = buyerPrice(item) + shipCharged
            val target = tierAtOrAbove(now)
            val newItem = itemFor(target)
            Line(
                sku = sku, lead = pieces.first(), quantity = pieces.size, itemCents = item, totalNow = now,
                target = buyerPrice(newItem), newItemCents = newItem,
                netNow = item + shipCharged - shipCost, netAfter = newItem - shipCost,
                floorCents = maxOf(pieces.mapNotNull { it.floorPriceCents }.maxOrNull() ?: 0L, pieces.maxOf { it.costCents } + shipCost + 100),
            )
        }

    /**
     * Prix eBay proposé pour une fiche quand la livraison est offerte : palier « ,90 » au-dessus de ce que
     * l'acheteur paierait avec le port facturé en plus. Sans livraison offerte ([shipCost] nul), le prix de la fiche.
     */
    fun withShipping(ficheCents: Long, shipCost: Long): Long =
        if (shipCost <= 0) ficheCents else itemFor(tierAtOrAbove(buyerPrice(ficheCents) + shipCost))
}

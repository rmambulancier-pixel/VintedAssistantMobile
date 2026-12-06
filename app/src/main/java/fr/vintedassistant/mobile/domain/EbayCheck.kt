package fr.vintedassistant.mobile.domain

import org.json.JSONObject

/**
 * Relecture chez eBay des annonces qu'Étal croit en ligne (relevé du 6 décembre : 11 annonces dans Étal, 10 « En
 * cours » sur eBay). Seul eBay a un accès officiel qui permet ce contrôle ; Vinted et Leboncoin se comparent à la main.
 */
object EbayCheck {
    /** Ce qu'eBay dit d'une offre : publiée ou non, état de l'annonce, quantité proposée. */
    data class State(val published: Boolean, val listingStatus: String, val available: Int?, val onHold: Boolean, val priceCents: Long? = null)

    enum class Verdict(val label: String) {
        /** En ligne avec autant de pièces qu'Étal en a. */
        OK("en ligne"),
        /** Terminée, dépubliée ou introuvable : l'annonce sort d'Étal (les fiches restent, en vente ailleurs ou en brouillon). */
        ENDED("terminée chez eBay"),
        /** Suspendue par eBay ou inactive : signalée, rien n'est changé. */
        PAUSED("suspendue ou inactive chez eBay"),
        /** eBay propose plus de pièces qu'Étal n'en a : quantité baissée, pour ne jamais vendre une pièce absente. */
        TOO_MANY("plus de pièces sur eBay que dans Étal"),
        /** eBay en propose moins (ou aucune, annonce cachée) : signalé, l'utilisateur décide de remonter la quantité. */
        TOO_FEW("moins de pièces sur eBay que dans Étal"),
    }

    /** Offre lue avec GET offer ; null si eBay ne la connaît plus (404). */
    fun state(offer: JSONObject?): State? {
        offer ?: return null
        val listing = offer.optJSONObject("listing")
        return State(
            published = offer.optString("status") == "PUBLISHED",
            listingStatus = listing?.optString("listingStatus").orEmpty(),
            available = if (offer.has("availableQuantity")) offer.optInt("availableQuantity") else null,
            onHold = listing?.optBoolean("listingOnHold") == true,
            // Prix changé directement sur eBay (prix conseillés, relevé du 6 décembre) : Étal le reprend.
            priceCents = offer.optJSONObject("pricingSummary")?.optJSONObject("price")?.optString("value")?.let { Money.parseEuros(it) },
        )
    }

    /** [pieces] : pièces qu'Étal croit sur cette annonce, encore à vendre. */
    fun verdict(state: State?, pieces: Int): Verdict {
        if (state == null || !state.published) return Verdict.ENDED
        return when (state.listingStatus) {
            "ENDED", "EBAY_ENDED", "NOT_LISTED" -> Verdict.ENDED
            "INACTIVE" -> Verdict.PAUSED
            else -> when {
                state.onHold -> Verdict.PAUSED
                // Rupture : annonce gardée mais cachée des recherches.
                state.listingStatus == "OUT_OF_STOCK" -> if (pieces > 0) Verdict.TOO_FEW else Verdict.OK
                state.available == null -> Verdict.OK
                state.available > pieces -> Verdict.TOO_MANY
                state.available < pieces -> Verdict.TOO_FEW
                else -> Verdict.OK
            }
        }
    }

    /** Une annonce relue : ce qu'Étal en croit, ce qu'eBay en dit. */
    data class Review(val offerId: String, val sku: String, val title: String, val pieces: Int, val available: Int?, val verdict: Verdict)

    /** Compte rendu court d'un contrôle, pour le message et le journal de synchronisation. */
    fun report(reviews: List<Review>, errors: Int = 0): String {
        if (reviews.isEmpty() && errors == 0) return "eBay : aucune annonce en ligne à contrôler."
        val ended = reviews.count { it.verdict == Verdict.ENDED }
        val lowered = reviews.count { it.verdict == Verdict.TOO_MANY }
        val few = reviews.count { it.verdict == Verdict.TOO_FEW }
        val paused = reviews.count { it.verdict == Verdict.PAUSED }
        val parts = listOfNotNull(
            ended.takeIf { it > 0 }?.let {
                if (it > 1) "$it terminées chez eBay, retirées des annonces en ligne d'Étal"
                else "1 terminée chez eBay, retirée des annonces en ligne d'Étal"
            },
            lowered.takeIf { it > 0 }?.let { "Quantité baissée sur $it : eBay proposait plus de pièces qu'Étal n'en a" },
            few.takeIf { it > 0 }?.let {
                (if (it > 1) "$it proposent" else "1 propose") + " moins de pièces qu'Étal n'en a : « Aligner » dans la comparaison eBay"
            },
            paused.takeIf { it > 0 }?.let { if (it > 1) "$it suspendues ou inactives chez eBay" else "1 suspendue ou inactive chez eBay" },
            errors.takeIf { it > 0 }?.let { if (it > 1) "$it non lues, réessaie plus tard" else "1 non lue, réessaie plus tard" },
        )
        val head = if (reviews.isEmpty()) "eBay : aucune annonce lue" else "eBay : " + plural(reviews.size, "annonce contrôlée", "annonces contrôlées")
        return if (parts.isEmpty()) "$head, tout correspond à Étal." else "$head. " + parts.joinToString(". ") + "."
    }

    /** Repère commun des ventes enregistrées depuis une commande eBay (voir [Ebay.OrderLine.marker]). */
    const val ORDER_MARK = "eBay commande "

    /**
     * Vente eBay déjà notée à la main pour une commande que l'API vient de livrer (relevé du 6 décembre : commande
     * « Paiement en attente », que l'API ne montre qu'une fois payée, enregistrée à la main entre-temps). Candidates :
     * ventes eBay comptées, sans repère de commande, sur une fiche de l'annonce ([articleIds]), datées de la veille de
     * la commande à dix jours après. La plus proche en prix, puis en date. Null : il faut enregistrer la vente.
     */
    fun manualSaleFor(sales: List<Sale>, articleIds: Set<Long>, orderedAt: Long, priceCents: Long): Sale? =
        sales.filter { s ->
            s.articleId in articleIds && s.counted && SalePlatform.of(s.platform) == SalePlatform.EBAY &&
                !s.notes.contains(ORDER_MARK) &&
                (orderedAt <= 0 || s.soldAt in (orderedAt - DAY_MS)..(orderedAt + 10 * DAY_MS))
        }.minWithOrNull(compareBy<Sale> { kotlin.math.abs(it.salePriceCents - priceCents) }.thenBy { kotlin.math.abs(it.soldAt - orderedAt) })

    private fun plural(n: Int, one: String, many: String) = "$n " + if (n > 1) many else one
}

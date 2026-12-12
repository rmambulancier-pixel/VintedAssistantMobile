package fr.vintedassistant.mobile.domain

/**
 * Journal des corrections de stock (Coffre#21, étape 1) : chaque action garde l'état d'avant et d'après de la ligne
 * d'achat (pièces manquantes) et de la fiche (statut, rattachement). Une action s'annule seulement si cet état n'a
 * pas bougé depuis : jamais d'inverse aveugle.
 */
object StockJournal {
    enum class Kind(val label: String) {
        ABSENT("Pièce absente"),
        FOUND("Pièce retrouvée"),
        RECEIVED("Finalement reçue"),
        MISSING("Pièces manquantes corrigées"),
        SHORTFALL("Inventaire"),
        RESTORED("Fiche remise en stock"),
        LINK("Fiche rattachée"),
        UNLINK("Fiche détachée"),
        /** Fiche créée pour une pièce trouvée sans fiche ; l'annuler la passe « Retiré » (rien n'est supprimé). */
        CREATED("Fiche créée pour une pièce sans fiche"),
        ;

        companion object {
            fun of(name: String): Kind = entries.firstOrNull { it.name == name } ?: MISSING
        }
    }

    /** Une action ; un champ « avant » nul (ou [linkChanged] faux) veut dire « non touché ». */
    data class Action(
        val id: Long,
        val kind: Kind,
        val text: String,
        val at: Long,
        val itemId: Long? = null,
        val articleId: Long? = null,
        val missingBefore: Int? = null,
        val missingAfter: Int? = null,
        val statusBefore: String? = null,
        val statusAfter: String? = null,
        val linkChanged: Boolean = false,
        val linkBefore: Long? = null,
        val linkAfter: Long? = null,
        /** Coût de la fiche avant l'action, rendu si elle revient sans ligne d'achat. */
        val costBefore: Long? = null,
        val undoneAt: Long? = null,
    ) {
        val touchesMissing: Boolean get() = missingBefore != null && missingAfter != null
        val touchesStatus: Boolean get() = statusBefore != null && statusAfter != null
        val changesSomething: Boolean
            get() = (touchesMissing && missingBefore != missingAfter) || (touchesStatus && statusBefore != statusAfter) ||
                (linkChanged && linkBefore != linkAfter)
    }

    /** État actuel de ce que l'action a touché. */
    data class Current(
        val itemExists: Boolean,
        val missing: Int?,
        val articleExists: Boolean,
        val status: String?,
        val link: Long?,
        /** La ligne d'achat d'avant existe toujours (sinon impossible d'y revenir). */
        val linkBeforeExists: Boolean,
    )

    /** Raison qui empêche l'annulation, ou null si l'état est resté celui laissé par l'action. */
    fun undoBlocker(a: Action, now: Current): String? = when {
        a.undoneAt != null -> "Action déjà annulée."
        a.touchesMissing && !now.itemExists -> "La ligne d'achat n'existe plus (commande supprimée ou réimportée)."
        (a.touchesStatus || a.linkChanged) && !now.articleExists -> "La fiche n'existe plus."
        a.touchesMissing && now.missing != a.missingAfter ->
            "Les pièces manquantes de cette ligne ont changé depuis (${a.missingAfter} → ${now.missing}) : annule d'abord les actions plus récentes."
        a.touchesStatus && now.status != a.statusAfter -> "La fiche a changé de statut depuis (« ${now.status} »)."
        a.linkChanged && now.link != a.linkAfter -> "La fiche a changé de ligne d'achat depuis."
        a.linkChanged && a.linkBefore != null && !now.linkBeforeExists -> "La ligne d'achat d'origine n'existe plus."
        else -> null
    }

    /**
     * « Finalement reçue » avec rattachement d'une fiche : refusé si la fiche compte déjà comme pièce reçue de sa
     * ligne (sur une autre ligne ce serait un doublon ; sur celle-ci, « Sans fiche » suffit). Une fiche sans ligne,
     * ou « en trop » sur sa ligne (plus de fiches que de pièces reçues), peut être reprise.
     * [linkedOnCurrent] et [deliveredOnCurrent] décrivent la ligne actuelle de la fiche.
     */
    fun receiveBlocker(missing: Int, articleInStock: Boolean, articleLink: Long?, itemId: Long, linkedOnCurrent: Int, deliveredOnCurrent: Int): String? = when {
        missing <= 0 -> "Aucune pièce manquante sur cette ligne."
        !articleInStock -> "Cette fiche n'est plus en stock."
        articleLink == null || linkedOnCurrent > deliveredOnCurrent -> null
        articleLink == itemId -> "Cette fiche compte déjà comme pièce reçue de cette ligne : choisis « Sans fiche »."
        else -> "Cette fiche est la pièce reçue d'une autre ligne d'achat : la rattacher ici ferait un doublon. Déplace-la depuis sa fiche si c'est voulu."
    }
}

package fr.vintedassistant.mobile.domain

/**
 * Annonce Leboncoin tirée d'une fiche : titre court, description sans hashtags (inutiles sur Leboncoin),
 * prix en euros entiers. Rien n'est publié : l'utilisateur relit et valide dans Leboncoin.
 */
data class LeboncoinListing(val title: String, val description: String, val priceEuros: Long, val category: String)

object LeboncoinAd {
    /** Longueur de titre gardée par défaut ; le remplissage coupe encore si le champ de la page est plus court. */
    const val TITLE_MAX = 70
    const val CATEGORY = "Montres & Bijoux"

    private val HASHTAG = Regex("""(^|\s)#[\p{L}\p{N}_-]+""")

    /** Prix en euros entiers, arrondi au plus proche (8,50 € donne 9 €). Au moins 1 €. */
    fun euros(cents: Long): Long = ((cents + 50) / 100).coerceAtLeast(1)

    /** Coupe au dernier mot entier avant [max] caractères. */
    fun shorten(text: String, max: Int): String {
        val t = text.replace(Regex("\\s+"), " ").trim()
        if (t.length <= max) return t
        val cut = t.substring(0, max + 1)
        val space = cut.lastIndexOf(' ')
        return (if (space >= max / 2) cut.substring(0, space) else t.substring(0, max)).trimEnd(' ', ',', '-', '•')
    }

    fun from(a: Article, draft: ListingDraft = ListingTemplates.draft(a)): LeboncoinListing {
        val raw = a.description.ifBlank { draft.description }
        val body = raw.lines().map { HASHTAG.replace(it, " ").replace(Regex(" {2,}"), " ").trimEnd() }
            .joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim()
        val condition = a.condition.ifBlank { "Neuf sans étiquette" }
        val extra = buildList {
            if (!body.contains(condition, ignoreCase = true)) add("État : ${condition.lowercase()}.")
            add("Envoi soigné sous pochette à bulles, ou remise en main propre.")
        }
        return LeboncoinListing(
            title = shorten(a.title.ifBlank { draft.title }, TITLE_MAX),
            description = (listOf(body) + extra).filter { it.isNotBlank() }.joinToString("\n\n"),
            priceEuros = euros(a.priceCents),
            category = CATEGORY,
        )
    }
}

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

    private fun norm(t: String): String =
        java.text.Normalizer.normalize(t.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    /**
     * Découpe un mot-clé collé (« collierstrass », « rivieredediamant ») en mots connus du titre et de la
     * description ; le dernier morceau peut être inconnu s'il fait au moins 4 lettres. Null si impossible.
     */
    private fun deglue(t: String, dict: Set<String>): List<String>? {
        if (t in dict) return listOf(t)
        if (t.length % 2 == 0 && t.substring(0, t.length / 2) == t.substring(t.length / 2)) return listOf(t.substring(0, t.length / 2), t.substring(t.length / 2))
        for (i in t.length - 1 downTo 2) {
            val head = t.substring(0, i)
            if (head !in dict && head != "de") continue
            val rest = t.substring(i)
            deglue(rest, dict)?.let { return listOf(head) + it }
            if (rest.length >= 4 && rest.all { it.isLetter() }) return listOf(head, rest)
        }
        return null
    }

    /**
     * Mots-clés utiles en plus du texte, en expressions lisibles : chacun est découpé s'il est collé, et gardé
     * seulement s'il n'est pas déjà dans le titre ou la description. Au plus [max], pour rester une phrase et non
     * une liste de mots-clés (refusée par Leboncoin).
     */
    fun related(keywords: String, already: String, max: Int = 4): List<String> {
        val original = Regex("""[\p{L}\p{N}]+""").findAll(already).map { it.value }.toList()
        val accents = original.associateBy { norm(it) }
        val dict = accents.keys.filter { it.length >= 3 }.toSet()
        val text = " " + original.joinToString(" ") { norm(it) } + " "
        val out = mutableListOf<String>()
        for (raw in keywords.split(Regex("""[\s,;#]+"""))) {
            val t = norm(raw).filter { it.isLetterOrDigit() }
            if (t.length < 3) continue
            val words = deglue(t, dict) ?: if (t.length <= 12) listOf(t) else continue
            val phrase = words.joinToString(" ")
            if (text.contains(" $phrase ") || out.any { norm(it) == phrase }) continue
            out += words.joinToString(" ") { w -> accents[w] ?: w }.lowercase()
            if (out.size >= max) break
        }
        return out
    }

    /** Ligne d'envoi selon la plateforme : Leboncoin, livraison Leboncoin seulement (choix du vendeur, 29/11). */
    fun shippingLine(platform: SalePlatform): String = when (platform) {
        SalePlatform.LEBONCOIN -> "Envoi uniquement via la livraison Leboncoin, pas de remise en main propre."
        SalePlatform.EBAY -> "Envoi soigné sous pochette à bulles."
        SalePlatform.FACEBOOK, SalePlatform.INSTAGRAM -> Showcase.SHIPPING
        else -> "Envoi soigné sous pochette à bulles, ou remise en main propre."
    }

    fun from(
        a: Article,
        draft: ListingDraft = ListingTemplates.draft(a),
        today: java.time.LocalDate? = null,
        platform: SalePlatform = SalePlatform.LEBONCOIN,
    ): LeboncoinListing {
        val raw = a.description.ifBlank { draft.description }
        val body = raw.lines().map { HASHTAG.replace(it, " ").replace(Regex(" {2,}"), " ").trimEnd() }
            .joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim()
        val condition = a.condition.ifBlank { "Neuf sans étiquette" }
        val terms = related(a.keywords, a.title + " " + body)
        val extra = buildList {
            if (terms.isNotEmpty()) add("Également recherché : ${terms.joinToString(", ")}.")
            if (!body.contains(condition, ignoreCase = true)) add("État : ${condition.lowercase()}.")
            add(shippingLine(platform))
        }
        return LeboncoinListing(
            title = shorten(a.title.ifBlank { draft.title }, TITLE_MAX),
            description = (listOf(body) + extra).filter { it.isNotBlank() }.joinToString("\n\n")
                .let { d -> if (today != null) Growth.seasonal(d, today) else d },
            priceEuros = euros(a.priceCents),
            category = CATEGORY,
        )
    }
}

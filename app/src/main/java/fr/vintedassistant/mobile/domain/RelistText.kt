package fr.vintedassistant.mobile.domain

import java.text.Normalizer

/**
 * Texte d'une remise en vente (Coffre#39) : brouillon tiré des seuls faits connus, et refus des promesses interdites.
 * Rien n'est deviné : un fait absent est demandé, jamais écrit. Calcul pur.
 */
object RelistText {
    /** Faits de l'exemplaire ; [material] : matière donnée par le fournisseur. Vide : inconnu. */
    data class Facts(
        val name: String, val material: String = "", val length: String = "", val weight: String = "", val clasp: String = "",
        val condition: String = "", val shipping: String = "", val color: String = "",
    ) {
        val missing: List<String> get() = listOf("matière" to material, "longueur ou mesures" to length, "poids" to weight,
            "fermoir" to clasp, "état" to condition, "envoi" to shipping).filter { it.second.isBlank() }.map { it.first }
    }

    data class Draft(val title: String, val description: String, val missing: List<String>)

    /** Brouillon dont le titre diffère de ceux déjà utilisés ([previousTitles]) tant qu'une variante le permet. */
    fun draft(f: Facts, previousTitles: List<String> = emptyList(), maxTitle: Int = 50): Draft {
        fun title(vararg parts: String) = parts.filter { it.isNotBlank() }.joinToString(" ") { it.trim() }.replaceFirstChar { it.uppercase() }
        val titles = listOf(title(f.name, f.color), title(f.name, f.length), title(f.name, f.material), title(f.name, f.color, f.length), title(f.name))
            .filter { it.length <= maxTitle }.distinct().ifEmpty { listOf(PlatformFormats.fit(f.name, maxTitle)) }
        val used = previousTitles.map { StockLedger.normalize(it) }.toSet()
        val pick = titles.indexOfFirst { StockLedger.normalize(it) !in used }.coerceAtLeast(0)
        val lines = listOf("Matière" to f.material, "Couleur" to f.color, "Longueur ou mesures" to f.length, "Poids" to f.weight,
            "Fermoir" to f.clasp, "État" to f.condition).filter { it.second.isNotBlank() }.map { (k, v) -> "$k : ${v.trim()}" }
        // L'ordre des lignes suit la variante du titre : deux annonces successives ne sont pas le même texte.
        val turn = if (lines.isEmpty()) 0 else pick % lines.size
        val body = listOf("${title(f.name)}.") + lines.drop(turn) + lines.take(turn) + listOf(f.shipping).filter { it.isNotBlank() }.map { "Envoi : ${it.trim()}" }
        return Draft(titles[pick], body.joinToString("\n"), f.missing)
    }

    private class Rule(val label: String, pattern: String) { val regex = Regex(pattern) }

    private val FORBIDDEN = listOf(
        Rule("promesse hypoallergénique", """\b(hypo ?-?allerg\w*|anti ?-?allerg\w*|(sans|zero) (nickel|allerg\w*)|nickel free|peaux? sensibles?)"""),
        Rule("résistance à l'eau", """\b(water ?-?(proof|resistant)|hydrofuge|impermeable|(resist\w*|etanche|supporte\w*|insensible|compatible)( \w+){0,3} (eau|douche|piscine|mer|baignade|bain)\b|(porte\w*|garde\w*|va)( \w+){0,2} (sous|dans)( \w+){0,2} (eau|douche|piscine|mer|bain)\b)"""),
        Rule("argent massif", """\b(argent (massif|veritable|pur|sterling|925)|sterling|s?925)\b"""),
    )
    private val STEEL = Rule("acier inoxydable", """\b(acier|inox\w*|stainless)\b""")
    private val ALLOY = Regex("""\b(alliage|alloy|zamak|zinc)\b""")
    private val NEGATION = Regex("""\b(non|pas|ni|aucune?|jamais|evite[rz]?|deconseill\w*)\b(?! seulement)( \S+){0,3} ?$""")

    /** Affirmation réelle : « non résistant à l'eau » ou « ce n'est pas de l'argent massif » restent permis. */
    private fun claims(rule: Rule, text: String): Boolean =
        plain(text).split(Regex("""[.,;:!?\n()•·]""")).any { clause ->
            rule.regex.findAll(clause).any { m -> !NEGATION.containsMatchIn(clause.substring(0, m.range.first).trimEnd()) }
        }

    private fun plain(s: String): String = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").replace(Regex("['’]"), " ").replace(Regex("[ \\t\\u00a0\\u202f]+"), " ")

    /**
     * Motifs de refus du texte exact. [supplier] : libellé du fournisseur, null s'il est inconnu. L'acier inoxydable n'est
     * accepté que si le fournisseur l'annonce, et jamais si sa fiche dit alliage.
     */
    fun refusals(title: String, description: String, supplier: String?): List<String> {
        val text = "$title\n$description"
        val out = FORBIDDEN.filter { claims(it, text) }.map { "À retirer du texte : ${it.label}." }.toMutableList()
        if (claims(STEEL, text)) {
            val s = plain(supplier.orEmpty())
            if (ALLOY.containsMatchIn(s)) out += "À retirer du texte : acier inoxydable, la fiche du fournisseur dit alliage."
            else if (!STEEL.regex.containsMatchIn(s)) out += "Acier inoxydable non confirmé par la fiche du fournisseur."
        }
        if (title.isBlank()) out += "Titre vide."
        if (description.isBlank()) out += "Description vide."
        return out
    }
}

package fr.vintedassistant.mobile.domain

/**
 * Mentions d'annonce à vérifier avant de publier ou de republier : métal précieux, pierres, promesses qu'aucun document
 * ne prouve. Le contrôle signale et retient la republication jusqu'à une validation humaine ; il ne réécrit rien.
 * Règle des bijoux dorés : fiche « Étiquetage des bijoux » de la DGCCRF (3 microns pour « plaqué or »).
 */
object WordingCheck {
    data class Hit(val term: String, val why: String)

    private class Rule(pattern: String, val why: String) { val regex = Regex(pattern, RegexOption.IGNORE_CASE) }

    private const val PROOF = "à prouver par un document du fournisseur, sinon à retirer"
    private val RULES = listOf(
        Rule("""(plaqu[ée]e?s?|plaquage)\s+(en\s+|à l['’])?or(?!\p{L})""", "réservé à une couche d'or d'au moins 3 microns ; en dessous, écrire « doré »"),
        Rule("""(?<![\p{L}\d])\d{1,2}\s?(k|kt|carats?)(?!\p{L})""", "titre de métal précieux, $PROOF"),
        Rule("""(?<!\p{L})(or|argent)\s+(massif|véritable|fin|750|585|375|925)(?!\p{L})""", "métal précieux, $PROOF"),
        Rule("""(?<!\p{L})(vermeil|sterling)(?!\p{L})""", "métal précieux, $PROOF"),
        Rule("""hypo\s?-?allerg[ée]ni\p{L}+|sans\s+nickel|nickel\s+free|peaux?\s+sensibles?""", "promesse de santé, $PROOF"),
        Rule("""r[ée]sist\p{L}*\s+à\s+l['’]eau|waterproof|[ée]tanche""", "promesse de tenue, $PROOF"),
        Rule("""ne\s+(noircit|ternit|s['’]oxyde)\s+(pas|jamais)|inalt[ée]rable""", "promesse de tenue, $PROOF"),
        Rule("""(?<!\p{L})(?<!imitation )(?<!façon )(diamants?|rubis|saphirs?|[ée]meraudes?|onyx)(?!\p{L})""",
            "nom de pierre fine ou précieuse ; pour une couleur, écrire « imitation » ou la couleur seule"),
    )

    /** « Non résistant à l'eau », « ce n'est pas de l'argent massif » : la mention est niée, rien à prouver. */
    private val NEGATED = Regex("""(?<!\p{L})(non|pas|ni)\s+(de\s+l['’]|de\s+|du\s+|en\s+)?$""", RegexOption.IGNORE_CASE)

    fun hits(text: String): List<Hit> = RULES.mapNotNull { r ->
        r.regex.findAll(text).firstOrNull { !NEGATED.containsMatchIn(text.substring(0, it.range.first)) }?.let { Hit(it.value.trim(), r.why) }
    }

    fun textOf(a: Article): String = listOf(a.title, a.description, a.keywords).joinToString("\n")

    fun hits(a: Article): List<Hit> = hits(textOf(a))

    /** Clé d'une validation : elle suit le texte, donc une annonce modifiée est contrôlée de nouveau. */
    fun key(a: Article): String = "WORDING:" + Integer.toHexString(textOf(a).trim().hashCode())

    /** Mentions encore à vérifier, une fois retirées les validations [checked]. */
    fun open(a: Article, checked: Set<String>): List<Hit> = if (key(a) in checked) emptyList() else hits(a)

    fun line(hits: List<Hit>): String = hits.joinToString("\n") { "« ${it.term} » : ${it.why}." }
}

package fr.vintedassistant.mobile.domain

/** Texte proposé, jamais enregistré seul : l'utilisateur le relit, le modifie et le garde ou l'écarte. */
data class TextProposal(val title: String, val description: String, val byAi: Boolean = false, val structure: TextStructure? = null)

/** Plans de rédaction : l'ordre des parties, la longueur et l'angle changent, jamais les faits. */
enum class TextStructure(val label: String, val hint: String) {
    SPECS("Caractéristiques d'abord", "start with one line per characteristic, then describe the item in two sentences"),
    SHORT("Essentiel", "two short sentences in total, no list"),
    STORY("Description d'abord", "start by describing the item in full sentences, end with its characteristics in one sentence"),
    QUESTION("Question à l'acheteur", "open with a short question to the buyer, then one line per characteristic"),
    SECTIONS("Par rubriques", "three short sections with a heading on its own line: Le bijou, En détail, Envoi"),
}

/** Forme d'un texte : comment il s'ouvre, sa longueur, et s'il contient une liste « nom : valeur ». */
data class TextShape(val opening: Opening, val length: Length, val listed: Boolean) {
    enum class Opening { LIST, QUESTION, HEADING, SENTENCE }
    enum class Length { SHORT, MEDIUM, LONG }

    companion object {
        private val LISTED = Regex("^[\\p{L} ]{2,25} : .+")

        fun of(text: String): TextShape {
            val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
            val first = lines.firstOrNull().orEmpty()
            return TextShape(
                opening = when {
                    LISTED.matches(first) -> Opening.LIST
                    first.endsWith('?') -> Opening.QUESTION
                    lines.size > 1 && first.length <= 25 && first.lastOrNull()?.isLetterOrDigit() == true -> Opening.HEADING
                    else -> Opening.SENTENCE
                },
                length = if (text.length < 160) Length.SHORT else if (text.length < 400) Length.MEDIUM else Length.LONG,
                listed = lines.count { LISTED.matches(it) } >= 2,
            )
        }
    }
}

/** Accord d'un texte avec un attribut de la fiche. */
data class AttributeCheck(val label: String, val status: Status, val detail: String = "") {
    enum class Status { OK, MISSING, CONFLICT }
}

/**
 * Propositions de titres et de descriptions pour la rotation d'un bijou (1.89.0), à partir des seuls attributs de la
 * fiche. Rien n'est inventé : [unsupported] signale tout chiffre ou toute matière absents de la fiche.
 */
object TextProposals {
    val MAX = TextStructure.entries.size

    private class Kind(val name: String, val question: String)

    private val KINDS = mapOf(
        "Bracelets" to Kind("Bracelet", "un bracelet"),
        "Colliers" to Kind("Collier", "un collier"),
        "Pendentifs" to Kind("Pendentif", "un pendentif"),
        "Bagues" to Kind("Bague", "une bague"),
        "Boucles d'oreilles" to Kind("Boucles d'oreilles", "des boucles d'oreilles"),
        "Bijoux de cheville" to Kind("Bijou de cheville", "un bijou de cheville"),
        "Broches" to Kind("Broche", "une broche"),
        "Montres" to Kind("Montre", "une montre"),
    )

    private val HASHTAGS = Regex("^\\s*(#\\S+\\s*)+$")

    /** Attributs renseignés, dans l'ordre d'affichage. */
    fun attributes(a: Article): List<Pair<String, String>> = listOf(
        "Matière" to a.material, "Couleur" to a.color, "Dimensions" to a.size, "État" to a.condition,
        "Marque" to a.brand.takeUnless { it.equals("sans marque", ignoreCase = true) }.orEmpty(),
    ).map { (label, value) -> label to value.trim() }.filter { it.second.isNotEmpty() }

    private fun String.has(value: String) = StockLedger.normalize(this).contains(StockLedger.normalize(value))

    /** Mots-clés saisis en clair ; les hashtags, sans accents, n'ont pas leur place dans un titre. */
    private fun keywords(a: Article): List<String> =
        Optimizer.parseKeywords(a.keywords).filterNot { it.contains('#') || it.split(' ').size > 3 }

    private fun titles(a: Article): List<String> {
        val base = a.title.trim()
        val kind = KINDS[JewelryCategory.of(a.category, base)]?.name
        fun with(vararg parts: String) = (listOf(base) + parts.filter { it.isNotBlank() && !base.has(it) }).joinToString(", ")
        val described = kind?.takeIf { attributes(a).size >= 2 }?.let { listOf(phrase(it, a), a.size.trim()).filter { p -> p.isNotEmpty() }.joinToString(", ") }
        return (listOfNotNull(with(a.material), described, with(a.size)) + Optimizer.titles(a, keywords(a)) + with(a.color, a.condition))
            .filterNot { t -> StockLedger.normalize(t).split(' ').filter { it.length >= 4 }.let { it.size != it.distinct().size } }
    }

    /** « Bague en acier inoxydable, coloris doré ». */
    private fun phrase(name: String, a: Article): String =
        name + (if (a.material.isBlank()) "" else " en ${a.material.trim().lowercase()}") + (if (a.color.isBlank()) "" else ", coloris ${a.color.trim().lowercase()}")

    private fun structured(a: Article): List<Pair<TextStructure, String>> {
        val body = a.description.lines().map { it.trim() }.filter { it.isNotEmpty() && !HASHTAGS.matches(it) }.joinToString("\n")
        val attributes = attributes(a)
        if (attributes.isEmpty()) return emptyList()
        val kind = KINDS[JewelryCategory.of(a.category, a.title)]
        val name = phrase(kind?.name ?: a.title.trim(), a)
        val list = attributes.joinToString("\n") { (k, v) -> "$k : $v" }
        fun sentences(l: List<Pair<String, String>>) = l.joinToString(" ") { (k, v) -> "$k : ${if (k == "État" || k == "Couleur") v.lowercase() else v}." }
        val others = sentences(attributes.filterNot { it.first == "Matière" || it.first == "Couleur" })
        fun blocks(vararg parts: String) = parts.filter { it.isNotEmpty() }.joinToString("\n\n")
        return listOfNotNull(
            TextStructure.SPECS to blocks(list, body),
            TextStructure.SHORT to "$name. $others".trim(),
            if (body.isEmpty()) null else TextStructure.STORY to blocks(body, sentences(attributes)),
            kind?.let { TextStructure.QUESTION to blocks("Vous cherchez ${it.question} ?\n$list", "Une question ? Écrivez-moi.") },
            TextStructure.SECTIONS to blocks("Le bijou\n" + body.ifEmpty { "$name." }, "En détail\n$list", "Envoi\nEmballage soigné."),
        )
    }

    /**
     * Propositions sans IA, une par structure. Une structure dont la forme est déjà dans la rotation n'est proposée que
     * s'il n'en reste pas d'autre. Vide si la fiche ne contient aucun attribut : il n'y a rien de vrai à reformuler.
     */
    fun local(a: Article, existing: List<ListingTemplate>): List<TextProposal> {
        val titles = select(titles(a), listOf(a.title) + existing.map { it.title }, Article.TITLE_MAX_LENGTH)
        val known = (listOf(a.description) + existing.map { it.description }).map(StockLedger::normalize).toSet()
        val texts = structured(a).filter { (_, d) -> d.length <= Article.TEXT_MAX_LENGTH && StockLedger.normalize(d) !in known }
        val shapes = existing.map { TextShape.of(it.description) }.toSet()
        val fresh = texts.filter { TextShape.of(it.second) !in shapes }.ifEmpty { texts }
        // Moins de titres que de structures : titre laissé vide, celui de la fiche sera gardé.
        return fresh.mapIndexed { i, (structure, d) -> TextProposal(titles.getOrElse(i) { "" }, d, structure = structure) }.take(MAX)
    }

    /** Texte de la rotation qui a déjà la même forme, à signaler avant d'en garder un de plus. */
    fun sameShape(description: String, existing: List<ListingTemplate>): ListingTemplate? =
        TextShape.of(description).let { shape -> existing.firstOrNull { it.description.isNotBlank() && TextShape.of(it.description) == shape } }

    /**
     * Matière, dimensions et état du texte face à la fiche. Un attribut vide sur la fiche n'est vérifié que si le texte
     * en affirme un. Un état contredit bloque l'enregistrement : il tromperait l'acheteur.
     */
    fun check(text: String, a: Article): List<AttributeCheck> {
        val wrong = unsupported(text, a)
        val numbers = wrong.filter { it.first().isDigit() }
        val materials = wrong - numbers.toSet()
        val claimed = Conditions.ALL.filter { text.has(it) }
        val saysNew = StockLedger.normalize(text).split(' ').any { it == "neuf" || it == "neuve" || it == "neufs" || it == "neuves" }
        val state = when {
            claimed.any { !it.equals(a.condition.trim(), ignoreCase = true) } -> claimed.first { !it.equals(a.condition.trim(), ignoreCase = true) }
            saysNew && !a.condition.startsWith("Neuf", ignoreCase = true) -> "neuf"
            else -> ""
        }
        fun of(label: String, value: String, conflict: String): AttributeCheck? = when {
            conflict.isNotEmpty() -> AttributeCheck(label, AttributeCheck.Status.CONFLICT, conflict)
            value.isBlank() -> null
            text.has(value) -> AttributeCheck(label, AttributeCheck.Status.OK)
            else -> AttributeCheck(label, AttributeCheck.Status.MISSING)
        }
        return listOfNotNull(
            of("Matière", a.material, materials.joinToString(", ")), of("Dimensions", a.size, numbers.joinToString(", ")), of("État", a.condition, state),
        )
    }

    fun blocks(checks: List<AttributeCheck>): Boolean = checks.any { it.label == "État" && it.status == AttributeCheck.Status.CONFLICT }

    /** Propositions de l'IA retenues : complètes, et ni le titre ni la description déjà connus. */
    fun fromAi(drafts: List<ListingDraft>, a: Article, existing: List<ListingTemplate>, shown: List<TextProposal>): List<TextProposal> {
        val titles = (listOf(a.title) + existing.map { it.title } + shown.map { it.title }).map(StockLedger::normalize).toMutableSet()
        val texts = (listOf(a.description) + existing.map { it.description } + shown.map { it.description }).map(StockLedger::normalize).toMutableSet()
        return drafts.filter { it.title.isNotBlank() && it.description.isNotBlank() && ListingRenewal.problem(it.title, it.description) == null }
            .filter { titles.add(StockLedger.normalize(it.title)) && texts.add(StockLedger.normalize(it.description)) }
            .map { TextProposal(it.title.trim(), it.description.trim(), byAi = true) }
    }

    private fun select(candidates: List<String>, known: List<String>, max: Int): List<String> {
        val seen = known.map(StockLedger::normalize).toMutableSet()
        return candidates.map { it.trim() }.filter { it.isNotEmpty() && it.length <= max && seen.add(StockLedger.normalize(it)) }
    }

    private val NUMBER = Regex("\\d+(?:[.,]\\d+)?")
    private val MATERIALS = listOf(
        "acier", "inox", "inoxydable", "argent", "or", "vermeil", "laiton", "cuivre", "bronze", "titane", "etain", "zinc", "alliage", "cuir", "perle", "perles",
        "nacre", "zircon", "zirconium", "strass", "cristal", "quartz", "jade", "ambre", "turquoise", "diamant", "rubis", "saphir", "emeraude", "resine", "bois", "verre", "coton", "soie",
    )

    /** Chiffres et matières du texte qui ne figurent nulle part sur la fiche : à vérifier par l'utilisateur. */
    fun unsupported(text: String, a: Article): List<String> {
        val facts = (listOf(a.title, a.description, a.keywords, a.category) + attributes(a).map { it.second }).joinToString(" ")
        val known = StockLedger.normalize(facts).split(' ').toSet()
        val numbers = NUMBER.findAll(facts).map { it.value.replace(',', '.') }.toSet()
        val words = StockLedger.normalize(text).split(' ').toSet()
        return NUMBER.findAll(text).map { it.value }.filter { it.replace(',', '.') !in numbers }.distinct().toList() +
            MATERIALS.filter { it in words && it !in known }
    }
}

/** Bilan d'un bijou dans la bibliothèque : exemplaires encore à publier, face aux lots de photos prêts. */
data class LibraryCounts(val toCome: Int, val templates: Int, val freeLots: Int, val emptyLots: Int, val usedLots: Int) {
    /** Exemplaires sans lot : ils reprendront les photos de la pièce vendue. */
    val withoutLot: Int get() = (toCome - freeLots).coerceAtLeast(0)

    companion object {
        fun of(refKey: String, templates: List<ListingTemplate>, lots: List<PhotoLot>, stock: StockOverview): LibraryCounts {
            val mine = lots.filter { it.refKey == refKey }
            val pieces = (stock.products.flatMap { it.articles } + stock.unlinked).filter { ListingRenewal.refKey(it, stock) == refKey }
            val served = mine.mapNotNull { it.articleId }.toSet()
            return LibraryCounts(
                toCome = (stock.products.firstOrNull { it.key == refKey }?.notListed ?: 0) + pieces.count { it.status == ArticleStatus.DRAFT && it.id !in served },
                templates = templates.count { it.refKey == refKey },
                freeLots = mine.count { it.articleId == null && it.photos.isNotEmpty() },
                emptyLots = mine.count { it.articleId == null && it.photos.isEmpty() },
                usedLots = served.size,
            )
        }
    }
}

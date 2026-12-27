package fr.vintedassistant.mobile.domain

/** Texte proposé, jamais enregistré seul : l'utilisateur le relit, le modifie et le garde ou l'écarte. */
data class TextProposal(val title: String, val description: String, val byAi: Boolean = false)

/**
 * Propositions de titres et de descriptions pour la rotation d'un bijou (1.89.0), à partir des seuls attributs de la
 * fiche. Rien n'est inventé : [unsupported] signale tout chiffre ou toute matière absents de la fiche.
 */
object TextProposals {
    const val MAX = 4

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

    private fun descriptions(a: Article): List<String> {
        val body = a.description.lines().map { it.trim() }.filter { it.isNotEmpty() && !HASHTAGS.matches(it) }.joinToString("\n")
        val attributes = attributes(a)
        val fresh = attributes.filterNot { (_, v) -> body.has(v) }
        val kind = KINDS[JewelryCategory.of(a.category, a.title)]
        fun lines(l: List<Pair<String, String>>) = l.joinToString("\n") { (k, v) -> "$k : $v" }
        fun sentences(l: List<Pair<String, String>>) = l.joinToString(" ") { (k, v) -> "$k : ${if (k == "État" || k == "Couleur") v.lowercase() else v}." }
        return buildList {
            if (attributes.isNotEmpty()) {
                add(listOf(lines(attributes), body).filter { it.isNotEmpty() }.joinToString("\n\n"))
                val others = attributes.filterNot { it.first == "Matière" || it.first == "Couleur" }
                add(listOf(phrase(kind?.name ?: a.title.trim(), a) + ".", sentences(others), "Envoi soigné.").filter { it.isNotEmpty() }.joinToString("\n"))
                if (kind != null) add("Tu cherches ${kind.question} ?\n${lines(attributes)}\n\nUne question ? Écris-moi.")
            }
            if (body.isNotEmpty() && fresh.isNotEmpty()) add("$body\n\n${sentences(fresh)}")
        }
    }

    /** Propositions sans IA. Vide si la fiche ne contient aucun attribut : il n'y a rien de vrai à reformuler. */
    fun local(a: Article, existing: List<ListingTemplate>): List<TextProposal> {
        val titles = select(titles(a), listOf(a.title) + existing.map { it.title }, Article.TITLE_MAX_LENGTH)
        val descriptions = select(descriptions(a), listOf(a.description) + existing.map { it.description }, Article.TEXT_MAX_LENGTH)
        return titles.zip(descriptions) { t, d -> TextProposal(t, d) }.take(MAX)
    }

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

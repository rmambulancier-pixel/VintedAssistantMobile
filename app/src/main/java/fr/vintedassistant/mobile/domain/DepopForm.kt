package fr.vintedassistant.mobile.domain

/**
 * Valeurs du formulaire de vente Depop (1.77.1), d'après le relevé de Nuage du 21 déc. 2026 (affichage mobile) :
 * libellés et options recopiés mot pour mot. Champs obligatoires chez Depop : photos, Description, Category, Brand,
 * Condition, Item price. Rien n'est inventé : un champ sans indice dans la fiche reste vide.
 */
object DepopForm {
    data class Values(
        /** Groupe de catégorie (« WOMEN » ou « MEN ») puis catégorie (« Jewelry »). */
        val group: String,
        val category: String,
        val brand: String,
        val condition: String?,
        val type: String?,
        val colors: List<String>,
        val styles: List<String>,
        val occasions: List<String>,
        val age: String?,
        val sku: String,
        val price: String,
        val shippingPrice: String?,
    )

    val TYPES = listOf("Body jewellery", "Bracelets and anklets", "Brooches and pins", "Earrings and ear cuffs", "Necklaces", "Rings")
    val CONDITIONS = listOf("Brand new", "Like new", "Used - Excellent", "Used - Good", "Used - Fair")
    val COLORS = listOf("Black", "Grey", "White", "Cream", "Brown", "Tan", "Red", "Burgundy", "Orange", "Yellow", "Green", "Khaki",
        "Blue", "Navy", "Purple", "Pink", "Silver", "Gold", "Multi")
    val STYLES = listOf("Casual", "Chic", "Classic", "Formal", "Minimalist", "Vintage", "Bohemian", "Streetwear", "Sporty", "Grunge",
        "Preppy", "Retro", "Romantic", "Edgy", "Artsy", "Punk", "Goth", "Y2K", "Cottagecore", "Coquette", "Gorpcore", "Fairycore",
        "Balletcore", "Mob Wife", "Whimsigoth", "Blokecore", "Eclectic Grandpa", "Old Money", "Quiet Luxury", "Clean Girl",
        "Dark Academia", "Light Academia")

    private fun norm(s: String) = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    /** Homme si la fiche le dit (catégorie, titre), sinon femme : la plupart des bijoux sont rangés côté femme. */
    fun group(a: Article): String {
        val t = norm(a.category + " " + a.title)
        return if (Regex("""\b(homme|hommes|men|masculin)\b""").containsMatchIn(t)) "MEN" else "WOMEN"
    }

    fun type(a: Article): String? {
        val t = norm(a.title + " " + a.category)
        return when {
            Regex("""bracelet|cheville|gourmette|jonc""").containsMatchIn(t) -> "Bracelets and anklets"
            Regex("""boucles? d.oreille|creoles?|ear ?cuff|puces? d.oreille""").containsMatchIn(t) -> "Earrings and ear cuffs"
            Regex("""\bbagues?\b|chevaliere|alliance""").containsMatchIn(t) -> "Rings"
            Regex("""broche|\bpins?\b|epingle""").containsMatchIn(t) -> "Brooches and pins"
            Regex("""piercing|nombril|septum""").containsMatchIn(t) -> "Body jewellery"
            Regex("""collier|chaine|pendentif|sautoir|ras.du.cou""").containsMatchIn(t) -> "Necklaces"
            else -> null
        }
    }

    /** État Vinted → état Depop. */
    fun condition(a: Article): String? {
        val c = norm(a.condition)
        return when {
            c.isBlank() -> null
            c.startsWith("neuf") -> "Brand new"
            "tres bon" in c -> "Like new"
            c.startsWith("bon") -> "Used - Good"
            "satisfaisant" in c -> "Used - Fair"
            else -> null
        }
    }

    private val COLOR_WORDS = listOf(
        "argent" to "Silver", "argente" to "Silver", "acier" to "Silver", "dore" to "Gold", "\\bor\\b" to "Gold",
        "noir" to "Black", "blanc" to "White", "gris" to "Grey", "rose" to "Pink", "rouge" to "Red", "bordeaux" to "Burgundy",
        "orange" to "Orange", "jaune" to "Yellow", "vert" to "Green", "kaki" to "Khaki", "bleu" to "Blue", "marine" to "Navy",
        "violet" to "Purple", "marron" to "Brown", "creme" to "Cream", "multicolore" to "Multi",
    )

    /** Deux couleurs au plus : la couleur de la fiche d'abord, puis le titre. */
    fun colors(a: Article): List<String> {
        val text = norm(a.color + " | " + a.title)
        return COLOR_WORDS.mapNotNull { (w, c) -> Regex(w).find(text)?.let { it.range.first to c } }
            .sortedBy { it.first }.map { it.second }.distinct().take(2)
    }

    private val STYLE_WORDS = listOf(
        "streetwear" to "Streetwear", "hip.?hop" to "Streetwear", "y2k" to "Y2K", "grunge" to "Grunge", "gothi" to "Goth", "\\bgoth\\b" to "Goth",
        "punk" to "Punk", "vintage" to "Vintage", "retro" to "Retro", "minimalis" to "Minimalist", "chic" to "Chic",
        "boheme" to "Bohemian", "boho" to "Bohemian", "classique" to "Classic", "romantique" to "Romantic", "edgy" to "Edgy",
        "casual" to "Casual", "sport" to "Sporty",
    )

    /** Trois styles au plus, tirés des mots de la fiche (titre et description). */
    fun styles(a: Article): List<String> {
        val text = norm(a.title + " " + a.description)
        return STYLE_WORDS.mapNotNull { (w, s) -> Regex(w).find(text)?.let { it.range.first to s } }
            .sortedBy { it.first }.map { it.second }.distinct().take(3)
    }

    fun values(a: Article, price: String, sku: String, shippingCents: Long?): Values = Values(
        group = group(a), category = "Jewelry", brand = "Other", condition = condition(a), type = type(a),
        colors = colors(a), styles = styles(a), occasions = listOf("Everyday"), age = "Modern", sku = sku, price = price,
        shippingPrice = shippingCents?.let { if (it % 100 == 0L) (it / 100).toString() else "%d.%02d".format(it / 100, it % 100) },
    )
}

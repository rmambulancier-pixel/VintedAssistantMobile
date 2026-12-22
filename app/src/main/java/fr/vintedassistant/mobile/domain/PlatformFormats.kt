package fr.vintedassistant.mobile.domain

/**
 * Formats par plateforme : longueur de titre conseillée, catégorie équivalente, et doublons (même fiche notée deux
 * fois en ligne sur une même plateforme). Les longueurs sont celles que l'utilisateur a fixées (Vinted moins de
 * 50 caractères) ou relevées (Opla 80 caractères, eBay 80).
 */
object PlatformFormats {
    val TITLE_MAX = mapOf(SalePlatform.VINTED to 50, SalePlatform.OPLA to 80, SalePlatform.EBAY to 80, SalePlatform.LEBONCOIN to 50, SalePlatform.DEPOP to DepopAd.TITLE_MAX)

    data class Check(val platform: SalePlatform, val title: String, val tooLong: Boolean, val category: String, val live: Int)

    /** Titre coupé au dernier mot entier qui tient. */
    fun fit(title: String, max: Int): String {
        val t = title.replace(Regex("\\s+"), " ").trim()
        if (t.length <= max) return t
        return t.take(max + 1).substringBeforeLast(' ').trimEnd(' ', '-', ',', '·').ifBlank { t.take(max) }
    }

    /** Texte de plusieurs lignes coupé au dernier mot entier qui tient. */
    fun fitText(text: String, max: Int): String =
        if (text.length <= max) text else text.take(max + 1).dropLastWhile { !it.isWhitespace() }.trimEnd().ifBlank { text.take(max) }

    /** Catégorie équivalente sur chaque plateforme, à partir du type de bijou. */
    fun category(article: Article, platform: SalePlatform): String {
        val leaf = OplaChoices.leaf(article)
        val gender = OplaChoices.gender(article)
        return when (platform) {
            SalePlatform.OPLA -> "$gender › Accessoires › Bijoux › $leaf"
            SalePlatform.VINTED -> "$gender › Accessoires › Bijoux › $leaf"
            SalePlatform.EBAY -> "Bijoux, montres › Bijoux fantaisie › $leaf"
            SalePlatform.LEBONCOIN -> "Mode › Montres & Bijoux"
            SalePlatform.DEPOP -> "$gender › Bijoux › $leaf"
            else -> leaf
        }
    }

    fun checks(article: Article, live: List<PlatformTally.Entry>): List<Check> = TITLE_MAX.map { (p, max) ->
        Check(p, fit(article.title, max), article.title.length > max, category(article, p), live.count { it.platform == p && article.id in it.articleIds })
    }

    /** Fiches notées en ligne plus d'une fois sur une même plateforme : (fiche, plateforme, nombre). */
    fun duplicates(live: List<PlatformTally.Entry>): List<Triple<Long, SalePlatform, Int>> =
        live.flatMap { e -> e.articleIds.map { it to e.platform } }.groupingBy { it }.eachCount()
            .filter { it.value > 1 }.map { Triple(it.key.first, it.key.second, it.value) }
}

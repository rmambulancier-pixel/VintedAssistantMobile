package fr.vintedassistant.mobile.domain

/**
 * Reprise des annonces Depop créées hors d'Étal (par Muse, depuis l'appli) : une liste de liens collée d'un coup,
 * chaque lien rapproché d'une fiche d'après les mots de son adresse (Depop y met le début de la description) et le
 * prix écrit sur la même ligne s'il y en a un. Rien n'est enregistré sans la confirmation de l'utilisateur.
 */
object DepopLinks {
    data class Row(val url: String, val words: String, val priceCents: Long?, val articleId: Long?, val score: Double)

    private val PRICE = Regex("""(\d{1,4})(?:[.,](\d{1,2}))?\s*€|€\s*(\d{1,4})(?:[.,](\d{1,2}))?""")

    fun plan(text: String, articles: List<Article>, listings: List<PlatformListing>): List<Row> {
        val known = listings.filter { SalePlatform.of(it.platform) == SalePlatform.DEPOP }.mapNotNull { DepopSite.productUrl(it.url) }.toSet()
        val onDepop = listings.filter { it.live && SalePlatform.of(it.platform) == SalePlatform.DEPOP }.map { it.articleId }.toSet()
        val free = articles.filter { it.status.inStock && it.id !in onDepop }
        val taken = HashSet<Long>()
        val seen = HashSet<String>()
        val rows = mutableListOf<Row>()
        text.lines().forEach { line ->
            Regex("""https?://(?:www\.)?depop\.com/products/[A-Za-z0-9_-]+/?""").findAll(line).forEach { m ->
                val url = DepopSite.productUrl(m.value) ?: return@forEach
                if (url in known || !seen.add(url)) return@forEach
                val words = url.removeSuffix("/").substringAfterLast('/').split('-').filter { it.length >= 3 && !it.all(Char::isDigit) && !looksLikeHash(it) }
                    .joinToString(" ")
                val price = PRICE.find(line)?.let { p ->
                    val e = (p.groupValues[1].ifEmpty { p.groupValues[3] }).toLong()
                    val c = (p.groupValues[2].ifEmpty { p.groupValues[4] }).padEnd(2, '0').take(2).ifEmpty { "00" }.toLong()
                    e * 100 + c
                }
                val best = free.filter { it.id !in taken }
                    .map { a -> a to StockLedger.similarity(words, a.title) + (if (price != null && a.priceCents == price) 0.2 else 0.0) }
                    .maxByOrNull { it.second }
                    ?.takeIf { it.second >= MIN }
                best?.first?.let { taken += it.id }
                rows += Row(url, words, price, best?.first?.id, best?.second ?: 0.0)
            }
        }
        return rows
    }

    const val MIN = 0.5

    /** Fin d'adresse Depop du genre « a1b2 » ou « 3f9c2e » : pas un mot de la description. */
    private fun looksLikeHash(w: String): Boolean = w.any(Char::isDigit) && w.any(Char::isLetter) && w.length <= 8
}

package fr.vintedassistant.mobile.domain

/**
 * Catalogue PDF des pièces en stock : choix des fiches, ordre et découpage en pages.
 * La mise en page elle-même (dessin du PDF) est dans ui/catalog ; ici, seulement ce qui se teste sans Android.
 */
object Catalog {
    enum class Sort(val label: String) { NEWEST("Plus récentes"), PRICE_UP("Prix croissant"), PRICE_DOWN("Prix décroissant") }

    data class Options(
        val title: String = "Mes bijoux disponibles",
        val showPrices: Boolean = true,
        val onlyWithPhoto: Boolean = true,
        val sort: Sort = Sort.NEWEST,
        /** Ligne libre en bas de chaque page (contact, conditions d'envoi). */
        val footer: String = "",
    )

    const val PER_PAGE = 6

    /** Fiches en stock (brouillons exclus, ils ne sont pas prêts à être montrées), dans l'ordre demandé. */
    fun select(articles: List<Article>, options: Options): List<Article> {
        val pool = articles.filter { it.status == ArticleStatus.ONLINE || it.status == ArticleStatus.RESERVED }
            .filter { !options.onlyWithPhoto || it.photos.isNotEmpty() }
        return when (options.sort) {
            Sort.NEWEST -> pool.sortedByDescending { it.createdAt }
            Sort.PRICE_UP -> pool.sortedBy { it.priceCents }
            Sort.PRICE_DOWN -> pool.sortedByDescending { it.priceCents }
        }
    }

    /** Pages de [PER_PAGE] pièces. Une liste vide donne zéro page. */
    fun <T> pages(items: List<T>): List<List<T>> = items.chunked(PER_PAGE)

    /** Légende d'une vignette : titre raccourci, et prix si demandé (« Réservé » plutôt qu'un prix). */
    fun caption(a: Article, showPrices: Boolean): Pair<String, String?> {
        val title = a.title.trim().let { if (it.length > 42) it.take(41).trimEnd() + "…" else it }
        val price = when {
            !showPrices -> null
            a.status == ArticleStatus.RESERVED -> "Réservé"
            else -> Money.formatEuros(a.priceCents)
        }
        return title to price
    }
}

package fr.vintedassistant.mobile.domain

import java.net.URI

/** Liens d'annonce reconnus, par plateforme : partage d'un lien vers l'appli, lecture de « Mes annonces ». */
object PlatformLinks {
    private val URL = Regex("""https?://[^\s<>"']+""")

    /** Motif d'un lien d'annonce (pas d'une page de recherche ni de profil). */
    fun adPattern(platform: SalePlatform): Regex? = when (platform) {
        SalePlatform.VINTED -> Regex("""vinted\.[a-z.]{2,6}/items/\d+""")
        SalePlatform.LEBONCOIN -> Regex("""leboncoin\.fr/(?:ad/)?[a-z0-9_\-]+/\d{6,}""")
        SalePlatform.EBAY -> Regex("""ebay\.[a-z.]{2,6}/itm/(?:[^/?]+/)?\d{9,}""")
        SalePlatform.OPLA -> Regex("""opla\.co/[^\s?#]+""")
        SalePlatform.DEPOP -> Regex("""depop\.com/products/[a-z0-9_\-]+""")
        else -> null
    }

    fun platformOf(url: String): SalePlatform? {
        val host = try { URI(url.trim()).host?.lowercase() } catch (e: Exception) { null } ?: return null
        return when {
            Regex("""(^|\.)vinted\.[a-z.]{2,6}$""").containsMatchIn(host) -> SalePlatform.VINTED
            host == "leboncoin.fr" || host.endsWith(".leboncoin.fr") -> SalePlatform.LEBONCOIN
            Regex("""(^|\.)ebay\.[a-z.]{2,6}$""").containsMatchIn(host) || host == "ebay.us" -> SalePlatform.EBAY
            host == "opla.co" || host.endsWith(".opla.co") -> SalePlatform.OPLA
            host == "depop.com" || host.endsWith(".depop.com") -> SalePlatform.DEPOP
            else -> null
        }
    }

    /** Premier lien de plateforme d'un texte partagé (« Regarde mon annonce : https://… »), sans paramètres de suivi. */
    fun extract(text: String): Pair<SalePlatform, String>? =
        URL.findAll(text).map { it.value.trimEnd('.', ',', ')', ';') }
            .mapNotNull { u -> platformOf(u)?.let { p -> p to (if (p == SalePlatform.VINTED) u else u.substringBefore('?')) } }
            .firstOrNull()

    /** Annonce lue sur une page de la plateforme (titre, prix affiché, lien). */
    data class Found(val url: String, val title: String, val priceCents: Long?)

    /** Annonce lue et fiche reconnue (null : aucune fiche ne correspond au titre). */
    data class Match(val found: Found, val article: Article?)

    /** Relie chaque annonce lue à la fiche dont le titre correspond le mieux (fiches non retirées). */
    fun match(found: List<Found>, articles: List<Article>): List<Match> {
        val pool = articles.filter { it.status != ArticleStatus.WITHDRAWN }
        return found.map { f -> Match(f, VintedNotificationClassifier.matchScored(f.title, pool).firstOrNull()?.first) }
    }

    /** Prix lu (« 10 € », « 12,50 € », « 1 200 € ») en centimes. */
    fun parsePrice(text: String): Long? =
        Money.parseEuros(text.replace(Regex("""[\s  ]"""), "").removeSuffix("€"))
}

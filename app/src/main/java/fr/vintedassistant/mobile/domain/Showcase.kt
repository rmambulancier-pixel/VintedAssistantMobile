package fr.vintedassistant.mobile.domain

import java.text.Normalizer

/**
 * Vitrine Facebook et Instagram : une publication montre un bijou et renvoie vers son annonce de vente. Étal prépare la
 * légende et les photos, Mickaël publie dans l'application. Ce n'est ni une annonce ni un lieu de vente : elle ne compte
 * ni dans le stock, ni dans les annonces, ni dans les prix. Calcul pur.
 */
object Showcase {
    enum class Channel(val label: String, val pkg: String) {
        FACEBOOK("Facebook", "com.facebook.katana"), INSTAGRAM("Instagram", "com.instagram.android"),
    }

    /** Publication notée par Mickaël. [saleUrl] : annonce vers laquelle elle renvoie, à [priceCents]. */
    data class Post(val at: Long, val articleId: Long, val title: String, val channel: Channel, val url: String, val saleUrl: String, val priceCents: Long)

    private const val SHIPPING = "Envoi postal ou relais uniquement."
    private const val BODY_MAX = 1500
    /** Un carrousel Instagram partagé depuis une autre application prend dix photos. */
    const val PHOTOS_MAX = 10

    /** De l'annonce la plus stable à celle dont le lien change à chaque republication. */
    private val LINK_ORDER = listOf(SalePlatform.EBAY, SalePlatform.LEBONCOIN, SalePlatform.OPLA, SalePlatform.DEPOP, SalePlatform.VINTED)
    private val HAND = Regex("""\bmains? propres?\b|\bremise en mains?\b|\bremise directe\b|\bsur place\b|\bvenir (chercher|recuperer)\b""")
    private val BRANDS = Regex("""(?<![a-z0-9])(pandora|swarovski|cartier|tiffany|chanel|dior|gucci|hermes|vuitton|bulgari|van cleef|messika|histoire d'or)(?![a-z0-9])""")

    private fun norm(text: String) = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace('’', '\'')

    /** Annonce en ligne de cette fiche, avec un vrai lien d'annonce ; null s'il n'y en a pas. */
    fun saleListing(article: Article, listings: List<PlatformListing>): PlatformListing? = listings.filter { l ->
        val p = SalePlatform.of(l.platform)
        l.live && l.articleId == article.id && l.url.startsWith("https://") && PlatformLinks.platformOf(l.url) == p &&
            PlatformLinks.adPattern(p)?.containsMatchIn(l.url) == true
    }.minByOrNull { LINK_ORDER.indexOf(SalePlatform.of(it.platform)) }

    fun priceOf(sale: PlatformListing, article: Article): Long = sale.priceCents ?: article.priceCents

    /** Phrases sur la remise en main propre retirées, même pour la refuser : la ligne d'envoi dit tout. */
    fun withoutHandDelivery(text: String): String = text.lines().mapNotNull { line ->
        if (!HAND.containsMatchIn(norm(line))) line
        else line.split(Regex("(?<=[.!?])\\s+")).filterNot { HAND.containsMatchIn(norm(it)) }.joinToString(" ").ifBlank { null }
    }.joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim()

    /** Le prix affiché est celui de l'annonce liée : c'est celui que l'acheteur paiera. */
    fun caption(channel: Channel, article: Article, sale: PlatformListing): String {
        val on = SalePlatform.of(sale.platform).label
        val body = withoutHandDelivery(article.description).let { t ->
            if (t.length <= BODY_MAX) t else t.take(BODY_MAX).substringBeforeLast(' ').trimEnd() + "…"
        }
        // Instagram ne rend pas cliquable un lien placé dans la légende.
        val link = if (channel == Channel.INSTAGRAM) "Pour l'acheter : lien de l'annonce $on en bio ou en story." else "Pour l'acheter : ${sale.url}"
        return listOf(article.title.trim(), body, "Prix : ${Money.formatEuros(priceOf(sale, article))} sur $on.\n$SHIPPING", link)
            .filter { it.isNotBlank() }.joinToString("\n\n")
    }

    /** Ce qui empêche de préparer la publication. [checked] : mentions déjà validées à la main ([WordingCheck]). */
    fun problems(article: Article, sale: PlatformListing?, checked: Set<String>): List<String> = buildList {
        if (sale == null) { add("Aucune annonce en ligne avec son lien : note-le d'abord dans « Mise en vente »."); return@buildList }
        if (priceOf(sale, article) <= 0) add("Prix de l'annonce manquant.")
        if (article.photos.isEmpty()) add("Aucune photo dans la fiche.")
        WordingCheck.open(article, checked).forEach { add("Mention à vérifier : « ${it.term} », ${it.why}.") }
        BRANDS.find(norm(article.title + "\n" + article.description))?.let { add("Le texte cite la marque « ${it.value} » : à retirer pour un bijou fantaisie.") }
    }

    private val FACEBOOK_POST = Regex("""^https://([a-z\-]+\.)?facebook\.com/(?!marketplace(/|$))[^\s?]*\w\S*$""")
    private val INSTAGRAM_POST = Regex("""^https://(www\.)?instagram\.com/([\w.]+/)?(p|reel)/[\w-]+""")

    /** Lien de la publication ; null si ce n'en est pas un (une annonce Marketplace est refusée). */
    fun postUrl(channel: Channel, text: String): String? = when (channel) {
        Channel.FACEBOOK -> text.trim().takeIf { FACEBOOK_POST.matches(it) }
        Channel.INSTAGRAM -> INSTAGRAM_POST.find(text.trim())?.value
    }

    enum class State(val advice: String) {
        OK("Renvoie vers une annonce en ligne."),
        GONE("L'annonce liée n'est plus en ligne : retire la publication ou corrige son lien."),
        PRICE("Le prix de l'annonce a changé : corrige la publication."),
    }

    /**
     * Une publication reste bonne tant que son annonce est en ligne pour une pièce en stock, même si l'exemplaire du début
     * est vendu : l'annonce est passée à une pièce identique ([ListingHandover]), l'acheteur la trouve toujours.
     */
    fun stateOf(post: Post, articles: List<Article>, listings: List<PlatformListing>): State {
        val prices = currentPrices(post, articles, listings)
        return if (prices.isEmpty()) State.GONE else if (post.priceCents !in prices) State.PRICE else State.OK
    }

    /** Prix actuels de l'annonce liée, pièces en stock seulement ; vide : elle n'est plus en ligne. */
    fun currentPrices(post: Post, articles: List<Article>, listings: List<PlatformListing>): List<Long> {
        val byId = articles.associateBy { it.id }
        return listings.filter { it.live && it.url == post.saleUrl }.mapNotNull { l -> byId[l.articleId]?.takeIf { it.status.inStock }?.let { priceOf(l, it) } }
    }
}

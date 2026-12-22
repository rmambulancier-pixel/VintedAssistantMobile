package fr.vintedassistant.mobile.domain

import java.text.Normalizer

/**
 * Vitrine Facebook et Instagram (Coffre#40, étape 1) : une publication montre un exemplaire et renvoie vers son annonce
 * de vente. Rien ne se vend ni ne se publie d'ici : Étal prépare, Mickael valide puis publie à la main. Calcul pur.
 */
object Showcase {
    val CHANNELS = SalePlatform.entries.filter { it.showcase }
    const val SHIPPING = "Envoi postal ou relais uniquement."
    const val MIN_PHOTOS = RelistPhotos.MIN_PHOTOS
    /** Rythme prudent, choix d'Étal et non règle de Meta : une publication par jour et par compte. */
    val PACE = RelistQueue.Config(minDelayMinutes = 12 * 60, dailyCap = 1)
    private const val BODY_MAX = 1500

    /** Annonces où l'acheteur peut payer, de la plus stable à celle dont le lien change à chaque republication. */
    private val LINK_ORDER = listOf(SalePlatform.EBAY, SalePlatform.LEBONCOIN, SalePlatform.OPLA, SalePlatform.DEPOP, SalePlatform.VINTED)

    private val HAND_DELIVERY = Regex("""\bmains? propres?\b|\bremise en mains?\b|\bremise directe\b|\bsur place\b|\bvenir chercher\b|\ba venir recuperer\b""")
    private val METAL = Regex("""\b(or|argent)\b""")
    private val NO_BRAND = setOf("", "sans marque", "aucune", "aucune marque", "autre", "non marque")
    /** Marques souvent citées à tort pour décrire un bijou fantaisie ; la marque de la fiche s'y ajoute. */
    private val BRANDS = listOf("pandora", "swarovski", "cartier", "tiffany", "chanel", "dior", "gucci", "hermes", "vuitton", "bulgari",
        "van cleef", "messika", "agatha", "histoire d'or")

    private fun norm(text: String) = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace('’', '\'')

    /** Annonce de vente en ligne de cet exemplaire, avec un vrai lien d'annonce ; null s'il n'y en a pas. */
    fun saleListing(article: Article, listings: List<PlatformListing>): PlatformListing? =
        listings.filter { l ->
            l.live && l.articleId == article.id && l.url.startsWith("https://") &&
                PlatformLinks.platformOf(l.url) == SalePlatform.of(l.platform) &&
                PlatformLinks.adPattern(SalePlatform.of(l.platform))?.containsMatchIn(l.url) == true
        }.minByOrNull { LINK_ORDER.indexOf(SalePlatform.of(it.platform)) }

    /** Phrases qui parlent de remise en main propre retirées, même pour la refuser : la ligne d'envoi dit tout. */
    fun withoutHandDelivery(text: String): String = text.lines().mapNotNull { line ->
        if (!HAND_DELIVERY.containsMatchIn(norm(line))) line
        else line.split(Regex("(?<=[.!?])\\s+")).filterNot { HAND_DELIVERY.containsMatchIn(norm(it)) }.joinToString(" ").ifBlank { null }
    }.joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim()

    /** Ce que le texte ne doit pas dire. L'utilisateur corrige sa fiche : Étal ne réécrit pas une description à sa place. */
    fun textProblems(text: String, brand: String): List<String> = buildList {
        val t = norm(text)
        if (HAND_DELIVERY.containsMatchIn(t)) add("Le texte parle de remise en main propre : à retirer.")
        METAL.findAll(t).map { it.value }.distinct().forEach {
            add("Le texte contient le mot « $it » : écris « ${if (it == "or") "doré" else "argenté"} » pour du fantaisie.")
        }
        (BRANDS + norm(brand).trim()).filter { it !in NO_BRAND }.distinct()
            .filter { Regex("(?<![a-z0-9])" + Regex.escape(it) + "(?![a-z0-9])").containsMatchIn(t) }
            .forEach { add("Le texte cite la marque « $it » : à retirer.") }
    }

    fun photoProblems(photos: List<String>, clasp: String?, real: Boolean): List<String> = buildList {
        val n = photos.distinct().size
        if (n < MIN_PHOTOS) add("Il faut au moins $MIN_PHOTOS photos de cet exemplaire ($n pour l'instant).")
        if (clasp == null || clasp !in photos) add("Indique quelle photo montre le fermoir.")
        if (!real) add("Confirme que ce sont les photos réelles de cet exemplaire.")
    }

    /** Paquet prêt à publier ; [draft] null tant que l'exemplaire n'a pas d'annonce de vente où renvoyer. */
    data class Pack(val draft: RelistQueue.Draft?, val sale: PlatformListing?, val problems: List<String>)

    /** Le prix affiché est celui de l'annonce de vente liée : c'est celui que l'acheteur paiera. */
    fun pack(channel: SalePlatform, article: Article, description: String, listings: List<PlatformListing>): Pack {
        require(channel.showcase) { "Canal de vente, pas une vitrine" }
        if (article.status != ArticleStatus.ONLINE)
            return Pack(null, null, listOf("Seul un exemplaire en stock et en vente peut être mis en vitrine."))
        val sale = saleListing(article, listings)
            ?: return Pack(null, null, listOf("Aucune annonce de vente en ligne avec son lien : enregistre-la d'abord dans « Mise en vente »."))
        val on = SalePlatform.of(sale.platform).label
        val price = sale.priceCents ?: article.priceCents
        val body = PlatformFormats.fitText(withoutHandDelivery(description), BODY_MAX)
        val caption = listOf(
            article.title.trim(), body, "Prix : ${Money.formatEuros(price)} sur $on.\n$SHIPPING",
            // Instagram ne rend pas cliquable un lien placé dans la légende.
            if (channel == SalePlatform.INSTAGRAM) "Pour l'acheter : lien de l'annonce $on en bio ou en story." else "Pour l'acheter : ${sale.url}",
        ).filter { it.isNotBlank() }.joinToString("\n\n")
        val problems = buildList {
            if (price <= 0) add("Prix de l'annonce $on manquant.")
            if (body.isBlank()) add("Description vide : décris le bijou dans la fiche.")
            addAll(textProblems(article.title + "\n" + body, article.brand))
        }
        return Pack(RelistQueue.Draft(article.title.trim(), caption, price), sale, problems)
    }

    private val FACEBOOK_POST = Regex("""^https://((www|m|web)\.)?facebook\.com/(?!marketplace(/|$))[^\s?]*\w\S*$""")
    private val INSTAGRAM_POST = Regex("""^https://(www\.)?instagram\.com/([\w.]+/)?(p|reel)/[\w-]+""")

    /** Lien de la publication, nettoyé ; null si ce n'en est pas un (une annonce Marketplace est refusée). */
    fun postUrl(channel: SalePlatform, text: String): String? = when (channel) {
        SalePlatform.FACEBOOK -> text.trim().takeIf { FACEBOOK_POST.matches(it) }
        SalePlatform.INSTAGRAM -> INSTAGRAM_POST.find(text.trim())?.value
        else -> null
    }

    /** Publication encore en ligne alors que son exemplaire n'est plus en vente : vendu, retiré ou repassé en brouillon. */
    fun toRemove(post: PlatformListing, article: Article): Boolean =
        post.live && SalePlatform.of(post.platform).showcase && article.status != ArticleStatus.ONLINE && article.status != ArticleStatus.RESERVED

    /** L'annonce vers laquelle renvoie la publication ([PlatformListing.externalId]) n'est plus en ligne à cette adresse. */
    fun deadLink(post: PlatformListing, listings: List<PlatformListing>): Boolean =
        post.live && post.externalId.isNotBlank() && listings.none { it.live && it.articleId == post.articleId && it.url == post.externalId }
}

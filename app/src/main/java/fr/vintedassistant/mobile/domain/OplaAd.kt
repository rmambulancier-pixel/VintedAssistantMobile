package fr.vintedassistant.mobile.domain

/**
 * Annonce pour Opla, à copier dans son appli. Opla est une plateforme de seconde main proche de Vinted (acheteur qui
 * paie la protection et l'envoi, 0 % de commission vendeur) : même titre et même prix que sur Vinted, description
 * sans la ligne de hashtags. Rien n'est envoyé à Opla par Étal (conditions d'utilisation d'Opla, article 17).
 */
object OplaAd {
    /** Titre : celui de la fiche, sans espaces superflus. */
    fun title(article: Article): String = article.title.trim().replace(Regex("""\s+"""), " ")

    /** Description : celle de la fiche, sans les lignes de hashtags (inutiles sur Opla). */
    fun description(article: Article): String =
        article.description.lines()
            .filterNot { line -> line.isNotBlank() && line.trim().split(Regex("""\s+""")).all { it.startsWith("#") } }
            .joinToString("\n").trim()

    /** Prix à saisir dans Opla : « 9,90 ». */
    fun price(article: Article): String = Money.formatPlain(article.priceCents)
}

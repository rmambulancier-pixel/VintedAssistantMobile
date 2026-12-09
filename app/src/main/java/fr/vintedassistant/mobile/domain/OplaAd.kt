package fr.vintedassistant.mobile.domain

/**
 * Annonce pour Opla, à coller dans son site (« Opla intégré ») ou son appli. Opla est une plateforme de seconde main proche de Vinted (acheteur qui
 * paie la protection et l'envoi, 0 % de commission vendeur) : même titre et même prix que sur Vinted, description
 * sans la ligne de hashtags. Sans la bêta « Remplir », Étal ne met rien dans Opla (conditions d'utilisation, article 17).
 */
object OplaAd {
    /** Titre : celui de la fiche, sans espaces superflus. */
    fun title(article: Article): String = article.title.trim().replace(Regex("""\s+"""), " ")

    /** Description : celle de la fiche, sans les lignes de hashtags (inutiles sur Opla). */
    fun description(article: Article): String =
        article.description.lines()
            .filterNot { line -> line.isNotBlank() && line.trim().split(Regex("""\s+""")).all { it.startsWith("#") } }
            .joinToString("\n").trim()

    /** Prix affiché : « 9,90 ». */
    fun price(article: Article): String = Money.formatPlain(article.priceCents)

    /**
     * Prix à mettre dans le champ d'Opla : « 7,00 », comme son modèle « 0,00 ». Relevé du 9 décembre : le champ est un
     * texte en saisie décimale, et « 7 » y était effacé.
     */
    fun fieldPrice(article: Article): String {
        val c = article.priceCents
        return "${c / 100}," + (c % 100).toString().padStart(2, '0')
    }
}

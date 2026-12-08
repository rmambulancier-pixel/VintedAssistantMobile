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
     * Prix à coller dans le champ d'Opla : « 9.90 », ou « 12 » en euros ronds. Un champ numérique de page web refuse
     * la virgule ; le point passe partout.
     */
    fun fieldPrice(article: Article): String {
        val c = article.priceCents
        return if (c % 100 == 0L) (c / 100).toString() else String.format(java.util.Locale.ROOT, "%d.%02d", c / 100, c % 100)
    }
}

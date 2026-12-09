package fr.vintedassistant.mobile.domain

/**
 * Le site opla.co dans « Opla intégré » : ses pages utiles et ce qui reste dans Étal quand on y navigue.
 * Le site est affiché tel quel. Hors bêta « Remplir », Étal n'y lit rien et n'y ajoute qu'une correction d'affichage : les conditions
 * d'utilisation d'Opla (article 17) interdisent, sans son accord écrit, tout logiciel ou script qui agit sur Opla à la
 * place de l'utilisateur, création d'annonce comprise.
 */
object OplaSite {
    const val HOME = "https://www.opla.co/"
    const val SELL = "https://www.opla.co/sell/create"
    const val LISTINGS = "https://www.opla.co/account/listings"
    const val MESSAGES = "https://www.opla.co/messages"

    private val OPLA_HOST = Regex("""(^|\.)opla\.co$""")

    /** Boutiques d'applications et réseaux sociaux : ouverts dans leur appli ou le navigateur, hors d'Étal. */
    private val OUTSIDE = Regex(
        """(^|\.)(play\.google\.com|apps\.apple\.com|itunes\.apple\.com|instagram\.com|tiktok\.com|twitter\.com|x\.com|""" +
            """linkedin\.com|youtube\.com|youtu\.be|pinterest\.[a-z.]+|whatsapp\.com|wa\.me|snapchat\.com)$""",
    )
    private val PRODUCT = Regex("""https://(www\.)?opla\.co/product/[^/?#\s]+""")
    private val LINK = Regex("""https://([a-z0-9-]+\.)*opla\.co(/[^\s<>"']*)?""", RegexOption.IGNORE_CASE)

    fun isOplaHost(host: String?): Boolean = host != null && OPLA_HOST.containsMatchIn(host.lowercase())

    /**
     * Page gardée dans Étal : toute adresse https (Opla, et les pages de connexion par lesquelles il passe), sauf les
     * boutiques d'applications et les réseaux sociaux. Le reste (autres schémas, http) s'ouvre hors d'Étal.
     */
    fun staysInApp(scheme: String?, host: String?): Boolean =
        scheme.equals("https", ignoreCase = true) && !host.isNullOrBlank() && !OUTSIDE.containsMatchIn(host.lowercase())

    /** Page du formulaire de vente (/sell/...) : la seule où Étal propose ou dépose les photos d'une fiche. */
    fun isSellForm(url: String?): Boolean =
        url != null && Regex("""^https://([a-z0-9-]+\.)*opla\.co/sell/""", RegexOption.IGNORE_CASE).containsMatchIn(url.trim())

    /** Adresse d'une annonce Opla (page produit), sans paramètres ; null sur les autres pages. */
    fun productUrl(url: String?): String? = url?.let { PRODUCT.find(it.trim())?.value }

    /** Premier lien opla.co d'un texte copié (lien de connexion reçu par e-mail, annonce partagée). */
    fun linkIn(text: String?): String? = text?.let { LINK.find(it)?.value?.trimEnd('.', ',', ')', ';', ']') }
}

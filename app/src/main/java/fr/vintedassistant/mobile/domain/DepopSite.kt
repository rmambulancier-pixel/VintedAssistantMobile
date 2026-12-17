package fr.vintedassistant.mobile.domain

/**
 * Adresses du site Depop pour « Depop intégré ». Depop dit qu'on peut publier depuis son site (« Sell », Selling Hub) ;
 * la page de création d'annonce et le Selling Hub sont donnés ici d'après le site, à confirmer sur le téléphone.
 */
object DepopSite {
    const val HOME = "https://www.depop.com/"
    const val SELL = "https://www.depop.com/products/create/"
    const val HUB = "https://www.depop.com/sellinghub/"

    private val PRODUCT = Regex("""https?://(?:www\.)?depop\.com/products/([A-Za-z0-9_-]+)/?""")
    private val NOT_PRODUCT = setOf("create", "edit", "new")
    private val LINK = Regex("""https?://(?:www\.)?depop\.com/\S+""")

    /** Navigation gardée dans Étal : le web (connexion, vérifications comprises), sauf les boutiques d'applis. */
    fun staysInApp(scheme: String?, host: String?): Boolean {
        if (scheme != "https" && scheme != "http") return false
        val h = host.orEmpty().lowercase()
        return h != "play.google.com" && h != "apps.apple.com" && h != "itunes.apple.com"
    }

    /** Adresse propre d'une annonce Depop, null pour une autre page. */
    fun productUrl(url: String?): String? {
        val m = PRODUCT.find(url.orEmpty()) ?: return null
        val slug = m.groupValues[1]
        if (slug in NOT_PRODUCT) return null
        return "https://www.depop.com/products/$slug/"
    }

    /** Formulaire de vente ou d'édition : là, Étal propose les photos de la fiche. */
    fun isSellForm(url: String?): Boolean {
        val u = url.orEmpty()
        return u.contains("depop.com/products/create") || u.contains("/edit") || u.contains("sellinghub")
    }

    fun linkIn(text: String?): String? = LINK.find(text.orEmpty())?.value?.trimEnd('.', ',', ')')

    /**
     * Agent « ordinateur » : Depop propose la publication sur son site surtout pour ordinateur. Même moteur, même
     * version ; seule la mention d'appareil mobile change, comme le mode « Version pour ordinateur » d'un navigateur.
     */
    fun desktopAgent(mobile: String): String {
        val chrome = Regex("""Chrome/[\d.]+""").find(mobile)?.value ?: "Chrome/131.0.0.0"
        return "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) $chrome Safari/537.36"
    }

    /** Prix pour le champ de Depop : « 10 » ou « 9.90 » (point décimal, accepté aussi en français). */
    fun fieldPrice(article: Article): String {
        val c = article.priceCents
        return if (c % 100 == 0L) (c / 100).toString() else "%d.%02d".format(c / 100, c % 100)
    }

    /** Texte à coller dans la description Depop : titre court en première ligne, puis la description. */
    fun description(article: Article): String =
        (DepopAd.title(article) + "\n\n" + DepopAd.description(article.description)).trim()
}

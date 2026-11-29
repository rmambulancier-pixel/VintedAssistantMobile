package fr.vintedassistant.mobile.domain

/**
 * Applications de vente dont les notifications sont lues : Vinted, Leboncoin et eBay.
 */
object SellerApps {
    const val VINTED = VINTED_PACKAGE
    const val LEBONCOIN = "fr.leboncoin"
    const val EBAY = "com.ebay.mobile"

    val packages = setOf(VINTED, LEBONCOIN, EBAY)

    /** Plateforme (libellé de [SalePlatform]) d'une application, null si elle n'est pas suivie. */
    fun platformOf(pkg: String): String? = when (pkg) {
        VINTED -> SalePlatform.VINTED.label
        LEBONCOIN -> SalePlatform.LEBONCOIN.label
        EBAY -> SalePlatform.EBAY.label
        else -> null
    }

    /** Application à ouvrir pour une plateforme. */
    fun packageOf(platform: String): String = when (SalePlatform.of(platform)) {
        SalePlatform.LEBONCOIN -> LEBONCOIN
        SalePlatform.EBAY -> EBAY
        else -> VINTED
    }

    /** Garder cette notification ? Celles des applications suivies, toutes. */
    fun keep(pkg: String, title: String, text: String, articles: List<Article>): Boolean = pkg in packages

    /**
     * Une vente peut être enregistrée seule à partir de la notification (paiement passé par la plateforme).
     * eBay : non, ses ventes arrivent par son API (prix exact, sans doublon).
     */
    fun autoSale(platform: String): Boolean = SalePlatform.of(platform) in setOf(SalePlatform.VINTED, SalePlatform.LEBONCOIN)
}

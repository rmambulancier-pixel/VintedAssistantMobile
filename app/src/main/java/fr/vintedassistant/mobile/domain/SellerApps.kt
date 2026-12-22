package fr.vintedassistant.mobile.domain

/**
 * Applications de vente dont les notifications sont lues : Vinted, Leboncoin, eBay, Opla et Depop.
 */
object SellerApps {
    const val VINTED = VINTED_PACKAGE
    const val LEBONCOIN = "fr.leboncoin"
    const val EBAY = "com.ebay.mobile"
    const val OPLA = "co.opla.app"
    const val DEPOP = "com.depop"

    /** Vitrine (Coffre#40) : applications ouvertes pour publier, notifications jamais lues (conversations privées). */
    const val FACEBOOK = "com.facebook.katana"
    const val INSTAGRAM = "com.instagram.android"

    val packages = setOf(VINTED, LEBONCOIN, EBAY, OPLA, DEPOP)

    /** Plateforme (libellé de [SalePlatform]) d'une application, null si elle n'est pas suivie. */
    fun platformOf(pkg: String): String? = when (pkg) {
        VINTED -> SalePlatform.VINTED.label
        LEBONCOIN -> SalePlatform.LEBONCOIN.label
        EBAY -> SalePlatform.EBAY.label
        OPLA -> SalePlatform.OPLA.label
        DEPOP -> SalePlatform.DEPOP.label
        else -> null
    }

    /** Application à ouvrir pour une plateforme. */
    fun packageOf(platform: String): String = when (SalePlatform.of(platform)) {
        SalePlatform.LEBONCOIN -> LEBONCOIN
        SalePlatform.EBAY -> EBAY
        SalePlatform.OPLA -> OPLA
        SalePlatform.DEPOP -> DEPOP
        SalePlatform.FACEBOOK -> FACEBOOK
        SalePlatform.INSTAGRAM -> INSTAGRAM
        else -> VINTED
    }

    /** Garder cette notification ? Celles des applications suivies, toutes. */
    fun keep(pkg: String, title: String, text: String, articles: List<Article>): Boolean = pkg in packages

    /**
     * Une vente peut être enregistrée seule à partir de la notification (paiement passé par la plateforme).
     * eBay : non, ses ventes arrivent par son API (prix exact, sans doublon). Opla : non plus tant que le texte de
     * ses notifications n'a pas été vu, ni Depop ; la vente se note d'un appui depuis la cloche.
     */
    fun autoSale(platform: String): Boolean = SalePlatform.of(platform) in setOf(SalePlatform.VINTED, SalePlatform.LEBONCOIN)
}

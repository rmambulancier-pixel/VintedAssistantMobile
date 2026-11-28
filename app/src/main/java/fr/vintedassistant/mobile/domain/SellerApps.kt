package fr.vintedassistant.mobile.domain

/**
 * Applications de vente dont les notifications sont lues. Vinted et Leboncoin : toutes leurs notifications.
 * Facebook et Messenger servent aussi à la vie privée : seules les notifications qui parlent de Marketplace ou
 * citent une fiche en stock sont gardées, le reste est ignoré sans être enregistré.
 */
object SellerApps {
    const val VINTED = VINTED_PACKAGE
    const val LEBONCOIN = "fr.leboncoin"
    const val FACEBOOK = "com.facebook.katana"
    const val MESSENGER = "com.facebook.orca"

    val packages = setOf(VINTED, LEBONCOIN, FACEBOOK, MESSENGER)

    /** Plateforme (libellé de [SalePlatform]) d'une application, null si elle n'est pas suivie. */
    fun platformOf(pkg: String): String? = when (pkg) {
        VINTED -> SalePlatform.VINTED.label
        LEBONCOIN -> SalePlatform.LEBONCOIN.label
        FACEBOOK, MESSENGER -> SalePlatform.FACEBOOK.label
        else -> null
    }

    /** Application à ouvrir pour une plateforme. */
    fun packageOf(platform: String): String = when (SalePlatform.of(platform)) {
        SalePlatform.LEBONCOIN -> LEBONCOIN
        SalePlatform.FACEBOOK -> FACEBOOK
        else -> VINTED
    }

    /** Garder cette notification ? Toujours pour Vinted et Leboncoin ; pour Facebook, seulement Marketplace ou une fiche citée. */
    fun keep(pkg: String, title: String, text: String, articles: List<Article>): Boolean = when (pkg) {
        VINTED, LEBONCOIN -> true
        FACEBOOK, MESSENGER -> Regex("marketplace", RegexOption.IGNORE_CASE).containsMatchIn("$title $text") ||
            VintedNotificationClassifier.matchArticle("$title $text", articles) != null
        else -> false
    }

    /** Une vente peut être enregistrée seule à partir de la notification (paiement passé par la plateforme). */
    fun autoSale(platform: String): Boolean = SalePlatform.of(platform) in setOf(SalePlatform.VINTED, SalePlatform.LEBONCOIN)
}

package fr.vintedassistant.mobile.domain

/**
 * Ce que les notifications à actions rapides signalent, et quand : annonces qui stagnent (baisse possible) et
 * réassort (modèle qui se vend, presque plus de stock). Sans Android, testé à part.
 */
object QuickPicks {
    const val STALE_EVERY_DAYS = 3
    const val RESTOCK_EVERY_DAYS = 7

    /** Annonces à signaler : une baisse est possible ; eBay laissé de côté quand la baisse automatique s'en charge. */
    fun stale(items: List<StaleListings.Item>, ebayAuto: Boolean): List<StaleListings.Item> =
        items.filter { it.suggestedCents != null && !(ebayAuto && SalePlatform.of(it.listing.platform) == SalePlatform.EBAY) }

    fun signature(items: List<StaleListings.Item>): String = items.map { StaleListings.markKey(it.listing) }.sorted().joinToString(",")

    /** Nouvelle liste, ou même liste signalée il y a [STALE_EVERY_DAYS] jours ou plus. */
    fun shouldNotify(signature: String, lastSignature: String?, lastAt: Long, now: Long): Boolean =
        signature.isNotEmpty() && (signature != lastSignature || now - lastAt >= STALE_EVERY_DAYS * DAY_MS)

    /** Premier modèle à racheter qui n'est ni repoussé (« Plus tard ») ni signalé depuis moins d'une semaine. */
    fun restock(advice: List<Restock.Advice>, snoozedUntil: (String) -> Long, lastNotified: (String) -> Long, now: Long): Restock.Advice? =
        advice.firstOrNull { snoozedUntil(it.key) <= now && now - lastNotified(it.key) >= RESTOCK_EVERY_DAYS * DAY_MS }

    /** Ligne courte d'une annonce qui stagne : « eBay · Bracelet ange : 10,00 € → 9,00 € (24 j) ». */
    fun line(item: StaleListings.Item): String =
        "${SalePlatform.of(item.listing.platform).label} · ${item.article.title.take(32)} : ${Money.formatEuros(item.priceCents)} → " +
            "${Money.formatEuros(item.suggestedCents ?: item.priceCents)} (${item.days} j)"
}

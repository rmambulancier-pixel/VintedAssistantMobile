package fr.vintedassistant.mobile.domain

import java.time.Instant
import java.time.ZoneId

data class RepublishSettings(
    /** Âge minimal de la dernière mise en ligne avant de republier. */
    val minAgeDays: Int,
    /** Nombre maximal de republications par jour. */
    val maxPerDay: Int,
)

data class RepublishPlan(
    val today: List<Article>,
    val doneToday: Int,
    val remainingQuota: Int,
    /** Articles en ligne qui seront éligibles plus tard (pas encore assez anciens). */
    val waiting: Int,
    /** Annonces assez anciennes à améliorer sur place avant toute republication. */
    val updates: List<ListingHygiene.Advice> = emptyList(),
    /** Fiches du plan dont le même bijou a été mis en ligne récemment. */
    val close: Map<Long, ListingHygiene.Close> = emptyMap(),
    /** Parmi [waiting] : annonces mises à jour sur place, qui attendent avant d'être reproposées. */
    val afterUpdate: Int = 0,
    /** Annonces à republier que le plafond du jour repousse. */
    val beyondCap: Int = 0,
    /** Moment où la prochaine annonce en attente sera reproposée. */
    val nextAt: Long? = null,
) {
    /** Pourquoi « À republier aujourd'hui » est vide, avec ce que comptent les cases du haut. */
    fun emptyReason(minAgeDays: Int, zone: ZoneId = ZoneId.systemDefault()): String {
        fun ads(n: Int) = if (n == 1) "1 annonce Vinted" else "$n annonces Vinted"
        val recent = waiting - afterUpdate
        val facts = listOfNotNull(
            "Plafond du jour atteint.".takeIf { remainingQuota == 0 },
            beyondCap.takeIf { it > 0 }?.let { "${ads(it)} à republier un autre jour." },
            updates.size.takeIf { it > 0 }?.let { "${ads(it)} à mettre à jour sur place d'abord." },
            recent.takeIf { it > 0 }?.let { "${ads(it)} en ligne depuis moins de $minAgeDays jours." },
            afterUpdate.takeIf { it > 0 }?.let { "${ads(it)} en attente après une mise à jour sur place." },
        )
        val next = nextAt?.let {
            "La prochaine sera reproposée le " + Instant.ofEpochMilli(it).atZone(zone).toLocalDate()
                .format(java.time.format.DateTimeFormatter.ofPattern("EEEE d MMMM", java.util.Locale.FRANCE)).replace(" 1 ", " 1er ") + "."
        }
        return (listOf("Rien à republier aujourd'hui.") + facts.ifEmpty { listOf("Aucune annonce Vinted en ligne.") } + listOfNotNull(next)).joinToString(" ")
    }
}

object RepublishPlanner {
    /** Ancienneté minimale, non réglable en dessous. */
    const val MIN_AGE_DAYS = 7

    /**
     * Plan du jour : articles en ligne dont la dernière mise en avant date d'au moins
     * [RepublishSettings.minAgeDays] jours, les plus anciens d'abord, dans la limite du quota restant.
     * Date inconnue (annonce importée depuis Vinted) : considérée comme ancienne, donc prioritaire.
     * Une fiche en ligne seulement sur eBay ou Leboncoin n'a rien à republier sur Vinted.
     */
    fun plan(
        articles: List<Article>,
        republishedTimestamps: List<Long>,
        settings: RepublishSettings,
        now: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        /** Annonces en ligne (Vinted d'avant le suivi comprises) : seules les fiches en ligne sur Vinted sont republiées. */
        listings: List<PlatformListing>? = null,
        /** Tri entre mise à jour sur place et republication ; null : tout est republiable. */
        advise: ((Article) -> ListingHygiene.Advice)? = null,
    ): RepublishPlan {
        val dayStart = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
        val doneToday = republishedTimestamps.count { it >= dayStart }
        val quota = (settings.maxPerDay - doneToday).coerceAtLeast(0)
        val threshold = now - settings.minAgeDays.toLong() * DAY_MS
        val onVinted = listings?.filter { it.live && SalePlatform.of(it.platform) == SalePlatform.VINTED }?.map { it.articleId }?.toSet()
        val online = articles.filter { it.status == ArticleStatus.ONLINE && (onVinted == null || it.id in onVinted) }
        val eligible = online.filter { (it.lastVisibleAt ?: 0L) <= threshold }.sortedBy { it.lastVisibleAt ?: 0L }
        val advice = eligible.map { advise?.invoke(it) ?: ListingHygiene.Advice(it, ListingHygiene.Route.REPUBLISH) }.groupBy { it.route }
        val ready = advice[ListingHygiene.Route.REPUBLISH].orEmpty()
        val today = ready.take(quota)
        val held = advice[ListingHygiene.Route.WAIT].orEmpty()
        val recent = online.mapNotNull { a -> a.lastVisibleAt?.takeIf { it > threshold } }
        return RepublishPlan(
            today = today.map { it.article },
            doneToday = doneToday,
            remainingQuota = quota,
            waiting = online.size - eligible.size + held.size,
            updates = advice[ListingHygiene.Route.UPDATE].orEmpty(),
            close = today.mapNotNull { a -> a.close?.let { a.article.id to it } }.toMap(),
            afterUpdate = held.size,
            beyondCap = ready.size - today.size,
            nextAt = (recent.map { it + settings.minAgeDays * DAY_MS } + held.mapNotNull { it.until }).minOrNull(),
        )
    }
}

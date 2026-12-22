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
)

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
    ): RepublishPlan {
        val dayStart = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
        val doneToday = republishedTimestamps.count { it >= dayStart }
        val quota = (settings.maxPerDay - doneToday).coerceAtLeast(0)
        val threshold = now - settings.minAgeDays.toLong() * DAY_MS
        val onVinted = listings?.filter { it.live && SalePlatform.of(it.platform) == SalePlatform.VINTED }?.map { it.articleId }?.toSet()
        val online = articles.filter { it.status == ArticleStatus.ONLINE && (onVinted == null || it.id in onVinted) }
        val eligible = online.filter { (it.lastVisibleAt ?: 0L) <= threshold }.sortedBy { it.lastVisibleAt ?: 0L }
        return RepublishPlan(
            today = eligible.take(quota),
            doneToday = doneToday,
            remainingQuota = quota,
            waiting = online.size - eligible.size,
        )
    }
}

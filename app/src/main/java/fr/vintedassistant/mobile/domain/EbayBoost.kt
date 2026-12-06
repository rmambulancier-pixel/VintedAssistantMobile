package fr.vintedassistant.mobile.domain

import java.time.Instant
import java.time.ZoneId

/**
 * Relance des annonces eBay, par l'API officielle : ce qui se décide sans réseau, testé à part.
 *
 * Une annonce sans vente depuis [EVERY_DAYS] jours est relancée. Deux leviers, en alternance :
 * - la remise en ligne (l'annonce est terminée puis republiée tout de suite : nouveau numéro, badge
 *   « À peine mis en vente », envoi dans les alertes des recherches sauvegardées) ;
 * - la baisse de prix (environ 10 %, jamais sous le plancher ni sous le coût + 1 €).
 * Une annonce suivie par des acheteurs (favoris, panier) n'est jamais remise en ligne : ils la perdraient.
 * Avec les statistiques d'eBay, le levier suit la cause : peu vue, remise en ligne ; vue mais pas achetée, baisse.
 *
 * Chaque remise en ligne compte de nouveau dans la limite de vente mensuelle d'eBay (objets et montant) et dans les
 * 150 annonces gratuites du mois : les remises en ligne automatiques s'arrêtent avant ces limites.
 */
object EbayBoost {
    const val EVERY_DAYS = 21
    /** Remises en ligne au plus par mois (garde pour les 150 annonces gratuites, renouvellements compris). */
    const val MONTH_RELIST_CAP = 40
    const val FREE_LISTINGS = 150
    /** Annonces gratuites gardées de côté (renouvellements, nouvelles annonces). */
    const val FREE_MARGIN = 10
    /** Objets gardés de côté sous la limite de vente. */
    const val LIMIT_MARGIN = 2
    /** Remises en ligne au plus par passage automatique. */
    const val RELISTS_PER_RUN = 5

    enum class Action { RELIST, DROP, WAIT }

    /** Statistiques eBay d'une annonce sur 30 jours. */
    data class Stats(val impressions: Int, val views: Int, val sales: Int)

    /** Annonce eBay connue d'Étal (un SKU, une ou plusieurs pièces). */
    data class Group(
        val sku: String,
        val offerId: String,
        val listingId: String?,
        val pieces: List<Article>,
        val rows: List<PlatformListing>,
        val priceCents: Long,
        /** Dernière action : publication, remise en ligne ou baisse. */
        val since: Long,
        val lastRelist: Long,
        val lastDrop: Long,
        val interested: Boolean,
        val stats: Stats?,
    ) {
        val quantity: Int get() = pieces.size
        val lead: Article get() = pieces.first()
        val valueCents: Long get() = priceCents * quantity
        /** Prix le plus bas autorisé : plancher de la fiche, sinon coût le plus élevé du groupe + 1 €. */
        val floorCents: Long get() = maxOf(pieces.mapNotNull { it.floorPriceCents }.maxOrNull() ?: 0L, pieces.maxOf { it.costCents } + 100)
        val dropTo: Long? get() = StaleListings.suggest(priceCents, pieces.maxOf { it.costCents }, pieces.mapNotNull { it.floorPriceCents }.maxOrNull())
    }

    data class Advice(val group: Group, val action: Action, val days: Int, val reason: String) {
        /** Remise en ligne permise : jamais quand des acheteurs suivent l'annonce. */
        val relistAllowed: Boolean get() = !group.interested
        val dropTo: Long? get() = group.dropTo
    }

    /**
     * Annonces eBay en ligne, regroupées par SKU. [lastRelist] par SKU, [lastDrop] par ligne (baisse ou « Plus tard »
     * notés), [interested] : numéros d'annonce signalés par eBay, [stats] : par numéro d'annonce.
     */
    fun groups(
        articles: List<Article>,
        rows: List<PlatformListing>,
        lastRelist: (String) -> Long = { 0L },
        lastDrop: (PlatformListing) -> Long = { 0L },
        interested: Set<String> = emptySet(),
        stats: Map<String, Stats> = emptyMap(),
    ): List<Group> {
        val byId = articles.associateBy { it.id }
        return rows.filter { it.live && SalePlatform.of(it.platform) == SalePlatform.EBAY && it.sku.isNotBlank() }
            .groupBy { it.sku }
            .mapNotNull { (sku, g) ->
                val pieces = g.mapNotNull { byId[it.articleId] }.filter { it.status != ArticleStatus.SOLD }
                if (pieces.isEmpty()) return@mapNotNull null
                val head = g.firstOrNull { it.externalId.isNotBlank() } ?: return@mapNotNull null
                val listingId = g.firstNotNullOfOrNull { EbayAutopilot.listingIdOf(it.url) }
                val relist = lastRelist(sku)
                val drop = g.maxOf { lastDrop(it) }
                Group(
                    sku = sku, offerId = head.externalId, listingId = listingId, pieces = pieces, rows = g,
                    priceCents = g.firstNotNullOfOrNull { it.priceCents } ?: pieces.first().priceCents,
                    // L'âge de l'annonce eBay : sa ligne la plus ancienne. Une pièce ajoutée à l'annonce ne la rajeunit pas
                    // (même annonce chez eBay) ; une remise en ligne remet toutes les lignes à la date du jour.
                    since = maxOf(g.minOf { it.publishedAt }, relist, drop),
                    lastRelist = relist, lastDrop = drop,
                    interested = listingId != null && listingId in interested,
                    stats = listingId?.let { stats[it] },
                )
            }
            .sortedBy { it.since }
    }

    /** Médiane des impressions des annonces qui ont des statistiques (au moins 3), sinon null. */
    fun medianImpressions(groups: List<Group>): Int? {
        val v = groups.mapNotNull { it.stats?.impressions }.sorted()
        if (v.size < 3) return null
        return if (v.size % 2 == 1) v[v.size / 2] else (v[v.size / 2 - 1] + v[v.size / 2]) / 2
    }

    /** Ce qu'il faut faire de cette annonce aujourd'hui, et pourquoi (phrase courte). */
    fun advise(g: Group, now: Long, median: Int? = null): Advice {
        val days = ((now - g.since) / DAY_MS).toInt().coerceAtLeast(0)
        if (days < EVERY_DAYS) {
            return Advice(g, Action.WAIT, days, "Relance dans ${daysText(EVERY_DAYS - days)}.")
        }
        val drop = g.dropTo
        if (g.interested) {
            return if (drop != null) Advice(g, Action.DROP, days,
                "Des acheteurs la suivent : une baisse les prévient. Une remise en ligne les perdrait.")
            else Advice(g, Action.WAIT, days, "Des acheteurs la suivent et le prix est déjà au plancher : une offre reste possible.")
        }
        val s = g.stats
        if (s != null && median != null) {
            val fewSeen = s.impressions < maxOf(30, median / 2)
            return when {
                fewSeen -> Advice(g, Action.RELIST, days,
                    "Peu vue (${s.impressions} affichages en 30 jours) : remise en ligne, elle réapparaît comme nouvelle annonce.")
                drop != null -> Advice(g, Action.DROP, days,
                    "Vue (${s.impressions} affichages, ${s.views} visites) mais pas achetée : c'est le prix qui freine.")
                else -> Advice(g, Action.RELIST, days, "Vue mais déjà au prix plancher : remise en ligne.")
            }
        }
        val lastWasRelist = g.lastRelist > 0 && g.lastRelist >= g.lastDrop
        return if (lastWasRelist && drop != null) {
            Advice(g, Action.DROP, days, "Remise en ligne il y a ${daysText(days)} sans vente : baisse du prix.")
        } else {
            Advice(g, Action.RELIST, days,
                "${daysText(days)} sans vente : remise en ligne (badge « À peine mis en vente », alertes des recherches sauvegardées).")
        }
    }

    /** Remises en ligne encore permises : nombre d'annonces, objets et montant sous la limite de vente (null : inconnu). */
    data class Budget(val relists: Int, val pieces: Int?, val valueCents: Long?) {
        fun fits(g: Group): Boolean = relists > 0 && pieces != null && pieces >= g.quantity && (valueCents == null || valueCents >= g.valueCents)
    }

    /** Limite de vente mensuelle d'eBay (null : pas de limite de ce côté). */
    data class Limits(val quantity: Int?, val amountCents: Long?)

    /** Remise en ligne faite par Étal (date, pièces et montant de l'annonce terminée). */
    data class Relist(val sku: String, val at: Long, val pieces: Int, val valueCents: Long)

    /** Usage du mois estimé par Étal : objets et montant comptés par eBay, annonces créées (gratuites). */
    data class Usage(val pieces: Int, val valueCents: Long, val listings: Int)

    fun monthStart(now: Long, zone: ZoneId = ZoneId.systemDefault()): Long =
        Instant.ofEpochMilli(now).atZone(zone).toLocalDate().withDayOfMonth(1).atStartOfDay(zone).toInstant().toEpochMilli()

    /**
     * Estimation de ce qu'eBay compte ce mois-ci : pièces en ligne, pièces dont l'annonce s'est terminée ce mois-ci
     * (vendues, retirées) et annonces terminées par une remise en ligne. Une annonce gratuite par annonce en ligne
     * (renouvellement mensuel), par annonce terminée ce mois-ci et par remise en ligne.
     */
    fun usage(rows: List<PlatformListing>, articles: List<Article>, relists: List<Relist>, now: Long, zone: ZoneId = ZoneId.systemDefault()): Usage {
        val start = monthStart(now, zone)
        val price = articles.associate { it.id to it.priceCents }
        val ebay = rows.filter { SalePlatform.of(it.platform) == SalePlatform.EBAY }
        val counted = ebay.filter { it.live || (it.removedAt ?: 0L) >= start }
        val month = relists.filter { it.at >= start }
        val listings = counted.map { it.sku.ifBlank { "a${it.articleId}" } }.distinct().size + month.size
        return Usage(
            pieces = counted.size + month.sumOf { it.pieces },
            valueCents = counted.sumOf { it.priceCents ?: price[it.articleId] ?: 0L } + month.sumOf { it.valueCents },
            listings = listings,
        )
    }

    /** Budget de remises en ligne : limite de vente (si connue) et annonces gratuites, marges gardées. */
    fun budget(limits: Limits?, usage: Usage, relistsThisMonth: Int): Budget {
        val byFree = FREE_LISTINGS - FREE_MARGIN - usage.listings
        val relists = minOf(MONTH_RELIST_CAP - relistsThisMonth, byFree).coerceAtLeast(0)
        if (limits == null) return Budget(relists, null, null)
        val pieces = limits.quantity?.let { (it - usage.pieces - LIMIT_MARGIN).coerceAtLeast(0) } ?: Int.MAX_VALUE
        val value = limits.amountCents?.let { (it - usage.valueCents - it / 20).coerceAtLeast(0) }
        return Budget(relists, pieces, value)
    }

    /**
     * Actions d'un passage (automatique, ou « Tout faire ») : les annonces dues, les plus anciennes d'abord. Un levier
     * désactivé ou impossible laisse la place à l'autre ; les remises en ligne restent dans le [budget].
     */
    fun plan(advice: List<Advice>, relistOn: Boolean, dropOn: Boolean, budget: Budget, maxRelists: Int = RELISTS_PER_RUN): List<Advice> {
        var left = budget.copy(relists = minOf(budget.relists, maxRelists))
        val out = mutableListOf<Advice>()
        for (a in advice.filter { it.action != Action.WAIT }.sortedByDescending { it.days }) {
            val g = a.group
            val canRelist = relistOn && a.relistAllowed && left.fits(g)
            val canDrop = dropOn && a.dropTo != null
            val chosen = when (a.action) {
                Action.RELIST -> when {
                    canRelist -> a
                    canDrop -> a.copy(action = Action.DROP, reason = "Baisse du prix (remise en ligne impossible pour l'instant).")
                    else -> null
                }
                else -> when {
                    canDrop -> a
                    canRelist -> a.copy(action = Action.RELIST, reason = "Remise en ligne (baisse désactivée).")
                    else -> null
                }
            } ?: continue
            if (chosen.action == Action.RELIST) {
                left = Budget(left.relists - 1, left.pieces?.minus(g.quantity), left.valueCents?.minus(g.valueCents))
            }
            out += chosen
        }
        return out
    }

    /** Réponse automatique aux offres d'achat : acceptée dès [accept], refusée sous [decline]. */
    data class Terms(val acceptCents: Long, val declineCents: Long)

    /**
     * Seuils de l'offre directe : acceptation à [acceptPct] % du prix (aux 10 centimes inférieurs), refus sous le
     * prix le plus bas autorisé. Null si l'écart entre prix et plancher est trop faible (moins de 50 centimes).
     */
    fun bestOffer(priceCents: Long, pieces: List<Article>, acceptPct: Int): Terms? {
        if (pieces.isEmpty()) return null
        val floor = maxOf(pieces.mapNotNull { it.floorPriceCents }.maxOrNull() ?: 0L, pieces.maxOf { it.costCents } + 100)
        if (priceCents - floor < 50) return null
        val accept = ((priceCents * acceptPct / 100) / 10 * 10).coerceIn(floor + 10, priceCents - 10)
        return Terms(accept, floor.coerceAtMost(accept - 10))
    }

    /** Annonce retirée par une remise en ligne qu'eBay a refusé de republier : à republier dès que possible. */
    data class Pending(val sku: String, val offerId: String, val articleIds: List<Long>, val priceCents: Long) {
        fun encode(): String = "$sku;$offerId;${articleIds.joinToString(",")};$priceCents"

        companion object {
            fun decode(line: String): Pending? {
                val p = line.split(';')
                if (p.size != 4 || p[0].isBlank() || p[1].isBlank()) return null
                val ids = p[2].split(',').mapNotNull { it.trim().toLongOrNull() }
                return Pending(p[0], p[1], ids, p[3].toLongOrNull() ?: return null).takeIf { ids.isNotEmpty() }
            }
        }
    }

    fun encodeRelist(r: Relist): String = "${r.sku};${r.at};${r.pieces};${r.valueCents}"
    fun decodeRelist(line: String): Relist? {
        val p = line.split(';')
        if (p.size != 4) return null
        return Relist(p[0], p[1].toLongOrNull() ?: return null, p[2].toIntOrNull() ?: return null, p[3].toLongOrNull() ?: return null)
    }

    private fun daysText(n: Int) = if (n <= 1) "$n jour" else "$n jours"
}

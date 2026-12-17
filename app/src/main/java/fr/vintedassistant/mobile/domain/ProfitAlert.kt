package fr.vintedassistant.mobile.domain

import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

/**
 * Alerte bénéfice net : part du prix de vente qui reste une fois retirés coût d'achat, frais, emballage et cotisations
 * (Finance.netCents). Plancher et cible sont des réglages de l'utilisateur, gardés sur le téléphone ; tant qu'ils
 * valent 0, l'alerte est éteinte. Orange : sous la cible ; rouge : sous le plancher.
 */
object ProfitAlert {
    enum class Level { OK, ORANGE, RED }

    data class Alert(val key: String, val level: Level, val rateBp: Int, val saleId: Long?, val title: String)

    private val ZONE: ZoneId = ZoneId.of("Europe/Paris")

    fun enabled(floorBp: Int, targetBp: Int) = floorBp > 0 && targetBp >= floorBp

    fun level(rateBp: Int, floorBp: Int, targetBp: Int): Level = when {
        rateBp < floorBp -> Level.RED
        rateBp < targetBp -> Level.ORANGE
        else -> Level.OK
    }

    /** Taux de bénéfice net d'une vente en points de base (5000 = 50 %), null si elle ne compte pas. */
    fun saleRateBp(sale: Sale, contributionBp: Int): Int? {
        if (!sale.counted || sale.salePriceCents <= 0) return null
        return (Finance.netCents(sale, contributionBp) * 10_000 / sale.salePriceCents).toInt()
    }

    fun monthRateBp(sales: List<Sale>, month: YearMonth, contributionBp: Int): Int? {
        val inMonth = sales.filter { it.counted && it.salePriceCents > 0 && YearMonth.from(Instant.ofEpochMilli(it.soldAt).atZone(ZONE)) == month }
        val revenue = inMonth.sumOf { it.salePriceCents }
        if (revenue <= 0) return null
        return (inMonth.sumOf { Finance.netCents(it, contributionBp) } * 10_000 / revenue).toInt()
    }

    /**
     * Alertes à envoyer : chaque vente qui passe en orange ou en rouge (une fois par niveau, et de nouveau si elle
     * s'aggrave), et le mois en cours quand son taux passe sous la cible ou le plancher. `notified` : clé → niveau
     * déjà signalé. Les ventes de plus de 30 jours ne déclenchent rien : seules les nouvelles ventes et les corrections
     * récentes sont « immédiates ».
     */
    fun pending(sales: List<Sale>, contributionBp: Int, floorBp: Int, targetBp: Int, notified: Map<String, Level>, now: Long): List<Alert> {
        if (!enabled(floorBp, targetBp)) return emptyList()
        val out = mutableListOf<Alert>()
        sales.filter { now - it.soldAt <= 30L * 24 * 3600 * 1000 }.forEach { s ->
            val r = saleRateBp(s, contributionBp) ?: return@forEach
            val lv = level(r, floorBp, targetBp)
            val key = "vente:${s.id}"
            if (lv != Level.OK && worse(lv, notified[key])) out += Alert(key, lv, r, s.id, s.title)
        }
        val month = YearMonth.from(Instant.ofEpochMilli(now).atZone(ZONE))
        monthRateBp(sales, month, contributionBp)?.let { r ->
            val lv = level(r, floorBp, targetBp)
            val key = "mois:$month"
            if (lv != Level.OK && worse(lv, notified[key])) out += Alert(key, lv, r, null, "")
        }
        return out
    }

    private fun worse(now: Level, before: Level?) = before == null || now.ordinal > before.ordinal

    fun percent(bp: Int): String = Money.formatPlain(bp.toLong()).removeSuffix(",00") + " %"

    fun text(a: Alert, floorBp: Int, targetBp: Int): Pair<String, String> {
        val bar = if (a.level == Level.RED) "plancher ${percent(floorBp)}" else "cible ${percent(targetBp)}"
        return if (a.saleId != null) {
            (if (a.level == Level.RED) "Bénéfice net sous le plancher" else "Bénéfice net sous la cible") to
                "${a.title.take(60)} : ${percent(a.rateBp)} du prix de vente ($bar). Vérifie prix, offre acceptée, frais et coût d'achat."
        } else {
            (if (a.level == Level.RED) "Mois sous le plancher" else "Mois sous la cible") to
                "Bénéfice net du mois : ${percent(a.rateBp)} du chiffre d'affaires ($bar)."
        }
    }
}

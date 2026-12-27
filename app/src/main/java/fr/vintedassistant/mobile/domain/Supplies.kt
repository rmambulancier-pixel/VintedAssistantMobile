package fr.vintedassistant.mobile.domain

import java.text.Normalizer

/** Famille de fourniture : ce qui sert à vendre sans être revendu (pochettes, étiquettes, fond photo…). */
enum class SupplyKind(val label: String) {
    PACKAGING("Emballage et envoi"),
    PHOTO("Photo et présentation"),
    TOOLS("Matériel"),
    OTHER("Autre");

    companion object {
        fun of(name: String): SupplyKind = entries.firstOrNull { it.name == name } ?: OTHER
    }
}

/**
 * Achat de fournitures : une dépense de l'activité qui n'entre pas dans le stock à vendre.
 * [perParcel] : il en part une dans chaque colis (pochette à bulles, carte de remerciement…), ce qui permet
 * d'estimer ce qu'il en reste à partir des ventes.
 */
data class Supply(
    val id: Long,
    val boughtAt: Long,
    val label: String,
    val kind: SupplyKind,
    val supplier: String,
    val quantity: Int,
    val amountCents: Long,
    val perParcel: Boolean,
    val note: String = "",
) {
    /** Offerte (fournie gratuitement) : comptée en stock, 0,00 € par colis. */
    val offered: Boolean get() = amountCents == 0L

    /** Prix d'une pièce, frais de port compris dans le montant payé. */
    val unitCents: Long get() = if (quantity > 0) (amountCents + quantity / 2) / quantity else amountCents
}

object Supplies {
    /** Seuil d'alerte : il reste de quoi faire quelques colis. */
    const val LOW = 5

    /** Stock estimé d'une fourniture qui part dans chaque colis. */
    data class Stock(val label: String, val bought: Int, val used: Int, val since: Long, val unitCents: Long, val offered: Boolean = false) {
        val remaining: Int get() = (bought - used).coerceAtLeast(0)
        val low: Boolean get() = remaining <= LOW
    }

    private fun key(label: String): String =
        Normalizer.normalize(label.lowercase().trim(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
            .replace(Regex("[^a-z0-9]+"), " ").trim()

    /**
     * Pour chaque fourniture « une par colis » (regroupée par nom) : achetées, utilisées depuis le premier achat
     * (une par vente comptée et datée, annulations exclues), et ce qu'il reste. Estimation : une vente sans colis
     * (remise en main propre) n'en consomme pas en vrai.
     */
    fun stocks(supplies: List<Supply>, sales: List<Sale>): List<Stock> {
        // Ventes d'avant le premier emballage payé : pochettes offertes, elles n'ont rien pris dans le stock acheté.
        val paidFrom = sales.filter { it.counted && it.packagingCents > 0 }.minOfOrNull { it.soldAt } ?: Long.MIN_VALUE
        return supplies.filter { it.perParcel && it.quantity > 0 }.groupBy { key(it.label) }.values.map { group ->
            val lots = group.sortedWith(compareBy({ it.boughtAt }, { it.id }))
            val since = lots.first().boughtAt
            val offeredFrom = lots.filter { it.offered }.minOfOrNull { it.boughtAt } ?: Long.MAX_VALUE
            val bought = lots.sumOf { it.quantity }
            val used = sales.count {
                it.counted && it.dateKnown && it.soldAt >= since && (it.packagingCents > 0 || it.soldAt >= paidFrom || it.soldAt >= offeredFrom)
            }.coerceAtMost(bought)
            // Prochaine pochette : le plus ancien lot qui en a encore ; offert, elle vaut 0,00 €.
            var left = used
            val next = lots.firstOrNull { l -> if (left >= l.quantity) { left -= l.quantity; false } else true } ?: lots.last()
            val paid = lots.filter { !it.offered }
            val n = paid.sumOf { it.quantity }
            val unit = if (next.offered || n == 0) 0 else (paid.sumOf { it.amountCents } + n / 2) / n
            Stock(lots.last().label, bought, used, since, unit, next.offered)
        }.sortedBy { it.remaining }
    }

    /**
     * Dépenses de fournitures entre deux instants (début inclus, fin exclue), hors fournitures « une par colis » :
     * celles-ci sont comptées vente par vente (emballage), pas à l'achat.
     */
    fun spentCents(supplies: List<Supply>, from: Long = Long.MIN_VALUE, until: Long = Long.MAX_VALUE): Long =
        supplies.filter { !it.perParcel && it.boughtAt in from until until }.sumOf { it.amountCents }

    /** Toutes fournitures confondues, pour le registre et le total payé. */
    fun paidCents(supplies: List<Supply>): Long = supplies.sumOf { it.amountCents }

    /**
     * Emballage d'une nouvelle vente : une pièce de chaque fourniture « une par colis » encore en stock, à son prix
     * de revient. Vente directe (remise en main propre) : rien. Plus de stock d'une fourniture : rien pour elle.
     */
    fun packagingCents(supplies: List<Supply>, sales: List<Sale>, platform: String): Long {
        if (SalePlatform.of(platform) == SalePlatform.DIRECT) return 0
        return stocks(supplies, sales).filter { it.remaining > 0 }.sumOf { it.unitCents }
    }

    /**
     * Emballage d'une vente à venir : celui des fournitures en stock (0 € si elles sont offertes), sinon [defaultCents].
     * Les ventes enregistrées gardent [packagingCents], sans valeur par défaut.
     */
    fun forecastCents(supplies: List<Supply>, sales: List<Sale>, platform: String, defaultCents: Long): Long =
        if (SalePlatform.of(platform) == SalePlatform.DIRECT || stocks(supplies, sales).any { it.remaining > 0 }) packagingCents(supplies, sales, platform)
        else defaultCents

    /** D'où vient l'emballage proposé pour une vente, affiché sous le champ prérempli. */
    fun origin(supplies: List<Supply>, sales: List<Sale>, platform: String): String {
        if (SalePlatform.of(platform) == SalePlatform.DIRECT) return "Remise en main propre : pas d'emballage."
        val next = stocks(supplies, sales).filter { it.remaining > 0 }
        if (next.isEmpty()) return "Aucune pochette en stock dans « Fournitures » : emballage à 0 €, à vérifier."
        return next.joinToString(" ; ") { "${it.label} : " + if (it.offered) "offerte, 0,00 €" else "achetée, ${Money.formatEuros(it.unitCents)}" } + "."
    }

    /** Phrase d'alerte quand une fourniture de colis s'épuise, null sinon. */
    fun alert(stocks: List<Stock>): String? {
        val low = stocks.filter { it.low }
        if (low.isEmpty()) return null
        return low.joinToString(" ; ") { s ->
            if (s.remaining == 0) "${s.label} : plus rien en stock d'après les ventes"
            else "${s.label} : environ ${s.remaining} restante${if (s.remaining > 1) "s" else ""}"
        }
    }
}

package fr.vintedassistant.mobile.domain

import java.math.BigDecimal
import java.math.RoundingMode

enum class ShippingStatus(val label: String) {
    TO_SHIP("À expédier"),
    SHIPPED("Expédiée"),
    DELIVERED("Livrée"),
    /** Vente annulée ou article retourné : ne compte plus, la pièce revient en stock. */
    CANCELLED("Annulée"),
    /** Colis perdu en route : la pièce ne revient pas ; la vente compte pour ce qui a été réellement touché. */
    LOST("Colis perdu");

    companion object {
        fun fromLabel(label: String): ShippingStatus = entries.firstOrNull { it.label == label } ?: TO_SHIP
    }
}

/** Où la vente a été conclue. [payment] : mode d'encaissement habituel, proposé par défaut. */
enum class SalePlatform(val label: String, val payment: String) {
    VINTED("Vinted", "Vinted (porte-monnaie)"),
    LEBONCOIN("Leboncoin", "Leboncoin (paiement sécurisé)"),
    EBAY("eBay", "eBay (paiements gérés)"),
    OPLA("Opla", "Opla (paiement sécurisé)"),
    DIRECT("Vente directe", "Espèces"),
    OTHER("Autre", "Autre");

    companion object {
        fun of(label: String): SalePlatform = entries.firstOrNull { it.label.equals(label, ignoreCase = true) } ?: OTHER
        /** Modes d'encaissement proposés pour une vente sur [p]. */
        fun payments(p: SalePlatform): List<String> =
            (listOf(p.payment) + listOf("Espèces", "Virement", "Carte bancaire", "Chèque", "PayPal")).distinct()
    }
}

/**
 * Vente enregistrée. Le titre, la catégorie et le coût sont copiés au moment de la vente :
 * l'historique reste juste même si l'article est modifié ou supprimé ensuite.
 */
data class Sale(
    val id: Long,
    val articleId: Long?,
    val title: String,
    val category: String,
    val salePriceCents: Long,
    val costCents: Long,
    val feesCents: Long,
    val soldAt: Long,
    val listedAt: Long?,
    val buyer: String = "",
    val shippingStatus: ShippingStatus = ShippingStatus.TO_SHIP,
    val labelPath: String? = null,
    val notes: String = "",
    /** Faux pour une vente importée de Vinted dont la date est inconnue. */
    val dateKnown: Boolean = true,
    /** Plateforme de la vente ; les ventes enregistrées avant la 1.15 sont toutes sur Vinted. */
    val platform: String = SalePlatform.VINTED.label,
    /** Mode d'encaissement ; vide : celui de la plateforme. */
    val payment: String = "",
    /** Emballage parti dans le colis (pochette…), au prix de revient. */
    val packagingCents: Long = 0,
    /** Date du dépôt du colis (« Colis déposé : expédiée »), null si inconnue. */
    val shippedAt: Long? = null,
) {
    val counted: Boolean get() = shippingStatus != ShippingStatus.CANCELLED
    val paymentLabel: String get() = payment.ifBlank { SalePlatform.of(platform).payment }
    val onVinted: Boolean get() = SalePlatform.of(platform) == SalePlatform.VINTED
}

/** Règles de suivi des ventes, partagées par toutes les pages (ventes, stock, registre, tableau de bord). */
object SaleRules {
    /**
     * Jours après le dépôt du colis au-delà desquels une vente « Expédiée » passe « Livrée » d'office : sans quoi
     * les colis livrés depuis longtemps restent « en route » (28 colis le 6 décembre, certains déposés le 5 novembre).
     * Un colis qui n'est jamais arrivé se signale avec « Colis perdu ».
     */
    const val PRESUMED_DELIVERED_DAYS = 10

    fun presumedDelivered(s: Sale, now: Long): Boolean =
        s.shippingStatus == ShippingStatus.SHIPPED && now - (s.shippedAt ?: s.soldAt) >= PRESUMED_DELIVERED_DAYS * DAY_MS

    /**
     * Deux ventes qui sont sans doute la même vente enregistrée deux fois : même plateforme, même acheteur,
     * à moins de deux jours d'écart, même prix ou bijou proche. Un vrai lot (deux pièces achetées ensemble)
     * y ressemble aussi : c'est l'utilisateur qui tranche.
     */
    fun lookDuplicate(a: Sale, b: Sale): Boolean {
        if (a.id == b.id || !a.counted || !b.counted) return false
        // eBay : une vente notée à la main et la même lue dans la commande n'ont pas le même acheteur (nom affiché
        // contre pseudo, relevé du 6 décembre) : une seule des deux porte le repère de commande, c'est le signe.
        val ebayPair = SalePlatform.of(a.platform) == SalePlatform.EBAY && SalePlatform.of(b.platform) == SalePlatform.EBAY &&
            a.notes.contains(EbayCheck.ORDER_MARK) != b.notes.contains(EbayCheck.ORDER_MARK)
        if (ebayPair) return kotlin.math.abs(a.soldAt - b.soldAt) <= 2 * DAY_MS && StockLedger.similarity(a.title, b.title) >= 0.6
        if (a.buyer.isBlank() || !a.buyer.trim().equals(b.buyer.trim(), ignoreCase = true)) return false
        if (SalePlatform.of(a.platform) != SalePlatform.of(b.platform)) return false
        if (kotlin.math.abs(a.soldAt - b.soldAt) > 2 * DAY_MS) return false
        return a.salePriceCents == b.salePriceCents || StockLedger.similarity(a.title, b.title) >= 0.6
    }
}

/** Calculs financiers. Taux exprimés en points de base : 1230 = 12,30 %. */
object Finance {
    const val MAX_RATE_BP = 10_000

    fun contributionsCents(saleCents: Long, rateBp: Int): Long =
        BigDecimal.valueOf(saleCents)
            .multiply(BigDecimal.valueOf(rateBp.toLong()))
            .divide(BigDecimal.valueOf(10_000), 0, RoundingMode.HALF_UP)
            .toLong()

    /** Bénéfice net = prix de vente − coût d'achat − frais − emballage − cotisations. */
    fun netCents(sale: Sale, rateBp: Int): Long =
        sale.salePriceCents - sale.costCents - sale.feesCents - sale.packagingCents - contributionsCents(sale.salePriceCents, rateBp)

    /** « 12,3 » ou « 12,30 % » donne 1230. Null si invalide ou au-delà de 100 %. */
    fun parseRatePercent(text: String): Int? {
        val bp = Money.parseEuros(text.trim().removeSuffix("%").trim()) ?: return null
        return if (bp > MAX_RATE_BP) null else bp.toInt()
    }

    fun formatRate(bp: Int): String = Money.formatPlain(bp.toLong()) + " %"
}

sealed interface SaleValidation {
    data class Valid(val salePriceCents: Long, val feesCents: Long, val buyer: String, val platform: String = SalePlatform.VINTED.label, val payment: String = "",
                     /** Emballage ; null : calculé d'après les fournitures « une par colis ». */
                     val packagingCents: Long? = null) : SaleValidation
    data class Invalid(val message: String) : SaleValidation
}

fun validateSale(priceText: String, feesText: String, buyer: String): SaleValidation {
    val price = Money.parseEuros(priceText)
        ?: return SaleValidation.Invalid("Prix de vente invalide (exemple : 22).")
    val fees = if (feesText.isBlank()) 0L else Money.parseEuros(feesText)
        ?: return SaleValidation.Invalid("Frais invalides (exemple : 1,50).")
    return SaleValidation.Valid(price, fees, buyer.trim().take(Article.TITLE_MAX_LENGTH))
}

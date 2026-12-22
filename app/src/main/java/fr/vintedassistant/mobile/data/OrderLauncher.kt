package fr.vintedassistant.mobile.data

import android.content.Context
import fr.vintedassistant.mobile.VintedBoostApp
import fr.vintedassistant.mobile.domain.ExpressListing
import fr.vintedassistant.mobile.domain.OrderLaunch
import fr.vintedassistant.mobile.domain.RestockPlan
import fr.vintedassistant.mobile.domain.StockLedger
import kotlinx.coroutines.flow.first

/**
 * « Mettre en vente la commande » (1.76.6), lancé seul à la réception : fiches mal rattachées remises sur le bon lot,
 * brouillons fournisseur remplis depuis l'annonce connue, une fiche par pièce pour chaque bijou connu, une fiche express
 * pour chaque bijou nouveau, pièces ajoutées à l'annonce eBay en ligne. Renvoie une ligne par bijou.
 */
object OrderLauncher {
    /** Fiche en ligne sur eBay à copier pour les pièces ajoutées (celle qui porte l'annonce du bijou). */
    private fun OrderLaunch.Step.ebayTemplateId(): Long? = ebayTemplate


    suspend fun preview(ctx: Context, orderId: Long): List<OrderLaunch.Step> {
        val c = (ctx.applicationContext as VintedBoostApp).container
        val stock = StockLedger.build(c.purchaseRepository.orders.first(), c.articleRepository.articles.first())
        return OrderLaunch.plan(stock, orderId, c.articleRepository.platformListings.first(), ExpressListing.plan(stock))
    }

    suspend fun run(ctx: Context, orderId: Long): List<String> {
        val c = (ctx.applicationContext as VintedBoostApp).container
        val lines = mutableListOf<String>()
        val first = StockLedger.build(c.purchaseRepository.orders.first(), c.articleRepository.articles.first())
        val moves = RestockPlan.plan(first, orderId)
        if (moves.isNotEmpty()) {
            val n = c.purchaseRepository.applyRestock(moves)
            lines += "Réassort : $n fiche(s) remise(s) sur la bonne commande (annulable au journal des achats)."
        }
        val sales = c.articleRepository.sales.first()
        for (step in preview(ctx, orderId)) {
            val name = (step.product.template?.title ?: step.product.name).take(45)
            val parts = mutableListOf<String>()
            step.templateId?.let { t -> step.refill.forEach { c.purchaseRepository.refillFromTemplate(it, t) } }
            if (step.refill.isNotEmpty()) parts += "brouillon n° ${step.refill.joinToString(", n° ")} complété depuis ton annonce"
            val created = step.items.map { c.purchaseRepository.prepareExpress(it, sales) }
            val reserve = fr.vintedassistant.mobile.domain.StockWhere.freePieces(step.product).size - created.size - step.ebayItemIds.size
            if (step.known) {
                val firstId = (step.refill + created).firstOrNull()
                if (firstId != null) parts += "fiche du bijou n° $firstId prête" +
                    (if (step.publishOn.isNotEmpty()) ", à publier sur ${step.publishOn.joinToString(", ")}" else "")
                if (step.ebaySku != null && step.ebayTemplateId() != null && step.ebayItemIds.isNotEmpty()) {
                    val pieces = step.ebayItemIds.map { c.purchaseRepository.duplicateForSale(step.ebayTemplateId()!!, it, soldPhotos = true) }
                    val ok = runCatching { c.ebay.addPieces(step.ebaySku, pieces.mapNotNull { c.articleRepository.getArticle(it) }) }
                    parts += if (ok.isSuccess) "eBay : ${pieces.size} pièce(s) ajoutée(s) à l'annonce"
                        else "eBay non modifié (${ok.exceptionOrNull()?.message ?: "erreur"}), à refaire depuis « Tout sur eBay »"
                }
                if (step.ebayEnded) parts += "eBay : l'annonce du bijou n'a plus de pièce en ligne, à relancer depuis « Tout sur eBay »"
            } else if (created.isNotEmpty()) {
                parts += "bijou nouveau : fiche n° ${created.first()} créée, photos et prix à vérifier avant publication"
            }
            if (reserve > 0) parts += "$reserve pièce(s) en réserve, remises en vente une à une après chaque vente"
            if (parts.isNotEmpty()) lines += "$name : ${parts.joinToString(" ; ")}."
        }
        if (lines.isEmpty()) lines += "Rien à faire : chaque bijou de cette commande a déjà sa fiche."
        return lines
    }
}

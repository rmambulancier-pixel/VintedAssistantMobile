package fr.vintedassistant.mobile.data

import android.content.Context
import fr.vintedassistant.mobile.VintedBoostApp
import fr.vintedassistant.mobile.domain.ExpressListing
import fr.vintedassistant.mobile.domain.OrderLaunch
import fr.vintedassistant.mobile.domain.RestockPlan
import fr.vintedassistant.mobile.domain.StockLedger
import kotlinx.coroutines.flow.first

/**
 * « Mettre en vente la commande » (1.76.5), lancé seul à la réception : fiches mal rattachées remises sur le bon lot
 * (réassort par référence), une fiche prête par bijou pour Vinted, Opla, Leboncoin et Depop, pièces ajoutées à
 * l'annonce eBay du bijou. Renvoie une ligne par bijou pour le compte rendu.
 */
object OrderLauncher {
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
            step.draft?.let { item ->
                val id = c.purchaseRepository.prepareExpress(item, sales)
                parts += if (step.publishOn.isNotEmpty()) "fiche n° $id prête, à publier sur ${step.publishOn.joinToString(", ")}"
                    else if (item.templateId != null) "fiche n° $id prête, à publier"
                    else "fiche n° $id créée, photos et prix à vérifier avant publication"
            }
            if (step.ebaySku != null && step.ebayTemplateId != null && step.ebayItemIds.isNotEmpty()) {
                val created = step.ebayItemIds.map { c.purchaseRepository.duplicateForSale(step.ebayTemplateId, it) }
                val ok = runCatching { c.ebay.addPieces(step.ebaySku, created.mapNotNull { c.articleRepository.getArticle(it) }) }
                parts += if (ok.isSuccess) "eBay : ${created.size} pièce(s) ajoutée(s) à l'annonce"
                    else "eBay non modifié (${ok.exceptionOrNull()?.message ?: "erreur"}) : ${created.size} fiche(s) en brouillon, à refaire depuis « Tout sur eBay »"
            }
            if (step.ebayEnded) parts += "eBay : l'annonce du bijou n'a plus de pièce en ligne, à relancer depuis « Tout sur eBay »"
            if (step.incompleteDrafts.isNotEmpty()) parts += "brouillon incomplet n° ${step.incompleteDrafts.joinToString(", n° ")} à supprimer"
            val reserve = StockWhereCount.left(step)
            if (reserve > 0) parts += "$reserve en réserve, remise en vente une à une après chaque vente"
            lines += "$name : ${parts.joinToString(" ; ")}."
        }
        if (lines.isEmpty()) lines += "Rien à mettre en vente : chaque bijou a déjà un exemplaire prêt ou en ligne."
        return lines
    }

    private object StockWhereCount {
        fun left(step: OrderLaunch.Step): Int {
            val free = fr.vintedassistant.mobile.domain.StockWhere.freePieces(step.product).size
            return free - (if (step.draft != null) 1 else 0) - step.ebayItemIds.size
        }
    }
}

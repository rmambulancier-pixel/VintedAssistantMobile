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
            if (step.known) {
                if (created.isNotEmpty()) parts += "${created.size} fiche(s) créée(s), une par pièce, rattachées"
                val toEbay = if (step.firstForOnePiece) created.drop(1) else created
                if (step.ebaySku != null && toEbay.isNotEmpty()) {
                    val ok = runCatching { c.ebay.addPieces(step.ebaySku, toEbay.mapNotNull { c.articleRepository.getArticle(it) }) }
                    parts += if (ok.isSuccess) "eBay : ${toEbay.size} pièce(s) ajoutée(s) à l'annonce"
                        else "eBay non modifié (${ok.exceptionOrNull()?.message ?: "erreur"}), à refaire depuis « Tout sur eBay »"
                }
                val firstId = (step.refill + created).firstOrNull()
                if (step.publishOn.isNotEmpty() && firstId != null) parts += "n° $firstId à publier sur ${step.publishOn.joinToString(", ")}, les autres attendent leur tour"
                if (step.ebayEnded) parts += "eBay : l'annonce du bijou n'a plus de pièce en ligne, à relancer depuis « Tout sur eBay »"
            } else if (created.isNotEmpty()) {
                parts += "bijou nouveau : fiche n° ${created.first()} créée, ajoute photos et prix, puis « Mettre en vente la commande » crée les fiches de ses autres pièces"
            }
            if (parts.isNotEmpty()) lines += "$name : ${parts.joinToString(" ; ")}."
        }
        if (lines.isEmpty()) lines += "Rien à faire : chaque pièce de cette commande a déjà sa fiche."
        return lines
    }
}

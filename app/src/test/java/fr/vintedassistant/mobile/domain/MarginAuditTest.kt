package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Données inventées. */
class MarginAuditTest {
    private val params = MarginAudit.prudent(NetMargin.Params(acre = true, taxRateBp = 500, floorBp = 6000, targetBp = 6200))

    private fun article(id: Long, status: ArticleStatus, price: Long) = Article(
        id = id, title = "Bague test", costCents = 100, priceCents = price, status = status, createdAt = 0, purchaseItemId = 1,
    )
    private fun sale(
        id: Long, article: Long?, status: ShippingStatus = ShippingStatus.DELIVERED, soldAt: Long = 0, packaging: Long = 50,
        platform: String = "Vinted", fees: Long = 0, cost: Long = 100, price: Long = 1000,
    ) = Sale(
        id = id, articleId = article, title = "Bague test", category = "", salePriceCents = price, costCents = cost, feesCents = fees,
        soldAt = soldAt, listedAt = null, buyer = "personne_secrete", packagingCents = packaging, shippingStatus = status, platform = platform,
    )
    private val item = PurchaseItem(1, 1, "Bague test", null, 80, 4, 100, 2)
    private val order = PurchaseOrder(1, "Fournisseur", "T1", 0, 320, 80, 0, listOf(item))
    private val stock = listOf(article(1, ArticleStatus.SOLD, 1000), article(2, ArticleStatus.ONLINE, 900))

    private fun report(
        sales: List<Sale>, articles: List<Article> = stock, listings: List<PlatformListing> = emptyList(),
        orders: List<PurchaseOrder> = listOf(order), supplies: List<Supply> = emptyList(), ebay: MarginAudit.EbayRules = MarginAudit.EbayRules(),
    ) = MarginAudit.build(articles, sales, listings, orders, supplies, params, 0, ebay)

    @Test fun cotisationsPrudentesEtImpotZero() {
        assertEquals(1240, params.effectiveContributionBp)
        assertEquals(0, params.effectiveTaxBp)
    }

    @Test fun chaqueExemplaireUneSeuleFois() {
        val r = report(listOf(sale(9, 1)))
        assertEquals(listOf("F2", "L1-1", "L1-2", "V9"), r.pieces.map { it.id }.sorted())
        val ref = r.references.single()
        assertEquals(listOf(4, 1, 3), listOf(ref.bought, ref.sold, ref.inStock))
        // 10,00 − 1,00 − 0,50 − 1,24
        assertEquals(726, ref.result.netCents)
        assertEquals(1000 - 320 - 80 - 124L, r.global.cashCents)
    }

    @Test fun venteAnnuleeExclueEtAucunAcheteurExporte() {
        val r = report(listOf(sale(9, 1), sale(10, 1, ShippingStatus.CANCELLED), sale(11, null)))
        assertEquals(2, r.global.soldCount)
        assertEquals(2000, r.references.sumOf { it.result.revenueCents })
        val all = MarginAudit.piecesCsv(r) + MarginAudit.referencesCsv(r) + MarginAudit.summary(r, params)
        assertFalse(all.contains("personne_secrete"))
        assertTrue(all.contains("non connu"))
    }

    /** Une ligne par exemplaire, autant de colonnes que l'en-tête. */
    @Test fun tableursAlignesSurLEnTete() {
        val r = report(listOf(sale(9, 1)))
        for (text in listOf(MarginAudit.piecesCsv(r), MarginAudit.referencesCsv(r))) {
            val lines = text.trim().split("\r\n")
            assertEquals(1, lines.map { it.count { c -> c == ';' } }.distinct().size)
        }
    }

    @Test fun pochettesOffertesSeulementAvantLePremierEmballagePaye() {
        val r = report(listOf(sale(9, null, soldAt = 10, packaging = 0), sale(10, null, soldAt = 20), sale(11, null, soldAt = 30, packaging = 0)))
        assertEquals(listOf(1, 1), listOf(r.global.freePackaging, r.global.missingPackaging))
        assertEquals(listOf(0L, 50L, null), r.pieces.filter { it.sold }.sortedBy { it.id.drop(1).toInt() }.map { it.packagingCents })
        // Sans aucun emballage enregistré, rien ne dit que les pochettes étaient offertes.
        assertEquals(0, report(listOf(sale(9, null, packaging = 0))).global.freePackaging)
    }

    @Test fun envoiEbaySepareDesFraisSansChangerLeBenefice() {
        val s = sale(9, 1, platform = "eBay", fees = 300)
        val r = report(listOf(s))
        val b = r.global.consumed
        assertEquals(listOf(0L, 300L), listOf(b.feesCents, b.shippingCents))
        assertEquals(NetMargin.ofSale(s, params).netCents, b.netCents)
    }

    @Test fun ecartDuRegistreVentileParCause() {
        // 3 pièces reçues sur 4 à 0,80 € l'une, et 1 pièce offerte jamais reçue ; 2,00 € de port sur les 3 reçues.
        val paid = PurchaseItem(1, 1, "Bague test", null, 80, 4, 147, 1, missing = 1)
        val free = PurchaseItem(2, 1, "Broche test", null, 0, 1, 0, 0, missing = 1)
        val o = PurchaseOrder(1, "Fournisseur", "T1", 0, 320, 200, 0, listOf(paid, free))
        val supply = Supply(1, 0, "Pochettes", SupplyKind.PACKAGING, "Boutique", 10, 150, true)
        val g = report(listOf(sale(9, 1)), listOf(article(1, ArticleStatus.SOLD, 1000)), orders = listOf(o), supplies = listOf(supply)).gap
        assertEquals(listOf(5, 3), listOf(g.registerUnits, g.referenceUnits))
        assertEquals(listOf(670L, 441L), listOf(g.registerCents, g.referenceCents))
        assertEquals(listOf(1, 1), listOf(g.missingPaid, g.missingFree))
        assertEquals(listOf(150L, 80L, -1L), listOf(g.suppliesCents, g.missingPaidCents, g.roundingCents))
    }

    @Test fun reserveSansFicheRattacheeAuPrixDeSaReference() {
        val bare = report(listOf(sale(9, 1))).pieces.filter { it.id.startsWith("L") }
        assertEquals(listOf("R001", "R001"), bare.map { it.reference })
        assertEquals(listOf(900L, 900L), bare.map { it.priceCents })
        assertTrue(bare.all { it.result != null && it.state == "sans fiche" })
    }

    @Test fun pieceSeulementSurEbayProjeteeEnvoiCompris() {
        val listing = PlatformListing(1, 2, "eBay", priceCents = 1300, publishedAt = 0)
        val r = report(listOf(sale(9, 1)), listings = listOf(listing), ebay = MarginAudit.EbayRules(300, true, 90))
        val p = r.pieces.single { it.id == "F2" }
        assertEquals(listOf(1300L, 300L), listOf(p.priceCents, p.shippingCents))
        // Refus sous coût + envoi + 1 €, acceptation à 90 % aux 10 centimes inférieurs.
        assertEquals(listOf(500L, 1170L), listOf(p.declineCents, p.acceptCents))
        assertTrue(MarginAudit.summary(r, params, MarginAudit.EbayRules(300, true, 90)).contains("lecture seule"))
    }

    @Test fun prixPourLaCibleEstLePlusPetitQuiSuffit() {
        val price = MarginAudit.targetPrice(200, params)!!
        fun percent(p: Long) = NetMargin.compute(p, 200, 0, params = params).let { it.netCents * 10_000.0 / it.revenueCents }
        assertTrue(percent(price) >= 6200)
        assertTrue(percent(price - 1) < 6200)
    }

    @Test fun coutDeVenteDifferentDuLotSignaleSansCorriger() {
        val r = report(listOf(sale(9, 1, cost = 350)))
        assertEquals(250, r.global.costGapCents)
        assertEquals(1000 - 350 - 50 - 124L, r.global.consumed.netCents)
        assertEquals(1000 - 100 - 50 - 124L, r.global.atLotCost.netCents)
        assertTrue(MarginAudit.summary(r, params).contains("Rien n'est corrigé"))
    }

    @Test fun pourcentageArrondiUneSeuleFois() {
        // 218 / 850 = 25,647 % : 25,6 % et non 25,7 %.
        assertEquals("25,6 %", NetMargin.Breakdown(850, 632, 0, 0, 0, 0, 0, 0, 0).percentText)
    }
}

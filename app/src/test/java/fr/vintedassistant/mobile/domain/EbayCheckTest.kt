package fr.vintedassistant.mobile.domain

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EbayCheckTest {
    private fun offer(status: String, listingStatus: String? = null, qty: Int? = null, onHold: Boolean = false): JSONObject {
        val o = JSONObject().put("offerId", "O1").put("status", status)
        if (qty != null) o.put("availableQuantity", qty)
        if (listingStatus != null) o.put("listing", JSONObject().put("listingId", "801").put("listingStatus", listingStatus).put("listingOnHold", onHold))
        return o
    }

    private fun verdict(o: JSONObject?, pieces: Int) = EbayCheck.verdict(EbayCheck.state(o), pieces)

    @Test
    fun readsWhatEbaySaysOfEachListing() {
        assertEquals(EbayCheck.Verdict.OK, verdict(offer("PUBLISHED", "ACTIVE", 5), 5))
        // Offre introuvable, dépubliée ou annonce terminée : elle sort d'Étal.
        assertEquals(EbayCheck.Verdict.ENDED, verdict(null, 3))
        assertEquals(EbayCheck.Verdict.ENDED, verdict(offer("UNPUBLISHED", qty = 3), 3))
        assertEquals(EbayCheck.Verdict.ENDED, verdict(offer("PUBLISHED", "ENDED", 0), 1))
        assertEquals(EbayCheck.Verdict.ENDED, verdict(offer("PUBLISHED", "EBAY_ENDED", 2), 2))
        // Suspendue : signalée, rien changé.
        assertEquals(EbayCheck.Verdict.PAUSED, verdict(offer("PUBLISHED", "ACTIVE", 2, onHold = true), 2))
        assertEquals(EbayCheck.Verdict.PAUSED, verdict(offer("PUBLISHED", "INACTIVE", 2), 2))
        // Plus de pièces sur eBay que dans Étal : à baisser ; moins : à aligner si l'utilisateur le veut.
        assertEquals(EbayCheck.Verdict.TOO_MANY, verdict(offer("PUBLISHED", "ACTIVE", 7), 5))
        assertEquals(EbayCheck.Verdict.TOO_FEW, verdict(offer("PUBLISHED", "ACTIVE", 4), 5))
        // Rupture : annonce cachée alors qu'Étal a encore des pièces.
        assertEquals(EbayCheck.Verdict.TOO_FEW, verdict(offer("PUBLISHED", "OUT_OF_STOCK", 0), 2))
        assertEquals(EbayCheck.Verdict.OK, verdict(offer("PUBLISHED", "OUT_OF_STOCK", 0), 0))
        // Quantité absente de la réponse : rien à comparer.
        assertEquals(EbayCheck.Verdict.OK, verdict(offer("PUBLISHED", "ACTIVE"), 3))
        assertNull(EbayCheck.state(null))
        val repriced = offer("PUBLISHED", "ACTIVE", 1).put("pricingSummary", JSONObject().put("price", JSONObject().put("value", "9.69").put("currency", "EUR")))
        assertEquals(969L, EbayCheck.state(repriced)!!.priceCents)
    }

    @Test
    fun reportSaysWhatChanged() {
        fun r(v: EbayCheck.Verdict) = EbayCheck.Review("O", "S", "Collier", 5, 5, v)
        assertEquals("eBay : 2 annonces contrôlées, tout correspond à Étal.", EbayCheck.report(listOf(r(EbayCheck.Verdict.OK), r(EbayCheck.Verdict.OK))))
        assertEquals(
            "eBay : 11 annonces contrôlées. 1 terminée chez eBay, retirée des annonces en ligne d'Étal.",
            EbayCheck.report(List(10) { r(EbayCheck.Verdict.OK) } + r(EbayCheck.Verdict.ENDED)),
        )
        assertEquals(
            "eBay : 2 annonces contrôlées. Quantité baissée sur 1 : eBay proposait plus de pièces qu'Étal n'en a. " +
                "1 propose moins de pièces qu'Étal n'en a : « Aligner » dans la comparaison eBay. 1 non lue, réessaie plus tard.",
            EbayCheck.report(listOf(r(EbayCheck.Verdict.TOO_MANY), r(EbayCheck.Verdict.TOO_FEW)), errors = 1),
        )
        assertEquals("eBay : aucune annonce en ligne à contrôler.", EbayCheck.report(emptyList()))
    }

    @Test
    fun handRecordedSaleIsAdoptedInsteadOfDuplicated() {
        // Relevé du 6 décembre : commande eBay « Paiement en attente » (invisible pour l'API), notée à la main.
        val ordered = 1_000L * DAY_MS
        fun sale(id: Long, articleId: Long, price: Long, at: Long, platform: String = "eBay", notes: String = "", status: ShippingStatus = ShippingStatus.TO_SHIP) =
            Sale(id, articleId, "Collier tennis", "Colliers", price, 200, 0, at, null, shippingStatus = status, notes = notes, platform = platform)
        val group = setOf(87L, 88L, 90L, 94L, 100L)
        val manual = sale(1, 90, 925, ordered + 3_600_000)
        val sales = listOf(
            sale(2, 88, 925, ordered + 60_000, notes = "eBay commande X/Y#1"), // déjà reliée à une commande
            sale(3, 94, 925, ordered, platform = "Vinted"), // autre plateforme
            sale(4, 87, 925, ordered, status = ShippingStatus.CANCELLED), // annulée
            sale(5, 12, 925, ordered), // autre annonce
            sale(6, 100, 925, ordered - 3 * DAY_MS), // trop ancienne pour cette commande
            manual,
        )
        assertEquals(manual, EbayCheck.manualSaleFor(sales, group, ordered, 925))
        assertNull(EbayCheck.manualSaleFor(sales.filter { it.id != 1L }, group, ordered, 925))
        // Deux candidates : la plus proche en prix.
        val other = sale(7, 100, 1400, ordered)
        assertEquals(manual, EbayCheck.manualSaleFor(sales + other, group, ordered, 925))
    }
}

class ListingHandoverTest {
    private fun a(id: Long, status: ArticleStatus, title: String = "Collier tennis 45 cm") = Article(id, title, 150, 1000, status, id)
    private fun row(id: Long, articleId: Long, platform: String, sku: String = "") = PlatformListing(id, articleId, platform, "", null, id, null, "", sku)

    /** Coffre#39 : hors eBay, l'annonce de la pièce vendue n'est plus jamais passée à une autre pièce, elle est à retirer. */
    @Test
    fun onlyLooseEbayListingMovesToAnIdenticalPiece() {
        val articles = listOf(a(100, ArticleStatus.SOLD), a(87, ArticleStatus.ONLINE), a(90, ArticleStatus.ONLINE), a(5, ArticleStatus.ONLINE, "Bracelet"))
        val others = listOf(row(1, 100, "Vinted"), row(5, 100, "Leboncoin"), row(6, 100, "Opla"), row(7, 100, "Depop"), row(2, 100, "eBay", sku = "ETAL-94"))
        assertEquals(emptyList<ListingHandover.Move>(), ListingHandover.plan(articles, others))
        assertEquals(listOf("Vinted", "Leboncoin", "Opla", "Depop"), MultiListing.toRemove(others, 100, "eBay").map { it.platform })
        // Annonce eBay hors annonce groupée : comme avant, vers une pièce identique pas encore sur eBay.
        val rows = others.dropLast(1) + row(3, 87, "eBay") + row(4, 100, "eBay")
        val moves = ListingHandover.plan(articles, rows)
        assertEquals(listOf(Triple(4L, 100L, 90L)), moves.map { Triple(it.listing.id, it.fromId, it.toId) })
        assertEquals(emptyList<ListingHandover.Move>(), ListingHandover.plan(articles, rows, onlyFrom = 87))
        assertEquals(emptyList<ListingHandover.Move>(), ListingHandover.plan(articles.filter { it.id == 100L || it.id == 5L }, rows))
    }

    @Test
    fun handNotedEbaySaleAndOrderSaleAreFlaggedAsDuplicates() {
        fun sale(id: Long, buyer: String, price: Long, notes: String) =
            Sale(id, id, "Collier tennis 45 cm rivière", "Colliers", price, 200, 0, 1_000_000L + id, null, buyer = buyer, notes = notes, platform = "eBay")
        val hand = sale(1, "joseph laranjeira", 1000, "")
        val order = sale(2, "josephangelo.laranje", 925, "eBay commande 25-1/1#1")
        assertEquals(true, SaleRules.lookDuplicate(hand, order))
        val issues = Coherence.check(emptyList(), listOf(hand, order), emptyList(), 2_000_000L)
        assertEquals(listOf(Coherence.Kind.DUPLICATE_SALE), issues.map { it.kind })
        assertEquals(1L, issues.single().otherId)
    }
}

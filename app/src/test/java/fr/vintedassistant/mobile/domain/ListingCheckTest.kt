package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class ListingCheckTest {
    private fun art(id: Long, title: String, status: ArticleStatus = ArticleStatus.ONLINE, url: String = "", published: Long? = null) =
        Article(id, title, 100, 1000, status, id, photos = listOf("p.jpg"), vintedUrl = url, firstPublishedAt = published)

    private val tennis = "https://www.vinted.fr/items/11078206804-collier"

    @Test fun `meme annonce Vinted sur deux fiches, la vendue la garde`() {
        // Relevé du 4 décembre : #95 publiée sur Vinted, #97 reliée par erreur, vente enregistrée sur #97.
        val list = listOf(art(95, "Collier tennis", url = tennis, published = 1), art(97, "Collier tennis", ArticleStatus.SOLD, url = tennis))
        assertEquals(listOf(95L), ListingCheck.sharedVintedToClear(list))
        // Aucune vendue : la plus anciennement publiée garde le lien.
        val live = listOf(art(5, "Bague", url = tennis, published = 50), art(6, "Bague", url = tennis, published = 10))
        assertEquals(listOf(5L), ListingCheck.sharedVintedToClear(live))
        assertEquals(emptyList<Long>(), ListingCheck.sharedVintedToClear(listOf(art(1, "A", url = tennis))))
    }

    @Test fun `fiches que l'appli croit sur Vinted et absentes du dressing`() {
        val list = listOf(
            art(1, "Bracelet trèfle rose", url = "https://www.vinted.fr/items/10929421625-x"),
            art(2, "Jonc grain de café", url = "https://www.vinted.fr/items/10797551539-x"),
            art(3, "Chapelet doré"), // annonce Vinted enregistrée sans lien
            art(4, "Collier vendu", ArticleStatus.SOLD, url = "https://www.vinted.fr/items/1-x"),
            art(5, "Ange doré", url = "https://www.vinted.fr/items/10929410272-x"),
        )
        val rows = listOf(PlatformListing(9, 3, "Vinted", publishedAt = 0))
        val gap = ListingCheck.vintedGap(list, rows, setOf(10929421625L, 10929410272L, 777L), listOf("Bracelet trèfle rose", "Ange doré", "Autre"))
        assertEquals(listOf(2L, 3L), gap.missing.map { it.id }.sorted())
        assertEquals(1, gap.unknown)
        assertEquals(2, gap.matched)
        // Sans lien, retrouvée par son titre dans le dressing : pas absente.
        assertEquals(listOf(2L), ListingCheck.vintedGap(list, rows, setOf(10929421625L, 10929410272L), listOf("Chapelet doré")).missing.map { it.id })
    }

    @Test fun `eBay, nouvelles pieces rattachees a l'annonce existante et doublons a fondre`() {
        val a = listOf(
            art(73, "Bracelet cordon rouge"), art(86, "Bracelet cordon rouge"), art(103, "Bracelet  Cordon rouge"),
            art(110, "Bracelet cordon rouge", ArticleStatus.DRAFT), art(84, "Chapelet doré"),
        )
        val rows = listOf(
            PlatformListing(1, 73, "eBay", priceCents = 1000, publishedAt = 0, externalId = "o1", sku = "ETAL-73"),
            PlatformListing(2, 86, "eBay", priceCents = 1000, publishedAt = 0, externalId = "o1", sku = "ETAL-73"),
            PlatformListing(3, 103, "eBay", priceCents = 1000, publishedAt = 0, externalId = "o2", sku = "ETAL-103"),
        )
        val plan = EbayBulk.plan(a, rows)
        val cordon = plan.first { it.lead.id == 110L }
        assertEquals("ETAL-73", cordon.existingSku)
        assertEquals(2, cordon.existingQuantity)
        assertEquals(1000L, cordon.priceCents)
        assertEquals(null, plan.first { it.lead.id == 84L }.existingSku)
        assertEquals(listOf(EbayBulk.Merge("ETAL-73", listOf("ETAL-103"), 3)), EbayBulk.duplicates(a, rows))
    }

    @Test
    fun newListingIsFoundOnTheDressing() {
        val title = "Bracelet Ange Gardien Acier Inoxydable Doré Ajustable Neuf"
        val known = setOf(10984843849L, 11096913927L) // annonces déjà reliées à des fiches
        // Titre proche : la plus récente des inconnues (une ancienne annonce restée en double a le même titre).
        val grid = listOf(
            11098850475L to "Bracelet Ange Gardien Acier Inoxydable Doré Ajustable Neuf",
            10929410272L to "Bracelet Ange Gardien Acier Inoxydable Doré Ajustable Neuf",
            10984843849L to "Bracelet Jonc Ouvert Maille Grain de Café",
        )
        assertEquals(11098850475L, ListingCheck.newListing(grid, known, title))
        // Titre illisible sur la carte : la seule inconnue plus récente que toutes les connues.
        val unread = listOf(11098850475L to ListingCheck.UNREAD_TITLE + "11098850475", 10984843849L to "Bracelet Jonc")
        assertEquals(11098850475L, ListingCheck.newListing(unread, known, title))
        // Seule inconnue récente mais sans rapport avec la fiche : rien.
        assertEquals(null, ListingCheck.newListing(listOf(11098850475L to "Collier tennis strass argenté"), known, title))
        // Deux inconnues récentes sans titre lisible : pas de choix au hasard.
        val two = listOf(11098850475L to ListingCheck.UNREAD_TITLE + "1", 11098850476L to ListingCheck.UNREAD_TITLE + "2")
        assertEquals(null, ListingCheck.newListing(two, known, title))
        assertEquals(null, ListingCheck.newListing(emptyList(), known, title))
    }
}

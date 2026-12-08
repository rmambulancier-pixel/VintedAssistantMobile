package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class OplaPlanTest {
    private fun a(id: Long, title: String, status: ArticleStatus = ArticleStatus.ONLINE, description: String = "") =
        Article(id, title, 100, 990, status, id, description = description)

    private fun row(articleId: Long, platform: String, removed: Long? = null) = PlatformListing(0, articleId, platform, "", 990, articleId, removed)

    @Test
    fun oneListingPerModelAndSoldOnesToRemove() {
        val articles = listOf(
            a(1, "Collier tennis 45 cm"), a(2, "Collier tennis 45 cm"), a(3, "Collier  TENNIS 45 cm", ArticleStatus.DRAFT),
            a(4, "Bracelet trèfle doré"), a(5, "Bracelet trèfle doré", ArticleStatus.SOLD),
            a(6, "Pendentif croix"), a(7, "Bague", ArticleStatus.WITHDRAWN),
        )
        // Pendentif déjà sur Opla ; trèfle : l'annonce Opla est sur la pièce vendue.
        val plan = OplaPlan.of(articles, listOf(row(6, "Opla"), row(5, "Opla"), row(1, "Vinted")))
        assertEquals(listOf("Collier tennis 45 cm", "Bracelet trèfle doré"), plan.toPublish.map { it.lead.title })
        assertEquals(listOf(1L, 2L, 3L), plan.toPublish.first().pieces.map { it.id })
        assertEquals(listOf(6L), plan.live.flatMap { it.articleIds })
        assertEquals(listOf(5L), plan.toRemove.flatMap { it.articleIds })
    }

    @Test
    fun oplaTextKeepsTitleAndPriceAndDropsHashtags() {
        val art = a(1, "  Collier   tennis 45 cm ", description = "Collier brillant.\nLongueur 45 cm.\n#collier #tennis #y2k")
        assertEquals("Collier tennis 45 cm", OplaAd.title(art))
        assertEquals("Collier brillant.\nLongueur 45 cm.", OplaAd.description(art))
        assertEquals("9,90", OplaAd.price(art))
        assertEquals(SalePlatform.OPLA, PlatformLinks.platformOf("https://opla.co/p/123"))
        assertEquals(SalePlatform.OPLA.label, SellerApps.platformOf("co.opla.app"))
    }
}

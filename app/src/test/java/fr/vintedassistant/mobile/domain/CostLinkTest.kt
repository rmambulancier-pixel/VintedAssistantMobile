package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class CostLinkTest {
    private fun item(id: Long, name: String, cost: Long, quantity: Int) = PurchaseItem(id = id, orderId = 1, name = name, imageFile = null, linkedCount = 0,
        unitPriceCents = cost, quantity = quantity, landedUnitCents = cost)

    private fun fiche(id: Long, title: String, cost: Long, status: ArticleStatus = ArticleStatus.ONLINE) =
        Article(id = id, title = title, costCents = cost, priceCents = 900, status = status, createdAt = 0)

    @Test fun `meme cout et tous les mots du titre, dans la limite des pieces libres`() {
        val items = listOf(item(1, "Pendentif lune en acier, style ancien", 150, 2), item(2, "Bracelet lune en acier", 150, 5))
        val links = LinkAudit.costLinks(listOf(fiche(1, "Pendentif Lune Acier", 150), fiche(2, "Pendentif Lune Acier", 150),
            fiche(3, "Pendentif Lune Acier", 150, ArticleStatus.SOLD), fiche(4, "Pendentif Lune Acier", 140),
            fiche(5, "Collier soleil doré", 150)), items)
        assertEquals(mapOf(3L to 1L, 1L to 1L), links)
    }
}

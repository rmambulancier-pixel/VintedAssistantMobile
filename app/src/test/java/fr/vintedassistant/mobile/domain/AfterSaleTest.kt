package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Test

/** Données inventées. */
class AfterSaleTest {
    private val day = 86_400_000L
    private val now = 100 * day
    private fun article(id: Long, status: ArticleStatus, title: String = "Bague exemple") =
        Article(id = id, title = title, costCents = 0, priceCents = 900, status = status, createdAt = 0)
    private fun sale(id: Long, articleId: Long, at: Long = now - day, platform: String = "Vinted") =
        Sale(id, articleId, "Bague exemple", "", 900, 0, 0, at, null, platform = platform)
    private val articles = listOf(article(1, ArticleStatus.SOLD), article(2, ArticleStatus.DRAFT), article(3, ArticleStatus.DRAFT))

    @Test fun `un seul exemplaire suivant est propose`() {
        assertEquals(listOf(2L), AfterSale.plan(articles, listOf(sale(1, 1)), emptyList(), now).map { it.next.id })
    }

    @Test fun `rien apres une vente ancienne, ailleurs ou sans exemplaire identique`() {
        assertEquals(emptyList<AfterSale.Todo>(), AfterSale.plan(articles, listOf(sale(1, 1, at = now - 31 * day)), emptyList(), now))
        assertEquals(emptyList<AfterSale.Todo>(), AfterSale.plan(articles, listOf(sale(1, 1, platform = "eBay")), emptyList(), now))
        assertEquals(emptyList<AfterSale.Todo>(), AfterSale.plan(articles.take(1), listOf(sale(1, 1)), emptyList(), now))
    }
}

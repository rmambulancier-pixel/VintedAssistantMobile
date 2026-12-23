package fr.vintedassistant.mobile.domain

import fr.vintedassistant.mobile.data.ShowcaseStore
import fr.vintedassistant.mobile.domain.Showcase.Channel
import fr.vintedassistant.mobile.domain.Showcase.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Vitrine Facebook et Instagram. Données inventées. */
class ShowcaseTest {
    private val ebayUrl = "https://www.ebay.fr/itm/123456789012"
    private val lbcUrl = "https://www.leboncoin.fr/ad/bijoux/1000001"
    private fun article(id: Long = 1, status: ArticleStatus = ArticleStatus.ONLINE, text: String = "Collier fin. Remise en main propre possible.\nEnvoi rapide.") =
        Article(id = id, title = "Collier doré test", costCents = 100, priceCents = 1000, status = status, createdAt = 1, description = text, photos = listOf("a"))
    private fun row(platform: String, url: String, article: Long = 1, price: Long? = 1200, live: Boolean = true) =
        PlatformListing(article * 10 + platform.length, article, platform, url, price, 1, if (live) null else 2)
    private val ebay = row("eBay", ebayUrl)
    private fun post(url: String = ebayUrl) = Showcase.Post(5, 1, "Collier", Channel.FACEBOOK, "https://www.facebook.com/boutique.test/posts/1", url, 1200)

    @Test fun legendePrixEtLienDeLAnnonce() {
        val fb = Showcase.caption(Channel.FACEBOOK, article(), ebay)
        assertTrue(fb.contains(ebayUrl) && fb.contains("Envoi rapide.") && fb.contains("Collier fin."))
        assertTrue(fb.contains(Money.formatEuros(1200) + " sur eBay."))
        assertFalse(fb.contains("main propre"))
        val ig = Showcase.caption(Channel.INSTAGRAM, article(), ebay)
        assertFalse(ig.contains("https://"))
        assertTrue(ig.contains("en bio ou en story"))
        assertTrue(Showcase.caption(Channel.FACEBOOK, article(text = "mot ".repeat(1000)), ebay).length < 1800)
    }

    @Test fun annonceLaPlusStableChoisie() {
        val vinted = row("Vinted", "https://www.vinted.fr/items/123-collier")
        assertEquals(ebay, Showcase.saleListing(article(), listOf(vinted, row("Leboncoin", lbcUrl), ebay)))
        assertEquals(vinted, Showcase.saleListing(article(), listOf(vinted, row("eBay", ebayUrl, live = false), row("Leboncoin", lbcUrl, article = 2))))
        assertNull(Showcase.saleListing(article(), listOf(row("Leboncoin", ""), row("eBay", lbcUrl))))
    }

    @Test fun ceQuiBloque() {
        assertTrue(Showcase.problems(article(), ebay, emptySet()).isEmpty())
        assertEquals(1, Showcase.problems(article(), null, emptySet()).size)
        assertEquals(1, Showcase.problems(article().copy(photos = emptyList()), ebay, emptySet()).size)
        val gold = article(text = "Plaqué or")
        assertEquals(1, Showcase.problems(gold, ebay, emptySet()).size)
        assertTrue(Showcase.problems(gold, ebay, setOf(WordingCheck.key(gold))).isEmpty())
        assertEquals(1, Showcase.problems(article(text = "Style Cartier"), ebay, emptySet()).size)
    }

    @Test fun publicationBonneTantQueSonAnnonceVit() {
        val sold = article(status = ArticleStatus.SOLD)
        assertEquals(State.OK, Showcase.stateOf(post(), listOf(article()), listOf(ebay)))
        // Vendue, annonce passée à un exemplaire identique : la publication reste bonne.
        assertEquals(State.OK, Showcase.stateOf(post(), listOf(sold, article(2)), listOf(row("eBay", ebayUrl, live = false), row("eBay", ebayUrl, article = 2))))
        assertEquals(State.GONE, Showcase.stateOf(post(), listOf(sold), listOf(ebay)))
        assertEquals(State.GONE, Showcase.stateOf(post(), listOf(article()), listOf(row("eBay", ebayUrl, live = false))))
        assertEquals(State.PRICE, Showcase.stateOf(post(), listOf(article()), listOf(row("eBay", ebayUrl, price = 900))))
    }

    @Test fun liensDePublication() {
        assertEquals("https://www.instagram.com/p/AbC_1-2", Showcase.postUrl(Channel.INSTAGRAM, " https://www.instagram.com/p/AbC_1-2/?igsh=xyz "))
        assertEquals("https://www.facebook.com/share/p/abc123/", Showcase.postUrl(Channel.FACEBOOK, "https://www.facebook.com/share/p/abc123/"))
        listOf("https://www.facebook.com/marketplace/item/123", "https://www.facebook.com/", ebayUrl, "").forEach { assertNull(it, Showcase.postUrl(Channel.FACEBOOK, it)) }
        assertNull(Showcase.postUrl(Channel.INSTAGRAM, "https://www.instagram.com/boutique.test/"))
    }

    @Test fun enregistrementAllerRetour() {
        val list = listOf(post(), post(lbcUrl).copy(channel = Channel.INSTAGRAM))
        assertEquals(list, ShowcaseStore.decode(ShowcaseStore.encode(list)))
        assertTrue(ShowcaseStore.decode(null).isEmpty() && ShowcaseStore.decode("abîmé").isEmpty())
        assertEquals(1, ShowcaseStore.decode("[{}," + ShowcaseStore.encode(listOf(post())).drop(1)).size)
    }
}

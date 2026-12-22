package fr.vintedassistant.mobile.domain

import fr.vintedassistant.mobile.data.ShowcaseStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Vitrine Facebook et Instagram (Coffre#40) : paquet, règles de texte et de photos, retrait, file. Données inventées. */
class ShowcaseTest {
    private val ebayUrl = "https://www.ebay.fr/itm/123456789012"
    private val article = Article(id = 1, title = "Collier doré test", costCents = 100, priceCents = 1000, status = ArticleStatus.ONLINE, createdAt = 1,
        description = "Collier fin.\nEnvoi rapide. Remise en main propre possible.", photos = listOf("a", "b", "c"))
    private fun row(platform: String, url: String, article: Long = 1, price: Long? = null, live: Boolean = true, link: String = "") =
        PlatformListing(platform.length.toLong(), article, platform, url, price, 1, if (live) null else 2, link)
    private val ebay = row("eBay", ebayUrl, price = 1200)
    private fun pack(channel: SalePlatform, a: Article = article, rows: List<PlatformListing> = listOf(ebay)) =
        Showcase.pack(channel, a, a.description, rows)

    @Test
    fun jamaisDeRemiseEnMainPropreDansLesTextes() {
        for (channel in Showcase.CHANNELS) {
            val text = pack(channel).draft!!.description
            assertFalse(text, text.contains("main propre", ignoreCase = true))
            assertTrue(text.contains("Envoi postal ou relais uniquement."))
            assertTrue(text.contains("Envoi rapide."))
            assertEquals(Showcase.SHIPPING, LeboncoinAd.shippingLine(channel))
        }
        assertEquals("Beau.", Showcase.withoutHandDelivery("Beau. Pas de remise en mains propres."))
        assertTrue(Showcase.textProblems("Retrait sur place", "").isNotEmpty())
    }

    @Test
    fun prixEtLienDeLAnnonceDeVente() {
        val facebook = pack(SalePlatform.FACEBOOK)
        assertEquals(1200L, facebook.draft!!.priceCents)
        assertTrue(facebook.problems.isEmpty())
        assertTrue(facebook.draft!!.description.contains(ebayUrl))
        val instagram = pack(SalePlatform.INSTAGRAM).draft!!.description
        assertFalse(instagram.contains("https://"))
        assertTrue(instagram.contains("en bio ou en story"))
    }

    @Test
    fun exemplaireEnVenteAvecSonLienExige() {
        assertNull(pack(SalePlatform.FACEBOOK, article.copy(status = ArticleStatus.SOLD)).draft)
        val unusable = listOf(row("eBay", ebayUrl, article = 2), row("eBay", ebayUrl, live = false), row("Leboncoin", ""), row("Opla", ebayUrl),
            row("Facebook", "https://www.facebook.com/boutique.test/posts/1"))
        assertNull(pack(SalePlatform.FACEBOOK, rows = unusable).draft)
        val vinted = row("Vinted", "https://www.vinted.fr/items/123-collier")
        assertEquals("eBay", Showcase.saleListing(article, listOf(vinted, ebay))?.platform)
        assertEquals("Vinted", Showcase.saleListing(article, listOf(vinted))?.platform)
    }

    @Test
    fun matieresEtMarquesRefusees() {
        assertTrue(Showcase.textProblems("Bague dorée et argentée, encore et alors", "Sans marque").isEmpty())
        assertEquals(1, Showcase.textProblems("Bague plaqué or", "").size)
        assertEquals(2, Showcase.textProblems("Bague couleur Or et ARGENT #or", "").size)
        assertEquals(1, Showcase.textProblems("Bracelet style Pandora", "").size)
        assertEquals(1, Showcase.textProblems("Bracelet Marque-Test neuf", "marque-test").size)
    }

    @Test
    fun troisPhotosDontLeFermoirEtConfirmation() {
        assertTrue(Showcase.photoProblems(listOf("a", "b", "c"), "b", real = true).isEmpty())
        assertEquals(1, Showcase.photoProblems(listOf("a", "b", "b"), "b", real = true).size)
        assertEquals(1, Showcase.photoProblems(listOf("a", "b", "c"), "retiree", real = true).size)
        assertEquals(1, Showcase.photoProblems(listOf("a", "b", "c"), "b", real = false).size)
    }

    @Test
    fun liensDePublication() {
        val fb = SalePlatform.FACEBOOK
        assertNotNull(Showcase.postUrl(fb, " https://www.facebook.com/boutique.test/posts/123 "))
        assertNotNull(Showcase.postUrl(fb, "https://www.facebook.com/permalink.php?story_fbid=1&id=2"))
        assertNull(Showcase.postUrl(fb, "https://www.facebook.com/"))
        assertNull(Showcase.postUrl(fb, "https://www.facebook.com/marketplace/item/123"))
        assertNull(Showcase.postUrl(fb, "https://exemple.test/facebook.com/posts/1"))
        assertEquals("https://www.instagram.com/p/AbC_1-2", Showcase.postUrl(SalePlatform.INSTAGRAM, "https://www.instagram.com/p/AbC_1-2/?igsh=xyz"))
        assertNull(Showcase.postUrl(SalePlatform.INSTAGRAM, "https://www.instagram.com/boutique.test/"))
    }

    @Test
    fun vitrineARetirerDesQueLExemplaireNEstPlusEnVente() {
        val post = row("Facebook", "https://www.facebook.com/boutique.test/posts/1", link = ebayUrl)
        fun removals(status: ArticleStatus) = EbayBulk.removals(listOf(article.copy(status = status)), listOf(post, ebay), true).map { it.listing.platform }
        assertEquals(listOf("Facebook", "eBay"), removals(ArticleStatus.SOLD))
        assertEquals(listOf("Facebook"), removals(ArticleStatus.WITHDRAWN))
        assertEquals(listOf("Facebook"), removals(ArticleStatus.DRAFT))
        assertTrue(removals(ArticleStatus.ONLINE).isEmpty())
        assertEquals("Retire-la de Facebook.", PlatformTally.reminder(MultiListing.toRemove(listOf(post, ebay), 1, "eBay").map { it.platform }))
        assertFalse(Showcase.deadLink(post, listOf(ebay)))
        assertTrue(Showcase.deadLink(post, listOf(ebay.copy(url = "https://www.ebay.fr/itm/999999999999"))))
    }

    @Test
    fun niVenteNiLectureDesNotifications() {
        assertTrue(Showcase.CHANNELS.none { it in SalePlatform.FOR_SALE || it in MultiListing.PLATFORMS })
        assertEquals(SalePlatform.entries.size, SalePlatform.FOR_SALE.size + Showcase.CHANNELS.size)
        for (channel in Showcase.CHANNELS) assertFalse(SellerApps.packageOf(channel.label) in SellerApps.packages + SellerApps.VINTED)
    }

    @Test
    fun unePublicationParJourEtArretConservesApresRedemarrage() {
        val hour = 3_600_000L
        val now = 1_766_400_000_000L
        val draft = pack(SalePlatform.FACEBOOK).draft!!
        val item = RelistQueue.Item(1, SalePlatform.FACEBOOK, draft, photosReady = true)
        var s = RelistQueue.validate(RelistQueue.State(items = listOf(item)), 1, SalePlatform.FACEBOOK, draft, now)
        val ready = item.copy(validated = draft)
        assertEquals(RelistQueue.Decision.Ready, RelistQueue.decide(s, ready, Showcase.PACE, listOf(ebay), now))
        s = RelistQueue.published(s, ready, "https://www.facebook.com/boutique.test/posts/1", now)
        s = s.copy(items = listOf(ready.copy(articleId = 2, photosReady = false)))
        val again = ShowcaseStore.decode(ShowcaseStore.encode(s), now)
        assertEquals(s, again)
        val second = ready.copy(articleId = 2)
        assertTrue(RelistQueue.decide(again, second, Showcase.PACE, emptyList(), now + hour) is RelistQueue.Decision.Wait)
        assertEquals(RelistQueue.Decision.Ready, RelistQueue.decide(again, second, Showcase.PACE, emptyList(), now + 25 * hour))
        // Un signal sur Instagram arrête aussi Facebook, et l'arrêt survit au redémarrage.
        val halted = RelistQueue.halt(again, SalePlatform.INSTAGRAM, RelistQueue.Signal.RESTRICTION, now)
        assertEquals(halted, ShowcaseStore.decode(ShowcaseStore.encode(halted), now))
        assertTrue(RelistQueue.decide(halted, second, Showcase.PACE, emptyList(), now + 99 * hour) is RelistQueue.Decision.Blocked)
        assertNotNull(ShowcaseStore.decode("illisible", now).halt)
        assertEquals(RelistQueue.State(), ShowcaseStore.decode(null, now))
    }
}

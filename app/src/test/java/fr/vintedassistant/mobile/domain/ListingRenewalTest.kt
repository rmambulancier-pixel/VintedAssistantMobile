package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** Données inventées. */
class ListingRenewalTest {
    private fun article(id: Long, title: String = "Bague exemple", status: ArticleStatus = ArticleStatus.DRAFT, model: Long? = null) =
        Article(id = id, title = title, costCents = 100, priceCents = 900, status = status, createdAt = id, description = "Texte", modelId = model, photos = listOf("p$id.jpg"))
    private val sold = article(1, status = ArticleStatus.SOLD)
    private fun template(id: Long, position: Int, title: String = "Titre $id", description: String = "Description $id") =
        ListingTemplate(id, "sku:A|", title, description, position)
    private fun renewal(article: Long, template: Long?, at: Long, from: Long = 1, platforms: List<String> = listOf("Vinted")) =
        Renewal(article, from, "sku:A|", template, platforms, at)
    private fun live(article: Long, platform: String, sku: String = "") = PlatformListing(article, article, platform, publishedAt = 1, sku = sku)

    @Test fun `les textes tournent dans l'ordre puis recommencent`() {
        val templates = listOf(template(7, 2), template(9, 0), template(8, 1))
        val used = mutableListOf<Renewal>()
        val order = (1L..5L).map { n ->
            ListingRenewal.nextTemplate(templates, used, sold)!!.id.also { used += renewal(100 + n, it, at = n) }
        }
        assertEquals(listOf(9L, 8L, 7L, 9L, 8L), order)
    }

    @Test fun `un texte ajoute en cours de route passe une seule fois en priorite`() {
        val used = listOf(renewal(10, 1, 1), renewal(11, 2, 2), renewal(12, 1, 3))
        val templates = listOf(template(1, 0), template(2, 1), template(3, 2))
        assertEquals(3L, ListingRenewal.nextTemplate(templates, used, sold)!!.id)
        assertEquals(2L, ListingRenewal.nextTemplate(templates, used + renewal(13, 3, 4), sold)!!.id)
    }

    @Test fun `le texte de la piece vendue n'est pas repris juste apres`() {
        val same = template(1, 0, sold.title, sold.description)
        assertEquals(2L, ListingRenewal.nextTemplate(listOf(same, template(2, 1)), emptyList(), sold)!!.id)
        assertEquals(1L, ListingRenewal.nextTemplate(listOf(same), emptyList(), sold)!!.id)
    }

    @Test fun `sans texte enregistre, rien n'est choisi`() = assertNull(ListingRenewal.nextTemplate(emptyList(), emptyList(), sold))

    @Test fun `un champ vide laisse celui de la fiche`() {
        val out = ListingRenewal.apply(sold, template(1, 0, title = "", description = "Autre"))
        assertEquals("Bague exemple" to "Autre", out.title to out.description)
    }

    @Test fun `controle de la saisie`() {
        assertNotNull(ListingRenewal.problem(" ", ""))
        assertNotNull(ListingRenewal.problem("x".repeat(Article.TITLE_MAX_LENGTH + 1), ""))
        assertNotNull(ListingRenewal.problem("", "x".repeat(Article.TEXT_MAX_LENGTH + 1)))
        assertNull(ListingRenewal.problem("Titre", ""))
    }

    @Test fun `le lot suivant est le premier libre qui a des photos`() {
        fun lot(id: Long, position: Int, photos: Int, article: Long? = null) = PhotoLot(id, "sku:A|", position, List(photos) { "$id-$it.jpg" }, article)
        assertEquals(4L, ListingRenewal.nextLot(listOf(lot(1, 0, 2, article = 9), lot(2, 1, 0), lot(3, 3, 1), lot(4, 2, 1)))!!.id)
        assertNull(ListingRenewal.nextLot(listOf(lot(1, 0, 2, article = 9), lot(2, 1, 0))))
    }

    @Test fun `deux titres du meme bijou gardent la meme identite, meme en boucle apres un retour`() {
        val pieces = listOf(sold, article(2, "Autre titre"), article(3, "Troisieme titre"), article(4, "Collier"))
        val chain = listOf(renewal(2, null, 1, from = 1), renewal(3, null, 2, from = 2), renewal(1, null, 3, from = 3))
        val key = ListingRenewal.identity(pieces, chain)
        assertEquals(listOf("bague exemple", "bague exemple", "bague exemple", "collier"), pieces.map(key))
    }

    @Test fun `a publier suit les plateformes restantes`() {
        val pieces = listOf(sold, article(2, status = ArticleStatus.ONLINE), article(3, status = ArticleStatus.SOLD), article(4))
        val renewals = listOf(renewal(2, null, 1, platforms = listOf("Vinted", "Opla")), renewal(3, null, 2), renewal(4, null, 3, platforms = emptyList()))
        val out = ListingRenewal.toPublish(pieces, renewals, listOf(live(2, "Vinted")))
        assertEquals(listOf(2L to listOf("Opla")), out.map { it.article.id to it.platforms })
    }

    /** Régression évitée : regroupées par titre, deux pièces d'un même bijou auraient eu deux annonces. */
    @Test fun `un titre different ne cree pas de seconde annonce eBay ou Opla`() {
        val pieces = listOf(article(1, status = ArticleStatus.ONLINE), article(2, "Autre titre"))
        val renewals = listOf(renewal(2, 5, 1))
        val ebay = EbayBulk.plan(pieces, listOf(live(1, "eBay", "SKU1")), renewals = renewals).single()
        assertEquals("SKU1", ebay.existingSku)
        assertEquals(null, EbayBulk.plan(pieces, listOf(live(1, "eBay", "SKU1"))).single().existingSku)
        assertEquals(emptyList<OplaPlan.Model>(), OplaPlan.of(pieces, listOf(live(1, "Opla")), renewals).toPublish)
    }

    @Test fun `l'annonce de la piece vendue passe sur l'exemplaire au titre different`() {
        val pieces = listOf(sold, article(2, "Autre titre"))
        assertEquals(listOf(2L), ListingHandover.plan(pieces, listOf(live(1, "Leboncoin")), renewals = listOf(renewal(2, 5, 1))).map { it.toId })
    }

    @Test fun `modele parent sans achat, le brouillon du meme modele suit`() {
        val gone = article(1, status = ArticleStatus.SOLD, model = 4)
        val stock = StockLedger.build(emptyList(), listOf(gone, article(2, model = 4), article(3, model = 5)))
        assertEquals("model:4", ListingRenewal.refKey(gone, stock))
        assertEquals(2L, NextPiece.plan(gone, stock, emptyList(), soldOn = "Vinted")!!.reuse!!.id)
        assertNull(NextPiece.plan(article(1, status = ArticleStatus.SOLD, model = 9), stock, emptyList(), soldOn = "Vinted"))
        assertNull(ListingRenewal.refKey(article(8), stock))
    }

    /** Chaque structure proposée donne un titre et un texte nouveaux : le bijou doit rester une seule annonce. */
    @Test fun `aucune structure de texte ne casse la protection contre les doublons`() {
        val first = article(1, status = ArticleStatus.ONLINE).copy(material = "acier", color = "Doré", condition = "Neuf sans étiquette", category = "Bagues")
        val proposals = TextProposals.local(first, emptyList())
        assertEquals(TextStructure.entries.size, proposals.size)
        proposals.forEach { p ->
            val next = first.copy(id = 2, status = ArticleStatus.DRAFT, title = p.title, description = p.description)
            val pieces = listOf(first, next)
            val renewals = listOf(renewal(2, 5, 1))
            assertEquals("SKU1", EbayBulk.plan(pieces, listOf(live(1, "eBay", "SKU1")), renewals = renewals).single().existingSku)
            assertEquals(emptyList<OplaPlan.Model>(), OplaPlan.of(pieces, listOf(live(1, "Opla")), renewals).toPublish)
            assertEquals(1, ListingHygiene.keys(pieces, StockLedger.build(emptyList(), pieces), renewals).values.toSet().size)
        }
    }
}

package fr.vintedassistant.mobile.domain

import fr.vintedassistant.mobile.domain.Coherence.Kind
import fr.vintedassistant.mobile.domain.Coherence.Line
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoherenceTest {
    private val day = DAY_MS
    private val now = 100 * day
    private val line = "Bracelet femme luxueux motif Cœur porte-bonheur en alliage avec incrustation en zircon versicolore"
    private val lines = listOf(
        Line(335, "$line (Or + rose)"), Line(337, "$line (Argent + Rose)"), Line(330, "$line (Argent + bleu)"),
    )

    private fun art(id: Long, title: String, status: ArticleStatus, item: Long? = null, url: String = "") =
        Article(id, title, 40, 500, status, id, vintedUrl = url, purchaseItemId = item)

    private fun sale(id: Long, articleId: Long, title: String, at: Long, notes: String = "") =
        Sale(id, articleId, title, "", 500, 40, 0, at, null, notes = notes)

    @Test fun `coloris contradictoire`() {
        assertTrue(Coherence.contradicts("Bracelet trèfle strass rose poudré et or 17 cm", "$line (Argent + Rose)"))
        assertFalse(Coherence.contradicts("Bracelet trèfle strass rose rubis argenté 17 cm", "$line (Argent + Rose)"))
        assertFalse(Coherence.contradicts("Bracelet trèfle strass rose poudré et or", "$line (Or + rose)"))
        assertTrue(Coherence.contradicts("Bracelet trèfle argenté strass rose", "$line (Argent + bleu)"))
        assertFalse(Coherence.contradicts("Collier trésor doré", "Collier (Or)"))
    }

    @Test fun `cas du bracelet rose rubis argente`() {
        val articles = listOf(
            art(66, "Bracelet trèfle strass rose poudré et or 17 cm style joaillerie vintage chic", ArticleStatus.DRAFT, 337),
            art(46, "Bracelet trèfle acier inoxydable argenté strass brillants chic", ArticleStatus.DRAFT, 330),
            art(69, "Bracelet trèfle strass rose rubis argenté 17 cm joaillerie vintage style chic", ArticleStatus.ONLINE, null, "https://www.vinted.fr/items/1"),
        )
        val issues = Coherence.check(articles, emptyList(), lines, now)
        val dup = issues.single { it.kind == Kind.DUPLICATE_PIECE }
        assertEquals(69L, dup.articleId)
        assertEquals(66L, dup.otherId)
        assertEquals(337L, dup.itemId)
        assertEquals(66L, issues.single { it.kind == Kind.VARIANT_MISMATCH }.articleId)
    }

    @Test fun `cas du bracelet ange argente`() {
        val t = "Bracelet Ange Gardien Acier Inoxydable 304 Argenté Ajustable"
        val sales = listOf(
            sale(35, 3, t, now - 6 * day),
            sale(36, 58, t, now, "Vue vendue à l'import du dressing : prix affiché, à corriger si une offre a été acceptée."),
        )
        val issue = Coherence.check(emptyList(), sales, emptyList(), now).single()
        assertEquals(Kind.DUPLICATE_SALE, issue.kind)
        assertEquals(36L, issue.otherId)
    }

    @Test fun `deux vraies ventes du meme bijou ne sont pas signalees`() {
        val t = "Pendentif Croix Acier inoxydable Vintage"
        val sales = listOf(sale(32, 60, t, now - day), sale(33, 61, t, now))
        assertTrue(Coherence.check(emptyList(), sales, emptyList(), now).isEmpty())
    }

    private fun bought(id: Long, articleId: Long, title: String, at: Long, buyer: String, price: Long = 500) =
        Sale(id, articleId, title, "", price, 61, 0, at, null, buyer = buyer)

    /** 6 décembre : une seule vente reçue de mushu42, deux ventes enregistrées sur deux fiches d'ange doré. */
    @Test fun `meme vente enregistree deux fois`() {
        val sales = listOf(
            bought(60, 99, "Bracelet Ange Gardien Acier Inoxydable 304 Doré Ajustable", now - 3_600_000, "mushu42"),
            bought(61, 65, "Bracelet Ange Gardien Acier Inoxydable Doré Ajustable Neuf", now, "Mushu42 "),
        )
        val issue = Coherence.check(emptyList(), sales, emptyList(), now).single()
        assertEquals(Kind.DUPLICATE_SALE, issue.kind)
        assertEquals(61L, issue.otherId)
        assertEquals(60L, issue.pairId)
    }

    @Test fun `deux pieces differentes au meme acheteur ne sont pas un doublon`() {
        val sales = listOf(
            bought(70, 1, "Collier tennis 45 cm rivière de strass argenté", now, "agora44", 700),
            bought(71, 2, "Bracelet trèfle strass noir onyx argenté", now, "agora44", 400),
            // Même bijou, même prix, mais à une semaine d'écart : deux vraies ventes.
            bought(72, 3, "Pendentif Croix Acier inoxydable Vintage", now - 7 * day, "lea"),
            bought(73, 4, "Pendentif Croix Acier inoxydable Vintage", now, "lea"),
        )
        assertTrue(Coherence.check(emptyList(), sales, emptyList(), now).isEmpty())
        // Une vente annulée ne compte pas.
        val cancelled = listOf(bought(80, 5, "Ange doré", now, "zoe"), bought(81, 6, "Ange doré", now, "zoe").copy(shippingStatus = ShippingStatus.CANCELLED))
        assertTrue(Coherence.check(emptyList(), cancelled, emptyList(), now).isEmpty())
    }

    /** Lots ange du 4 décembre : XLJ459 (doré) et XLY459 (argenté), une fiche argentée dans le lot doré et l'inverse. */
    @Test fun `lot melange ange dore et argente`() {
        val name = "Bracelet Ange Femme en Acier Inoxydable 304, Plaqué Or 18 Carats avec Revêtement PVD, Chaîne Croix Brillante"
        val lots = listOf(Line(314, "$name (Taille Unique | XLJ459)"), Line(316, "$name (Taille Unique | XLY459)"))
        val argent = "Bracelet Ange Gardien Acier Inoxydable 304 Argenté Ajustable"
        val articles = listOf(
            art(65, "Bracelet Ange Gardien Acier Inoxydable Doré Ajustable Neuf", ArticleStatus.ONLINE, 314),
            art(56, argent, ArticleStatus.ONLINE, 314),
            art(43, "$name (Taille Unique | XLJ459)", ArticleStatus.SOLD, 314),
            art(58, argent, ArticleStatus.SOLD, 316),
            art(54, argent, ArticleStatus.ONLINE, 316),
            art(3, argent, ArticleStatus.ONLINE, 316),
            art(99, "Bracelet Ange Gardien Acier Inoxydable 304 Doré Ajustable", ArticleStatus.SOLD, 316),
        )
        val issue = Coherence.check(articles, emptyList(), lots, now).single()
        assertEquals(Kind.MIXED_LOT, issue.kind)
        assertEquals(56L, issue.articleId)
        assertEquals(99L, issue.otherId)
        assertEquals(316L, issue.itemId)
    }

    @Test fun `lot melange sans majorite et lot coherent`() {
        val lots = listOf(Line(1, "Collier chapelet (A)"), Line(2, "Collier chapelet (B)"))
        val tie = listOf(
            art(10, "Collier chapelet doré", ArticleStatus.ONLINE, 1),
            art(11, "Collier chapelet argenté", ArticleStatus.ONLINE, 1),
        )
        val issue = Coherence.check(tie, emptyList(), lots, now).single()
        assertEquals(Kind.MIXED_LOT, issue.kind)
        assertEquals(null, issue.otherId)
        val clean = listOf(art(20, "Collier chapelet doré", ArticleStatus.ONLINE, 2), art(21, "Collier chapelet doré perlé", ArticleStatus.SOLD, 2))
        assertTrue(Coherence.check(clean, emptyList(), lots, now).isEmpty())
        assertEquals("or", Coherence.metalOf("Bracelet plaqué or"))
        assertEquals(null, Coherence.metalOf("Bracelet bicolore argenté et doré"))
    }
}

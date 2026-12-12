package fr.vintedassistant.mobile.domain

import fr.vintedassistant.mobile.domain.ArticleStatus.DRAFT
import fr.vintedassistant.mobile.domain.ArticleStatus.ONLINE
import fr.vintedassistant.mobile.domain.ArticleStatus.SOLD
import fr.vintedassistant.mobile.domain.ImportReconcile.Fiche
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportReconcileTest {
    private val trefle = "Bracelet style joaillerie argenté et noir trèfle gothique chic strass 18 cm"
    private val tennis = "Collier tennis 40 cm rivière de strass argenté brillant Y2K"

    private fun real(id: Long, title: String, itemId: Long?, status: ArticleStatus = ONLINE, sale: Boolean = false) =
        Fiche(id, title, itemId, status, hasPurchase = true, hasSale = sale, costCents = 40, createdAt = id)
    private fun imported(id: Long, title: String, itemId: Long) =
        Fiche(id, title, itemId, ONLINE, hasPurchase = false, hasSale = false, costCents = 0, createdAt = 1000 + id)

    @Test fun `annonce republiee, la nouvelle va sur la fiche dont l'ancienne annonce a disparu`() {
        val fiches = listOf(real(1, trefle, itemId = 100), imported(2, trefle, itemId = 200))
        val plan = ImportReconcile.plan(fiches, active = setOf(200), sold = emptySet(), reliable = true)
        assertEquals(listOf(1L to 2L), plan.merges)
    }

    @Test fun `deux pieces identiques en ligne restent deux fiches`() {
        val fiches = listOf(real(1, trefle, itemId = 100), imported(2, trefle, itemId = 200))
        val plan = ImportReconcile.plan(fiches, active = setOf(100, 200), sold = emptySet(), reliable = true)
        assertTrue(plan.isEmpty)
    }

    @Test fun `annonce vendue lue en ligne, rattachee a la fiche vendue, jamais a un brouillon`() {
        val fiches = listOf(real(1, tennis, itemId = null, status = SOLD, sale = true), real(3, tennis, itemId = null, status = DRAFT), imported(2, tennis, itemId = 300))
        val plan = ImportReconcile.plan(fiches, active = emptySet(), sold = setOf(300), reliable = true)
        assertEquals(listOf(1L to 2L), plan.merges)
    }

    @Test fun `annonce vendue sans fiche vendue, marquee vendue, sans vente inventee`() {
        val fiches = listOf(real(3, tennis, itemId = null, status = DRAFT), imported(2, tennis, itemId = 300))
        val plan = ImportReconcile.plan(fiches, active = emptySet(), sold = setOf(300), reliable = true)
        assertEquals(listOf(2L), plan.markSold)
        assertTrue(plan.merges.isEmpty())
    }

    @Test fun `annonce disparue, doublon retire seulement si la lecture est complete`() {
        val fiches = listOf(real(1, trefle, itemId = 100), imported(2, trefle, itemId = 200))
        assertEquals(listOf(2L), ImportReconcile.plan(fiches, emptySet(), emptySet(), reliable = true).drops)
        assertTrue(ImportReconcile.plan(fiches, emptySet(), emptySet(), reliable = false).isEmpty)
    }

    @Test fun `une fiche avec achat n'est jamais retiree`() {
        val fiches = listOf(real(1, trefle, itemId = 100), real(2, trefle, itemId = 200))
        assertTrue(ImportReconcile.plan(fiches, setOf(300), emptySet(), reliable = true).isEmpty)
    }

    @Test fun `correspondance a l'import`() {
        val fiches = listOf(real(1, trefle, itemId = 100), real(4, trefle, itemId = null, status = DRAFT))
        // Lien exact.
        assertEquals(1L, ImportReconcile.match(100, trefle, false, fiches, setOf(100), emptySet()))
        // Nouvelle annonce, l'ancienne (100) a disparu : fiche 1 (en ligne, avec achat) avant le brouillon.
        assertEquals(1L, ImportReconcile.match(200, trefle, false, fiches, setOf(200), emptySet()))
        // L'ancienne est encore en ligne : le brouillon sans lien.
        assertEquals(4L, ImportReconcile.match(200, trefle, false, fiches, setOf(100, 200), emptySet()))
        // Import d'une seule annonce : seul un lien vide compte.
        assertEquals(4L, ImportReconcile.match(200, trefle, false, fiches, null, emptySet()))
        // Annonce vendue : jamais une fiche en stock.
        assertNull(ImportReconcile.match(200, trefle, true, fiches, setOf(200), emptySet()))
    }
}

class MisattributedSaleTest {
    private val ange = "Bracelet Ange Gardien Acier Inoxydable 304 Argenté Ajustable"
    private val day = 24L * 3600 * 1000
    private val now = 100 * day
    private fun f(id: Long, itemId: Long?, status: ArticleStatus) = Fiche(id, ange, itemId, status, true, false, 61, id)

    @Test fun `vente rattachee a l'autre fiche du meme bijou`() {
        val fiches = listOf(f(3, 10576190375, ArticleStatus.SOLD), f(58, 10741442704, ArticleStatus.ONLINE))
        val sales = listOf(ImportReconcile.SaleRef(35, 3, ange, now - 6 * day))
        assertEquals(35L, ImportReconcile.misattributedSale(fiches[1], sales, fiches, soldScan = setOf(10741442704), now = now))
    }

    @Test fun `les deux annonces vendues, deux ventes distinctes`() {
        val fiches = listOf(f(3, 10576190375, ArticleStatus.SOLD), f(58, 10741442704, ArticleStatus.ONLINE))
        val sales = listOf(ImportReconcile.SaleRef(35, 3, ange, now - 6 * day))
        assertNull(ImportReconcile.misattributedSale(fiches[1], sales, fiches, setOf(10741442704, 10576190375), now))
    }

    @Test fun `vente trop ancienne, ignoree`() {
        val fiches = listOf(f(3, null, ArticleStatus.SOLD), f(58, 10741442704, ArticleStatus.ONLINE))
        val sales = listOf(ImportReconcile.SaleRef(35, 3, ange, now - 60 * day))
        assertNull(ImportReconcile.misattributedSale(fiches[1], sales, fiches, setOf(10741442704), now))
    }

    // ---------- Annonce au titre illisible (11 décembre, collier chapelet) ----------

    private val chapelet = "Collier Chapelet Rosaire Acier Inoxydable 304 Doré"
    private fun piece(id: Long, itemId: Long?, price: Long = 1000, status: ArticleStatus = ONLINE) =
        Fiche(id, chapelet, itemId, status, hasPurchase = true, hasSale = false, costCents = 203, createdAt = id, priceCents = price)

    @Test
    fun unreadTitleGoesToTheFicheJustFilledOrASiblingPiece() {
        val unread = ListingCheck.UNREAD_TITLE + "11179926174"
        // Fiche remplie encore sans annonce : elle prend l'annonce.
        assertEquals(107L, ImportReconcile.match(11179926174, unread, false, listOf(piece(107, null), piece(108, null)), null, emptySet(), 1000, listOf(107)))
        // Fiche remplie déjà reliée (publiée deux fois) : une autre pièce du même bijou sans annonce.
        assertEquals(108L, ImportReconcile.match(11179926174, unread, false, listOf(piece(107, 11179900000), piece(108, null)), null, emptySet(), 1000, listOf(107)))
        // Prix différent, ou titre lisible et différent, ou aucun remplissage : rien de sûr, nouvelle fiche.
        assertNull(ImportReconcile.match(11179926174, unread, false, listOf(piece(107, null, price = 1500)), null, emptySet(), 1000, listOf(107)))
        assertNull(ImportReconcile.match(11179926174, "Bague", false, listOf(piece(107, null)), null, emptySet(), 1000, listOf(107)))
        assertNull(ImportReconcile.match(11179926174, unread, false, listOf(piece(107, null)), null, emptySet(), 1000, emptyList()))
        // Annonce vendue : jamais par ce chemin.
        assertNull(ImportReconcile.match(11179926174, unread, true, listOf(piece(107, null)), null, emptySet(), 1000, listOf(107)))
    }

    @Test
    fun existingPlaceholderFindsItsPieceOnlyFromFillsJustBefore() {
        val day = 24L * 3600 * 1000
        val created = 100 * day
        val p = Fiche(111, ListingCheck.UNREAD_TITLE + "11179926174", 11179926174, ONLINE, false, false, 0, created, priceCents = 1000)
        val fiches = listOf(p, piece(107, 11179900000), piece(108, null), piece(109, null, status = ArticleStatus.SOLD))
        assertEquals(108L, ImportReconcile.placeholderTarget(p, fiches, listOf(107L to created - 60_000)))
        // Remplissage trop ancien ou postérieur : rien.
        assertNull(ImportReconcile.placeholderTarget(p, fiches, listOf(107L to created - 3 * day)))
        assertNull(ImportReconcile.placeholderTarget(p, fiches, listOf(107L to created + 60_000)))
        // Fiche avec un coût ou un achat : ce n'est pas une fiche provisoire.
        assertNull(ImportReconcile.placeholderTarget(p.copy(costCents = 100), fiches, listOf(107L to created - 60_000)))
    }
}

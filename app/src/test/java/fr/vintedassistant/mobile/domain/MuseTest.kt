package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class MuseTest {
    private val online = Article(1, "Collier", 150, 990, ArticleStatus.ONLINE, 1, floorPriceCents = 700, description = "Texte")
    private val sold = Article(2, "Bague", 100, 500, ArticleStatus.SOLD, 2)
    private val draft = Article(3, "Bracelet", 120, 800, ArticleStatus.DRAFT, 3)
    private val all = listOf(online, sold, draft)

    // ---------- Import CSV ----------

    @Test
    fun validFileIsAcceptedWithBeforeAndAfter() {
        val plan = MuseCsv.plan("id;titre;prix\n1;Collier doré;12,50\n3;Bracelet;8\n", all)
        assertTrue(plan.accepted)
        assertEquals(1, plan.lines.size)
        assertEquals(990L, plan.lines[0].before.priceCents)
        assertEquals(1250L, plan.lines[0].after.priceCents)
        assertEquals(listOf("titre", "prix"), plan.lines[0].columns)
        assertEquals(1, plan.unchanged)
    }

    @Test
    fun oneMalformedLineRefusesTheWholeFile() {
        // Ligne 2 correcte, ligne 3 au prix illisible : rien n'est applicable.
        val plan = MuseCsv.plan("id;titre;prix\n1;Collier doré;12,50\n3;Bracelet;douze\n", all)
        assertFalse(plan.accepted)
        assertEquals(listOf(3), plan.problems.map { it.line })
        assertEquals(1, plan.lines.size) // montrée dans l'aperçu, mais pas applicable
    }

    @Test
    fun extraColumnsAreAProblem() {
        val plan = MuseCsv.plan("id;titre\n1;Collier;en trop\n", all)
        assertFalse(plan.accepted)
        assertEquals(2, plan.problems.single().line)
    }

    @Test
    fun soldPriceNeverChangesButOtherColumnsMay() {
        assertFalse(MuseCsv.plan("id;prix\n2;6\n", all).accepted)
        assertFalse(MuseCsv.plan("id;prix_plancher\n2;4\n", all).accepted)
        val ok = MuseCsv.plan("id;mots_cles\n2;argent\n", all)
        assertTrue(ok.accepted)
    }

    @Test
    fun noCreationNoDeletionNoStatusChange() {
        assertFalse(MuseCsv.plan("id;titre;prix\n;Nouveau;5\n", all).accepted)
        assertFalse(MuseCsv.plan("id;titre\n99;Inconnu\n", all).accepted)
        // Le statut est ignoré : passer « SOLD » ou vider la fiche ne change rien.
        val plan = MuseCsv.plan("id;statut\n1;WITHDRAWN\n", all)
        assertFalse(plan.accepted)
        assertEquals(1, plan.unchanged)
    }

    @Test
    fun sameFicheTwiceIsRefused() {
        val plan = MuseCsv.plan("id;titre\n1;A\n1;B\n", all)
        assertFalse(plan.accepted)
        assertEquals(3, plan.problems.single().line)
    }

    @Test
    fun undoRestoresOnlyChangedColumnsUnlessEditedSince() {
        val before = BatchCsv.fieldsOf(online)
        val after = before.copy(title = "Collier doré", priceCents = 1250)
        val e = MuseCsv.Entry(1, "Collier", before, after)
        // Mots-clés changés à la main ensuite : gardés.
        val current = after.copy(keywords = "or")
        val restored = MuseCsv.undo(current, e)!!
        assertEquals("Collier", restored.title)
        assertEquals(990L, restored.priceCents)
        assertEquals("or", restored.keywords)
        // Prix retouché depuis : annulation refusée.
        assertNull(MuseCsv.undo(after.copy(priceCents = 1100), e))
    }

    @Test
    fun journalRoundTrip() {
        val f = BatchCsv.fieldsOf(online)
        val list = listOf(MuseCsv.Import(5, 6, "Fichier", "Téléchargements/x.zip", listOf(MuseCsv.Entry(1, "Collier", f, f.copy(floorPriceCents = null), undoneAt = 9))))
        assertEquals(list, MuseCsv.fromJson(MuseCsv.toJson(list)))
        assertEquals(emptyList<MuseCsv.Import>(), MuseCsv.fromJson("pas du json"))
    }

    // ---------- Événements ----------

    private val order = PurchaseOrder(10, "Nihao", "NH1", 0, 1000, 200, 0, listOf(PurchaseItem(100, 10, "Bague", null, 500, 2, 600, 0)))

    @Test
    fun firstPassHasNoEventsThenChangesAreListed() {
        val s0 = SyncEvents.snapshot(all, emptyList(), emptyList(), emptyList())
        assertTrue(SyncEvents.diff(null, s0, 1, emptyList(), emptyList(), emptyList()).isEmpty())
        val sale = Sale(7, 1, "Collier", "", 990, 150, 0, 5, null)
        val listing = PlatformListing(20, 3, "eBay", publishedAt = 4)
        val articles = listOf(online.copy(status = ArticleStatus.SOLD), sold, draft.copy(priceCents = 700), Article(4, "Boucles", 50, 300, ArticleStatus.DRAFT, 4))
        val s1 = SyncEvents.snapshot(articles, listOf(sale), listOf(order), listOf(listing))
        val ev = SyncEvents.diff(s0, s1, 9, listOf(sale), listOf(order), listOf(listing))
        assertEquals(listOf("vente", "achat", "statut", "prix", "ajout", "annonce"), ev.map { it.type })
        assertEquals(990L, ev[0].amountCents)
        assertEquals(2, ev[1].quantity)
        assertEquals(1200L, ev[1].amountCents)
        // Quantité commandée modifiée ensuite.
        val order2 = order.copy(items = listOf(order.items[0].copy(quantity = 3)))
        val s2 = SyncEvents.snapshot(articles, listOf(sale), listOf(order2), listOf(listing))
        assertEquals(listOf("quantite"), SyncEvents.diff(s1, s2, 10, listOf(sale), listOf(order2), listOf(listing)).map { it.type })
    }

    @Test
    fun snapshotAndEventsRoundTrip() {
        val s = SyncEvents.snapshot(all, emptyList(), listOf(order), listOf(PlatformListing(20, 3, "eBay", publishedAt = 4)))
        assertEquals(s, SyncEvents.snapshotFrom(SyncEvents.snapshotJson(s)))
        val ev = listOf(SyncEvents.Event(1, "vente", null, "x", 1, 500))
        assertEquals(ev, SyncEvents.eventsFrom(SyncEvents.eventsJson(ev, "1.53.0", 2)))
        assertEquals(3, SyncEvents.merge(listOf(ev[0], ev[0]), listOf(ev[0], ev[0]), keep = 3).size)
    }

    // ---------- Serveur ----------

    private fun req(raw: String) = MuseHttp.read(ByteArrayInputStream(raw.toByteArray()))

    @Test
    fun requestIsReadWithBodyAndQuery() {
        val r = req("POST /modifications?x=a%20b HTTP/1.1\r\nHost: t\r\nAuthorization: Bearer abc\r\nContent-Length: 7\r\n\r\nid;prix")
        assertEquals("POST", r.method)
        assertEquals("/modifications", r.path)
        assertEquals("a b", r.query["x"])
        assertEquals("id;prix", r.body)
        assertTrue(MuseHttp.authorized(r, "abc"))
        assertFalse(MuseHttp.authorized(r, "abd"))
        assertFalse(MuseHttp.authorized(req("GET / HTTP/1.1\r\n\r\n"), "abc"))
        assertFalse(MuseHttp.authorized(r, ""))
    }

    @Test
    fun tokenIsAcceptedInUsualForms() {
        val t = "Ab-12_xyz"
        for (h in listOf("Authorization: Bearer Ab-12_xyz", "Authorization: bearer  Ab-12_xyz ", "Authorization: Token Ab-12_xyz",
            "Authorization: Ab-12_xyz", "Authorization: Bearer \"Ab-12_xyz\"", "X-Jeton: Ab-12_xyz", "X-Api-Key: Ab-12_xyz")) {
            assertTrue(h, MuseHttp.authorized(req("GET /etat HTTP/1.1\r\n$h\r\n\r\n"), t))
        }
        assertTrue(MuseHttp.authorized(req("GET /etat?token=Ab-12_xyz HTTP/1.1\r\n\r\n"), t))
        assertTrue(MuseHttp.refusal(req("GET /etat HTTP/1.1\r\n\r\n"), t).startsWith("aucun jeton"))
        assertTrue(MuseHttp.refusal(req("GET /etat HTTP/1.1\r\nAuthorization: Bearer abc\r\n\r\n"), t).contains("3 caractères reçus, 9 attendus"))
    }

    @Test(expected = MuseHttp.BadRequest::class)
    fun oversizedBodyIsRefused() {
        req("POST / HTTP/1.1\r\nContent-Length: ${MuseHttp.MAX_BODY + 1}\r\n\r\n")
    }

    @Test
    fun responseHasLengthAndNoCache() {
        val out = ByteArrayOutputStream()
        MuseHttp.write(out, MuseHttp.Response(200, "{\"é\":1}"))
        val text = out.toString("UTF-8")
        assertTrue(text.startsWith("HTTP/1.1 200 OK\r\n"))
        assertTrue("Content-Length: 8" in text)
        assertTrue("Cache-Control: no-store" in text)
    }

    @Test
    fun onlyTailscaleRangeIsUsed() {
        fun ip(vararg b: Int) = b.map { it.toByte() }.toByteArray()
        assertNull(MuseHttp.tailscaleAddress(listOf(ip(192, 168, 1, 2), ip(10, 0, 0, 1), ip(100, 63, 0, 1), ip(100, 128, 0, 1))))
        assertEquals(100 to 101, MuseHttp.tailscaleAddress(listOf(ip(192, 168, 1, 2), ip(100, 101, 7, 9)))!!.let { (it[0].toInt() and 0xFF) to (it[1].toInt() and 0xFF) })
    }

    @Test
    fun wrongTokensAreThrottled() {
        val t = MuseHttp.Throttle(max = 3, windowMs = 1000)
        repeat(3) { t.fail("a", 0) }
        assertTrue(t.blocked("a", 500))
        assertFalse(t.blocked("b", 500))
        assertFalse(t.blocked("a", 2000))
    }
}

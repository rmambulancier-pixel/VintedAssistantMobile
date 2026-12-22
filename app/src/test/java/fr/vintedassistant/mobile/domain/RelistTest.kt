package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Remise en vente après une vente (Coffre#39) : exemplaire, retraits, prix, photos, file, journal. Données inventées. */
class RelistTest {
    // --- Exemplaire et retraits ---
    private fun order(id: Long, qty: Int, received: Boolean = true) = PurchaseOrder(id, "Fournisseur", "R$id", id * 1_000, 0, 0, 0,
        listOf(PurchaseItem(id * 10, id, "Collier test (Argent | 45 cm)", null, 100, qty, 100 * qty.toLong(), 0, "https://img/t.jpg", "REF1")), received = received)
    private fun art(id: Long, status: ArticleStatus, item: Long? = 10) =
        Article(id = id, title = "Collier test", costCents = 100, priceCents = 1000, status = status, createdAt = id, purchaseItemId = item)
    private val sold = art(1, ArticleStatus.SOLD)
    private fun choose(orders: List<PurchaseOrder>, articles: List<Article>, taken: Set<Long> = emptySet()) =
        Relist.choose(sold, StockLedger.build(orders, articles), taken)

    @Test
    fun brouillonLePlusAncienPuisPieceLibre() {
        val orders = listOf(order(1, 4))
        val drafts = listOf(sold, art(3, ArticleStatus.DRAFT), art(2, ArticleStatus.DRAFT))
        assertEquals(2L, (choose(orders, drafts) as Relist.Choice.Propose).draft?.id)
        assertEquals(3L, (choose(orders, drafts, setOf(2)) as Relist.Choice.Propose).draft?.id)
        val lot = choose(orders, listOf(sold)) as Relist.Choice.Propose
        assertNull(lot.draft)
        assertEquals(10L, lot.lot?.itemId)
        assertEquals(3, lot.physicalStock)
    }

    @Test
    fun stockZeroAucuneRemiseEnVente() {
        assertEquals(Relist.Choice.OutOfStock(0), choose(listOf(order(1, 1)), listOf(sold)))
        // Une commande encore en route n'est pas du stock physique.
        assertEquals(Relist.Choice.OutOfStock(0), choose(listOf(order(1, 1), order(2, 5, received = false)), listOf(sold)))
    }

    @Test
    fun rienAProposerSiToutEstEnLigneOuInconnu() {
        assertEquals(Relist.Choice.AllListed(1), choose(listOf(order(1, 2)), listOf(sold, art(2, ArticleStatus.ONLINE))))
        val loose = art(1, ArticleStatus.SOLD, item = null)
        assertTrue(Relist.choose(loose, StockLedger.build(emptyList(), listOf(loose))) is Relist.Choice.Unknown)
        assertTrue(Relist.choose(art(5, ArticleStatus.ONLINE), StockLedger.build(emptyList(), emptyList())) is Relist.Choice.Unknown)
    }

    private fun row(article: Long, platform: String, live: Boolean = true) =
        PlatformListing(article * 10 + platform.length, article, platform, publishedAt = 1, removedAt = if (live) null else 2)

    @Test
    fun retraitsDuSeulExemplaireVendu() {
        val rows = listOf(row(1, "Vinted"), row(1, "Leboncoin"), row(1, "Opla"), row(1, "Depop", live = false), row(2, "Depop"))
        assertEquals(listOf("Mettre en pause sur Leboncoin", "Repasser en brouillon sur Opla"), Relist.withdrawals(sold, "Vinted", rows).map { it.action })
    }

    // --- Prix par canal ---
    private val params = NetMargin.Params(floorBp = 6000, targetBp = 6200)
    private fun price(p: SalePlatform, cents: Long, rates: Map<SalePlatform, Int> = emptyMap()) = Relist.channelPrice(p, cents, 200, 20, params, rates)

    @Test
    fun prixVintedVertOrangeRouge() {
        // Charges fixes 2,20 €, cotisations 12,4 % : plancher et vert calculés au centime.
        val c = price(SalePlatform.VINTED, 1000)
        assertEquals(798L, c.floorPriceCents)
        val target = c.targetPriceCents!!
        assertTrue(target in 855L..865L)
        // Au seuil et juste au-dessus, jamais de retour en arrière par arrondi ; juste en dessous, pas encore vert.
        (target..target + 50).forEach { assertEquals(NetMargin.Level.GREEN, price(SalePlatform.VINTED, it).level) }
        assertEquals(NetMargin.Level.ORANGE, price(SalePlatform.VINTED, target - 1).level)
        assertEquals(NetMargin.Level.RED, price(SalePlatform.VINTED, 797).level)
        assertEquals(NetMargin.Level.GREEN, c.level)
        assertNull(c.alert)
        assertEquals(NetMargin.Level.ORANGE, price(SalePlatform.VINTED, 800).level)
        val red = price(SalePlatform.VINTED, 700)
        assertEquals(NetMargin.Level.RED, red.level)
        assertTrue(red.alert!!.contains("sous le plancher"))
    }

    @Test
    fun fraisDuCanalPrisEnCompteOuDemandes() {
        assertEquals(NetMargin.Level.RED, price(SalePlatform.DEPOP, 1000).level)
        assertTrue(price(SalePlatform.DEPOP, 1000).floorPriceCents!! > 798)
        val unknown = price(SalePlatform.OPLA, 1000)
        assertEquals(NetMargin.Level.NONE, unknown.level)
        assertNull(unknown.floorPriceCents)
        assertTrue(unknown.alert!!.contains("non confirmés"))
        assertEquals(100L, price(SalePlatform.OPLA, 1000, mapOf(SalePlatform.OPLA to 1000)).breakdown?.feesCents)
        assertNotNull(Relist.channelPrice(SalePlatform.VINTED, 1000, 200, 20, NetMargin.Params()).alert)
    }

    // --- Photos ---
    private val w = 170
    private val h = 160
    /** Damier de blocs au hasard : une image distincte par graine. */
    private fun image(seed: Int): IntArray {
        val r = Random(seed)
        val blocks = IntArray(17 * 16) { r.nextInt(20, 236) }
        return IntArray(w * h) { i -> blocks[(i / w) / 10 * 17 + (i % w) / 10] }
    }
    private fun print(lum: IntArray) = RelistPhotos.fingerprint(lum, w, h)!!
    private val good = PhotoQuality.Verdict(tooSmall = false, small = false, blurry = false, dark = false, sharpness = 200.0, brightness = 120.0)
    private fun photo(seed: Int, role: RelistPhotos.Role, quality: PhotoQuality.Verdict = good) = RelistPhotos.Photo("photo $seed", role, print(image(seed)), quality)
    private val set = listOf(photo(1, RelistPhotos.Role.WORN), photo(2, RelistPhotos.Role.CLASP), photo(3, RelistPhotos.Role.DETAIL))

    @Test
    fun jeuCompletAccepteEtJeuPrecedentRefuse() {
        assertTrue(RelistPhotos.check(set, listOf(print(image(9))), wornExpected = true).ready)
        // Même photo recompressée (léger bruit, plus claire) : toujours reconnue.
        val r = Random(5)
        val again = image(2).map { it + 4 + r.nextInt(-2, 3) }.toIntArray()
        val report = RelistPhotos.check(set, listOf(print(again)), wornExpected = true)
        assertEquals(listOf("photo 2 : photo déjà utilisée dans une annonce précédente."), report.blocking)
    }

    @Test
    fun photosManquantesDoublonsEtFlou() {
        assertFalse(RelistPhotos.check(set.drop(1), emptyList(), wornExpected = false).ready)
        assertTrue("Photo manquante : portée." in RelistPhotos.check(set.drop(1), emptyList(), wornExpected = true).blocking)
        val twice = RelistPhotos.check(set + photo(3, RelistPhotos.Role.OTHER), emptyList(), wornExpected = true)
        assertEquals(1, twice.blocking.size)
        val blurry = set.drop(1) + photo(4, RelistPhotos.Role.WORN, good.copy(blurry = true))
        assertTrue(RelistPhotos.check(blurry, emptyList(), wornExpected = true).blocking.single().contains("floue"))
    }

    @Test
    fun cadrageSignaleSansBloquer() {
        fun spot(x0: Int, y0: Int) = IntArray(w * h) { i -> if (i % w in x0 until x0 + 30 && i / w in y0 until y0 + 30 && (i + i / w) % 2 == 0) 220 else 100 }
        assertFalse(RelistPhotos.offCentre(spot(70, 65), w, h))
        assertTrue(RelistPhotos.offCentre(spot(0, 0), w, h))
        val report = RelistPhotos.check(set.dropLast(1) + set.last().copy(offCentre = true), emptyList(), wornExpected = true)
        assertTrue(report.ready)
        assertEquals(1, report.warnings.size)
    }

    // --- File et journal ---
    private val noon = 1_798_027_200_000L // 23 décembre 2026, 12 h UTC
    private val hour = 3_600_000L
    private val config = RelistQueue.Config(minDelayMinutes = 60, dailyCap = 2)
    private val draft = RelistQueue.Draft("Collier test", "Texte inventé", 1000)
    private fun item(id: Long, p: SalePlatform = SalePlatform.VINTED) = RelistQueue.Item(id, p, draft, validated = draft, photosReady = true)
    private fun decide(s: RelistQueue.State, i: RelistQueue.Item, now: Long, rows: List<PlatformListing> = emptyList()) = RelistQueue.decide(s, i, config, rows, now)

    @Test
    fun delaiEtPlafondParPlateforme() {
        val one = RelistQueue.published(RelistQueue.State(), item(1), "https://exemple.test/1", noon)
        assertEquals(noon + hour, (decide(one, item(2), noon + 1) as RelistQueue.Decision.Wait).until)
        assertEquals(RelistQueue.Decision.Ready, decide(one, item(2, SalePlatform.DEPOP), noon + 1))
        assertEquals(RelistQueue.Decision.Ready, decide(one, item(2), noon + hour))
        val two = RelistQueue.published(one, item(2), "https://exemple.test/2", noon + hour)
        // Plafond atteint : minuit à Paris, soit 23 h UTC.
        assertEquals(noon + 11 * hour, (decide(two, item(3), noon + 5 * hour) as RelistQueue.Decision.Wait).until)
        assertEquals(RelistQueue.Decision.Ready, decide(two, item(3), noon + 11 * hour))
    }

    @Test
    fun arretSurRestrictionEtRepriseALaMain() {
        val s = RelistQueue.halt(RelistQueue.State(items = listOf(item(1))), SalePlatform.VINTED, RelistQueue.Signal.RESTRICTION, noon)
        assertTrue(decide(s, item(1), noon) is RelistQueue.Decision.Blocked)
        // Toutes les plateformes, et aucune reprise avec le temps.
        assertTrue(decide(s, item(2, SalePlatform.DEPOP), noon + 720 * hour) is RelistQueue.Decision.Blocked)
        val resumed = RelistQueue.resumeConfirmed(s, noon + hour)
        assertEquals(RelistQueue.Decision.Ready, decide(resumed, item(1), noon + hour))
        assertEquals(listOf(RelistQueue.Step.HALT, RelistQueue.Step.RESUME), resumed.journal.map { it.step })
    }

    @Test
    fun rienSansValidationExacteNiAnnonceEnDouble() {
        val pending = item(1).copy(validated = null)
        val s = RelistQueue.State(items = listOf(pending))
        assertTrue(decide(s, pending, noon) is RelistQueue.Decision.Blocked)
        assertEquals(s, RelistQueue.validate(s, 1, SalePlatform.VINTED, draft.copy(priceCents = 900), noon))
        val ok = RelistQueue.validate(s, 1, SalePlatform.VINTED, draft, noon)
        assertEquals(RelistQueue.Decision.Ready, decide(ok, ok.items.single(), noon))
        val edited = ok.items.single().copy(draft = draft.copy(title = "Autre titre"))
        assertTrue(decide(ok, edited, noon) is RelistQueue.Decision.Blocked)
        assertTrue(decide(ok, ok.items.single(), noon, listOf(row(1, "Vinted"))) is RelistQueue.Decision.Blocked)
        assertTrue(decide(ok, item(1).copy(photosReady = false), noon) is RelistQueue.Decision.Blocked)
    }

    @Test
    fun journalHorodateAvecLien() {
        var s = RelistQueue.State(items = listOf(item(2).copy(validated = null)))
            .log(RelistQueue.Entry(noon, RelistQueue.Step.SALE, 1, SalePlatform.VINTED))
        s = RelistQueue.validate(s, 2, SalePlatform.VINTED, draft, noon + 1)
        assertThrows(IllegalArgumentException::class.java) { RelistQueue.published(s, s.items.single(), " ", noon + 2) }
        s = RelistQueue.published(s, s.items.single(), "https://exemple.test/2", noon + 2)
        assertTrue(s.items.isEmpty())
        assertEquals(listOf(RelistQueue.Step.SALE, RelistQueue.Step.VALIDATION, RelistQueue.Step.PUBLICATION), s.journal.map { it.step })
        assertEquals(listOf(noon, noon + 1, noon + 2), s.journal.map { it.at })
        assertEquals("https://exemple.test/2", s.journal.last().url)
    }

    // --- Enregistrement (partie 2) ---
    private fun reload(s: RelistQueue.State) = fr.vintedassistant.mobile.data.RelistRepository.stateOf(
        s.items.map { fr.vintedassistant.mobile.data.RelistRepository.entityOf(it) }, s.journal.map { fr.vintedassistant.mobile.data.RelistRepository.entityOf(it) })

    @Test
    fun etatReluIdentiqueDepuisLaBase() {
        val withPhotos = draft.copy(photos = listOf("a.jpg", "b.jpg", "c.jpg"))
        var s = RelistQueue.put(RelistQueue.State(), RelistQueue.Item(2, SalePlatform.VINTED, withPhotos, soldArticleId = 1), noon)
        s = RelistQueue.put(s, RelistQueue.Item(3, SalePlatform.DEPOP, draft), noon)
        s = RelistQueue.validate(s, 2, SalePlatform.VINTED, withPhotos, noon + 1)
        s = RelistQueue.published(s, s.items.last(), "https://exemple.test/3", noon + 2)
        s = RelistQueue.halt(s, SalePlatform.VINTED, RelistQueue.Signal.RESTRICTION, noon + 3)
        s = RelistQueue.halt(s, SalePlatform.DEPOP, RelistQueue.Signal.WARNING, noon + 4)
        assertEquals(s, reload(s))
        assertEquals(SalePlatform.VINTED, reload(s).halt?.platform)
        val resumed = RelistQueue.resumeConfirmed(s, noon + 5)
        assertEquals(resumed, reload(resumed))
        assertNull(reload(resumed).halt)
        // Photos jamais présumées bonnes après relecture ; motif d'arrêt illisible : la file reste arrêtée.
        assertFalse(reload(RelistQueue.State(items = listOf(item(4)))).items.single().photosReady)
        assertNotNull(RelistQueue.restore(emptyList(), listOf(RelistQueue.Entry(noon, RelistQueue.Step.HALT, null, null, detail = "?"))).halt)
    }

    @Test
    fun retoucheOuPhotoChangeeAValiderDeNouveau() {
        var s = RelistQueue.put(RelistQueue.State(), item(2), noon)
        assertFalse("Une validation ne s'importe pas", s.items.single().textValidated)
        s = RelistQueue.validate(s, 2, SalePlatform.VINTED, draft, noon)
        assertEquals("Même brouillon : rien ne change", s, RelistQueue.put(s, item(2), noon))
        assertTrue(reload(s).items.single().textValidated)
        val changed = RelistQueue.put(s, item(2).copy(draft = draft.copy(photos = listOf("autre.jpg"))), noon)
        assertFalse(reload(changed).items.single().textValidated)
        assertEquals(1, changed.items.size)
    }

    /** Migration 21 → 22 : deux nouvelles tables, le reste du schéma au caractère près. */
    @Test
    fun schema22Additif() {
        val dir = java.io.File("schemas/fr.vintedassistant.mobile.data.local.VintedBoostDatabase")
        fun tables(v: Int) = org.json.JSONObject(java.io.File(dir, "$v.json").readText()).getJSONObject("database").getJSONArray("entities")
            .let { a -> (0 until a.length()).associate { a.getJSONObject(it).getString("tableName") to a.getJSONObject(it).toString() } }
        val old = tables(21); val new = tables(22)
        assertEquals(setOf("relist_items", "relist_events"), new.keys - old.keys)
        assertEquals(old, new.filterKeys { it in old.keys })
    }

    // --- Texte vrai ---
    private fun refused(text: String, supplier: String? = null) = RelistText.refusals("Collier test", text, supplier)

    @Test
    fun promessesInterditesRefusees() {
        listOf("Bijou hypoallergénique.", "Garanti sans nickel", "Idéal peaux sensibles", "Résiste à l’eau et à la douche", "Waterproof",
            "Se porte sous la douche", "Argent massif 925", "Pas cher, hypoallergénique").forEach { assertEquals(it, 1, refused(it).size) }
        listOf("Ce n'est pas de l'argent massif.", "Non résistant à l'eau", "Évitez le contact avec l'eau", "À garder loin de l'eau",
            "Couleur argent, alliage", "Déconseillé aux peaux sensibles").forEach { assertEquals(it, emptyList<String>(), refused(it)) }
    }

    @Test
    fun acierSeulementSiLeFournisseurLAnnonce() {
        assertEquals(emptyList<String>(), refused("Acier inoxydable", "Collier en acier inoxydable 304 (Argent)"))
        assertTrue(refused("Acier inoxydable", "Collier en alliage (Argent)").single().contains("alliage"))
        assertTrue(refused("Acier inoxydable", "Fermoir en acier, chaîne en alliage").single().contains("alliage"))
        assertTrue(refused("Acier inoxydable").single().contains("non confirmé"))
    }

    @Test
    fun brouillonDesSeulsFaitsConnusEtVarie() {
        val facts = RelistText.Facts("collier test", material = "alliage", length = "45 cm", color = "doré", condition = "neuf")
        val first = RelistText.draft(facts)
        assertEquals("Collier test doré", first.title)
        assertEquals(listOf("poids", "fermoir", "envoi"), first.missing)
        assertFalse(first.description.contains("Poids"))
        assertTrue(first.description.contains("Matière : alliage"))
        val second = RelistText.draft(facts, listOf(first.title))
        assertEquals("Collier test 45 cm", second.title)
        assertFalse(first.description == second.description)
        assertEquals(emptyList<String>(), RelistText.refusals(first.title, first.description, "Collier (alliage)"))
    }
}

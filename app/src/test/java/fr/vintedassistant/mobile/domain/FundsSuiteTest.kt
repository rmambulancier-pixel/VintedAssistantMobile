package fr.vintedassistant.mobile.domain

import fr.vintedassistant.mobile.domain.FundsTracking.Chain
import fr.vintedassistant.mobile.domain.FundsTracking.FundsSale
import fr.vintedassistant.mobile.domain.FundsTracking.Issue
import fr.vintedassistant.mobile.domain.FundsTracking.Kind
import fr.vintedassistant.mobile.domain.FundsTracking.Review
import fr.vintedassistant.mobile.domain.FundsTracking.Source
import fr.vintedassistant.mobile.domain.FundsTracking.Step
import fr.vintedassistant.mobile.domain.FundsTracking.Transfer
import fr.vintedassistant.mobile.notifications.FundsNotifier
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.ZoneOffset

/** Coffre#33, partie 2 : sources des dates, notifications de fonds, historique, schéma v21. Exemples inventés. */
class FundsSuiteTest {
    private val utc = ZoneOffset.UTC
    private fun d(day: Int) = LocalDate.of(2026, 3, 1).plusDays(day.toLong())
    private fun ms(day: Int) = d(day).atStartOfDay(utc).toInstant().toEpochMilli()
    private fun fs(id: Long, net: Long, chain: Chain = Chain(), platform: String = "Vinted") = FundsSale(id, platform, net, net, d(0), chain)
    private fun released(day: Int) = Chain().with(Step.DELIVERED, d(day), Source.MANUAL).with(Step.RELEASED, d(day), Source.NOTIFICATION)

    @Test
    fun sourcesAllerRetour() {
        val m = mapOf(Step.RELEASED to Source.NOTIFICATION, Step.RECEIVED to Source.MONEYPILOT)
        assertEquals("RELEASED=NOTIFICATION;RECEIVED=MONEYPILOT", FundsTracking.encodeSources(m))
        assertEquals(m, FundsTracking.decodeSources(FundsTracking.encodeSources(m)))
        assertEquals(emptyMap<Step, Source>(), FundsTracking.decodeSources(""))
        assertEquals(emptyMap<Step, Source>(), FundsTracking.decodeSources("FOO=BAR;RECEIVED"))
    }

    @Test
    fun fromSaleLitTransfertEtSources() {
        val sale = Sale(1, null, "Bague", "Bijoux", 2000, 500, 0, soldAt = ms(0), listedAt = null,
            shippingStatus = ShippingStatus.DELIVERED, deliveredAt = ms(3), fundsReleasedAt = ms(5), transferRequestedAt = ms(6),
            payoutReceivedAt = ms(8), fundsSources = "RELEASED=NOTIFICATION;RECEIVED=MONEYPILOT")
        val c = FundsTracking.fromSale(sale, utc).chain
        assertEquals(d(6), c.date(Step.TRANSFER_REQUESTED))
        assertEquals(Source.NOTIFICATION, c.dates[Step.RELEASED]?.source)
        assertEquals(Source.MONEYPILOT, c.dates[Step.RECEIVED]?.source)
        // Ancienne vente sans source enregistrée : comme avant, saisie à la main.
        val old = FundsTracking.fromSale(sale.copy(fundsSources = ""), utc).chain
        assertEquals(Source.MANUAL, old.dates[Step.RECEIVED]?.source)
    }

    @Test
    fun noticeReconnueSansJamaisRecu() {
        assertEquals(Step.RELEASED, FundsTracking.stepFromNotice("Vinted", "12,50 € sont disponibles dans ton porte-monnaie"))
        assertEquals(Step.TRANSFER_REQUESTED, FundsTracking.stepFromNotice("Vinted", "Ton virement est en cours vers ton compte bancaire"))
        assertEquals(Step.RELEASED, FundsTracking.stepFromNotice("eBay", "Your funds are now available"))
        assertNull(FundsTracking.stepFromNotice("Vinted", "Quelqu'un a ajouté ton article en favori"))
    }

    @Test
    fun noticeCibleSansDeviner() {
        val a = fs(1, 1250, Chain().with(Step.DELIVERED, d(2), Source.MANUAL))
        val b = fs(2, 800, Chain().with(Step.DELIVERED, d(2), Source.MANUAL))
        assertEquals(listOf(1L), FundsTracking.noticeTargets(Step.RELEASED, "Vinted", 1250, null, listOf(a, b)))
        // Deux ventes du même net : aucune cible.
        assertEquals(emptyList<Long>(), FundsTracking.noticeTargets(Step.RELEASED, "Vinted", 1250, null, listOf(a, a.copy(id = 3))))
        // Transfert du porte-monnaie : toutes les ventes libérées si la somme correspond.
        val r1 = fs(4, 1000, released(4)); val r2 = fs(5, 600, released(4))
        assertEquals(listOf(4L, 5L), FundsTracking.noticeTargets(Step.TRANSFER_REQUESTED, "Vinted", 1600, null, listOf(r1, r2, a)))
        assertEquals(emptyList<Long>(), FundsTracking.noticeTargets(Step.TRANSFER_REQUESTED, "Vinted", 1300, null, listOf(r1, r2)))
        // Autre plateforme : rien.
        assertEquals(emptyList<Long>(), FundsTracking.noticeTargets(Step.RELEASED, "eBay", 1250, null, listOf(a)))
        // Pièce reconnue : sa vente, si l'étape avance.
        assertEquals(listOf(4L), FundsTracking.noticeTargets(Step.TRANSFER_REQUESTED, "Vinted", null, 4, listOf(r1)))
        assertEquals(emptyList<Long>(), FundsTracking.noticeTargets(Step.RELEASED, "Vinted", null, 4, listOf(r1)))
    }

    @Test
    fun historiqueMarqueAlaMainRelieSansException() {
        val done = fs(1, 1250, Chain().with(Step.RECEIVED, d(10), Source.MANUAL))
        val t = Transfer("t1", d(11), 1250, "Vinted")
        val r = FundsTracking.reconcile(listOf(done), listOf(t), emptyList(), 1)
        assertTrue(r.reviews.isEmpty())
        assertEquals(Kind.AUTO, r.newDecisions.single().kind)
        // La date saisie à la main reste.
        val proved = FundsTracking.withBankProof(listOf(done), listOf(t), r.links).single()
        assertEquals(Source.MANUAL, proved.chain.dates[Step.RECEIVED]?.source)
        // Date saisie bien après le virement (marquage en lot) : apparié quand même, par montant et ordre chronologique.
        val late = fs(2, 800, Chain().with(Step.RECEIVED, d(80), Source.MANUAL))
        val r2 = FundsTracking.reconcile(listOf(late), listOf(Transfer("t2", d(7), 800, "Vinted")), emptyList(), 1)
        assertEquals(listOf(2L), r2.links["t2"])
        // Virement avant la vente : jamais.
        val after = fs(3, 800, Chain().with(Step.RECEIVED, d(80), Source.MANUAL)).copy(soldOn = d(10))
        assertTrue(FundsTracking.reconcile(listOf(after), listOf(Transfer("t3", d(5), 800, "Vinted")), emptyList(), 1).links.isEmpty())
    }

    @Test
    fun notificationUneFoisParException() {
        val r1 = Review("t1", Issue.SAME_AMOUNT, listOf(1), emptyList(), emptyList())
        val r2 = Review("t2", Issue.LEFT_PENDING, listOf(2), emptyList(), emptyList())
        assertEquals(listOf(r1), FundsNotifier.fresh(listOf(r1, r2), emptySet()))
        assertEquals(emptyList<Review>(), FundsNotifier.fresh(listOf(r1), setOf(FundsNotifier.keyOf(r1))))
        assertEquals("2 virements à valider", FundsNotifier.text(listOf(r1), 2).first)
    }

    /** Migration 20 → 21 seulement additive : aucune table ni colonne retirée ou changée, colonnes ajoutées nullables ou avec défaut. */
    @Test
    fun schema21Additif() {
        val dir = File("schemas/fr.vintedassistant.mobile.data.local.VintedBoostDatabase")
        fun tables(v: Int) = JSONObject(File(dir, "$v.json").readText()).getJSONObject("database").getJSONArray("entities").let { a ->
            (0 until a.length()).map { a.getJSONObject(it) }.associateBy { it.getString("tableName") }
        }
        fun fields(t: JSONObject) = t.getJSONArray("fields").let { a -> (0 until a.length()).map { a.getJSONObject(it) }.associateBy { it.getString("columnName") } }
        val old = tables(20); val new = tables(21)
        assertEquals(setOf("funds_decisions"), new.keys - old.keys)
        assertTrue((old.keys - new.keys).isEmpty())
        old.forEach { (name, t) ->
            val fo = fields(t); val fn = fields(new.getValue(name))
            fo.forEach { (c, f) -> assertEquals("$name.$c", f.toString(), fn.getValue(c).toString()) }
            (fn.keys - fo.keys).forEach { c ->
                val f = fn.getValue(c)
                assertTrue("$name.$c", !f.optBoolean("notNull") || f.has("defaultValue"))
            }
        }
    }

    @Test
    fun etatDuRapprochementAllerRetour() {
        val st = fr.vintedassistant.mobile.data.FundsSync.Status(1000, true, true, 12, 3, 3, 1, "")
        assertEquals(st, fr.vintedassistant.mobile.data.FundsSync.Status.decode(st.encode()))
        val ko = st.copy(ok = false, error = "IOException : a|b")
        assertEquals("IOException : a/b", fr.vintedassistant.mobile.data.FundsSync.Status.decode(ko.encode())?.error)
        assertNull(fr.vintedassistant.mobile.data.FundsSync.Status.decode("n'importe quoi"))
        assertTrue(st.line { "20 déc" }.contains("12 virement(s) lus, 3 apparié(s)"))
    }

    @Test
    fun historiqueMemeMontantDansLOrdreChronologique() {
        val a = fs(1, 800).copy(soldOn = d(0)); val b = fs(2, 800).copy(soldOn = d(2))
        val t1 = Transfer("t1", d(6), 800, "Vinted"); val t2 = Transfer("t2", d(6), 800, "Vinted")
        val r = FundsTracking.reconcile(listOf(b, a), listOf(t2, t1), emptyList(), 1, historyBefore = d(30))
        assertEquals(mapOf("t1" to listOf(1L), "t2" to listOf(2L)), r.links)
        assertTrue(r.reviews.isEmpty())
        // Récent (1.75.4) : même règle, appariements notés « chronologique ».
        val recent = FundsTracking.reconcile(listOf(b, a), listOf(t2, t1), emptyList(), 1, historyBefore = d(0))
        assertEquals(mapOf("t1" to listOf(1L), "t2" to listOf(2L)), recent.links)
        assertEquals(Kind.CHRONO, recent.newDecisions.first().kind)
    }

    @Test
    fun historiqueSansVenteEnLotPuisIgnore() {
        val old = Transfer("old", d(3), 1234, "Vinted"); val recent = Transfer("new", d(40), 999, "Vinted")
        val r = FundsTracking.reconcile(emptyList(), listOf(old, recent), emptyList(), 1, historyBefore = d(30))
        assertEquals(Issue.HISTORY, r.reviews.first { it.transferId == "old" }.issue)
        assertEquals(Issue.NO_MATCH, r.reviews.first { it.transferId == "new" }.issue)
        // Validé en lot : plus d'exception ; annulé : il revient.
        val j = FundsTracking.record(emptyList(), Kind.HISTORY, "old", emptyList(), 5)
        assertTrue(FundsTracking.reconcile(emptyList(), listOf(old), j, 6, historyBefore = d(30)).reviews.isEmpty())
        val back = FundsTracking.undo(j, j.single().seq, 7)
        assertEquals(Issue.HISTORY, FundsTracking.reconcile(emptyList(), listOf(old), back, 8, historyBefore = d(30)).reviews.single().issue)
        // Jamais notifié.
        assertTrue(FundsNotifier.fresh(r.reviews.filter { it.issue == Issue.HISTORY }, emptySet()).isEmpty())
    }

    @Test
    fun historiqueRegroupementUniqueApparie() {
        val a = fs(1, 1000).copy(soldOn = d(0)); val b = fs(2, 800).copy(soldOn = d(1))
        val r = FundsTracking.reconcile(listOf(a, b), listOf(Transfer("t", d(9), 1800, "Vinted")), emptyList(), 1, historyBefore = d(30))
        assertEquals(listOf(1L, 2L), r.links["t"]?.sorted())
    }

    @Test
    fun troisVirementsCinqVentesDuMemeMontant() {
        val sales = (1..5L).map { fs(it, 1000).copy(soldOn = d(it.toInt())) }
        val ts = listOf(Transfer("a", d(14), 1000, "Vinted"), Transfer("b", d(15), 1000, "Vinted"), Transfer("c", d(15), 1000, "Vinted"))
        val r = FundsTracking.reconcile(sales, ts, emptyList(), 1)
        assertEquals(mapOf("a" to listOf(1L), "b" to listOf(2L), "c" to listOf(3L)), r.links)
        assertTrue(r.reviews.isEmpty())
    }

    @Test
    fun moinsDUnEuroHorsVente() {
        val r = FundsTracking.reconcile(listOf(fs(1, 1)), listOf(Transfer("v", d(3), 1, "eBay")), emptyList(), 1)
        assertEquals(Kind.NOT_SALE, r.newDecisions.single().kind)
        assertEquals(emptyList<Long>(), r.links["v"])
        assertTrue(r.reviews.isEmpty())
    }

    @Test
    fun regroupementDePlusDeTroisVentesJamaisDOffice() {
        val sales = listOf(fs(1, 280), fs(2, 280), fs(3, 280), fs(4, 770), fs(5, 490))
        val t = Transfer("g", d(9), 2100, "Vinted")
        val recent = FundsTracking.reconcile(sales, listOf(t), emptyList(), 1)
        assertTrue(recent.links.isEmpty())
        assertEquals(Issue.GROUPED, recent.reviews.single().issue)
        val old = FundsTracking.reconcile(sales, listOf(t), emptyList(), 1, historyBefore = d(30))
        assertEquals(Issue.HISTORY, old.reviews.single().issue)
    }

    @Test
    fun dateDuVirementRemplaceUnMarquageTardifEtRevientALAnnulation() {
        val marked = fs(1, 800, Chain().with(Step.RECEIVED, d(80), Source.MANUAL))
        val t = Transfer("t", d(7), 800, "Vinted")
        val r = FundsTracking.reconcile(listOf(marked), listOf(t), emptyList(), 1)
        val proved = FundsTracking.withBankProof(listOf(marked), listOf(t), r.links).single()
        assertEquals(d(7), proved.chain.date(Step.RECEIVED))
        assertEquals(Source.MONEYPILOT, proved.chain.dates[Step.RECEIVED]?.source)
        assertEquals(d(80), proved.manualReceived)
        // Appariement annulé : la saisie revient telle quelle.
        val back = FundsTracking.withBankProof(listOf(proved), listOf(t), emptyMap()).single()
        assertEquals(d(80), back.chain.date(Step.RECEIVED))
        assertEquals(Source.MANUAL, back.chain.dates[Step.RECEIVED]?.source)
        assertNull(back.manualReceived)
        // Saisie antérieure au virement : jamais touchée.
        val early = fs(2, 800, Chain().with(Step.RECEIVED, d(5), Source.MANUAL))
        assertEquals(early, FundsTracking.withBankProof(listOf(early), listOf(t), mapOf("t" to listOf(2L))).single())
    }

    @Test
    fun saisieMiseDeCoteConserveeDansLaVente() {
        val text = FundsTracking.encodeSources(mapOf(Step.RECEIVED to Source.MONEYPILOT), d(80))
        assertEquals(mapOf(Step.RECEIVED to Source.MONEYPILOT), FundsTracking.decodeSources(text))
        assertEquals(d(80), FundsTracking.decodeManualReceived(text))
        val sale = Sale(1, null, "Bague", "Bijoux", 800, 0, 0, soldAt = ms(0), listedAt = null,
            shippingStatus = ShippingStatus.DELIVERED, payoutReceivedAt = ms(7), fundsSources = text)
        assertEquals(d(80), FundsTracking.fromSale(sale, utc).manualReceived)
    }
}

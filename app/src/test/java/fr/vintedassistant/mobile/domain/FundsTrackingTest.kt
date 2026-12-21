package fr.vintedassistant.mobile.domain

import fr.vintedassistant.mobile.domain.FundsTracking.Certainty
import fr.vintedassistant.mobile.domain.FundsTracking.Chain
import fr.vintedassistant.mobile.domain.FundsTracking.FundsSale
import fr.vintedassistant.mobile.domain.FundsTracking.Issue
import fr.vintedassistant.mobile.domain.FundsTracking.Kind
import fr.vintedassistant.mobile.domain.FundsTracking.Source
import fr.vintedassistant.mobile.domain.FundsTracking.Step
import fr.vintedassistant.mobile.domain.FundsTracking.Transfer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

/** Suivi des fonds et rapprochement bancaire (Coffre#33, Coffre#36) : exemples inventés, aucune donnée réelle. */
class FundsTrackingTest {

    private fun d(day: Int) = LocalDate.of(2026, 3, 1).plusDays(day.toLong())

    private fun sale(id: Long, net: Long, platform: String = "Vinted", soldOn: Int = 0, gross: Long = net,
                     chain: Chain = Chain(), active: Boolean = true) =
        FundsSale(id, platform, net, gross, d(soldOn), chain, active)

    private fun transfer(day: Int, amount: Long, platform: String = "Vinted", rank: Int = 1) =
        Transfer("${d(day)}|$platform|$amount|$rank", d(day), amount, platform)

    private fun run(sales: List<FundsSale>, transfers: List<Transfer>, journal: List<FundsTracking.Decision> = emptyList()) =
        FundsTracking.reconcile(sales, transfers, journal)

    /** Valide le lot des appariements sûrs, sauvegarde réussie. */
    private fun confirmAll(r: FundsTracking.Result, journal: List<FundsTracking.Decision> = emptyList()) =
        FundsTracking.confirmBatch(journal, r, at = 2) { true }.journal

    @Test
    fun correspondanceExacteSureMaisJamaisAppliqueeSansDecision() {
        val r = run(listOf(sale(1, 1250), sale(2, 800)), listOf(transfer(5, 1250)))
        assertTrue(r.links.isEmpty())
        val rev = r.reviews.single()
        assertEquals(Issue.MATCH, rev.issue)
        assertEquals(Certainty.SURE, rev.certainty)
        assertEquals(listOf(1L), rev.proposal)
        val journal = confirmAll(r)
        assertEquals(Kind.CONFIRMED, journal.single().kind)
        assertEquals(listOf(1L), FundsTracking.links(journal).values.single())
        assertTrue(run(listOf(sale(1, 1250), sale(2, 800)), listOf(transfer(5, 1250)), journal).reviews.isEmpty())
    }

    @Test
    fun ecartDeQuelquesCentimesToleré() {
        val r = run(listOf(sale(1, 1250)), listOf(transfer(5, 1247)))
        assertEquals(Certainty.SURE, r.reviews.single().certainty)
    }

    @Test
    fun autrePlateformeJamaisProposee() {
        val r = run(listOf(sale(1, 1250, platform = "eBay")), listOf(transfer(5, 1250)))
        assertEquals(Issue.NO_MATCH, r.reviews.single().issue)
        assertEquals(Certainty.NONE, r.reviews.single().certainty)
        assertTrue(r.batch.isEmpty())
    }

    @Test
    fun horsFenetreRechercheDansToutLHistoriqueEnSimpleProposition() {
        // Vente du 1er mars, virement 70 jours plus tard : hors fenêtre, mais seule vente en attente de ce montant.
        val r = run(listOf(sale(1, 1600, soldOn = 0)), listOf(transfer(70, 1600)))
        val rev = r.reviews.single()
        assertEquals(Issue.OUT_OF_WINDOW, rev.issue)
        assertEquals(Certainty.PROPOSAL, rev.certainty)
        assertEquals(listOf(1L), rev.proposal)
        assertTrue(r.batch.isEmpty())
        assertTrue(r.links.isEmpty())
    }

    @Test
    fun horsFenetreVentesGroupeesExactes() {
        // 5,00 € + 3,00 € = 8,00 €, ventes anciennes ; 7,00 € seule ne convient pas.
        val sales = listOf(sale(1, 500, soldOn = 0), sale(2, 700, soldOn = 1), sale(3, 300, soldOn = 2))
        val rev = run(sales, listOf(transfer(80, 800))).reviews.single()
        assertEquals(Issue.OUT_OF_WINDOW, rev.issue)
        assertEquals(listOf(1L, 3L), rev.proposal)
        assertEquals(Certainty.PROPOSAL, rev.certainty)
    }

    @Test
    fun venteFaiteApresLeVirementJamaisProposee() {
        val r = run(listOf(sale(1, 900, soldOn = 20)), listOf(transfer(5, 900)))
        assertEquals(Issue.NO_MATCH, r.reviews.single().issue)
    }

    @Test
    fun doublonsDeMontantDonnentUneException() {
        val r = run(listOf(sale(1, 1000, soldOn = 1), sale(2, 1000, soldOn = 3)), listOf(transfer(8, 1000)))
        assertTrue(r.links.isEmpty())
        val rev = r.reviews.single()
        assertEquals(Issue.SAME_AMOUNT, rev.issue)
        assertEquals(Certainty.PROPOSAL, rev.certainty)
        assertEquals(listOf(1L), rev.proposal)
        assertEquals(listOf(listOf(2L)), rev.alternatives)
        assertTrue(r.batch.isEmpty())
    }

    @Test
    fun deuxVirementsPourUneVenteDonnentUneException() {
        val r = run(listOf(sale(1, 1000)), listOf(transfer(4, 1000), transfer(6, 1000)))
        assertTrue(r.reviews.all { it.issue == Issue.SAME_AMOUNT })
        assertTrue(r.batch.isEmpty())
    }

    @Test
    fun virementGroupeUniqueSurEtValidableEnLot() {
        val r = run(listOf(sale(1, 700), sale(2, 450), sale(3, 2000)), listOf(transfer(9, 1150)))
        val rev = r.reviews.single()
        assertEquals(Issue.MATCH, rev.issue)
        assertEquals(listOf(1L, 2L), rev.proposal)
        assertEquals(listOf(1L, 2L), FundsTracking.links(confirmAll(r)).values.single())
    }

    @Test
    fun virementGroupeExigeUneSommeExacte() {
        // 7,00 € + 4,48 € = 11,48 € : à 2 centimes près ne suffit pas pour un virement groupé.
        val r = run(listOf(sale(1, 700), sale(2, 448)), listOf(transfer(9, 1150)))
        assertEquals(Issue.NO_MATCH, r.reviews.single().issue)
    }

    @Test
    fun virementGroupeAmbiguEstUneException() {
        val r = run(listOf(sale(1, 500), sale(2, 600), sale(3, 600), sale(4, 500)), listOf(transfer(9, 1100)))
        assertTrue(r.links.isEmpty())
        assertEquals(Issue.GROUPED, r.reviews.single().issue)
        assertEquals(listOf(1L, 2L), r.reviews.single().proposal)
        assertTrue(r.batch.isEmpty())
    }

    @Test
    fun loteSansAmbiguiteValideDUnSeulGeste() {
        // Trois virements anciens, chacun avec une seule vente possible : un seul geste les valide tous.
        val sales = listOf(sale(1, 1200, soldOn = 1), sale(2, 2300, soldOn = 2), sale(3, 3400, soldOn = 3), sale(4, 999, soldOn = 4))
        val transfers = listOf(transfer(6, 1200), transfer(7, 2300), transfer(8, 3400), transfer(9, 4500))
        val r = run(sales, transfers)
        assertEquals(3, r.batch.size)
        val applied = FundsTracking.confirmBatch(emptyList(), r, at = 2) { true }
        assertEquals(3, applied.count)
        assertNull(applied.error)
        val again = run(sales, transfers, applied.journal)
        assertEquals(Issue.NO_MATCH, again.reviews.single().issue)
        assertTrue(again.batch.isEmpty())
    }

    @Test
    fun loteExclutUneVenteProposeeAilleurs() {
        // La vente 2 est sûre pour le virement de 4,00 €, mais fait aussi partie d'une combinaison pour un autre virement.
        val sales = listOf(sale(1, 600, soldOn = 1), sale(2, 400, soldOn = 2))
        val r = run(sales, listOf(transfer(5, 400), transfer(6, 1000)))
        assertTrue(r.reviews.any { it.certainty == Certainty.SURE })
        assertTrue(r.batch.isEmpty())
    }

    @Test
    fun sauvegardeRateeRienNEstApplique() {
        val r = run(listOf(sale(1, 1250)), listOf(transfer(5, 1250)))
        val applied = FundsTracking.confirmBatch(emptyList(), r, at = 2) { false }
        assertTrue(applied.journal.isEmpty())
        assertEquals(0, applied.count)
        assertEquals("Sauvegarde impossible : rien n'est appliqué.", applied.error)
        val crash = FundsTracking.confirmBatch(emptyList(), r, at = 2) { error("disque plein") }
        assertTrue(crash.journal.isEmpty())
    }

    @Test
    fun journalDedoublonne() {
        val t = transfer(5, 1600)
        var j = FundsTracking.record(emptyList(), Kind.LEFT_PENDING, t.id, emptyList(), 1)
        j = FundsTracking.record(j, Kind.LEFT_PENDING, t.id, emptyList(), 2)
        assertEquals(1, j.size)
        j = FundsTracking.record(j, Kind.CONFIRMED, t.id, listOf(1), 3)
        j = FundsTracking.record(j, Kind.CONFIRMED, t.id, listOf(1), 4)
        j = FundsTracking.record(j, Kind.MANUAL, t.id, listOf(2), 5)
        assertEquals(2, j.size)
        assertEquals(listOf(1L), FundsTracking.links(j)[t.id])
        // Annuler deux fois la même décision n'inscrit qu'une annulation.
        val u = FundsTracking.undo(FundsTracking.undo(j, 2, 6), 2, 7)
        assertEquals(3, u.size)
        // Journal ancien avec le même virement laissé en attente deux fois : une seule ligne affichée.
        val ancien = listOf(
            FundsTracking.Decision(1, Kind.LEFT_PENDING, t.id, at = 1),
            FundsTracking.Decision(2, Kind.LEFT_PENDING, t.id, at = 2),
        )
        assertEquals(1, FundsTracking.dedupedJournal(ancien).size)
        assertEquals(Issue.LEFT_PENDING, run(emptyList(), listOf(t), ancien).reviews.single().issue)
    }

    @Test
    fun remboursementJamaisApparieEtVenteAnnuleeHorsSuivi() {
        val annulee = sale(1, 900, active = false)
        val r = run(listOf(annulee, sale(2, 900)), listOf(transfer(5, -900)))
        assertTrue(r.links.isEmpty())
        assertEquals(Issue.NEGATIVE, r.reviews.single().issue)
        assertEquals(listOf(1L), r.reviews.single().proposal)
        assertTrue(r.batch.isEmpty())
        // Un virement positif ne couvre jamais une vente annulée.
        assertEquals(listOf(2L), run(listOf(annulee, sale(2, 900)), listOf(transfer(5, 900))).reviews.single().proposal)
    }

    @Test
    fun venteAnnuleeApresAppariementSignalee() {
        val journal = FundsTracking.record(emptyList(), Kind.CONFIRMED, transfer(5, 900).id, listOf(1), 1)
        val r = run(listOf(sale(1, 900, active = false)), listOf(transfer(5, 900)), journal)
        assertEquals(Issue.CANCELLED_AFTER_MATCH, r.reviews.single().issue)
    }

    @Test
    fun fraisEbayDifferentsProposesSansAppariement() {
        // Net estimé 18,00 € (20,00 € moins 2,00 €) ; eBay a retenu 2,60 € : 17,40 € reçus.
        val r = run(listOf(sale(1, 1800, platform = "eBay", gross = 2000)), listOf(transfer(6, 1740, platform = "eBay")))
        assertTrue(r.links.isEmpty())
        assertEquals(Issue.FEES_GAP, r.reviews.single().issue)
        assertEquals(Certainty.PROPOSAL, r.reviews.single().certainty)
        assertEquals(listOf(1L), r.reviews.single().proposal)
    }

    @Test
    fun notificationEnDoubleOuEnRetardSansEffet() {
        val c = Chain().with(Step.RELEASED, d(5), Source.NOTIFICATION)
        assertEquals(c, c.with(Step.RELEASED, d(5), Source.NOTIFICATION))
        assertEquals(d(5), c.with(Step.RELEASED, d(7), Source.NOTIFICATION).date(Step.RELEASED))
        // Notification de livraison arrivée après la libération : l'état ne recule pas.
        assertEquals(Step.RELEASED, c.with(Step.DELIVERED, d(4), Source.NOTIFICATION).step)
        // La correction manuelle prime, et une notification ne la remplace pas.
        val m = c.with(Step.RELEASED, d(6), Source.MANUAL)
        assertEquals(d(6), m.with(Step.RELEASED, d(2), Source.NOTIFICATION).date(Step.RELEASED))
        // Relire la même liste MoneyPilot donne les mêmes virements : pas de doublon.
        val lus = listOf(FundsTracking.MoneyPilotTransfer(d(5), 1000, "Vinted"), FundsTracking.MoneyPilotTransfer(d(5), 1000, "Vinted"))
        assertEquals(FundsTracking.transfers(lus), FundsTracking.transfers(lus))
        assertEquals(2, FundsTracking.transfers(lus).map { it.id }.distinct().size)
    }

    @Test
    fun virementRecuSeulementSurPreuveBancaire() {
        val c = Chain().with(Step.RECEIVED, d(5), Source.NOTIFICATION)
        assertFalse(c.received)
        assertTrue(Chain().with(Step.RECEIVED, d(5), Source.MANUAL).received)
    }

    @Test
    fun virementArriveAvantNotification() {
        // Le virement arrive avant que la vente ne soit connue : exception, puis appariement quand elle arrive.
        val t = transfer(3, 1500)
        assertEquals(Issue.NO_MATCH, run(emptyList(), listOf(t)).reviews.single().issue)
        val r = run(listOf(sale(1, 1500, soldOn = 2)), listOf(t))
        assertEquals(listOf(1L), r.reviews.single().proposal)
        // Rien n'est reçu tant que Mickael n'a pas validé.
        val avant = FundsTracking.withBankProof(listOf(sale(1, 1500, soldOn = 2)), listOf(t), r.links).single()
        assertFalse(avant.chain.received)
        val links = FundsTracking.links(confirmAll(r))
        val proved = FundsTracking.withBankProof(listOf(sale(1, 1500, soldOn = 2)), listOf(t), links).single()
        assertEquals(Source.MONEYPILOT, proved.chain.dates[Step.RECEIVED]?.source)
        assertEquals(d(3), proved.chain.date(Step.RECEIVED))
    }

    @Test
    fun exceptionConfirmeeEtLaisseeEnAttente() {
        val sales = listOf(sale(1, 1000, soldOn = 1), sale(2, 1000, soldOn = 3))
        val t = transfer(8, 1000)
        val confirmed = FundsTracking.record(emptyList(), Kind.CONFIRMED, t.id, listOf(2), 1)
        val r = run(sales, listOf(t), confirmed)
        assertEquals(listOf(2L), r.links[t.id])
        assertTrue(r.reviews.isEmpty())
        val parked = FundsTracking.record(emptyList(), Kind.LEFT_PENDING, t.id, emptyList(), 1)
        assertEquals(Issue.LEFT_PENDING, run(listOf(sale(1, 1000)), listOf(t), parked).reviews.single().issue)
    }

    @Test
    fun annulationDAppariementJournaliseeEtSansReprise() {
        val sales = listOf(sale(1, 1250))
        val t = transfer(5, 1250)
        val confirmed = confirmAll(run(sales, listOf(t)))
        val journal = FundsTracking.undo(confirmed, confirmed.single().seq, at = 3)
        assertEquals(2, journal.size)
        assertEquals(Kind.UNDONE, journal.last().kind)
        val again = run(sales, listOf(t), journal)
        assertTrue(again.links.isEmpty())
        assertEquals(Issue.PREVIOUSLY_UNDONE, again.reviews.single().issue)
        // La preuve bancaire retirée, la vente redevient en attente.
        val proved = FundsTracking.withBankProof(sales, listOf(t), FundsTracking.links(confirmed))
        assertNull(FundsTracking.withBankProof(proved, listOf(t), again.links).single().chain.dates[Step.RECEIVED])
    }

    @Test
    fun totauxCoherents() {
        val month = YearMonth.of(2026, 3)
        val sales = listOf(
            sale(1, 1000, chain = Chain().with(Step.RECEIVED, d(10), Source.MONEYPILOT)),
            sale(2, 500, chain = Chain().with(Step.RELEASED, d(4), Source.NOTIFICATION)),
            sale(3, 700, platform = "eBay", chain = Chain().with(Step.TRANSFER_REQUESTED, d(6), Source.NOTIFICATION)),
            sale(4, 300, chain = Chain().with(Step.SHIPPED, d(1), Source.NOTIFICATION)),
            sale(5, 9900, active = false),
            sale(6, 400, chain = Chain().with(Step.RECEIVED, d(-5), Source.MANUAL)),
        )
        val all = FundsTracking.totals(sales, month)
        val total = all.last()
        assertNull(total.platform)
        assertEquals(1000L, total.receivedThisMonth.cents)
        assertEquals(listOf(2L), total.releasedNotReceived.saleIds)
        assertEquals(700L, total.transferRequested.cents)
        assertEquals(1500L, total.totalPending.cents)
        assertEquals(total.totalPending.cents, all.dropLast(1).sumOf { it.totalPending.cents })
        assertEquals(listOf("Vinted", "eBay").sorted(), all.dropLast(1).map { it.platform })
    }

    @Test
    fun statutPrincipalUnique() {
        assertEquals(FundsTracking.MainStatus.TO_SHIP, FundsTracking.mainStatus(sale(1, 10), false))
        assertEquals(FundsTracking.MainStatus.ON_THE_WAY,
            FundsTracking.mainStatus(sale(1, 10, chain = Chain().with(Step.SHIPPED, d(1), Source.NOTIFICATION)), false))
        assertEquals(FundsTracking.MainStatus.FUNDS_PENDING,
            FundsTracking.mainStatus(sale(1, 10, chain = Chain().with(Step.DELIVERED, null, Source.MANUAL)), false))
        assertEquals(FundsTracking.MainStatus.REVIEW, FundsTracking.mainStatus(sale(1, 10), true))
        assertEquals(FundsTracking.MainStatus.CANCELLED, FundsTracking.mainStatus(sale(1, 10, active = false), true))
    }
}

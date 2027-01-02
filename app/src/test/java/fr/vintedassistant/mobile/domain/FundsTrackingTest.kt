package fr.vintedassistant.mobile.domain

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

/** Suivi des fonds et rapprochement bancaire (Coffre#33) : exemples inventés, aucune donnée réelle. */
class FundsTrackingTest {

    private fun d(day: Int) = LocalDate.of(2026, 3, 1).plusDays(day.toLong())

    private fun sale(id: Long, net: Long, platform: String = "Vinted", soldOn: Int = 0, gross: Long = net,
                     chain: Chain = Chain(), active: Boolean = true) =
        FundsSale(id, platform, net, gross, d(soldOn), chain, active)

    private fun transfer(day: Int, amount: Long, platform: String = "Vinted", rank: Int = 1) =
        Transfer("${d(day)}|$platform|$amount|$rank", d(day), amount, platform)

    private fun run(sales: List<FundsSale>, transfers: List<Transfer>, journal: List<FundsTracking.Decision> = emptyList()) =
        FundsTracking.reconcile(sales, transfers, journal, at = 1)

    @Test
    fun correspondanceExacteAppariee() {
        val r = run(listOf(sale(1, 1250), sale(2, 800)), listOf(transfer(5, 1250)))
        assertEquals(listOf(1L), r.links.values.single())
        assertEquals(Kind.AUTO, r.newDecisions.single().kind)
        assertTrue(r.reviews.isEmpty())
    }

    @Test
    fun ecartDeQuelquesCentimesToleré() {
        val r = run(listOf(sale(1, 1250)), listOf(transfer(5, 1247)))
        assertEquals(listOf(1L), r.links.values.single())
    }

    @Test
    fun autrePlateformeOuHorsFenetreJamaisApparie() {
        assertTrue(run(listOf(sale(1, 1250, platform = "eBay")), listOf(transfer(5, 1250))).links.isEmpty())
        val tard = run(listOf(sale(1, 1250)), listOf(transfer(60, 1250)))
        assertTrue(tard.links.isEmpty())
        assertEquals(Issue.NO_MATCH, tard.reviews.single().issue)
    }

    @Test
    fun doublonsDeMontantEnFileManuelle() {
        // 1.82.0 : même montant, rien n'est apparié d'office ; la plus ancienne vente est proposée.
        val r = run(listOf(sale(1, 1000, soldOn = 1), sale(2, 1000, soldOn = 3)), listOf(transfer(8, 1000)))
        assertTrue(r.links.isEmpty())
        val v = r.reviews.single()
        assertEquals(Issue.SAME_AMOUNT, v.issue)
        assertEquals(listOf(1L), v.proposal)
        assertEquals(listOf(listOf(2L)), v.alternatives)
    }

    @Test
    fun deuxVirementsPourUneVenteEnFileManuelle() {
        val r = run(listOf(sale(1, 1000)), listOf(transfer(4, 1000), transfer(6, 1000)))
        assertTrue(r.links.isEmpty())
        assertEquals(listOf(Issue.SAME_AMOUNT, Issue.SAME_AMOUNT), r.reviews.map { it.issue })
    }

    @Test
    fun virementGroupeUniqueEnFileManuelle() {
        val r = run(listOf(sale(1, 700), sale(2, 450), sale(3, 2000)), listOf(transfer(9, 1150)))
        assertTrue(r.links.isEmpty())
        assertEquals(Issue.GROUPED, r.reviews.single().issue)
        assertEquals(listOf(1L, 2L), r.reviews.single().proposal)
    }

    @Test
    fun laisseEnAttenteSansVenteCorrespondante() {
        val t = transfer(9, 777)
        var j = FundsTracking.record(emptyList(), Kind.LEFT_PENDING, t.id, emptyList(), 1)
        assertEquals(Issue.LEFT_PENDING, run(listOf(sale(1, 1000)), listOf(t), j).reviews.single().issue)
        // Deux appuis : une seule ligne montrée, le journal garde tout.
        j = FundsTracking.record(j, Kind.LEFT_PENDING, t.id, emptyList(), 2)
        assertEquals(2, j.size)
        assertEquals(listOf(2L), FundsTracking.shown(j).map { it.seq })
        assertTrue(FundsTracking.isParked(j, t.id))
    }

    @Test
    fun lotDeVentesDejaMarqueesRecuesPropose() {
        val got = Chain().with(Step.RECEIVED, d(12), Source.MANUAL)
        val r = run(listOf(sale(1, 700, chain = got), sale(2, 450, chain = got)), listOf(transfer(9, 1150)))
        assertTrue(r.links.isEmpty())
        assertEquals(Issue.GROUPED, r.reviews.single().issue)
        assertEquals(listOf(1L, 2L), r.reviews.single().proposal)
    }

    @Test
    fun virementGroupeAmbiguEstUneException() {
        val r = run(listOf(sale(1, 500), sale(2, 600), sale(3, 600), sale(4, 500)), listOf(transfer(9, 1100)))
        assertTrue(r.links.isEmpty())
        assertEquals(Issue.GROUPED, r.reviews.single().issue)
        assertEquals(listOf(1L, 2L), r.reviews.single().proposal)
    }

    @Test
    fun remboursementJamaisApparieEtVenteAnnuleeHorsSuivi() {
        val annulee = sale(1, 900, active = false)
        val r = run(listOf(annulee, sale(2, 900)), listOf(transfer(5, -900)))
        assertTrue(r.links.isEmpty())
        assertEquals(Issue.NEGATIVE, r.reviews.single().issue)
        assertEquals(listOf(1L), r.reviews.single().proposal)
        // Un virement positif ne couvre jamais une vente annulée.
        assertEquals(listOf(2L), run(listOf(annulee, sale(2, 900)), listOf(transfer(5, 900))).links.values.single())
    }

    @Test
    fun venteAnnuleeApresAppariementSignalee() {
        val journal = FundsTracking.record(emptyList(), Kind.AUTO, transfer(5, 900).id, listOf(1), 1)
        val r = run(listOf(sale(1, 900, active = false)), listOf(transfer(5, 900)), journal)
        assertEquals(Issue.CANCELLED_AFTER_MATCH, r.reviews.single().issue)
    }

    @Test
    fun fraisDifferentsProposesSansAppariement() {
        // Net estimé 18,00 € (20,00 € moins 2,00 €) ; la plateforme a retenu 2,60 € : 17,40 € reçus.
        val r = run(listOf(sale(1, 1800, platform = "Leboncoin", gross = 2000)), listOf(transfer(6, 1740, platform = "Leboncoin")))
        assertTrue(r.links.isEmpty())
        assertEquals(Issue.FEES_GAP, r.reviews.single().issue)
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
        assertEquals(listOf(1L), r.links[t.id])
        val proved = FundsTracking.withBankProof(listOf(sale(1, 1500, soldOn = 2)), listOf(t), r.links).single()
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
        val first = run(sales, listOf(t))
        val journal = FundsTracking.undo(first.newDecisions, first.newDecisions.single().seq, at = 2)
        assertEquals(2, journal.size)
        assertEquals(Kind.UNDONE, journal.last().kind)
        val again = run(sales, listOf(t), journal)
        assertTrue(again.links.isEmpty())
        assertEquals(Issue.PREVIOUSLY_UNDONE, again.reviews.single().issue)
        // La preuve bancaire retirée, la vente redevient en attente.
        val proved = FundsTracking.withBankProof(sales, listOf(t), first.links)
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

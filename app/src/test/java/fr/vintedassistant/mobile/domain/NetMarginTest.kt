package fr.vintedassistant.mobile.domain

import fr.vintedassistant.mobile.domain.NetMargin.Level
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Exemples inventés uniquement. */
class NetMarginTest {
    /** Seuils d'exemple, sans rapport avec les réglages réels (gardés sur le téléphone). */
    private val EX = NetMargin.Params(floorBp = 5_500, targetBp = 5_700)

    /** Net forcé en ajustant le coût : 100 € de chiffre d'affaires, ni cotisations ni impôt. */
    private fun at(netCents: Long): NetMargin.Breakdown =
        NetMargin.compute(10_000, 10_000 - netCents, 0, params = EX.copy(contributionRateBp = 0))

    @Test fun `seuils d'exemple 54,9 55 57 57,1, non regles sans couleur`() {
        assertEquals(Level.RED, at(5_490).level)
        assertEquals(Level.ORANGE, at(5_500).level)
        assertEquals(Level.ORANGE, at(5_600).level)
        assertEquals(Level.ORANGE, at(5_700).level)
        assertEquals(Level.GREEN, at(5_710).level)
        assertEquals(Level.GREEN, at(6_500).level)
        // Sans arrondi : 54,99 % reste rouge, 57,01 % est vert.
        assertEquals(Level.RED, NetMargin.compute(1_000_000, 450_100, 0, params = EX.copy(contributionRateBp = 0)).level)
        assertEquals(Level.GREEN, NetMargin.compute(1_000_000, 429_900, 0, params = EX.copy(contributionRateBp = 0)).level)
        // Seuils non réglés : ni couleur ni alerte.
        assertEquals(Level.NONE, NetMargin.compute(1_000, 900, 0).level)
    }

    @Test fun `exemple de la demande, cotisations 12,4 pour cent, vert`() {
        val b = NetMargin.compute(revenueCents = 1_000, costCents = 150, feesCents = 130, packagingCents = 20, params = EX)
        assertEquals(124L, b.contributionsCents)
        assertEquals(0L, b.taxCents)
        assertEquals(576L, b.netCents)
        assertEquals(5_760, b.percentBp)
        assertEquals("57,6 %", NetMargin.formatPercent(b.percentBp!!))
        assertEquals(Level.GREEN, b.level)
        // Coût d'achat un peu plus élevé : 55,6 %, orange.
        val o = NetMargin.compute(revenueCents = 1_000, costCents = 170, feesCents = 130, packagingCents = 20, params = EX)
        assertEquals(5_560, o.percentBp)
        assertEquals(Level.ORANGE, o.level)
    }

    @Test fun `ACRE a 9,3 pour cent`() {
        val p = EX.copy(acre = true)
        assertEquals(930, p.effectiveContributionBp)
        val b = NetMargin.compute(1_000, 150, 130, 20, params = p)
        assertEquals(93L, b.contributionsCents)
        assertEquals(607L, b.netCents)
        assertEquals(Level.GREEN, b.level)
        // Un taux saisi prime sur l'ACRE.
        assertEquals(1_000, NetMargin.Params(acre = true, contributionRateBp = 1_000).effectiveContributionBp)
    }

    @Test fun `impot nul par defaut, modifiable`() {
        val d = NetMargin.Params()
        assertEquals(0, d.effectiveTaxBp)
        assertEquals(1240, d.effectiveContributionBp)
        assertEquals(7100, d.abatementBp)
        assertEquals(0L, d.taxFreeRevenueEstimateCents)
        assertTrue(!NetMargin.taxNote(d).contains("environ"))
        assertTrue(NetMargin.taxNote(d.copy(taxFreeRevenueEstimateCents = 5_000_000)).contains("environ"))
        val b = NetMargin.compute(1_000, 100, 130, 20, params = d.copy(taxRateBp = 100))
        assertEquals(10L, b.taxCents)
        assertEquals(616L, b.netCents)
        assertTrue(NetMargin.taxNote(d).contains("versement libératoire"))
    }

    @Test fun `repere pieces avant et apres cotisations`() {
        // Pièce inventée : 10 € vendue, 2 € de coût, sans frais : 80,0 % avant charges, 67,7 % après cotisations
        // à 12,3 %, 67,6 % au taux prudent de 12,4 %.
        val before = NetMargin.compute(1_000, 200, 0, params = NetMargin.Params(contributionRateBp = 0))
        assertEquals(8_000, before.percentBp)
        assertEquals(6_770, NetMargin.compute(1_000, 200, 0, params = NetMargin.Params(contributionRateBp = 1_230)).percentBp)
        assertEquals(6_760, NetMargin.compute(1_000, 200, 0).percentBp)
    }

    @Test fun `envoi non refacture et detail`() {
        val b = NetMargin.compute(1_000, 150, 130, 20, shippingCents = 50, params = EX)
        assertEquals(526L, b.netCents)
        assertEquals(Level.RED, b.level)
        val lines = b.lines()
        assertTrue(lines.any { it.startsWith("Envoi non refacturé") })
        assertTrue(lines.last().contains("52,6 %"))
    }

    @Test fun `synthese de periode sans les ventes annulees`() {
        val sales = listOf(
            Sale(1, null, "Bague test", "", 1_000, 170, 130, 0, null, packagingCents = 20),
            Sale(2, null, "Collier test", "", 2_000, 340, 260, 0, null, packagingCents = 40),
            Sale(3, null, "Annulée", "", 5_000, 5_000, 0, 0, null, shippingStatus = ShippingStatus.CANCELLED),
        )
        val p = NetMargin.ofPeriod(sales, EX)
        assertEquals(3_000L, p.revenueCents)
        assertEquals(372L, p.contributionsCents)
        assertEquals(1_668L, p.netCents)
        assertEquals(Level.ORANGE, p.level)
        assertEquals(Level.NONE, NetMargin.ofPeriod(emptyList()).level)
        assertNull(NetMargin.ofPeriod(emptyList()).percentBp)
    }

    @Test fun `alerte orange puis rouge, vert sans alerte, anti-doublon`() {
        val orange = NetMargin.compute(1_000, 170, 130, 20, params = EX)
        val (a1, kept1) = NetMargin.decide("vente:1", "Bague test", orange, null)
        assertNotNull(a1)
        assertEquals(Level.ORANGE, a1!!.level)
        assertTrue(a1.title.contains("55,6 %"))
        assertTrue(a1.text.contains("Bague test") && a1.text.contains("sous la cible"))
        // Même niveau : pas de second envoi.
        val (a2, kept2) = NetMargin.decide("vente:1", "Bague test", orange, kept1)
        assertNull(a2)
        assertEquals(Level.ORANGE, kept2)
        // Passage au rouge : nouvelle alerte.
        val red = NetMargin.compute(1_000, 250, 130, 20, params = EX)
        val (a3, kept3) = NetMargin.decide("vente:1", "Bague test", red, kept2)
        assertEquals(Level.RED, a3!!.level)
        assertTrue(a3.text.contains("plancher de 55,0 % franchi"))
        // Vert : aucune alerte, souvenir effacé, donc une rechute alerte de nouveau.
        val green = NetMargin.compute(1_000, 100, 100, 20, params = EX.copy(acre = true))
        assertEquals(Level.GREEN, green.level)
        val (a4, kept4) = NetMargin.decide("vente:1", "Bague test", green, kept3)
        assertNull(a4)
        assertNull(kept4)
        assertNotNull(NetMargin.decide("vente:1", "Bague test", red, kept4).first)
    }
}

package fr.vintedassistant.mobile.domain

import fr.vintedassistant.mobile.domain.NetMargin.Level
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Exemples inventés uniquement. */
class NetMarginTest {
    /** Net forcé en ajustant le coût : 100 € de chiffre d'affaires, ni cotisations ni impôt. */
    private fun at(netCents: Long): NetMargin.Breakdown =
        NetMargin.compute(10_000, 10_000 - netCents, 0, params = NetMargin.Params(contributionRateBp = 0))

    @Test fun `seuils 59,9 60 65 65,1`() {
        assertEquals(Level.RED, at(5_990).level)
        assertEquals(Level.ORANGE, at(6_000).level)
        assertEquals(Level.ORANGE, at(6_500).level)
        assertEquals(Level.GREEN, at(6_510).level)
        // Sans arrondi : 59,99 % reste rouge, 65,01 % est vert.
        assertEquals(Level.RED, NetMargin.compute(1_000_000, 400_100, 0, params = NetMargin.Params(contributionRateBp = 0)).level)
        assertEquals(Level.GREEN, NetMargin.compute(1_000_000, 349_900, 0, params = NetMargin.Params(contributionRateBp = 0)).level)
    }

    @Test fun `exemple de la demande au taux normal, orange`() {
        val b = NetMargin.compute(revenueCents = 1_000, costCents = 100, feesCents = 130, packagingCents = 20)
        assertEquals(123L, b.contributionsCents)
        assertEquals(0L, b.taxCents)
        assertEquals(627L, b.netCents)
        assertEquals(6_270, b.percentBp)
        assertEquals("62,7 %", NetMargin.formatPercent(b.percentBp!!))
        assertEquals(Level.ORANGE, b.level)
    }

    @Test fun `ACRE a 9,3 pour cent`() {
        val p = NetMargin.Params(acre = true)
        assertEquals(930, p.effectiveContributionBp)
        val b = NetMargin.compute(1_000, 100, 130, 20, params = p)
        assertEquals(93L, b.contributionsCents)
        assertEquals(657L, b.netCents)
        assertEquals(Level.GREEN, b.level)
        // Un taux saisi prime sur l'ACRE.
        assertEquals(1_000, NetMargin.Params(acre = true, contributionRateBp = 1_000).effectiveContributionBp)
    }

    @Test fun `impot nul par defaut, modifiable`() {
        val d = NetMargin.Params()
        assertEquals(0, d.effectiveTaxBp)
        assertEquals(1230, d.effectiveContributionBp)
        assertEquals(7100, d.abatementBp)
        assertEquals(14_700_000L, d.taxFreeRevenueEstimateCents)
        val b = NetMargin.compute(1_000, 100, 130, 20, params = d.copy(taxRateBp = 100))
        assertEquals(10L, b.taxCents)
        assertEquals(617L, b.netCents)
        assertTrue(NetMargin.taxNote(d).contains("estimation"))
    }

    @Test fun `repere pieces avant et apres cotisations`() {
        // Pièce inventée : 10 € vendue, 1,80 € de coût, sans frais : 82,0 % avant charges, 69,7 % après cotisations.
        val before = NetMargin.compute(1_000, 180, 0, params = NetMargin.Params(contributionRateBp = 0))
        assertEquals(8_200, before.percentBp)
        val after = NetMargin.compute(1_000, 180, 0)
        assertEquals(6_970, after.percentBp)
    }

    @Test fun `envoi non refacture et detail`() {
        val b = NetMargin.compute(1_000, 100, 130, 20, shippingCents = 50)
        assertEquals(577L, b.netCents)
        assertEquals(Level.RED, b.level)
        val lines = b.lines()
        assertTrue(lines.any { it.startsWith("Envoi non refacturé") })
        assertTrue(lines.last().contains("57,7 %"))
    }

    @Test fun `synthese de periode sans les ventes annulees`() {
        val sales = listOf(
            Sale(1, null, "Bague test", "", 1_000, 100, 130, 0, null, packagingCents = 20),
            Sale(2, null, "Collier test", "", 2_000, 200, 260, 0, null, packagingCents = 40),
            Sale(3, null, "Annulée", "", 5_000, 5_000, 0, 0, null, shippingStatus = ShippingStatus.CANCELLED),
        )
        val p = NetMargin.ofPeriod(sales)
        assertEquals(3_000L, p.revenueCents)
        assertEquals(369L, p.contributionsCents)
        assertEquals(1_881L, p.netCents)
        assertEquals(Level.ORANGE, p.level)
        assertEquals(Level.NONE, NetMargin.ofPeriod(emptyList()).level)
        assertNull(NetMargin.ofPeriod(emptyList()).percentBp)
    }

    @Test fun `alerte orange puis rouge, vert sans alerte, anti-doublon`() {
        val orange = NetMargin.compute(1_000, 100, 130, 20)
        val (a1, kept1) = NetMargin.decide("vente:1", "Bague test", orange, null)
        assertNotNull(a1)
        assertEquals(Level.ORANGE, a1!!.level)
        assertTrue(a1.title.contains("62,7 %"))
        assertTrue(a1.text.contains("Bague test") && a1.text.contains("sous la cible"))
        // Même niveau : pas de second envoi.
        val (a2, kept2) = NetMargin.decide("vente:1", "Bague test", orange, kept1)
        assertNull(a2)
        assertEquals(Level.ORANGE, kept2)
        // Passage au rouge : nouvelle alerte.
        val red = NetMargin.compute(1_000, 200, 130, 20)
        val (a3, kept3) = NetMargin.decide("vente:1", "Bague test", red, kept2)
        assertEquals(Level.RED, a3!!.level)
        assertTrue(a3.text.contains("plancher de 60,0 % franchi"))
        // Vert : aucune alerte, souvenir effacé, donc une rechute alerte de nouveau.
        val green = NetMargin.compute(1_000, 50, 100, 20, params = NetMargin.Params(acre = true))
        assertEquals(Level.GREEN, green.level)
        val (a4, kept4) = NetMargin.decide("vente:1", "Bague test", green, kept3)
        assertNull(a4)
        assertNull(kept4)
        assertNotNull(NetMargin.decide("vente:1", "Bague test", red, kept4).first)
    }
}

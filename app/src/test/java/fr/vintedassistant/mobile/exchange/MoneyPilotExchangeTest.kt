package fr.vintedassistant.mobile.exchange

import fr.vintedassistant.mobile.domain.Article
import fr.vintedassistant.mobile.domain.ArticleStatus
import fr.vintedassistant.mobile.domain.PurchaseOrder
import fr.vintedassistant.mobile.domain.Sale
import fr.vintedassistant.mobile.domain.ShippingStatus
import fr.vintedassistant.mobile.domain.Supply
import fr.vintedassistant.mobile.domain.SupplyKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class MoneyPilotExchangeTest {
    private val utc = ZoneOffset.UTC
    private fun ms(d: String) = LocalDate.parse(d).atTime(12, 0).toInstant(utc).toEpochMilli()
    private fun sale(id: Long, d: String, price: Long, fees: Long = 0, platform: String = "Vinted", cancelled: Boolean = false, known: Boolean = true) =
        Sale(id, null, "Collier $id", "Bijoux", price, 2_10, fees, ms(d), null,
            shippingStatus = if (cancelled) ShippingStatus.CANCELLED else ShippingStatus.TO_SHIP, dateKnown = known, platform = platform, packagingCents = 15)

    @Test fun activiteSansVentesAnnuleesNiDatesInventees() {
        val o = MoneyPilotExchange.activite(
            listOf(sale(1, "2026-11-12", 8_50), sale(2, "2026-11-13", 6_00, cancelled = true), sale(3, "2026-10-01", 7_00, known = false)),
            listOf(PurchaseOrder(4, "Nihaojewelry", "A1", ms("2026-11-18"), 80_00, 6_99, 0, emptyList())),
            listOf(Supply(5, ms("2026-11-21"), "Sachets", SupplyKind.PACKAGING, "Action", 100, 5_00, true)),
            listOf(Article(6, "Bague", 1_20, 9_00, ArticleStatus.ONLINE, 0), Article(7, "Bracelet", 2_00, 8_00, ArticleStatus.SOLD, 0)),
            "2026-12-05T00:00:00+01:00", utc,
        )
        val ventes = o.getJSONArray("ventes")
        assertEquals(2, ventes.length())
        assertEquals("2026-11-12", ventes.getJSONObject(0).getString("date"))
        assertFalse(ventes.getJSONObject(1).has("date"))
        assertEquals(86_99L, o.getJSONArray("commandes").getJSONObject(0).getLong("montant"))
        assertEquals(1, o.getJSONObject("stock").getInt("pieces"))
        assertEquals(0, o.getJSONObject("stock").getInt("enCommande"))
        val enRoute = MoneyPilotExchange.activite(emptyList(),
            listOf(PurchaseOrder(8, "Nihaojewelry", "B2", ms("2026-12-04"), 28_31, 20_11, 0,
                listOf(fr.vintedassistant.mobile.domain.PurchaseItem(1, 8, "Collier", null, 56, 12, 0, 0)), received = false)),
            emptyList(), emptyList(), "x", utc)
        assertEquals(12, enRoute.getJSONObject("stock").getInt("enCommande"))
        assertFalse(enRoute.getJSONArray("commandes").getJSONObject(0).getBoolean("recue"))
        // Ni titres, ni acheteurs : MoneyPilot n'en a pas besoin.
        assertFalse(o.toString().contains("Collier"))
    }

    @Test fun lectureDuDocumentBanque() {
        val b = MoneyPilotExchange.parseBanque("""{"version":1,"app":"MoneyPilot","depuis":"2025-11-01","futur":1,
            "versements":[{"id":1,"date":"2026-12-01","montant":500,"plateforme":"Vinted","libelle":"Mangopay"}],
            "achats":[{"id":2,"date":"2026-11-20","montant":8742,"libelle":"Nihaojewelry"}]}""")!!
        assertEquals(1, b.versements.size)
        assertEquals(87_42L, b.achats.first().montant)
        assertNull(MoneyPilotExchange.parseBanque("{}"))
    }

    @Test fun argentPasEncoreVireEtAchatsAEnregistrer() {
        val b = MoneyPilotExchange.Banque(
            LocalDate.parse("2025-11-01"),
            listOf(MoneyPilotExchange.Versement(LocalDate.parse("2026-11-14"), 8_50, "Vinted"), MoneyPilotExchange.Versement(LocalDate.parse("2026-12-02"), 6_00, "Vinted")),
            listOf(MoneyPilotExchange.Achat(LocalDate.parse("2026-11-20"), 87_42, "Nihaojewelry"), MoneyPilotExchange.Achat(LocalDate.parse("2026-11-25"), 34_50, "Mercerie")),
        )
        val sales = listOf(sale(1, "2026-11-12", 8_50), sale(2, "2026-11-30", 6_00), sale(3, "2026-12-03", 9_00))
        val orders = listOf(PurchaseOrder(4, "Nihaojewelry", "A1", ms("2026-11-18"), 80_00, 6_99, 0, emptyList()))
        val bilan = MoneyPilotExchange.bilan(b, sales, orders, emptyList(), LocalDate.parse("2026-12-05"), utc)
        assertEquals(mapOf("Vinted" to 6_00L), bilan.encaisseMois)
        assertEquals(mapOf("Vinted" to 9_00L), bilan.pasEncoreVire)
        assertEquals(listOf("Mercerie"), bilan.sansCommande.map { it.libelle })
        assertTrue(bilan.ecarts.single().second == 87_42L)
    }

    @Test
    fun `un paiement ecarte sort de la liste, un seul a la fois`() {
        val a = MoneyPilotExchange.Achat(LocalDate.parse("2026-11-03"), 2_00, "Plateforme")
        val autre = MoneyPilotExchange.Achat(LocalDate.parse("2026-11-04"), 9_00, "Mercerie")
        val bilan = MoneyPilotExchange.Bilan(emptyMap(), emptyMap(), listOf(a, a, autre), emptyList())
        assertEquals(listOf(a, autre), bilan.without(listOf(a.key)).sansCommande)
        assertEquals(listOf(a, a, autre), bilan.without(emptyList()).sansCommande)
    }
}

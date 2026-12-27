package fr.vintedassistant.mobile.domain

import fr.vintedassistant.mobile.domain.EtalLine.Reading
import fr.vintedassistant.mobile.domain.EtalLine.Tone
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ligne d'Étal (widgets et publication pour Centre). Exemples inventés. */
class EtalLineTest {
    /** Espaces insécables ramenées à des espaces simples, pour comparer. */
    private fun String.plain() = replace('\u00A0', ' ').replace('\u202F', ' ')

    private fun summary(parcels: Int) = WidgetSummary(
        monthLabel = "Ventes de décembre", revenue = "120,00 €", goalPercent = null, goalText = "",
        monthDetail = "3 ventes • 95,00 € net", parcels = "", parcelsUrgent = false, parcelsCount = parcels, stock = "", profit = "95,00 €", salesCount = 3,
    )

    @Test fun `colis en rouge seulement s'il y en a`() {
        val some = EtalLine.etal(summary(2))
        assertEquals("Ventes du mois : 120,00 €", some.main)
        assertEquals("2 colis à déposer · 3 ventes", some.status)
        assertEquals(Tone.RED, some.tone)
        val none = EtalLine.etal(summary(0))
        assertEquals("Aucun colis à déposer · 3 ventes", none.status)
        assertEquals(Tone.GREEN, none.tone)
    }

    @Test fun `etal compact, titre court`() {
        val some = EtalLine.etalCompact(summary(0))
        assertEquals("Bénéfice du mois : 95,00 €", some.main)
        assertEquals("Aucun colis à déposer · CA 120,00 €", some.status)
    }

    @Test fun `a suivre, colis et pieces, pastilles`() {
        val (a0, b0) = EtalLine.followUp(summary(0))
        assertEquals("0" to Tone.GREEN, a0.count to a0.tone)
        assertEquals("✓", a0.glyph)
        assertEquals("0" to Tone.GREEN, b0.count to b0.tone)
        val (a2, b2) = EtalLine.followUp(summary(2).copy(toListCount = 5))
        assertEquals("2", a2.count)
        assertTrue(a2.tone == Tone.ORANGE || a2.tone == Tone.RED)
        assertEquals("5" to "pièces", b2.count to b2.unit)
        assertEquals(Tone.ORANGE, b2.tone)
    }

    @Test fun `benefice net, couleurs selon les seuils regles (exemple 55 et 57)`() {
        fun at(net: Long) = EtalLine.netProfit(NetMargin.compute(10_000, 10_000 - net - 1240, 0, params = NetMargin.Params(floorBp = 5_500, targetBp = 5_700)))
        assertEquals(Tone.GREEN, at(5_750)!!.second)
        assertEquals("Bénéfice après charges 57,50 € · 57,5 %", at(5_750)!!.first.plain())
        assertEquals(Tone.ORANGE, at(5_700)!!.second)
        assertEquals(Tone.RED, at(5_499)!!.second)
        // Seuils non réglés : couleur neutre. Aucune vente : rien.
        assertEquals(Tone.NORMAL, EtalLine.netProfit(NetMargin.compute(10_000, 1_000, 0))!!.second)
        assertNull(EtalLine.netProfit(NetMargin.compute(0, 0, 0)))
    }

    @Test fun `benefice en 40 caracteres au plus, arrondi une seule fois`() {
        fun text(net: Long, revenue: Long) = EtalLine.netProfit(NetMargin.Breakdown(revenue, revenue - net, 0, 0, 0, 0, 0, 0, 0))!!.first.plain()
        assertEquals("Bénéfice après charges 42,00 € · 40,0 %", text(4_200, 10_500))
        assertEquals("Bénéfice après charges 1 234,56 € · 65 %", text(123_456, 189_932))
        assertEquals("Bénéfice après charges 12 346 € · 65 %", text(1_234_567, 1_899_334))
        // 64,496 % : 64 %, pas 65 % par double arrondi.
        assertTrue(text(1_289_920, 2_000_000).endsWith("· 64 %"))
        for (net in listOf(-1L, -123_456L, 5L, 99_999L, 100_000L, 9_999_999L, -9_999_999L, 123_456_789L)) for (rev in listOf(1L, 1_000L, 123_456_789L))
            assertTrue(text(net, rev).length <= EtalLine.PROFIT_MAX)
    }

    private val paris = java.time.ZoneId.of("Europe/Paris")
    /** Lundi 7 décembre 2026. */
    private fun ms(day: Int) = java.time.LocalDate.of(2026, 12, day).atTime(12, 0).atZone(paris).toInstant().toEpochMilli()
    private fun sold(id: Long, platform: String = "Vinted", cost: Long = 1_000, day: Int = 7, status: ShippingStatus = ShippingStatus.TO_SHIP) =
        Sale(id, id, "Bague", "", 10_000, cost, 300, ms(day), null, platform = platform, packagingCents = 50, shippingStatus = status)

    @Test fun `details, trois comptes distincts et charges qui expliquent le benefice`() {
        val month = listOf(sold(1), sold(2, "eBay"), sold(3, status = ShippingStatus.CANCELLED))
        val p = NetMargin.Params()
        val d = EtalLine.details(month, p, models = 2, pieces = 9, listings = 4, toShip = month.take(2), now = ms(8))
        assertEquals(EtalLine.DETAILS_MAX, d.size)
        val v = d.associate { it.label to it.value }
        assertEquals(listOf("2", "9", "4", "2"), listOf("Modèles en stock", "Exemplaires en stock", "Annonces en ligne", "Ventes du mois").map(v::getValue))
        fun cents(k: String) = Money.parseEuros(v.getValue(k).removeSuffix(" €"))!!
        assertEquals(NetMargin.ofPeriod(month, p).netCents,
            cents("CA du mois") - cents("Coût d'achat") - cents("Frais plateforme et port") - cents("Emballage") - cents("Cotisations et impôt"))
    }

    @Test fun `details, inconnu omis`() {
        val month = listOf(sold(1, cost = 0))
        val noCost = EtalLine.details(month, NetMargin.Params(), 1, 1, 1, emptyList(), ms(8)).map { it.label }
        assertFalse("Coût d'achat" in noCost)
        assertTrue("CA du mois" in noCost)
        // Chiffres incohérents : aucun montant, le stock reste.
        assertEquals(listOf("Modèles en stock", "Exemplaires en stock", "Annonces en ligne", "Colis à déposer"),
            EtalLine.details(null, NetMargin.Params(), 1, 1, 1, emptyList(), ms(8)).map { it.label })
    }

    @Test fun `colis, date limite de Vinted seulement`() {
        fun parcels(vararg s: Sale, day: Int = 8) = EtalLine.details(null, NetMargin.Params(), 0, 0, 0, s.toList(), ms(day)).last()
        assertEquals("0" to Tone.GREEN, parcels().let { it.value to it.tone })
        // Vendu le lundi 7 : 5 jours ouvrés, lundi 14.
        assertEquals("1, avant le lun. 14 déc. inclus" to Tone.ORANGE, parcels(sold(1)).let { it.value to it.tone })
        assertEquals("2, le premier avant le lun. 14 déc. inclus", parcels(sold(1), sold(2, day = 8)).value)
        assertEquals(Tone.RED, parcels(sold(1), day = 14).tone)
        assertTrue(parcels(sold(1), day = 15).value.endsWith("(dépassé)"))
        assertEquals("1", parcels(sold(1, "eBay")).value)
    }

    @Test fun `benefice estime, booleen facultatif, texte et version inchanges`() {
        fun doc(e: Boolean?) = JSONObject(EtalLine.document(Reading("x"), "Bénéfice après charges 42,00 € · 40,0 %" to Tone.ORANGE, "t", estimated = e).toString())
        assertEquals(true, doc(true).getJSONObject("benefice").get("estime"))
        assertEquals(false, doc(false).getJSONObject("benefice").get("estime"))
        assertFalse("inconnu : champ omis", doc(null).getJSONObject("benefice").has("estime"))
        listOf(true, false, null).forEach {
            assertEquals("Bénéfice après charges 42,00 € · 40,0 %", doc(it).getJSONObject("benefice").getString("texte"))
            assertEquals(1, doc(it).getInt("version"))
        }
        assertFalse("sans bénéfice, rien à qualifier", EtalLine.document(Reading("x"), null, "t", estimated = true).has("benefice"))
        // Règle suivie : une charge manquante suffit ; toutes notées, le bénéfice est confirmé.
        assertTrue(MarginFacts.gaps(listOf(sold(1), sold(2, cost = 0))).isNotEmpty())
        assertTrue(MarginFacts.gaps(listOf(sold(1), sold(2, "eBay"))).isEmpty())
    }

    @Test fun `document publie pour Centre, contrat version 1`() {
        val d = EtalLine.document(Reading("Ventes du mois : 95,00 € net", "Aucun colis à déposer · CA 120,00 €", Tone.GREEN),
            "Bénéfice net du mois 57,5 %" to Tone.ORANGE, "2026-12-18T19:00:00+01:00")
        val o = JSONObject(d.toString())
        assertEquals(1, o.getInt("version"))
        assertEquals("Ventes du mois : 95,00 € net", o.getString("principal"))
        assertEquals("vert", o.getString("ton"))
        assertEquals(0, o.getJSONArray("barres").length())
        assertEquals("orange", o.getJSONObject("benefice").getString("ton"))
        val bare = EtalLine.document(Reading("x"), null, "t")
        listOf("benefice", "donneesDu", "details").forEach { assertFalse(bare.has(it)) }
        val full = JSONObject(EtalLine.document(Reading("x"), null, "2026-12-18T19:00:00+01:00", "2026-12-18T08:30:00+01:00",
            List(12) { EtalLine.Detail("Ventes", "$it") }).toString())
        assertEquals(1, full.getInt("version"))
        assertEquals("2026-12-18T08:30:00+01:00", full.getString("donneesDu"))
        assertEquals(10, full.getJSONArray("details").length())
        val first = full.getJSONArray("details").getJSONObject(0)
        assertEquals(listOf("Ventes", "0", "normal"), listOf("libelle", "valeur", "ton").map(first::getString))
    }

    @Test fun `derniere vente, anciennete`() {
        val zone = java.time.ZoneId.of("Europe/Paris")
        val today = java.time.LocalDate.of(2026, 12, 18)
        fun at(day: java.time.LocalDate) = Sale(1, 1, "Bague", "", 4_200, 0, 0, day.atTime(15, 0).atZone(zone).toInstant().toEpochMilli(), null)
        assertTrue(WidgetSummary.lastSaleText(at(today), today, zone).endsWith("· aujourd'hui"))
        assertTrue(WidgetSummary.lastSaleText(at(today.minusDays(1)), today, zone).endsWith("· hier"))
        assertTrue(WidgetSummary.lastSaleText(at(today.minusDays(2)), today, zone).endsWith("· il y a 2 j"))
        assertEquals("", WidgetSummary.lastSaleText(null, today, zone))
    }

    @Test fun `empreinte de Centre bien formee`() {
        val c = fr.vintedassistant.mobile.exchange.CentreExchange.CENTRE_CERT_SHA256
        assertTrue(Regex("[0-9A-F]{64}").matches(c))
    }
}

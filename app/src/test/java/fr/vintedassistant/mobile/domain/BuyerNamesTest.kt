package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class BuyerNamesTest {
    private val day = 86_400_000L
    private val title = "Bracelet trèfle strass rose argenté 17 cm"
    private fun notice(at: Long, who: String, what: String = title) = BuyerNames.Notice(at, who,
        "Ton colis est en cours d'acheminement vers l'acheteur ! La livraison est estimée au 23 déc. - 25 déc. pour $what.")
    private fun sold(id: Long, at: Long = 0, buyer: String = "", t: String = title) = BuyerNames.Sold(id, t, at, buyer)

    @Test fun fillsTheOnlyMatchingSale() =
        assertEquals(mapOf(1L to "cliente_test"), BuyerNames.assign(listOf(notice(day, "cliente_test")), listOf(sold(1))))

    @Test fun acceptsATruncatedTitle() =
        assertEquals(mapOf(1L to "cliente_test"), BuyerNames.assign(listOf(notice(day, "cliente_test", "Bracelet trèfle strass rose…")), listOf(sold(1))))

    @Test fun twoIdenticalPiecesStayBlank() =
        assertEquals(emptyMap<Long, String>(), BuyerNames.assign(listOf(notice(day, "cliente_test")), listOf(sold(1), sold(2))))

    @Test fun neverOverwritesNorDuplicates() {
        assertEquals(emptyMap<Long, String>(), BuyerNames.assign(listOf(notice(day, "autre")), listOf(sold(1, buyer = "deja"))))
        assertEquals(emptyMap<Long, String>(), BuyerNames.assign(listOf(notice(day, "deja")), listOf(sold(1, buyer = "deja"), sold(2))))
    }

    @Test fun ignoresOldSalesAndOtherNotices() {
        assertEquals(emptyMap<Long, String>(), BuyerNames.assign(listOf(notice(30 * day, "cliente_test")), listOf(sold(1))))
        assertEquals(emptyMap<Long, String>(), BuyerNames.assign(listOf(BuyerNames.Notice(day, "Vinted", "Ton article s'est vendu !")), listOf(sold(1))))
    }

    @Test fun lookAlikeTitlesAreAmbiguous() =
        assertEquals(emptyMap<Long, String>(), BuyerNames.assign(listOf(notice(day, "cliente_test", "Collier chaîne tennis Iced Out")),
            listOf(sold(1, t = "Collier chaîne tennis Iced Out"), sold(2, t = "Collier chaîne tennis lced Out"))))
}

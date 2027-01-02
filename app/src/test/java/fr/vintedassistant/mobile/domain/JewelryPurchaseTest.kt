package fr.vintedassistant.mobile.domain

import fr.vintedassistant.mobile.data.importer.ParsedOrder
import fr.vintedassistant.mobile.data.importer.ParsedOrderLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JewelryPurchaseTest {
    private fun line(name: String, price: Long, qty: Int = 1) = ParsedOrderLine(name, price, qty, "", "")
    private fun order(vararg lines: ParsedOrderLine) = ParsedOrder("REF", null, lines.toList(), 400, 100, 1_900, "", expectedPieces = lines.sumOf { it.quantity })

    @Test fun `bijoux francais et anglais reconnus, le reste non`() {
        listOf("Collier chaîne acier", "Simple Style Heart Stainless Steel Necklace", "Ear Studs Zircon", "Women's Ring", "Boucles d'oreilles créoles")
            .forEach { assertTrue(it, JewelryPurchase.isJewelry(it)) }
        listOf("Cute Bear Plush Toy", "Peluche lapin", "Cartoon Keychain", "Bracelet Display Stand", "Sac à main chaîne", "Hair Clip", "Jouet anti-stress", "Spring Sticker")
            .forEach { assertTrue(it, !JewelryPurchase.isJewelry(it)) }
    }

    @Test fun `les achats perso partent avec leur part de port`() {
        val f = JewelryPurchase.filter(order(line("Necklace", 100, 3), line("Plush Toy", 700)))
        assertEquals(listOf("Plush Toy"), f.excluded)
        val kept = f.order!!
        assertEquals(listOf(120L, 30L, 3L), listOf(kept.shippingCents, kept.feesCents, kept.expectedPieces!!.toLong()))
        assertNull(JewelryPurchase.filter(order(line("Plush Toy", 700))).order)
        val all = order(line("Bague", 100))
        assertEquals(all, JewelryPurchase.filter(all).order)
    }
}

package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Valeurs Depop (1.77.1) : toujours des options relevées par Nuage, jamais inventées. */
class DepopFormTest {
    private fun a(title: String, desc: String = "", cond: String = "Neuf sans étiquette", color: String = "", cat: String = "") =
        Article(id = 1, title = title, description = desc, condition = cond, color = color, category = cat, priceCents = 1000, costCents = 0, status = ArticleStatus.DRAFT, createdAt = 1)

    @Test
    fun braceletCroixNoires() {
        val art = a("Bracelet double chaîne croix noires acier inoxydable argenté",
            "Style : Gothique, punk, cyber, Y2K, grunge, streetwear, unisexe")
        val v = DepopForm.values(art, "10", "NH50085572", 350)
        assertEquals("WOMEN", v.group)
        assertEquals("Jewelry", v.category)
        assertEquals("Bracelets and anklets", v.type)
        assertEquals("Brand new", v.condition)
        assertEquals(listOf("Black", "Silver"), v.colors)
        assertEquals(listOf("Goth", "Punk", "Y2K"), v.styles)
        assertEquals("3.50", v.shippingPrice)
        assertEquals("Other", v.brand)
    }

    @Test
    fun collierHommeEtOptionsValides() {
        val art = a("Collier tennis 45 cm homme hip hop argenté", cat = "Hommes > Accessoires > Bijoux")
        val v = DepopForm.values(art, "10", "NH53575025", null)
        assertEquals("MEN", v.group)
        assertEquals("Necklaces", v.type)
        assertEquals(listOf("Streetwear"), v.styles)
        assertNull(v.shippingPrice)
        assertTrue(v.colors.all { it in DepopForm.COLORS })
        assertTrue(v.styles.all { it in DepopForm.STYLES })
        assertTrue(DepopForm.TYPES.contains(v.type))
    }

    @Test
    fun etatsEtInconnus() {
        assertEquals("Like new", DepopForm.condition(a("x", cond = "Très bon état")))
        assertEquals("Used - Good", DepopForm.condition(a("x", cond = "Bon état")))
        assertEquals("Used - Fair", DepopForm.condition(a("x", cond = "Satisfaisant")))
        assertNull(DepopForm.condition(a("x", cond = "")))
        assertNull(DepopForm.type(a("Porte-clés")))
        assertEquals("Rings", DepopForm.type(a("Bague acier")))
    }

    @Test
    fun scriptGenere() {
        val js = fr.vintedassistant.mobile.ui.depop.DepopPageScripts.fillAll(org.json.JSONObject().put("description", "x"))
        java.io.File("build/depop-fill.js").writeText(js)
        assertTrue(js.contains("Shipping price"))
    }
}

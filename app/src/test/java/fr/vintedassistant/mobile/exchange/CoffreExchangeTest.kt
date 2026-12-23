package fr.vintedassistant.mobile.exchange

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import java.io.File

/** Justificatifs dans Coffre : références inventées, faux fournisseur. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = android.app.Application::class)
class CoffreExchangeTest {
    class FakeCoffre : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? {
            asked += uri.getQueryParameter("ref").orEmpty()
            if (closed) throw SecurityException("lien coupé")
            assertEquals("/justificatif", uri.path)
            return reply(asked.last())?.let { json -> MatrixCursor(arrayOf("json")).apply { addRow(arrayOf(json)) } }
        }
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, s: String?, a: Array<out String>?) = 0
    }

    companion object {
        val asked = mutableListOf<String>()
        var closed = false
        var reply: (String) -> String? = { null }
    }

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private fun json(ref: String, found: Boolean, n: Int = if (found) 1 else 0, version: Int = 1) =
        """{"version":$version,"genere":"2026-12-23T08:00:00+01:00","ref":"$ref","trouve":$found,"nombre":$n}"""

    @Before fun setUp() {
        asked.clear(); closed = false
        Robolectric.setupContentProvider(FakeCoffre::class.java, CoffreExchange.COFFRE_AUTHORITY)
    }

    @Test fun referencesDemandees() {
        assertTrue(CoffreExchange.askable("PO-2411-778899"))
        listOf("", "A1", "ABCDEFG", "MANUEL-1700000000000", "manuel-123456").forEach { assertFalse(it, CoffreExchange.askable(it)) }
    }

    @Test fun reponseBienFormeeSeulement() {
        assertTrue(CoffreExchange.parse(json("REF-123", true), "REF-123"))
        listOf(json("REF-123", false), json("REF-124", true), json("REF-123", true, version = 2), json("REF-123", true, n = 0), "", "pas du json", null)
            .forEach { assertFalse("$it", CoffreExchange.parse(it, "REF-123")) }
    }

    @Test fun trouveeOuNonEtMANUELJamaisDemandee() {
        reply = { json(it, it == "CMD 12&3") }
        val a = CoffreExchange.query(ctx.contentResolver, listOf("CMD 12&3", "CMD-456", "MANUEL-123456", "CMD-456"))
        assertEquals(CoffreExchange.Answer(setOf("CMD 12&3")), a)
        assertEquals(listOf("CMD 12&3", "CMD-456"), asked)
    }

    @Test fun lienCoupeUneSeuleQuestion() {
        closed = true
        assertEquals(CoffreExchange.Answer(cut = true), CoffreExchange.query(ctx.contentResolver, listOf("CMD-123", "CMD-456")))
        assertEquals(1, asked.size)
    }

    @Test fun sansReponseOnSArrete() {
        reply = { null }
        assertEquals(CoffreExchange.Answer(), CoffreExchange.query(ctx.contentResolver, listOf("CMD-123", "CMD-456")))
        assertEquals(1, asked.size)
    }

    @Test fun coffreNonVerifieJamaisInterroge() {
        reply = { json(it, true) }
        assertEquals(CoffreExchange.Answer(), CoffreExchange.ask(ctx, listOf("CMD-123")))
        assertTrue(asked.isEmpty())
    }

    @Test fun paquetDeclareEtEmpreinteAttendue() {
        assertTrue(File("src/main/AndroidManifest.xml").readText().contains("""<package android:name="fr.coffre.app" />"""))
        assertEquals("2C43DE4BA441EBEF96C6F1A0510B83CB6B49C9B6E06A696D179991DB99402A9F", CoffreExchange.COFFRE_CERT_SHA256)
    }
}

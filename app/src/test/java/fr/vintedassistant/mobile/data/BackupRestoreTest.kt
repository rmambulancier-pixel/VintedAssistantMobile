package fr.vintedassistant.mobile.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.vintedassistant.mobile.data.local.VintedBoostDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

/** Sauvegarder, tout perdre, restaurer : la base, les photos et les réglages doivent revenir à l'identique. */
@RunWith(AndroidJUnit4::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class)
class BackupRestoreTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val prefs = context.getSharedPreferences("restauration", Context.MODE_PRIVATE)

    private fun open() = VintedBoostDatabase.create(context)

    private fun insert(db: VintedBoostDatabase, ref: String) = db.openHelper.writableDatabase.execSQL(
        "INSERT INTO purchase_orders (supplier, order_ref, ordered_at, items_total_cents, shipping_cents, fees_cents, received, delivery_eta, url, imported_at) " +
            "VALUES ('Essai', '$ref', 1, 1000, 200, 0, 1, '', '', 1)",
    )

    private fun refs(db: VintedBoostDatabase): List<String> =
        db.openHelper.writableDatabase.query("SELECT order_ref FROM purchase_orders ORDER BY order_ref").use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0)) }
        }

    @Test fun allerRetourComplet() = runBlocking {
        val photo = File(File(context.filesDir, "photos").apply { mkdirs() }, "a.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        prefs.edit().putInt("objectif", 100).putString("nom", "Étal").commit()
        var db = open()
        insert(db, "R1")
        val out = ByteArrayOutputStream()
        val info = Backup(context, db, prefs) { db.close() }.writeTo(out, "1.80.0")
        assertEquals(1, info.orders)

        // Tout ce qui suit la sauvegarde doit disparaître, tout ce qu'elle contient doit revenir.
        insert(db, "R2")
        photo.delete()
        prefs.edit().clear().putInt("objectif", 5).commit()

        val backup = Backup(context, db, prefs) { db.close() }
        backup.prepare(ByteArrayInputStream(out.toByteArray()))
        backup.restorePrepared()
        db = open()
        assertEquals(listOf("R1"), refs(db))
        assertArrayEquals(byteArrayOf(1, 2, 3), photo.readBytes())
        assertEquals(100, prefs.getInt("objectif", 0))
        assertEquals("Étal", prefs.getString("nom", ""))
        db.close()
    }

    @Test fun fichierEtrangerRefuseSansRienToucher() = runBlocking {
        val db = open()
        insert(db, "R1")
        val failure = runCatching { Backup(context, db, prefs) { db.close() }.prepare(ByteArrayInputStream(byteArrayOf(9, 9, 9))) }
        assertTrue(failure.isFailure)
        assertFalse(File(context.cacheDir, "restore-staged/db").exists())
        assertEquals(listOf("R1"), refs(db))
        db.close()
    }
}

package fr.vintedassistant.mobile.data.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.io.File

/** Bases créées aux schémas exacts de app/schemas, puis ouvertes par la version actuelle. Données inventées. */
@RunWith(AndroidJUnit4::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class)
class RecentMigrationsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test fun `depuis la 21, version 1-86 ou 1-87`() = keepsData(21)

    @Test fun `depuis la 22, version 1-88`() = keepsData(22)

    @Test fun `depuis la 23, version 1-89`() = keepsData(23)

    @Test fun `depuis la 24, version 1-90`() = keepsData(24)

    private fun keepsData(from: Int): Unit = runBlocking {
        val name = "migration$from.db"
        val file = context.getDatabasePath(name).apply { parentFile?.mkdirs() }
        val schema = JSONObject(File("schemas/${VintedBoostDatabase::class.java.name}/$from.json").readText()).getJSONObject("database")
        SQLiteDatabase.openOrCreateDatabase(file, null).use { old ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val e = entities.getJSONObject(i)
                fun sql(o: JSONObject) = o.getString("createSql").replace("\${TABLE_NAME}", e.getString("tableName"))
                old.execSQL(sql(e))
                e.optJSONArray("indices")?.let { l -> for (n in 0 until l.length()) old.execSQL(sql(l.getJSONObject(n))) }
            }
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) old.execSQL(setup.getString(i))
            old.execSQL("INSERT INTO articles (id, title, cost_cents, price_cents, status, created_at, updated_at) VALUES (5, 'Bague', 60, 900, 'Vendu', 1, 1)")
            old.execSQL("INSERT INTO article_photos (id, article_id, file_name, position, created_at) VALUES (3, 5, 'p.jpg', 0, 1)")
            old.execSQL("INSERT INTO sales (id, article_id, title, category, sale_price_cents, cost_cents, fees_cents, sold_at, buyer, shipping_status, notes) VALUES (8, 5, 'Bague', '', 900, 60, 0, 2, '', 'À expédier', '')")
            old.version = from
        }
        val db = VintedBoostDatabase.create(context, name)
        try {
            assertEquals("Bague" to 60L, db.articleDao().getById(5)!!.let { it.title to it.costCents })
            assertEquals("", db.photoDao().forArticle(5).single().originPrint)
            assertEquals("p.jpg", db.photoDao().forArticle(5).single().fileName)
            assertEquals(5L, db.saleDao().getById(8)!!.articleId)
            assertEquals(0, db.renewalDao().observeTemplates().first().size)
            assertEquals(0, db.renewalDao().observeLots().first().size)
            assertEquals(0, db.renewalDao().renewals().size)
            assertEquals("", db.articleDao().getById(5)!!.material)
            assertEquals(null, db.articleDao().getById(5)!!.minNetBp)
            assertEquals(0, db.favoriteOfferDao().getAll().size)
            assertEquals(VintedBoostDatabase.VERSION, db.openHelper.readableDatabase.version)
            assertEquals(1, PreMigrationBackup.list(File(context.filesDir, PreMigrationBackup.DIR)).count { it.version == from })
        } finally {
            db.close()
        }
    }
}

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

/** Base créée au schéma 21 exact (app/schemas), puis ouverte par la version actuelle. Données inventées. */
@RunWith(AndroidJUnit4::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class)
class Migration22Test {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test fun `21 vers 22 garde fiches, photos et ventes`() = runBlocking {
        val name = "migration22.db"
        val file = context.getDatabasePath(name).apply { parentFile?.mkdirs() }
        val schema = JSONObject(File("schemas/${VintedBoostDatabase::class.java.name}/21.json").readText()).getJSONObject("database")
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
            old.version = 21
        }
        val db = VintedBoostDatabase.create(context, name)
        try {
            assertEquals("Bague" to 60L, db.articleDao().getById(5)!!.let { it.title to it.costCents })
            assertEquals("p.jpg", db.photoDao().forArticle(5).single().fileName)
            assertEquals(5L, db.saleDao().getById(8)!!.articleId)
            assertEquals(0, db.renewalDao().observeTemplates().first().size)
            assertEquals(0, db.renewalDao().observeLots().first().size)
            assertEquals(0, db.renewalDao().renewals().size)
            assertEquals(22, db.openHelper.readableDatabase.version)
            assertEquals(1, PreMigrationBackup.list(File(context.filesDir, PreMigrationBackup.DIR)).count { it.version == 21 })
        } finally {
            db.close()
        }
    }
}

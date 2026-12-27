package fr.vintedassistant.mobile.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.vintedassistant.mobile.data.local.SaleEntity
import fr.vintedassistant.mobile.data.local.VintedBoostDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

/** Données inventées. */
@RunWith(AndroidJUnit4::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class)
class CostCorrectionsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val db = VintedBoostDatabase.create(context)
    private val prefs = context.getSharedPreferences("couts", Context.MODE_PRIVATE)
    private var now = 1_000L
    private val corrections = CostCorrections(db, prefs) { now++ }

    @After fun close() = db.close()

    private suspend fun sale(cost: Long) = db.saleDao().insert(
        SaleEntity(articleId = null, title = "Bijou", category = "", salePriceCents = 900, costCents = cost, feesCents = 10, soldAt = 5, listedAt = null,
            buyer = "", shippingStatus = "DELIVERED", shippedAt = null, labelFile = null, notes = ""),
    )

    private fun change(id: Long, old: Long, new: Long) = CostCorrections.Change(id, old, new, "Bijou")

    @Test fun `seul le cout change, et l'annulation rend l'etat exact`() = runBlocking {
        val a = sale(300)
        val b = sale(200)
        val before = db.saleDao().getAll()
        val batch = corrections.apply(listOf(change(a, 300, 50), change(b, 200, 50)))
        assertEquals(before.map { it.copy(costCents = 50) }.toSet(), db.saleDao().getAll().toSet())
        corrections.undo(batch.at)
        assertEquals(before.toSet(), db.saleDao().getAll().toSet())
        assertTrue(corrections.journal().single().undoneAt != null)
    }

    @Test fun `le meme ecart ne s'applique jamais deux fois`() = runBlocking {
        val a = sale(300)
        corrections.apply(listOf(change(a, 300, 50)))
        assertTrue(runCatching { corrections.apply(listOf(change(a, 300, 50))) }.isFailure)
        assertEquals(50L, db.saleDao().getById(a)!!.costCents)
        assertEquals(1, corrections.journal().size)
    }

    @Test fun `une vente changee depuis l'audit bloque tout`() = runBlocking {
        val a = sale(300)
        val b = sale(200)
        assertTrue(runCatching { corrections.apply(listOf(change(a, 300, 50), change(b, 199, 50))) }.isFailure)
        assertEquals(300L, db.saleDao().getById(a)!!.costCents)
        assertEquals(0, corrections.journal().size)
    }

    @Test fun `l'annulation refuse d'ecraser une modification posterieure`() = runBlocking {
        val a = sale(300)
        val b = sale(200)
        val batch = corrections.apply(listOf(change(a, 300, 50), change(b, 200, 50)))
        db.saleDao().update(db.saleDao().getById(b)!!.copy(costCents = 70))
        assertTrue(runCatching { corrections.undo(batch.at) }.isFailure)
        assertEquals(50L, db.saleDao().getById(a)!!.costCents)
        assertEquals(70L, db.saleDao().getById(b)!!.costCents)
    }
}

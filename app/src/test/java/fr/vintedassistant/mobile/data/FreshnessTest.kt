package fr.vintedassistant.mobile.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.vintedassistant.mobile.data.local.PurchaseOrderEntity
import fr.vintedassistant.mobile.data.local.VintedBoostDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

/** Date des données pour Centre : écritures réussies seulement, inconnue après une restauration. */
@RunWith(AndroidJUnit4::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class)
class FreshnessTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test fun inconnuePuisDernierTraitement() {
        assertNull(Freshness.last(context, 0))
        assertEquals(500L, Freshness.last(context, 500))
        Freshness.mark(context, 900)
        assertEquals(900L, Freshness.last(context, 500))
        Freshness.restored(context, 1_000)
        assertNull(Freshness.last(context, 500))
        Freshness.mark(context, 1_100)
        assertEquals(1_100L, Freshness.last(context, 500))
    }

    @Test fun uneCommandeEcriteDonneLaDateUneLectureNon() = runBlocking {
        val db = VintedBoostDatabase.create(context, null)
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Freshness.watch(context, db) }
        val dao = db.purchaseDao()
        dao.getOrder(1)
        Thread.sleep(300)
        assertNull(Freshness.last(context, 0))
        dao.insertOrder(PurchaseOrderEntity(supplier = "Essai", orderRef = "R1", orderedAt = 1, itemsTotalCents = 1_000, shippingCents = 200, feesCents = 0, url = "", importedAt = 1, received = true, deliveryEta = ""))
        repeat(40) { if (Freshness.last(context, 0) == null) Thread.sleep(50) }
        assertNotNull(Freshness.last(context, 0))
        db.close()
    }
}

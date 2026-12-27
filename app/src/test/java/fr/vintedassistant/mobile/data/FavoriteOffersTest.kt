package fr.vintedassistant.mobile.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.vintedassistant.mobile.data.files.PhotoStore
import fr.vintedassistant.mobile.data.legacy.LegacyInventoryImporter
import fr.vintedassistant.mobile.data.local.ArticleEntity
import fr.vintedassistant.mobile.data.local.VintedBoostDatabase
import fr.vintedassistant.mobile.domain.ArticleStatus
import fr.vintedassistant.mobile.domain.DAY_MS
import fr.vintedassistant.mobile.domain.FavoriteOffer
import fr.vintedassistant.mobile.domain.FavoriteOffer.Status
import fr.vintedassistant.mobile.scheduler.Pacer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.time.LocalDateTime
import java.time.ZoneId

/** Base Room réelle, acheteurs et bijoux inventés. */
@RunWith(AndroidJUnit4::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class)
class FavoriteOffersTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val db = VintedBoostDatabase.create(context, null)
    private var now = LocalDateTime.of(2026, 12, 27, 13, 0).atZone(ZoneId.of("Europe/Paris")).toInstant().toEpochMilli()
    private val clock = { now }
    private val prefs = context.getSharedPreferences("offers", Context.MODE_PRIVATE)
    private val articles = ArticleRepository(db, LegacyInventoryImporter(prefs, db.articleDao()), PhotoStore(context), null, clock)
    private val settings = SettingsStore(prefs)
    private val queue = FavoriteOffers(db, articles, SupplyRepository(db, clock), settings, Pacer(context, db.schedulerStateDao()), clock)
    private var n = 0

    @After fun close() = db.close()

    private suspend fun article(title: String, cost: Long = 100, price: Long = 1_000) =
        db.articleDao().insert(ArticleEntity(title = title, costCents = cost, priceCents = price, status = ArticleStatus.ONLINE.label, createdAt = 1, updatedAt = 1))

    private suspend fun favorite(who: String, title: String) = articles.processNotification("k${n++}", now, "Vinted", "$who a ajouté $title à ses favoris")

    private suspend fun all(): List<FavoriteOffer> = queue.offers.first()

    @Test fun `favori mis en file une fois, puis confirme a la main`() = runBlocking {
        val id = article("Bague serpent dorée")
        favorite("alice_test", "Bague serpent dorée")
        assertEquals(1, queue.ingest())
        now += 60_000
        favorite("Alice_Test", "Bague serpent dorée")
        assertEquals(0, queue.ingest())
        val offer = all().single()
        assertEquals(Triple(id, "alice_test", Status.PENDING), Triple(offer.articleId, offer.buyer, offer.status))
        assertTrue(offer.amountCents in offer.floorCents!!..999)

        now = offer.plannedAt!! - 1
        assertNull("avant son tour, rien n'est copié", queue.prepare(offer.id))
        now = offer.plannedAt!! + 1
        assertEquals(offer.amountCents, queue.prepare(offer.id)!!.amountCents)
        assertEquals("copier n'est pas envoyer", Status.PENDING, all().single().status)
        queue.markSent(offer.id)
        assertEquals(Status.SENT_MANUAL to now, all().single().let { it.status to it.sentAt })
        val codes = queue.journal.first().map { it.eventCode }
        assertTrue("$codes", codes.containsAll(listOf("QUEUED", "DUPLICATE", "COPIED", "SENT_MANUAL")))
        assertTrue("aucun pseudo au journal", queue.journal.first().none { it.details.contains("alice", true) })
    }

    @Test fun `montant sous le plancher ramene, cout trop haut bloque puis libere`() = runBlocking {
        val id = article("Collier trèfle vert")
        favorite("bruno_test", "Collier trèfle vert"); queue.ingest()
        val offer = all().single()
        queue.setAmount(offer.id, 1)
        all().single().let { assertTrue(it.capped && it.amountCents >= it.floorCents!!) }

        db.articleDao().update(db.articleDao().getById(id)!!.copy(minNetBp = 9_000))
        now = offer.plannedAt!! + DAY_MS / 48
        assertNull("la marge est revérifiée au moment de copier", queue.prepare(offer.id))
        all().single().let { assertEquals(Status.BLOCKED_MARGIN, it.status); assertNull(it.plannedAt) }

        db.articleDao().update(db.articleDao().getById(id)!!.copy(minNetBp = null))
        queue.refresh()
        all().single().let { assertEquals(Status.PENDING, it.status); assertNotNull(it.plannedAt) }
    }

    @Test fun `article vendu, offre ecartee`() = runBlocking {
        val id = article("Bracelet perle rose")
        favorite("carla_test", "Bracelet perle rose"); queue.ingest()
        db.articleDao().update(db.articleDao().getById(id)!!.copy(status = ArticleStatus.SOLD.label))
        queue.refresh()
        assertEquals(Status.SKIPPED, all().single().status)
    }

    @Test fun `offres en retard, un envoi repousse les suivantes`() = runBlocking {
        article("Bague serpent dorée"); article("Collier trèfle vert"); article("Bracelet perle rose")
        favorite("alice_test", "Bague serpent dorée"); favorite("alice_test", "Collier trèfle vert"); favorite("alice_test", "Bracelet perle rose")
        assertEquals(3, queue.ingest())
        assertEquals(3, all().mapNotNull { it.plannedAt }.distinct().size)
        now = all().maxOf { it.plannedAt!! } + 1
        queue.markSent(all().minByOrNull { it.plannedAt!! }!!.id)
        val left = all().filter { it.status == Status.PENDING }
        assertEquals(2, left.size)
        assertTrue("$left", left.all { it.plannedAt!! > now } && left.map { it.plannedAt }.distinct().size == 2)
    }
}

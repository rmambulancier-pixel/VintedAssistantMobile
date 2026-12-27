package fr.vintedassistant.mobile.data

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.vintedassistant.mobile.data.files.PhotoEditing
import fr.vintedassistant.mobile.data.files.PhotoStore
import fr.vintedassistant.mobile.data.legacy.LegacyInventoryImporter
import fr.vintedassistant.mobile.data.local.ArticleEntity
import fr.vintedassistant.mobile.data.local.PhotoEntity
import fr.vintedassistant.mobile.data.local.PurchaseItemEntity
import fr.vintedassistant.mobile.data.local.PurchaseOrderEntity
import fr.vintedassistant.mobile.data.local.VintedBoostDatabase
import fr.vintedassistant.mobile.domain.ArticleStatus
import fr.vintedassistant.mobile.domain.CropRect
import fr.vintedassistant.mobile.domain.ListingRenewal
import fr.vintedassistant.mobile.domain.PhotoEdit
import fr.vintedassistant.mobile.domain.SaleValidation
import fr.vintedassistant.mobile.domain.StockLedger
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import java.io.ByteArrayOutputStream
import java.io.File

/** Base Room et fichiers réels, données inventées. */
@RunWith(AndroidJUnit4::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class)
class PrepareNextListingTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val db = VintedBoostDatabase.create(context, null)
    private val store = PhotoStore(context)
    private var now = 1_000L
    private val clock = { now++ }
    private val articles = ArticleRepository(db, LegacyInventoryImporter(context.getSharedPreferences("x", Context.MODE_PRIVATE), db.articleDao()), store, null, clock)
    private val purchases = PurchaseRepository(db, store, clock)
    private val library = ListingLibrary(db, store, clock)
    private val prepare = PrepareNextListing(db, articles, purchases, library, clock)

    @After fun close() = db.close()

    private fun jpeg(): ByteArray = ByteArrayOutputStream().also {
        Bitmap.createBitmap(40, 30, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 90, it)
    }.toByteArray()

    /** Photo avec un segment EXIF (APP1) placé juste après l'en-tête JPEG, comme en écrit un téléphone. */
    private fun photoWithExif(name: String): Uri {
        val exif = "Exif\u0000\u0000".toByteArray() + byteArrayOf(0x4D, 0x4D, 0, 0x2A, 0, 0, 0, 8, 0, 0, 0, 0, 0, 0) + "GPS-SECRET".toByteArray()
        val size = exif.size + 2
        val bytes = jpeg()
        val out = bytes.copyOfRange(0, 2) + byteArrayOf(0xFF.toByte(), 0xE1.toByte(), (size shr 8).toByte(), size.toByte()) + exif + bytes.copyOfRange(2, bytes.size)
        return Uri.fromFile(File(context.cacheDir, name).apply { writeBytes(out) })
    }

    private fun contains(file: File, text: String) = String(file.readBytes(), Charsets.ISO_8859_1).contains(text)

    /** Un bijou acheté en [quantity] pièces, une fiche en ligne sur Vinted avec une photo. */
    private suspend fun stock(quantity: Int): Long {
        val order = db.purchaseDao().insertOrder(PurchaseOrderEntity(supplier = "F", orderRef = "R", orderedAt = 1, itemsTotalCents = 0, shippingCents = 0, feesCents = 0, url = "", importedAt = 1))
        val item = db.purchaseDao().insertItem(
            PurchaseItemEntity(orderId = order, name = "Bague (Or)", imageFile = null, imageUrl = "", productUrl = "", unitPriceCents = 50, quantity = quantity, landedUnitCents = 60, sku = "NH1"),
        )
        val id = db.articleDao().insert(
            ArticleEntity(title = "Bague d'origine", costCents = 60, priceCents = 900, status = ArticleStatus.ONLINE.label, createdAt = 2, updatedAt = 2,
                description = "Texte d'origine", vintedUrl = "https://www.vinted.fr/items/1", purchaseItemId = item),
        )
        db.photoDao().insert(PhotoEntity(articleId = id, fileName = store.importBytes(jpeg()), position = 0, createdAt = 2))
        return id
    }

    private suspend fun sell(id: Long, platform: String = "Vinted"): PrepareNextListing.Result? {
        val saleId = articles.recordSale(id, SaleValidation.Valid(900, 0, "", platform = platform, packagingCents = 0))
        return prepare(articles.sales.first().first { it.id == saleId })
    }

    private suspend fun refKey(id: Long) =
        ListingRenewal.refKey(articles.getArticle(id)!!, StockLedger.build(purchases.orders.first(), articles.articles.first()))!!

    @Test fun `chaque vente prepare un brouillon avec le texte et le lot suivants`() = runBlocking {
        val first = stock(4)
        val ref = refKey(first)
        library.saveTemplate(ref, null, "Titre A", "Description A")
        library.saveTemplate(ref, null, "Titre B", "")
        assertEquals(0, library.addLot(ref, listOf(photoWithExif("a.jpg"), photoWithExif("b.jpg"))))

        val a = sell(first)!!
        val draft = articles.getArticle(a.articleId)!!
        assertEquals(ArticleStatus.DRAFT, draft.status)
        assertEquals(Triple("Titre A", "Description A", 900L), Triple(draft.title, draft.description, draft.priceCents))
        assertEquals("", draft.vintedUrl)
        assertEquals(2, draft.photos.size)
        assertEquals(draft.id, library.lotsOf(ref).single().articleId)
        assertEquals(listOf("Vinted"), ListingRenewal.toPublish(articles.articles.first(), articles.renewals.first(), articles.platformListings.first()).single().platforms)

        // Plus de lot libre : la fiche suivante reprend les photos de la pièce vendue ; champ vide : son texte aussi.
        articles.publishOn(a.articleId, "Vinted", 900, "https://www.vinted.fr/items/2")
        val b = articles.getArticle(sell(a.articleId)!!.articleId)!!
        assertEquals("Titre B" to "Description A", b.title to b.description)
        assertEquals(2, b.photos.size)
        assertTrue(b.photos.none { it in draft.photos })

        articles.publishOn(b.id, "Vinted", 900, "https://www.vinted.fr/items/3")
        assertEquals("Titre A", articles.getArticle(sell(b.id)!!.articleId)!!.title)
    }

    @Test fun `stock nul, aucune fiche creee`() = runBlocking {
        val id = stock(1)
        library.saveTemplate(refKey(id), null, "Titre A", "")
        assertNull(sell(id))
        assertEquals(1, articles.getAllArticles().size)
        assertEquals(0, articles.renewals.first().size)
    }

    @Test fun `sans texte prepare, la fiche garde celui de la piece vendue`() = runBlocking {
        val out = sell(stock(2))!!
        assertNull(out.template)
        val a = articles.getArticle(out.articleId)!!
        assertEquals("Bague d'origine" to "Texte d'origine", a.title to a.description)
        assertEquals(1, a.photos.size)
    }

    @Test fun `un autre exemplaire deja en ligne, rien n'est prepare`() = runBlocking {
        val id = stock(3)
        db.articleDao().insert(db.articleDao().getById(id)!!.copy(id = 0, vintedUrl = "https://www.vinted.fr/items/9"))
        assertNull(sell(id))
    }

    @Test fun `un brouillon retouche a la main garde son texte et ses photos`() = runBlocking {
        val id = stock(3)
        val ref = refKey(id)
        library.saveTemplate(ref, null, "Titre A", "")
        library.addLot(ref, listOf(photoWithExif("a.jpg")))
        val waiting = purchases.duplicateForSale(id, articles.getArticle(id)!!.purchaseItemId)
        db.articleDao().update(db.articleDao().getById(waiting)!!.copy(title = "Mon titre"))
        val photos = articles.getArticle(waiting)!!.photos
        val out = sell(id)!!
        assertEquals(waiting, out.articleId)
        assertEquals("Mon titre", articles.getArticle(waiting)!!.title)
        assertEquals(photos, articles.getArticle(waiting)!!.photos)
        assertNull(library.lotsOf(ref).single().articleId)
    }

    @Test fun `import sans EXIF, fichiers du lot distincts de ceux de la fiche`() = runBlocking {
        val id = stock(2)
        val ref = refKey(id)
        val source = photoWithExif("exif.jpg")
        assertTrue(contains(File(source.path!!), "GPS-SECRET"))
        library.addLot(ref, listOf(source))
        val lot = library.lotsOf(ref).single()
        val file = store.file(lot.photos.single())
        assertTrue(file.length() > 0)
        assertFalse(contains(file, "Exif"))
        assertFalse(contains(file, "GPS-SECRET"))

        library.assignLot(id, lot.id)
        val photo = articles.getArticle(id)!!.photos.single()
        library.deleteLot(lot.id)
        assertFalse(file.exists())
        assertTrue(store.file(photo).exists())
    }

    @Test fun `un lot sert a un seul exemplaire et redevient libre avec sa fiche`() = runBlocking {
        val id = stock(3)
        val ref = refKey(id)
        library.addLot(ref, listOf(photoWithExif("a.jpg")))
        val lot = library.lotsOf(ref).single()
        val next = sell(id)!!.articleId
        val other = purchases.duplicateForSale(id, articles.getArticle(id)!!.purchaseItemId)
        val before = articles.getArticle(other)!!.photos
        assertTrue(runCatching { library.assignLot(other, lot.id) }.exceptionOrNull() is IllegalStateException)
        assertEquals(before, articles.getArticle(other)!!.photos)
        articles.delete(next)
        assertNull(library.lotsOf(ref).single().articleId)
        assertEquals(0, articles.renewals.first().size)
    }

    @Test fun `ordre des textes et plateforme ecartee`() = runBlocking {
        val id = stock(2)
        val ref = refKey(id)
        val a = library.saveTemplate(ref, null, "A", "")
        val b = library.saveTemplate(ref, null, "B", "")
        library.moveTemplateUp(b)
        assertEquals(listOf(b, a), library.templatesOf(ref).map { it.id })
        val next = sell(id)!!
        assertEquals("B", next.template!!.title)
        library.skipPlatform(next.articleId, "Vinted")
        assertEquals(0, ListingRenewal.toPublish(articles.articles.first(), articles.renewals.first(), emptyList()).size)
    }

    @Test fun `ordre et retouche des photos d'un lot, puis de la fiche`() = runBlocking {
        val id = stock(2)
        val ref = refKey(id)
        library.addLot(ref, listOf(photoWithExif("a.jpg"), photoWithExif("b.jpg"), photoWithExif("c.jpg")))
        val lot = library.lotsOf(ref).single()
        val (a, b, c) = lot.photos
        library.movePhoto(lot.id, c, -2)
        library.movePhoto(lot.id, a, 9)
        assertEquals(listOf(c, b, a), library.lotsOf(ref).single().photos)

        // Photo de 40 × 30 : un quart de tour, puis la moitié haute.
        val edit = PhotoEdit(turns = 1, crop = CropRect(bottom = 0.5f), light = 20, contrast = 10)
        library.replacePhoto(lot.id, b, PhotoEditing.render(store, b, edit))
        val after = library.lotsOf(ref).single().photos
        assertEquals(listOf(c, a), listOf(after[0], after[2]))
        assertFalse(store.file(b).exists())
        assertFalse(contains(store.file(after[1]), "Exif"))
        val size = android.graphics.BitmapFactory.decodeFile(store.file(after[1]).path)
        assertEquals(30 to 20, size.width to size.height)

        // Le brouillon reçoit les photos dans cet ordre ; elles se déplacent ensuite sans toucher au lot.
        val next = sell(id)!!.articleId
        val photos = articles.getArticle(next)!!.photos
        assertEquals(after.map { store.file(it).readBytes().toList() }, photos.map { store.file(it).readBytes().toList() })
        articles.movePhoto(next, photos[2], -1)
        assertEquals(listOf(photos[0], photos[2], photos[1]), articles.getArticle(next)!!.photos)
        assertEquals(after, library.lotsOf(ref).single().photos)
        assertTrue(runCatching { library.movePhoto(lot.id, after[0], 1) }.exceptionOrNull() is IllegalStateException)
        assertTrue(runCatching { library.removePhoto(lot.id, after[0]) }.isFailure)
        assertTrue(store.file(after[0]).exists())
    }

    @Test fun `un lot vide n'est jamais donne a une fiche`() = runBlocking {
        val id = stock(2)
        val ref = refKey(id)
        library.addLot(ref, listOf(photoWithExif("a.jpg")))
        val lot = library.lotsOf(ref).single()
        library.removePhoto(lot.id, lot.photos.single())
        assertEquals(emptyList<String>(), library.lotsOf(ref).single().photos)
        val out = sell(id)!!
        assertNull(out.lot)
        assertNull(out.lotError)
        assertEquals(1, articles.getArticle(out.articleId)!!.photos.size)
        assertTrue(runCatching { library.assignLot(out.articleId, lot.id) }.exceptionOrNull() is IllegalStateException)
        assertEquals(1, articles.getArticle(out.articleId)!!.photos.size)
        assertNull(library.lotsOf(ref).single().articleId)
    }

    @Test fun `la matiere suit l'exemplaire suivant et un import qui l'ignore la garde`() = runBlocking {
        val id = stock(2)
        db.articleDao().update(db.articleDao().getById(id)!!.copy(material = "acier"))
        val next = sell(id)!!.articleId
        assertEquals("acier", articles.getArticle(next)!!.material)
        val a = articles.getArticle(next)!!
        articles.update(next, fr.vintedassistant.mobile.domain.BatchCsv.fieldsOf(a))
        assertEquals("acier", articles.getArticle(next)!!.material)
    }

    /** Bague dessinée : [x] et [y] déplacent le bijou, [zoom] rapproche le cadrage, [light] éclaircit. */
    private fun ringPhoto(name: String, x: Float = 0f, y: Float = 0f, zoom: Float = 1f, light: Int = 0): Uri {
        val b = Bitmap.createBitmap(900, 1200, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(b)
        canvas.scale(zoom, zoom, 450f, 600f)
        fun grey(v: Int) = (v + light).coerceIn(0, 255).let { android.graphics.Color.rgb(it, it, it) }
        canvas.drawColor(grey(215))
        val paint = android.graphics.Paint().apply { color = grey(90); style = android.graphics.Paint.Style.STROKE; strokeWidth = 90f }
        canvas.drawCircle(430f + x, 520f + y, 230f, paint)
        canvas.drawRect(560f + x, 760f + y, 820f + x, 900f + y, paint.apply { style = android.graphics.Paint.Style.FILL })
        return Uri.fromFile(File(context.cacheDir, name).apply { outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) } })
    }

    @Test fun `un lot deja vu recemment est reconnu, meme retouche, un nouvel angle non`() = runBlocking {
        val id = stock(3)
        val ref = refKey(id)
        library.addLot(ref, listOf(ringPhoto("base.jpg")))
        val next = sell(id)!!.articleId
        articles.publishOn(next, "Vinted", 900, "https://www.vinted.fr/items/2")
        library.addLot(ref, listOf(ringPhoto("again.jpg")))
        library.addLot(ref, listOf(ringPhoto("near.jpg", zoom = 1.06f, light = 15)))
        library.addLot(ref, listOf(ringPhoto("other.jpg", x = -170f, y = 260f, zoom = 1.5f)))
        val lots = library.lotsOf(ref).filter { it.articleId == null }
        val stock = StockLedger.build(purchases.orders.first(), articles.articles.first())
        val listings = articles.platformListings.first()
        suspend fun check(photos: List<String>, at: Long = now): fr.vintedassistant.mobile.domain.LotReuse.Finding? {
            val uses = fr.vintedassistant.mobile.domain.LotReuse.recent(ref, null, articles.articles.first().filter { it.id == next }, stock, listings, at)
            return fr.vintedassistant.mobile.domain.LotReuse.check(photos, uses, library.prints(photos + uses.flatMap { it.photos }))
        }
        assertTrue(check(lots[0].photos)!!.all)
        val near = check(lots[1].photos)!!
        assertEquals(1, near.same + near.close)
        assertNull(check(lots[2].photos))
        // Un mois plus tard, l'usage n'est plus récent.
        assertNull(check(lots[0].photos, at = now + 31 * fr.vintedassistant.mobile.domain.DAY_MS))

        // Tournée et recadrée, la photo garde l'empreinte de l'original ; la fiche qui reçoit le lot aussi.
        val photo = lots[0].photos.single()
        library.replacePhoto(lots[0].id, photo, PhotoEditing.render(store, photo, PhotoEdit(turns = 1, crop = CropRect(0.2f, 0.2f, 0.8f, 0.8f))))
        val edited = library.lotsOf(ref).first { it.id == lots[0].id }
        assertTrue(check(edited.photos)!!.all)
        val draft = purchases.duplicateForSale(next, articles.getArticle(next)!!.purchaseItemId)
        library.assignLot(draft, edited.id)
        assertTrue(check(articles.getArticle(draft)!!.photos)!!.all)
    }

    @Test fun `une mise a jour confirmee est comptee sans changer la date de mise en ligne`() = runBlocking {
        val id = stock(1)
        articles.publishOn(id, "Vinted", 900, "")
        val before = articles.getArticle(id)!!.lastPublishedAt
        articles.markUpdated(id)
        articles.applyPrice(id, 800)
        assertEquals(before, articles.getArticle(id)!!.lastPublishedAt)
        assertEquals(listOf("UPDATED", "PUBLISHED"), articles.listingActions.first().map { it.kind.name })
    }
}

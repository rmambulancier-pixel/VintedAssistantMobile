package fr.vintedassistant.mobile.exchange

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Build
import fr.vintedassistant.mobile.VintedBoostApp
import fr.vintedassistant.mobile.data.Freshness
import fr.vintedassistant.mobile.domain.EtalLine
import fr.vintedassistant.mobile.domain.MarginFacts
import fr.vintedassistant.mobile.domain.ModelStock
import fr.vintedassistant.mobile.domain.NetMargin
import fr.vintedassistant.mobile.domain.PlatformTally
import fr.vintedassistant.mobile.domain.ShippingStatus
import fr.vintedassistant.mobile.domain.StockBoard
import fr.vintedassistant.mobile.domain.StockLedger
import fr.vintedassistant.mobile.widget.SalesWidget
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.time.Instant
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.ZoneId

/**
 * Échange avec l'application Centre (centre de commandement des applications du téléphone), local et en lecture seule.
 * Contrat : docs/publication-centre.md.
 *
 * - Étal publie sa ligne : content://fr.vintedassistant.mobile.resume/ligne, réservée à Centre (paquet et certificat
 *   vérifiés).
 * - Étal prévient Centre quand sa ligne change : diffusion explicite [CENTRE_ACTION] adressée au seul paquet Centre.
 */
object CentreExchange {
    const val AUTHORITY = "fr.vintedassistant.mobile.resume"
    const val CENTRE_PACKAGE = "fr.centre.app"
    const val CENTRE_ACTION = "fr.centre.app.action.REFRESH"
    /** Empreinte SHA-256 du certificat de signature de Centre (communiquée le 18 déc. 2026) : paquet et certificat vérifiés. */
    const val CENTRE_CERT_SHA256 = "C67076FD165E1AE765CA0247A96CB2677C80CC564584C7105E153B48F1CADF49"

    private const val PREFS = "centre_publication"

    fun trusted(ctx: Context, pkg: String?): Boolean {
        if (pkg != CENTRE_PACKAGE) return false
        if (CENTRE_CERT_SHA256.isBlank()) return false
        if (Build.VERSION.SDK_INT < 28) return false
        val digest = CENTRE_CERT_SHA256.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        return runCatching { ctx.packageManager.hasSigningCertificate(pkg, digest, PackageManager.CERT_INPUT_SHA256) }.getOrDefault(false)
    }

    /**
     * Document publié : ligne Étal, bénéfice du mois après charges (mêmes paramètres que l'accueil et Ventes), date des
     * données et détails. Ventes, chiffre d'affaires ou bénéfice incohérents entre écrans : aucun montant de détail.
     */
    suspend fun document(ctx: Context): String {
        val c = (ctx.applicationContext as VintedBoostApp).container
        val line = EtalLine.etal(SalesWidget.summary(ctx))
        val zone = ZoneId.systemDefault()
        val month = YearMonth.now(zone)
        val sales = c.articleRepository.sales.first().filter {
            it.dateKnown && YearMonth.from(Instant.ofEpochMilli(it.soldAt).atZone(zone)) == month
        }
        val params = c.settingsStore.current().netMargin
        val figures = runCatching { fr.vintedassistant.mobile.ui.screens.loadFigures(ctx) }.getOrNull()
        val sound = figures?.blocking?.isEmpty() == true
        val profit = if (sound) EtalLine.netProfit(NetMargin.ofPeriod(sales, params)) else null
        val now = System.currentTimeMillis()
        val all = c.articleRepository.sales.first()
        // Même règle que Ventes et l'accueil ; contrôle impossible : null, le champ n'est pas publié.
        val estimated = runCatching { MarginFacts.gaps(sales, all).isNotEmpty() }.getOrNull()
        val articles = c.articleRepository.articles.first()
        val listings = c.articleRepository.platformListings.first()
        val stock = StockLedger.build(c.purchaseRepository.orders.first(), articles)
        val details = EtalLine.details(
            month = sales.takeIf { sound }, params = params,
            models = ModelStock.build(stock, listings, all, now).count { it.reserve + it.listed + it.held + it.sold > 0 },
            pieces = StockBoard.build(stock, all).inHand,
            listings = PlatformTally.of(articles, listings).sumOf { it.listings },
            toShip = all.filter { it.shippingStatus == ShippingStatus.TO_SHIP }, now = now,
        )
        val dataAt = Freshness.last(ctx, runCatching { c.ebay.vault.lastOrderSync }.getOrDefault(0L))
            ?.let { Instant.ofEpochMilli(it).atZone(zone).toOffsetDateTime().withNano(0).toString() }
        return EtalLine.document(line, profit, OffsetDateTime.now().withNano(0).toString(), dataAt, details, estimated).toString()
    }

    /** Prévient Centre que la ligne d'Étal a changé ; sans Centre installé, la diffusion se perd sans erreur. */
    fun notifyCentre(ctx: Context) {
        runCatching { ctx.sendBroadcast(Intent(CENTRE_ACTION).setPackage(CENTRE_PACKAGE)) }
    }

    /** Dernière lecture par Centre (« HH:mm »), ou dernier refus, pour Réglages › Diagnostic. */
    fun lastRead(ctx: Context): String = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("lecture", "").orEmpty()

    internal fun note(ctx: Context, text: String) {
        val time = java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale.FRANCE).format(java.util.Date())
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("lecture", "$time · $text").apply()
    }
}

/** Ligne d'Étal pour Centre, lecture seule. */
class CentreProvider : ContentProvider() {
    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
        val ctx = context ?: return null
        if (!CentreExchange.trusted(ctx, callingPackage)) {
            CentreExchange.note(ctx, "refusée à ${callingPackage ?: "appelant inconnu"}")
            throw SecurityException("Réservé à Centre")
        }
        if (uri.lastPathSegment != "ligne") return null
        val json = runBlocking { CentreExchange.document(ctx) }
        CentreExchange.note(ctx, "lue par Centre")
        return MatrixCursor(arrayOf("json")).apply { addRow(arrayOf(json)) }
    }

    override fun getType(uri: Uri) = "application/json"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException("Lecture seule")
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException("Lecture seule")
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException("Lecture seule")
}

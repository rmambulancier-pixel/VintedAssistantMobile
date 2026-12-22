package fr.vintedassistant.mobile.notifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import fr.vintedassistant.mobile.MainActivity
import fr.vintedassistant.mobile.R
import fr.vintedassistant.mobile.VintedBoostApp
import fr.vintedassistant.mobile.data.ebay.EbayAutopilotPrefs
import fr.vintedassistant.mobile.domain.DAY_MS
import fr.vintedassistant.mobile.domain.Money
import fr.vintedassistant.mobile.domain.QuickPicks
import fr.vintedassistant.mobile.domain.Restock
import fr.vintedassistant.mobile.domain.SalePlatform
import fr.vintedassistant.mobile.domain.StaleListings
import fr.vintedassistant.mobile.reminders.RepublishReminder
import kotlinx.coroutines.flow.first

/**
 * Notifications à actions rapides : annonces qui stagnent (baisse eBay en un appui, « Plus tard », ouvrir
 * Leboncoin) et réassort (ajouter à « À acheter plus tard », voir chez le fournisseur, « Plus tard »).
 * Les boutons passent par [QuickActionReceiver], qui confie le travail à [QuickActionWorker].
 */
object QuickActions {
    const val EBAY_DROP = "ebay_drop"
    const val SNOOZE_STALE = "snooze_stale"
    const val RESTOCK_KEEP = "restock_keep"
    const val SNOOZE_RESTOCK = "snooze_restock"

    const val STALE_ID = 7200
    const val RESTOCK_ID = 7300
    private const val CHANNEL = "actions"
    private const val PREFS = "quick_actions"

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun channel(c: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            c.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
                NotificationChannel(CHANNEL, "Annonces et réassort", NotificationManager.IMPORTANCE_DEFAULT),
            )
        }
    }

    private fun open(c: Context, code: Int) = PendingIntent.getActivity(
        c, code, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun action(c: Context, code: Int, intent: Intent) = PendingIntent.getBroadcast(
        c, code, intent.setClass(c, QuickActionReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun post(c: Context, id: Int, builder: NotificationCompat.Builder) {
        if (!RepublishReminder.canNotify(c)) return
        channel(c)
        try { NotificationManagerCompat.from(c).notify(id, builder.build()) } catch (e: SecurityException) { /* permission retirée */ }
    }

    fun base(c: Context, title: String, text: String, code: Int): NotificationCompat.Builder =
        NotificationCompat.Builder(c, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(title)
            .setContentText(text.lineSequence().first())
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open(c, code))
            .setAutoCancel(true)

    /** Annonces qui stagnent : signalées si la liste est nouvelle ou n'a pas été signalée depuis 3 jours. Renvoie vrai si postée. */
    fun stale(c: Context, items: List<StaleListings.Item>, now: Long = System.currentTimeMillis()): Boolean {
        val sig = QuickPicks.signature(items)
        val p = prefs(c)
        if (!QuickPicks.shouldNotify(sig, p.getString("stale_sig", null), p.getLong("stale_at", 0L), now)) return false
        val ebay = items.filter { SalePlatform.of(it.listing.platform) == SalePlatform.EBAY }
        val others = items - ebay.toSet()
        val text = items.take(5).joinToString("\n") { QuickPicks.line(it) } + (if (items.size > 5) "\n… et ${items.size - 5} autre(s)." else "")
        val b = base(c, "${items.size} annonce(s) sans vente depuis longtemps", text, STALE_ID)
        if (ebay.isNotEmpty()) b.addAction(0, "Valider la baisse eBay (${ebay.size})", action(c, STALE_ID + 1, Intent(EBAY_DROP)
            .putExtra("ids", ebay.map { it.article.id }.toLongArray())
            .putExtra("prices", ebay.map { it.suggestedCents ?: it.priceCents }.toLongArray())))
        if (others.any { SalePlatform.of(it.listing.platform) == SalePlatform.LEBONCOIN }) {
            c.packageManager.getLaunchIntentForPackage("fr.leboncoin")?.let { launch ->
                b.addAction(0, "Ouvrir Leboncoin", PendingIntent.getActivity(c, STALE_ID + 2, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            }
        }
        b.addAction(0, "Plus tard", action(c, STALE_ID + 3, Intent(SNOOZE_STALE)
            .putExtra("keys", items.map { StaleListings.markKey(it.listing) }.toTypedArray())
            .putExtra("thresholds", items.map { StaleListings.thresholdDays(SalePlatform.of(it.listing.platform)) }.toIntArray())))
        post(c, STALE_ID, b)
        p.edit().putString("stale_sig", sig).putLong("stale_at", now).apply()
        return true
    }

    fun restockSnoozedUntil(c: Context, key: String): Long = prefs(c).getLong("restock_snooze:$key", 0L)
    fun restockNotifiedAt(c: Context, key: String): Long = prefs(c).getLong("restock_at:$key", 0L)
    fun snoozeRestock(c: Context, key: String, until: Long) = prefs(c).edit().putLong("restock_snooze:$key", until).apply()

    /** Réassort : un modèle à la fois, au plus une fois par semaine. Renvoie vrai si postée. */
    fun restock(c: Context, advice: List<Restock.Advice>, now: Long = System.currentTimeMillis()): Boolean {
        val a = QuickPicks.restock(advice, { restockSnoozedUntil(c, it) }, { restockNotifiedAt(c, it) }, now) ?: return false
        val text = "${a.sold} vendus, il en reste ${a.remaining}" + (if (a.inTransit > 0) " (dont ${a.inTransit} en livraison)" else "") +
            ". Marge moyenne ${Money.formatEuros(a.marginCents)}" + (a.averageDays?.let { " ; vendu en ${"%.0f".format(it)} j en moyenne." } ?: ".")
        val b = base(c, "Réassort : ${a.title.take(40)}", text, RESTOCK_ID)
        if (a.productUrl.isNotBlank()) {
            b.addAction(0, "À racheter", action(c, RESTOCK_ID + 1, Intent(RESTOCK_KEEP).putExtra("key", a.key)))
            b.addAction(0, "Fournisseur", PendingIntent.getActivity(c, RESTOCK_ID + 2, Intent(Intent.ACTION_VIEW, Uri.parse(a.productUrl)),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        }
        b.addAction(0, "Plus tard", action(c, RESTOCK_ID + 3, Intent(SNOOZE_RESTOCK).putExtra("key", a.key)))
        post(c, RESTOCK_ID, b)
        prefs(c).edit().putLong("restock_at:${a.key}", now).apply()
        return true
    }

    fun done(c: Context, id: Int, title: String, text: String) = post(c, id, base(c, title, text, id))
}

/** Boutons des notifications : le travail part dans [QuickActionWorker] (réseau requis pour eBay). */
class QuickActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val data = workDataOf(
            "action" to action,
            "ids" to (intent.getLongArrayExtra("ids") ?: LongArray(0)),
            "prices" to (intent.getLongArrayExtra("prices") ?: LongArray(0)),
            "keys" to (intent.getStringArrayExtra("keys") ?: emptyArray()),
            "thresholds" to (intent.getIntArrayExtra("thresholds") ?: IntArray(0)),
            "key" to (intent.getStringExtra("key") ?: ""),
        )
        val request = OneTimeWorkRequestBuilder<QuickActionWorker>().setInputData(data).apply {
            if (action == QuickActions.EBAY_DROP) setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        }.build()
        WorkManager.getInstance(context).enqueue(request)
        if (action == QuickActions.SNOOZE_STALE || action == QuickActions.EBAY_DROP) NotificationManagerCompat.from(context).cancel(QuickActions.STALE_ID)
        if (action == QuickActions.SNOOZE_RESTOCK || action == QuickActions.RESTOCK_KEEP) NotificationManagerCompat.from(context).cancel(QuickActions.RESTOCK_ID)
    }
}

class QuickActionWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext
        val container = (c as VintedBoostApp).container
        val now = System.currentTimeMillis()
        when (inputData.getString("action")) {
            QuickActions.EBAY_DROP -> {
                val ids = inputData.getLongArray("ids") ?: LongArray(0)
                val prices = inputData.getLongArray("prices") ?: LongArray(0)
                val done = mutableListOf<String>()
                val failed = mutableListOf<String>()
                val rows = container.articleRepository.platformListings.first()
                val articles = container.articleRepository.articles.first().associateBy { it.id }
                ids.forEachIndexed { i, id ->
                    val price = prices.getOrNull(i) ?: return@forEachIndexed
                    val title = articles[id]?.title?.take(32).orEmpty()
                    try {
                        container.ebay.changePrice(id, price)
                        rows.firstOrNull { it.articleId == id && it.live && SalePlatform.of(it.platform) == SalePlatform.EBAY }
                            ?.let { EbayAutopilotPrefs.markDrop(c, it, now) }
                        done += "$title : ${Money.formatEuros(price)}"
                    } catch (e: Exception) {
                        failed += "$title : ${e.message?.take(80)}"
                    }
                }
                QuickActions.done(c, QuickActions.STALE_ID, "Prix eBay baissés (${done.size})",
                    (done + failed.map { "Échec, $it" }).joinToString("\n").ifBlank { "Rien n'a été changé." })
            }
            QuickActions.SNOOZE_STALE -> {
                val keys = inputData.getStringArray("keys") ?: emptyArray()
                val thresholds = inputData.getIntArray("thresholds") ?: IntArray(0)
                val marks = c.getSharedPreferences("stale_listings", Context.MODE_PRIVATE).edit()
                keys.forEachIndexed { i, k -> marks.putLong(k, now - ((thresholds.getOrNull(i) ?: 21) - 7) * DAY_MS) }
                marks.apply()
            }
            QuickActions.SNOOZE_RESTOCK -> QuickActions.snoozeRestock(c, inputData.getString("key").orEmpty(), now + 14 * DAY_MS)
            QuickActions.RESTOCK_KEEP -> {
                val key = inputData.getString("key").orEmpty()
                val stock = fr.vintedassistant.mobile.domain.StockLedger.build(container.purchaseRepository.orders.first(), container.articleRepository.articles.first())
                val a = Restock.advise(stock, container.articleRepository.sales.first()).firstOrNull { it.key == key } ?: return Result.success()
                val added = container.wishes.keep(fr.vintedassistant.mobile.data.local.WishEntity(
                    title = a.title, url = a.productUrl, imageUrl = a.supplierImageUrl,
                    priceCents = a.lastUnitCents, costCents = a.lastUnitCents, saleCents = a.averagePriceCents,
                    multiple = a.multiple.takeIf { it > 0 }, basis = "Réassort : ${a.sold} vendus", savedAt = now,
                ))
                QuickActions.snoozeRestock(c, key, now + 30 * DAY_MS)
                QuickActions.done(c, QuickActions.RESTOCK_ID, "Réassort", if (added) "« ${a.title.take(40)} » ajouté à « À acheter plus tard »." else "Déjà dans « À acheter plus tard ».")
            }
        }
        return Result.success()
    }
}

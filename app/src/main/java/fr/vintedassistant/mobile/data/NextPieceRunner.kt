package fr.vintedassistant.mobile.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import fr.vintedassistant.mobile.MainActivity
import fr.vintedassistant.mobile.VintedBoostApp
import fr.vintedassistant.mobile.domain.Sale
import fr.vintedassistant.mobile.notifications.NetMarginNotifier
import fr.vintedassistant.mobile.reminders.RepublishReminder
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Exemplaire suivant après chaque vente nouvelle (1.76.4) : fiche copiée de la pièce vendue sur la plus ancienne pièce
 * en réserve, pièce ajoutée à l'annonce eBay du bijou si elle est encore en ligne, notification « à publier » pour
 * Vinted, Opla, Leboncoin et Depop. Seules les ventes enregistrées après l'installation de la 1.76.4 sont traitées :
 * au premier lancement, le dernier numéro de vente est noté sans rien créer.
 */
object NextPieceRunner {
    private const val PREFS = "exemplaire_suivant"
    private const val K_LAST = "derniere_vente"
    private const val K_LOG = "derniere_relance"
    private const val CHANNEL_ID = "exemplaire_suivant"
    private val lock = Mutex()

    /** Ventes à traiter : nouvelles depuis [lastSeen], comptées (pas annulées). Pur, testé. */
    fun fresh(sales: List<Sale>, lastSeen: Long): List<Sale> =
        sales.filter { it.id > lastSeen && it.counted && it.articleId != null }.sortedBy { it.id }

    fun lastLog(ctx: Context): String = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(K_LOG, "").orEmpty()

    suspend fun onSales(ctx: Context, sales: List<Sale>) = lock.withLock {
        val app = ctx.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val max = sales.maxOfOrNull { it.id } ?: return@withLock
        if (!prefs.contains(K_LAST)) { prefs.edit().putLong(K_LAST, max).apply(); return@withLock }
        val todo = fresh(sales, prefs.getLong(K_LAST, max))
        if (todo.isEmpty()) return@withLock
        prefs.edit().putLong(K_LAST, max).apply()
        val c = (app as VintedBoostApp).container
        todo.forEach { sale ->
            runCatching { handle(app, c, sale) }.onFailure { e ->
                ErrorStore.record(app, fr.vintedassistant.mobile.domain.ErrorLog.Source.ACTION, "Exemplaire suivant", e, "NextPieceRunner")
            }
        }
    }

    private suspend fun handle(app: Context, c: fr.vintedassistant.mobile.AppContainer, sale: Sale) {
        val prepared = c.prepareNextListing(sale) ?: return
        prepared.lotError?.let { ErrorStore.record(app, fr.vintedassistant.mobile.domain.ErrorLog.Source.ACTION, "Lot de photos", it, "PrepareNextListing") }
        val plan = prepared.plan
        val sold = plan.sold
        val newId = prepared.articleId
        val ebayDone = plan.ebaySku?.let { sku ->
            runCatching { c.articleRepository.getArticle(newId)?.let { c.ebay.addPieces(sku, listOf(it)) } }.isSuccess
        } ?: false
        val name = sold.title.take(40)
        val parts = listOfNotNull(
            plan.prepare.takeIf { it.isNotEmpty() }?.let { "à publier sur ${it.joinToString(", ")}" },
            if (plan.ebaySku != null) (if (ebayDone) "ajouté à l'annonce eBay" else "eBay non modifié, à refaire depuis « Tout sur eBay »") else null,
        )
        val origin = plan.lot?.let { "Fiche n° $newId copiée de la pièce vendue, pièce de la commande du " +
            java.text.SimpleDateFormat("d MMM", java.util.Locale.FRANCE).format(java.util.Date(it.orderedAt)) }
            ?: if (plan.reuse?.status == fr.vintedassistant.mobile.domain.ArticleStatus.DRAFT) "Fiche n° $newId, en attente en brouillon" else "Fiche n° $newId, déjà sur eBay"
        val library = listOfNotNull(
            prepared.template?.let { "texte n° ${it.position + 1}" },
            prepared.lot?.let { "photos du lot ${it.position + 1}" },
        ).joinToString(" et ")
        val text = "$origin : " + parts.joinToString(" ; ") + "." + if (library.isEmpty()) "" else " Repris : $library."
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(K_LOG, "« $name » : $text").apply()
        notify(app, newId, "Exemplaire suivant prêt : $name", text)
    }

    private fun notify(ctx: Context, articleId: Long, title: String, text: String) {
        if (!RepublishReminder.canNotify(ctx)) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ctx.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Exemplaire suivant", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Après une vente : fiche de l'exemplaire suivant prête, à publier."
                },
            )
        }
        val id = 7400 + (articleId % 500).toInt()
        val intent = Intent(ctx, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(NetMarginNotifier.EXTRA_OPEN_ARTICLE, articleId)
        val pending = PendingIntent.getActivity(ctx, id, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(fr.vintedassistant.mobile.R.drawable.ic_launcher_monochrome)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        try { NotificationManagerCompat.from(ctx).notify(id, n) } catch (e: SecurityException) { }
    }
}

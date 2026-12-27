package fr.vintedassistant.mobile.notifications

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import fr.vintedassistant.mobile.VintedBoostApp
import fr.vintedassistant.mobile.domain.VINTED_PACKAGE
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first

/**
 * Lit les notifications que Vinted et Leboncoin affichent déjà sur ce téléphone
 * (ventes, offres, messages, favoris). Toutes les autres applications sont ignorées.
 * Rien n'est envoyé nulle part, rien n'est fait dans Vinted : l'information reste locale.
 */
class VintedNotificationListener : NotificationListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null || sbn.packageName !in fr.vintedassistant.mobile.domain.SellerApps.packages) return
        val platform = fr.vintedassistant.mobile.domain.SellerApps.platformOf(sbn.packageName) ?: return
        val notification = sbn.notification ?: return
        // Les résumés de groupe répètent les notifications individuelles.
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val extras = notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))
            ?.toString().orEmpty()
        if (title.isBlank() && text.isBlank()) return
        remember(sbn, platform, title, text)
        val key = "${sbn.key}|${sbn.postTime}"
        val container = (applicationContext as VintedBoostApp).container
        val repository = container.articleRepository
        scope.launch {
            try {
                if (!fr.vintedassistant.mobile.domain.SellerApps.keep(sbn.packageName, title, text, repository.articles.first())) return@launch
                val handled = repository.processNotification(key, sbn.postTime, title, text, platform)
                // eBay : une vente annoncée déclenche la lecture des commandes (prix exact, fiche sortie du stock).
                if (platform == "eBay") fr.vintedassistant.mobile.data.ebay.EbaySyncWorker.now(applicationContext)
                handled.sale?.let { sale ->
                    val insight = runCatching {
                        val articles = repository.articles.first()
                        val stock = fr.vintedassistant.mobile.domain.StockLedger.build(container.purchaseRepository.orders.first(), articles)
                        fr.vintedassistant.mobile.domain.SaleInsight.of(sale.articleId, stock, repository.sales.first())
                    }.getOrNull()
                    // Encore en ligne ailleurs : rappel de retirer ces annonces (une pièce, un seul acheteur).
                    val elsewhere = runCatching {
                        fr.vintedassistant.mobile.domain.MultiListing.toRemove(repository.platformListings.first(), sale.articleId, platform).map { it.platform }
                    }.getOrDefault(emptyList())
                    val reminder = fr.vintedassistant.mobile.domain.PlatformTally.reminder(elsewhere)
                    // Modèle : exemplaires restants en réserve, annonce à remettre en ligne sur la plateforme de la vente.
                    val relist = runCatching {
                        val articles = repository.articles.first()
                        val stock = fr.vintedassistant.mobile.domain.StockLedger.build(container.purchaseRepository.orders.first(), articles)
                        fr.vintedassistant.mobile.domain.ModelStock.afterSale(
                            stock, repository.platformListings.first(), repository.sales.first(), sale.articleId, platform, System.currentTimeMillis(),
                        )
                    }.getOrNull()
                    SaleNotifier.notify(applicationContext, sale, listOfNotNull(insight, reminder, relist).joinToString(" ").ifBlank { null })
                }
                if (fr.vintedassistant.mobile.domain.VintedNotificationClassifier.classify(title, text) == fr.vintedassistant.mobile.domain.VintedEventKind.FAVORITE &&
                    container.favoriteOffers.ingest() > 0
                ) fr.vintedassistant.mobile.reminders.OfferReminder.schedule(applicationContext)
                handled.reply?.let { ReplyNotifier.notify(applicationContext, it, platform) }
            } catch (e: Exception) {
                // Une notification perdue n'est pas grave ; on ne fait jamais planter le service.
            }
        }
    }

    /** Étal vient de redémarrer : les favoris encore affichés gardent leur destination. */
    override fun onListenerConnected() {
        runCatching {
            activeNotifications.orEmpty().forEach { sbn ->
                val platform = fr.vintedassistant.mobile.domain.SellerApps.platformOf(sbn.packageName) ?: return@forEach
                val extras = sbn.notification?.takeIf { it.flags and Notification.FLAG_GROUP_SUMMARY == 0 }?.extras ?: return@forEach
                remember(
                    sbn, platform, extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty(),
                    (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty(),
                )
            }
        }
    }

    private fun remember(sbn: StatusBarNotification, platform: String, title: String, text: String) {
        if (platform == "Vinted" && fr.vintedassistant.mobile.domain.VintedNotificationClassifier.classify(title, text) == fr.vintedassistant.mobile.domain.VintedEventKind.FAVORITE)
            NoticeLinks.remember(sbn.key, platform, sbn.postTime, sbn.notification?.contentIntent)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        fun isEnabled(context: Context): Boolean =
            NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

        /** Écran système où l'utilisateur autorise l'accès aux notifications. */
        fun settingsIntent(context: Context): Intent {
            val component = ComponentName(context, VintedNotificationListener::class.java)
            return Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component.flattenToString())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        fun fallbackSettingsIntent(): Intent =
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        /** Écran « Infos sur l'appli », pour « Autoriser les paramètres restreints » (APK installé hors Play Store). */
        fun appInfoIntent(context: Context): Intent =
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

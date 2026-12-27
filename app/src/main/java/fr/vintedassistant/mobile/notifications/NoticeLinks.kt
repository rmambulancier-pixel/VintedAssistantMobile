package fr.vintedassistant.mobile.notifications

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.os.Build

/**
 * Destination des notifications de favori de Vinted, pour rouvrir la conversation avec le membre comme si l'on touchait
 * la notification. En mémoire seulement : Android n'en permet pas la sauvegarde, elle se perd quand Étal est arrêté.
 */
object NoticeLinks {
    private const val MAX = 100

    private data class Link(val source: String, val intent: PendingIntent?)

    private val links = LinkedHashMap<String, Link>()

    private fun key(platform: String, postedAt: Long) = "$platform|$postedAt"

    /** Deux notifications distinctes au même instant : aucune n'est gardée, pour ne pas ouvrir la mauvaise personne. */
    @Synchronized
    fun remember(source: String, platform: String, postedAt: Long, intent: PendingIntent?) {
        if (intent == null) return
        val k = key(platform, postedAt)
        val known = links.remove(k)
        links[k] = Link(source, intent.takeIf { known == null || (known.source == source && known.intent != null) })
        while (links.size > MAX) links.remove(links.keys.first())
    }

    @Synchronized
    private fun find(platform: String, postedAt: Long): PendingIntent? = links[key(platform, postedAt)]?.intent

    fun has(platform: String, postedAt: Long): Boolean = find(platform, postedAt) != null

    /** Ouvre la destination ; faux si elle est perdue ou périmée, l'appelant ouvre alors l'annonce. */
    fun open(context: Context, platform: String, postedAt: Long): Boolean {
        val intent = find(platform, postedAt) ?: return false
        return try {
            // Android 14 et suivants : l'application visible doit autoriser l'ouverture demandée par une autre.
            val options = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE
                else ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
            ).toBundle() else null
            intent.send(context, 0, null, null, null, null, options)
            true
        } catch (e: PendingIntent.CanceledException) {
            forget(platform, postedAt)
            false
        }
    }

    @Synchronized
    private fun forget(platform: String, postedAt: Long) { links.remove(key(platform, postedAt)) }

    @Synchronized
    fun clear() = links.clear()
}

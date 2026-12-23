package fr.vintedassistant.mobile.data

import android.content.Context
import androidx.room.InvalidationTracker
import fr.vintedassistant.mobile.data.local.VintedBoostDatabase

/**
 * Date du dernier traitement réussi des ventes et des commandes (champ « donneesDu » de la ligne pour Centre) : une
 * écriture validée en base (vente saisie ou lue dans une notification, commande importée), ou une lecture complète des
 * commandes eBay, même sans nouveauté. Une tentative en échec ne compte pas.
 */
object Freshness {
    private const val PREFS = "fraicheur"
    private const val K_AT = "ventes_commandes"
    private const val K_RESTORED = "restauration"
    val TABLES = arrayOf("sales", "purchase_orders", "purchase_items")

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun mark(ctx: Context, at: Long = System.currentTimeMillis()) = prefs(ctx).edit().putLong(K_AT, at).apply()

    /** Sauvegarde restaurée : ce qui a été traité avant ne décrit plus la base, la date redevient inconnue. */
    fun restored(ctx: Context, at: Long = System.currentTimeMillis()) {
        prefs(ctx).edit().remove(K_AT).putLong(K_RESTORED, at).commit()
    }

    /** Null : inconnue. [ebayAt] : dernière lecture complète des commandes eBay, 0 si jamais. */
    fun last(ctx: Context, ebayAt: Long): Long? {
        val p = prefs(ctx)
        return maxOf(p.getLong(K_AT, 0), ebayAt).takeIf { it > p.getLong(K_RESTORED, 0) }
    }

    /** Suit les écritures en base ; à appeler hors du fil principal. */
    fun watch(ctx: Context, db: VintedBoostDatabase) = db.invalidationTracker.addObserver(object : InvalidationTracker.Observer(TABLES) {
        override fun onInvalidated(tables: Set<String>) = mark(ctx)
    })
}

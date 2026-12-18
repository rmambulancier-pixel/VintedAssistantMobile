package fr.vintedassistant.mobile.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build

/**
 * Fraîcheur du centre de commandement. Étal relit les lignes publiées par MesHeures, MoneyPilot et Coffre :
 * 1. dès qu'une de ces applications le prévient (diffusion [ACTION] adressée au paquet d'Étal) ;
 * 2. à chaque déverrouillage et allumage de l'écran, tant qu'Étal tourne (c'est le cas avec la lecture des
 *    notifications activée) ;
 * 3. sinon toutes les 30 minutes au plus (rythme d'Android pour les widgets).
 * Constaté le 18 déc. : sans 1 et 2, le widget affichait encore « En service » une demi-heure après la fin de service.
 * Relire ne modifie rien : n'importe quelle application peut le demander sans risque.
 */
object CentreRefresh {
    const val ACTION = "fr.vintedassistant.mobile.action.CENTRE_REFRESH"
    private const val MIN_GAP_MS = 5_000L
    @Volatile private var last = 0L

    fun now(context: Context) {
        val t = System.currentTimeMillis()
        if (t - last < MIN_GAP_MS) return
        last = t
        CommandCenterWidget.refresh(context)
        EtalCompactWidget.refresh(context)
    }

    /** Déverrouillage et écran allumé : enregistré dans l'application (Android refuse ces diffusions dans le manifeste). */
    fun watchScreen(context: Context) {
        val filter = IntentFilter().apply { addAction(Intent.ACTION_USER_PRESENT); addAction(Intent.ACTION_SCREEN_ON) }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) = now(c.applicationContext)
        }
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else @Suppress("UnspecifiedRegisterReceiverFlag") context.registerReceiver(receiver, filter)
    }
}

/** Reçoit [CentreRefresh.ACTION] des applications sources : leur ligne a changé, Étal la relit. */
class CentreRefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == CentreRefresh.ACTION) CentreRefresh.now(context.applicationContext)
    }
}

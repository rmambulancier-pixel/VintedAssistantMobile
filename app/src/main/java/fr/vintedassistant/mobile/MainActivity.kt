package fr.vintedassistant.mobile

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import fr.vintedassistant.mobile.domain.VintedLinks
import fr.vintedassistant.mobile.reminders.RepublishReminder
import fr.vintedassistant.mobile.ui.AppRoot
import fr.vintedassistant.mobile.ui.Tab

class MainActivity : ComponentActivity() {
    private var initialTab by mutableStateOf(Tab.HOME)
    private var sharedLink by mutableStateOf<String?>(null)
    /** Incrémenté à chaque demande d'ouverture d'onglet (notification reçue application ouverte). */
    private var tabRequest by mutableIntStateOf(0)
    private var shortcut by mutableStateOf<String?>(null)
    /** Fiche à ouvrir (alerte de bénéfice net touchée), -1 : aucune. */
    private var openArticle by mutableStateOf(-1L)
    private var salesFilterName by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) applyIntent(intent)
        setContent {
            val prefs by (application as VintedBoostApp).container.settingsStore.settings.collectAsStateWithLifecycle()
            fr.vintedassistant.mobile.ui.VintedTheme(themeMode = prefs.themeMode, dynamicColor = prefs.dynamicColor) {
                AppRoot(initialTab = initialTab, tabRequest = tabRequest, sharedLink = sharedLink, onSharedLinkHandled = { sharedLink = null }, shortcut = shortcut, openArticle = openArticle, salesFilterName = salesFilterName)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        applyIntent(intent)
    }

    private fun applyIntent(intent: Intent?) {
        if (intent == null) return
        // La notification de rappel ouvre directement l'onglet Republier.
        if (intent.getStringExtra(RepublishReminder.EXTRA_OPEN_TAB) == RepublishReminder.TAB_REPUBLISH) {
            initialTab = Tab.REPUBLISH
            tabRequest++
        }
        // Vente enregistrée depuis une notification Vinted : onglet Ventes.
        if (intent.getStringExtra(RepublishReminder.EXTRA_OPEN_TAB) == RepublishReminder.TAB_SALES) {
            initialTab = Tab.SALES
            tabRequest++
        }
        // Alerte de bénéfice net sur une fiche : la fiche s'ouvre (par-dessus l'onglet Ventes).
        salesFilterName = intent.getStringExtra(fr.vintedassistant.mobile.notifications.FundsNotifier.EXTRA_SALES_FILTER)
        openArticle = intent.getLongExtra(fr.vintedassistant.mobile.notifications.NetMarginNotifier.EXTRA_OPEN_ARTICLE, -1L)
        // Raccourcis de l'icône d'Étal (appui long sur l'icône).
        intent.getStringExtra(fr.vintedassistant.mobile.ui.EXTRA_SHORTCUT)?.let { key ->
            shortcut = key
            initialTab = if (key == fr.vintedassistant.mobile.ui.SHORTCUT_SALES) Tab.SALES else Tab.HOME
            tabRequest++
        }
        // « Partager » depuis l'application Vinted : on propose d'associer le lien à un article.
        if (intent.action == Intent.ACTION_SEND && intent.type?.startsWith("text/") == true) {
            sharedLink = intent.getStringExtra(Intent.EXTRA_TEXT)?.let { fr.vintedassistant.mobile.domain.PlatformLinks.extract(it)?.second }
        }
    }
}

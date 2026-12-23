package fr.vintedassistant.mobile.ui.screens

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import fr.vintedassistant.mobile.domain.Figures
import fr.vintedassistant.mobile.domain.MarginAudit
import fr.vintedassistant.mobile.ui.container
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** Chiffres d'Étal recalculés d'un seul bloc, avec leur contrôle : sert à l'accueil et aux exports. */
suspend fun loadFigures(context: Context): Figures.State = withContext(Dispatchers.Default) {
    val c = context.container()
    Figures.compute(
        c.articleRepository.articles.first(), c.articleRepository.sales.first(), c.articleRepository.platformListings.first(),
        c.purchaseRepository.orders.first(), c.supplies.items.first(), c.settingsStore.current().netMargin, System.currentTimeMillis(),
        c.ebay.vault.let { MarginAudit.EbayRules(it.freeShippingCents, it.bestOffer, it.bestOfferPct) },
    )
}

/** Null tant que le contrôle n'a pas rendu son résultat, ou s'il a échoué. */
@Composable
fun rememberFigures(enabled: Boolean, vararg keys: Any?): Figures.State? {
    val context = LocalContext.current
    return produceState<Figures.State?>(null, enabled, *keys) {
        if (!enabled) return@produceState
        delay(600) // plusieurs écritures de suite : un seul contrôle, sur l'état final.
        value = runCatching { loadFigures(context) }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }.getOrNull()
    }.value
}

@Composable
fun FiguresCard(list: List<Figures.Mismatch>) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Chiffres à vérifier", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onErrorContainer)
            Text(Figures.text(list), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
        }
    }
}

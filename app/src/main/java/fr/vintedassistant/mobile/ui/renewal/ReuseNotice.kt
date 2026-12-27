package fr.vintedassistant.mobile.ui.renewal

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.vintedassistant.mobile.domain.LotReuse
import fr.vintedassistant.mobile.domain.StockLedger
import fr.vintedassistant.mobile.ui.container
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Signale des photos déjà vues sur une fiche récente du même bijou. Information seulement : rien n'est bloqué. */
@Composable
fun ReuseNotice(photos: List<String>, refKey: String, except: Long?) {
    val c = LocalContext.current.container()
    val articles by c.articleRepository.articles.collectAsStateWithLifecycle(emptyList())
    val orders by c.purchaseRepository.orders.collectAsStateWithLifecycle(emptyList())
    val listings by c.articleRepository.platformListings.collectAsStateWithLifecycle(emptyList())
    val text by produceState<String?>(null, photos, refKey, except, articles, orders, listings) {
        value = withContext(Dispatchers.Default) {
            val now = System.currentTimeMillis()
            val uses = LotReuse.recent(refKey, except, articles, StockLedger.build(orders, articles), listings, now)
            if (uses.isEmpty()) null
            else LotReuse.check(photos, uses, c.listingLibrary.prints(photos + uses.flatMap { it.photos }))?.let { LotReuse.text(it, now) }
        }
    }
    text?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
}

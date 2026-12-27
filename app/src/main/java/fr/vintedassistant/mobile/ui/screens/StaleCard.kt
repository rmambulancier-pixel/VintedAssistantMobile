package fr.vintedassistant.mobile.ui.screens

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import fr.vintedassistant.mobile.domain.DAY_MS
import fr.vintedassistant.mobile.domain.Money
import fr.vintedassistant.mobile.domain.SalePlatform
import fr.vintedassistant.mobile.domain.StaleListings
import fr.vintedassistant.mobile.ui.PlatformBadge
import fr.vintedassistant.mobile.ui.container
import kotlinx.coroutines.launch

/** « Plus tard » : l'annonce sort de la liste pendant une semaine (date gardée sur ce téléphone). */
fun snoozes(context: Context): android.content.SharedPreferences = context.getSharedPreferences("stale_listings", Context.MODE_PRIVATE)

/**
 * Accueil : annonces Leboncoin et eBay en ligne depuis longtemps sans vendre, avec une baisse de prix proposée.
 * Prix noté (Leboncoin) ou appliqué par l'API (eBay) ; « Plus tard » repousse d'une semaine.
 */
@Composable
fun StaleListingsCard(onOpenArticle: (Long) -> Unit, framed: Boolean = true) {
    val context = LocalContext.current
    val repo = remember { context.container().articleRepository }
    val articles by repo.articles.collectAsStateWithLifecycle(initialValue = emptyList())
    val listings by repo.platformListings.collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()
    var tick by remember { mutableStateOf(0) }
    var info by remember { mutableStateOf<String?>(null) }
    val prefs = remember { snoozes(context) }
    @Suppress("UNUSED_EXPRESSION") tick
    val now = System.currentTimeMillis()
    val freeShip = remember { context.container().ebay.vault.freeShippingCents }
    val items = StaleListings.find(articles, listings, now, extraCost = { if (it == SalePlatform.EBAY) freeShip else 0L }) { l ->
        maxOf(l.publishedAt, prefs.getLong(StaleListings.markKey(l), 0))
    }
    if (items.isEmpty()) return
    val body: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {
            Text("Leboncoin et eBay, en ligne depuis longtemps sans vendre. Leviers proposés par les plateformes elles-mêmes : le prix, et la remontée payante de Leboncoin.",
                style = MaterialTheme.typography.bodySmall)
            info?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
            items.take(8).forEach { it ->
                HorizontalDivider()
                val p = SalePlatform.of(it.listing.platform)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PlatformBadge(it.listing.platform)
                    Text(it.article.title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                }
                Text("${it.days} jours en ligne à ${Money.formatEuros(it.priceCents)}" +
                    (it.suggestedCents?.let { s -> " • proposé : ${Money.formatEuros(s)}" } ?: " • déjà au plus bas (plancher ou coût)"),
                    style = MaterialTheme.typography.bodySmall)
                Text(it.hint, style = MaterialTheme.typography.labelSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    it.suggestedCents?.let { s ->
                        OutlinedButton(onClick = {
                            scope.launch {
                                info = runCatching {
                                    if (p == SalePlatform.EBAY) context.container().ebay.changePrice(it.article.id, s)
                                    else repo.setListingPrice(it.article.id, it.listing.platform, s)
                                    prefs.edit().putLong(StaleListings.markKey(it.listing), System.currentTimeMillis()).apply()
                                    tick++
                                    if (p == SalePlatform.EBAY) "Prix eBay passé à ${Money.formatEuros(s)}."
                                    else "Prix noté : ${Money.formatEuros(s)}. Pensez à le changer dans l'appli ${p.label}."
                                }.getOrElse { e -> e.message ?: "Changement impossible." }
                            }
                        }) { Text(if (p == SalePlatform.EBAY) "Passer à ${Money.formatEuros(s)}" else "Noter ${Money.formatEuros(s)}") }
                    }
                    TextButton(onClick = { openSellerApp(context, it.listing.platform) }) { Text("Ouvrir") }
                    TextButton(onClick = { onOpenArticle(it.article.id) }) { Text("Fiche") }
                    TextButton(onClick = {
                        prefs.edit().putLong(StaleListings.markKey(it.listing), System.currentTimeMillis() - (StaleListings.thresholdDays(p) - 7) * DAY_MS).apply()
                        tick++
                    }) { Text("Plus tard") }
                }
            }
    }
    if (!framed) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp), content = body)
        return
    }
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Annonces qui stagnent (${items.size})", style = MaterialTheme.typography.titleSmall)
            body()
        }
    }
}

package fr.vintedassistant.mobile.ui.screens

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import fr.vintedassistant.mobile.domain.EbayBulk
import fr.vintedassistant.mobile.domain.MultiListing
import fr.vintedassistant.mobile.domain.SalePlatform
import fr.vintedassistant.mobile.ui.PlatformBadge
import fr.vintedassistant.mobile.ui.container
import fr.vintedassistant.mobile.ui.editor.openListing
import kotlinx.coroutines.launch

/**
 * Accueil : pièces vendues encore en ligne sur une autre plateforme. Une ligne par annonce : « Ouvrir » l'amène
 * dans l'appli de la plateforme, « C'est retiré » la sort de la liste. Les annonces eBay publiées par Étal se
 * retirent toutes seules (synchronisation) et n'apparaissent pas ici.
 */
@Composable
fun RemovalsCard(onOpenArticle: (Long) -> Unit, framed: Boolean = true) {
    val context = LocalContext.current
    val repo = remember { context.container().articleRepository }
    val ebay = remember { context.container().ebay }
    val articles by repo.articles.collectAsStateWithLifecycle(initialValue = emptyList())
    val rows by repo.platformListings.collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()
    val items = EbayBulk.removals(articles, MultiListing.withVinted(rows, articles), ebayAutomatic = ebay.vault.connected)
    if (items.isEmpty()) {
        if (!framed) Text("Plus rien à retirer : chaque pièce vendue est hors ligne partout.", style = MaterialTheme.typography.bodyMedium)
        return
    }
    val body: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {
            Text("Vendues, mais encore en ligne sur une autre plateforme : à retirer, à mettre en pause (Leboncoin) ou à repasser en brouillon (Opla), pour ne pas vendre deux fois la même pièce.",
                style = MaterialTheme.typography.bodySmall)
            items.take(12).forEach { r ->
                HorizontalDivider()
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PlatformBadge(r.listing.platform)
                    TextButton(onClick = { onOpenArticle(r.article.id) }, modifier = Modifier.weight(1f)) {
                        Text(r.article.title, maxLines = 1, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { openListing(context, SalePlatform.of(r.listing.platform), r.listing.url.ifBlank { r.article.vintedUrl }) },
                        modifier = Modifier.weight(1f),
                    ) { Text("Ouvrir ${SalePlatform.of(r.listing.platform).label}") }
                    OutlinedButton(
                        onClick = { scope.launch { runCatching { repo.removeFrom(r.article.id, r.listing.platform) } } },
                        modifier = Modifier.weight(1f),
                    ) { Text(fr.vintedassistant.mobile.domain.PlatformTally.done(SalePlatform.of(r.listing.platform))) }
                }
            }
            if (items.size > 12) Text("Et ${items.size - 12} autre(s) : ouvre leurs fiches depuis Stock.", style = MaterialTheme.typography.labelSmall)
    }
    if (!framed) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp), content = body)
        return
    }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("À retirer ailleurs (${items.size})", style = MaterialTheme.typography.titleSmall)
            body()
        }
    }
}

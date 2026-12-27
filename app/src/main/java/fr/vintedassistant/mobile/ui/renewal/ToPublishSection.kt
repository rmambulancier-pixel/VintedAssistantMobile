package fr.vintedassistant.mobile.ui.renewal

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.vintedassistant.mobile.domain.AfterSale
import fr.vintedassistant.mobile.domain.ListingRenewal
import fr.vintedassistant.mobile.domain.Money
import fr.vintedassistant.mobile.domain.SalePlatform
import fr.vintedassistant.mobile.ui.PhotoThumb
import fr.vintedassistant.mobile.ui.SectionTitle
import fr.vintedassistant.mobile.ui.container

/**
 * Fiches « À publier », pour la section et pour le compteur de l'écran : fiches préparées après une vente, plus les ventes Vinted récentes d'avant la 1.88.0 dont
 * l'exemplaire suivant attend encore. Vide : rien n'est affiché.
 */
@Composable
fun rememberToPublish(): List<ListingRenewal.Draft> {
    val c = LocalContext.current.container()
    val articles by c.articleRepository.articles.collectAsStateWithLifecycle(emptyList())
    val sales by c.articleRepository.sales.collectAsStateWithLifecycle(emptyList())
    val listings by c.articleRepository.platformListings.collectAsStateWithLifecycle(emptyList())
    val renewals by c.articleRepository.renewals.collectAsStateWithLifecycle(emptyList())
    return remember(articles, sales, listings, renewals) {
        val known = renewals.map { it.articleId }.toSet()
        ListingRenewal.toPublish(articles, renewals, listings) +
            AfterSale.plan(articles, sales, listings, System.currentTimeMillis(), renewals)
                .filter { it.next.id !in known }
                .map { ListingRenewal.Draft(it.next, listOf(SalePlatform.VINTED.label)) }
    }
}

@Composable
fun ToPublishList(drafts: List<ListingRenewal.Draft>, onOpen: (Long) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle("À publier (${drafts.size})")
        drafts.forEach { d ->
            ElevatedCard(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    PhotoThumb(d.article.photos.firstOrNull())
                    Column(Modifier.weight(1f)) {
                        Text(d.article.title, style = MaterialTheme.typography.titleSmall)
                        Text("${Money.formatEuros(d.article.priceCents)} • à publier sur ${d.platforms.joinToString(", ")}" +
                            if (d.article.status == fr.vintedassistant.mobile.domain.ArticleStatus.ONLINE) " • déjà en vente ailleurs" else "", style = MaterialTheme.typography.bodySmall)
                    }
                    Button(onClick = { onOpen(d.article.id) }) { Text("Préparer") }
                }
            }
        }
    }
}

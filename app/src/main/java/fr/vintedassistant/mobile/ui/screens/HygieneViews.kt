package fr.vintedassistant.mobile.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.vintedassistant.mobile.data.AppSettings
import fr.vintedassistant.mobile.domain.DAY_MS
import fr.vintedassistant.mobile.domain.ListingHygiene
import fr.vintedassistant.mobile.domain.Money
import fr.vintedassistant.mobile.domain.SalePlatform
import fr.vintedassistant.mobile.domain.StockLedger
import fr.vintedassistant.mobile.ui.PhotoThumb
import fr.vintedassistant.mobile.ui.SectionTitle
import fr.vintedassistant.mobile.ui.container

private fun open(context: Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/** « Même bijou mis en ligne il y a 4 jours » : deux mises en ligne rapprochées, à l'utilisateur de juger. */
@Composable
fun CloseWarning(close: ListingHygiene.Close, articleId: Long) {
    val days = ((System.currentTimeMillis() - close.at) / DAY_MS).toInt()
    Text(
        "Rotation rapprochée : ${if (close.articleId == articleId) "cette fiche" else "même bijou, fiche n° ${close.articleId},"} mise en ligne " +
            (if (days == 0) "aujourd'hui" else "il y a $days jour(s)") + ". ${close.count} fois en ${ListingHygiene.CLOSE_DAYS} jours.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
    )
}

/** Annonce à modifier dans Vinted sans la recréer : ses vues, ses favoris et son ancienneté restent. */
@Composable
fun UpdateCard(advice: ListingHygiene.Advice, onUpdated: () -> Unit, onOpen: () -> Unit) {
    val context = LocalContext.current
    val a = advice.article
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PhotoThumb(a.photos.firstOrNull())
                Column(Modifier.weight(1f)) {
                    Text(a.title, style = MaterialTheme.typography.titleSmall)
                    Text(Money.formatEuros(a.priceCents), style = MaterialTheme.typography.bodyMedium)
                    advice.reasons.forEach { Text("À améliorer : $it", style = MaterialTheme.typography.bodySmall) }
                }
            }
            advice.close?.let { CloseWarning(it, a.id) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onOpen, modifier = Modifier.weight(1f)) { Text("Fiche") }
                if (a.vintedUrl.isNotBlank()) OutlinedButton(onClick = { open(context, a.vintedUrl) }, modifier = Modifier.weight(1f)) { Text("Annonce") }
            }
            Button(onClick = onUpdated, modifier = Modifier.fillMaxWidth()) { Text("C'est mis à jour sur Vinted") }
        }
    }
}

class CadenceState(
    val week: ListingHygiene.Cadence,
    val month: ListingHygiene.Cadence,
    val repeated: ListingHygiene.Close?,
    /** Mises en ligne sur 30 jours des autres plateformes, d'après la dernière date connue. */
    val others: Map<String, Int>,
    /** Annonces Vinted en ligne dont la pièce vient d'un achat fournisseur. */
    val resale: Int,
)

/** Cadence et compte vendeur, dans Réglages › Diagnostic et dans la carte « Rythme ». */
@Composable
fun CadenceSection(settings: AppSettings, onUpdate: ((AppSettings) -> AppSettings) -> Unit) {
    val c = LocalContext.current.container()
    val articles by c.articleRepository.articles.collectAsStateWithLifecycle(emptyList())
    val orders by c.purchaseRepository.orders.collectAsStateWithLifecycle(emptyList())
    val events by c.articleRepository.listingActions.collectAsStateWithLifecycle(emptyList())
    val renewals by c.articleRepository.renewals.collectAsStateWithLifecycle(emptyList())
    val listings by c.articleRepository.platformListings.collectAsStateWithLifecycle(emptyList())
    val state = remember(articles, orders, events, renewals, listings) {
        val now = System.currentTimeMillis()
        val byId = articles.associateBy { it.id }
        CadenceState(
            week = ListingHygiene.cadence(events, 7, now),
            month = ListingHygiene.cadence(events, 30, now),
            repeated = ListingHygiene.mostRepeated(ListingHygiene.keys(articles, StockLedger.build(orders, articles), renewals), events, now),
            others = listings.filter { SalePlatform.of(it.platform) != SalePlatform.VINTED && it.publishedAt in (now - 30 * DAY_MS)..now }
                .groupingBy { SalePlatform.of(it.platform).label }.eachCount(),
            resale = listings.count { it.live && SalePlatform.of(it.platform) == SalePlatform.VINTED && byId[it.articleId]?.purchaseItemId != null },
        )
    }
    CadenceContent(state, ListingHygiene.Account.entries[settings.vintedAccount]) { account -> onUpdate { it.copy(vintedAccount = account.ordinal) } }
}

@Composable
fun CadenceContent(state: CadenceState, account: ListingHygiene.Account, onAccount: (ListingHygiene.Account) -> Unit) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle("Cadence Vinted")
        listOf(state.week, state.month).forEach { c ->
            Text(
                "${c.days} jours : ${c.created} création(s), ${c.republished} republication(s), ${c.updated} mise(s) à jour" +
                    (c.updatePercent?.let { ", soit $it % de mises à jour" } ?: ""),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (ListingHygiene.aboveHabit(state.week, state.month)) Text(
            "Cette semaine dépasse le double de ton rythme des trois précédentes.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
        )
        state.repeated?.let { CloseWarning(it, -1L) }
        if (state.others.isNotEmpty()) Text(
            "Ailleurs, 30 jours : " + state.others.entries.sortedByDescending { it.value }.joinToString(", ") { "${it.key} ${it.value}" } + " (dernière mise en ligne connue de chaque fiche).",
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            "Actions confirmées dans Étal ; les mises à jour sont comptées depuis la 1.90.0. Vinted ne publie aucun seuil : ces chiffres se comparent à ton propre rythme.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SectionTitle("Compte Vinted")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ListingHygiene.Account.entries.forEach { a -> FilterChip(selected = a == account, onClick = { onAccount(a) }, label = { Text(a.label) }) }
        }
        ListingHygiene.accountNote(account, state.resale)?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            TextButton(onClick = { open(context, ListingHygiene.RULES_URL) }) { Text("Lire les règles du catalogue") }
        }
    }
}

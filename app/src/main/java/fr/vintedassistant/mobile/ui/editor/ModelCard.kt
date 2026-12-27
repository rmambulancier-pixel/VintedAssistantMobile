package fr.vintedassistant.mobile.ui.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.vintedassistant.mobile.domain.Article
import fr.vintedassistant.mobile.domain.Money
import fr.vintedassistant.mobile.domain.RestockPlan
import fr.vintedassistant.mobile.domain.StockLedger
import fr.vintedassistant.mobile.domain.StockRegister
import fr.vintedassistant.mobile.ui.container
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Fiche du bijou (1.77.0) : un bijou = une fiche, toutes commandes confondues. Compteur global (Achetées, Chez moi,
 * Vendues ou parties, valeur d'achat de ce qui est chez moi, coût moyen pondéré du stock restant) et historique des
 * lots repliable (commande, date, quantité, coût rendu port et frais compris).
 */
@Composable
fun ModelCard(article: Article, onOpenLibrary: ((String) -> Unit)? = null) {
    val c = LocalContext.current.container()
    val orders by c.purchaseRepository.orders.collectAsStateWithLifecycle(initialValue = emptyList())
    val articles by c.articleRepository.articles.collectAsStateWithLifecycle(initialValue = emptyList())
    val sales by c.articleRepository.sales.collectAsStateWithLifecycle(initialValue = emptyList())
    val sheet = remember(orders, articles, sales, article.id) {
        val stock = StockLedger.build(orders, articles)
        val product = stock.productOf(article) ?: RestockPlan.productForTitle(stock, article.title)
        product?.let { p -> StockRegister.build(stock, sales).firstOrNull { it.product.key == p.key } }
    } ?: return
    var open by rememberSaveable { mutableStateOf(false) }
    val day = remember { SimpleDateFormat("d MMM yyyy", Locale.FRANCE) }
    val p = sheet.product
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Ce bijou, toutes commandes", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Counter("Achetées", sheet.bought.toString())
                Counter("Chez moi", sheet.count(StockRegister.Group.IN_HAND).toString())
                Counter("Vendues, parties", sheet.count(StockRegister.Group.GONE).toString())
            }
            Text("Valeur d'achat chez moi : ${Money.formatEuros(sheet.inHandCostCents)}" +
                (p.weightedCostCents?.let { " • coût moyen pondéré ${Money.formatEuros(it)} la pièce" } ?: ""),
                style = MaterialTheme.typography.bodySmall)
            if (p.costVaries) Text("Le coût varie d'une commande à l'autre (port, frais) : le plancher de bénéfice utilise le coût moyen pondéré, les ventes gardent le coût de leur lot.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (onOpenLibrary != null && article.purchaseItemId != null) TextButton(onClick = { onOpenLibrary(p.key) }) { Text("Textes et lots de photos pour les prochaines ventes") }
            TextButton(onClick = { open = !open }) { Text(if (open) "Masquer les lots (${p.lots.size})" else "Historique des lots (${p.lots.size})") }
            if (open) p.lots.asReversed().forEach { lot ->
                Text("${day.format(Date(lot.orderedAt))} • ${lot.orderRef} • ${lot.quantity} × ${Money.formatEuros(lot.landedUnitCents)} " +
                    "(payé ${Money.formatEuros(lot.unitPriceCents)}) • ${lot.linkedCount} avec fiche, ${lot.free} en réserve" +
                    (if (!lot.received) " • pas encore reçue" else "") + (if (lot.missing > 0) " • ${lot.missing} jamais reçue(s)" else ""),
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun Counter(label: String, value: String) {
    Column {
        Text(value, style = MaterialTheme.typography.titleMedium)
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}

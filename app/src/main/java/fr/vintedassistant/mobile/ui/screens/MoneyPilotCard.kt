package fr.vintedassistant.mobile.ui.screens

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import fr.vintedassistant.mobile.domain.Money
import fr.vintedassistant.mobile.domain.Sale
import fr.vintedassistant.mobile.exchange.MoneyPilotExchange
import fr.vintedassistant.mobile.ui.container
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private val DAY = DateTimeFormatter.ofPattern("dd/MM")

/**
 * Ce que la banque dit de la boutique, lu dans MoneyPilot : virements arrivés, argent pas encore viré,
 * achats de stock payés mais pas enregistrés ici. Rien ne s'affiche si MoneyPilot n'est pas installé.
 */
@Composable
fun MoneyPilotCard(sales: List<Sale>, framed: Boolean = true) {
    val ctx = LocalContext.current
    val c = ctx.container()
    val orders by c.purchaseRepository.orders.collectAsStateWithLifecycle(emptyList())
    val supplies by c.supplies.items.collectAsStateWithLifecycle(emptyList())
    val notStock by c.bankChoices.notStock.collectAsStateWithLifecycle()
    var lecture by remember { mutableStateOf<MoneyPilotExchange.Lecture?>(null) }
    LaunchedEffect(sales.size, orders.size, supplies.size) { lecture = withContext(Dispatchers.IO) { runCatching { fr.vintedassistant.mobile.data.FundsSync.readAndReconcile(ctx).lecture }.getOrElse { MoneyPilotExchange.read(ctx) } } }
    val l = lecture ?: return
    if (l.etat == "absent") return
    val body: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = body@{
            val b = l.banque
            if (b == null) {
                Text("L'échange est coupé dans MoneyPilot : « Relier Étal » sur son accueil, ou Plus, Sécurité.",
                    style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = {
                    ctx.packageManager.getLaunchIntentForPackage(MoneyPilotExchange.MONEYPILOT_PACKAGE)?.let(ctx::startActivity)
                }) { Text("Ouvrir MoneyPilot") }
                return@body
            }
            val full = remember(b, sales, orders, supplies) { MoneyPilotExchange.bilan(b, sales, orders, supplies, LocalDate.now()) }
            val bilan = remember(full, notStock) { full.without(notStock) }
            if (bilan.encaisseMois.isEmpty()) Text("Aucun virement de plateforme arrivé ce mois-ci.", style = MaterialTheme.typography.bodySmall)
            else Text("Arrivé en banque ce mois-ci : " + bilan.encaisseMois.entries.joinToString(", ") { "${it.key} ${Money.formatEuros(it.value)}" },
                style = MaterialTheme.typography.bodyMedium)
            bilan.pasEncoreVire.forEach { (p, cents) ->
                Text("$p : ${Money.formatEuros(cents)} de ventes pas encore virées sur ton compte (porte-monnaie, ou dépensés sur $p).",
                    style = MaterialTheme.typography.bodySmall)
            }
            if (bilan.sansCommande.isNotEmpty()) {
                Text("Achats de stock payés mais absents d'Étal (${bilan.sansCommande.size}) : à enregistrer dans Achats.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                bilan.sansCommande.take(5).forEach { a ->
                    Text("${a.date.format(DAY)} · ${a.libelle} · ${Money.formatEuros(a.montant)}", style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { c.bankChoices.setAside(a.key) }) { Text("Pas un achat de stock") }
                }
            }
            val aside = full.sansCommande.size - bilan.sansCommande.size
            if (aside > 0) TextButton(onClick = { c.bankChoices.restoreAll() }) { Text("Réafficher les paiements écartés ($aside)") }
            bilan.ecarts.take(3).forEach { (o, debit) ->
                Text("Commande ${o.supplier} du ${java.time.Instant.ofEpochMilli(o.orderedAt).atZone(java.time.ZoneId.systemDefault()).toLocalDate().format(DAY)} : " +
                    "${Money.formatEuros(o.totalCents)} dans Étal, ${Money.formatEuros(debit)} débités (change, frais).",
                    style = MaterialTheme.typography.bodySmall)
            }
    }
    if (!framed) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp), content = body)
        return
    }
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Banque (MoneyPilot)", style = MaterialTheme.typography.titleSmall)
            body()
        }
    }
}

package fr.vintedassistant.mobile.ui.screens

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import fr.vintedassistant.mobile.domain.LoosePiece
import fr.vintedassistant.mobile.domain.LoosePiece.Option
import fr.vintedassistant.mobile.domain.Money
import fr.vintedassistant.mobile.domain.ParentModels
import fr.vintedassistant.mobile.domain.ShippingStatus
import fr.vintedassistant.mobile.domain.StockRegister
import fr.vintedassistant.mobile.ui.container
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * « J'ai une pièce sans fiche » (Coffre#21, étape 2) : Mickaël cherche le bijou, Étal liste d'abord ce qui ne demande
 * aucune création (fiche déjà là, colis à préparer, retour), puis les lignes d'achat qui peuvent porter la fiche, puis
 * « aucun achat connu ». Chaque geste se confirme ; les créations s'annulent depuis le journal.
 */
@Composable
fun LoosePieceDialog(sheets: List<StockRegister.Sheet>, onOpenArticle: (Long) -> Unit, onDismiss: () -> Unit) {
    val container = LocalContext.current.container()
    val purchases = container.purchaseRepository
    val parents by container.articleRepository.parentModels.collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()
    val day = remember { SimpleDateFormat("d MMM yyyy", Locale.FRANCE) }
    var query by remember { mutableStateOf("") }
    var chosen by remember { mutableStateOf<StockRegister.Sheet?>(null) }
    var confirm by remember { mutableStateOf<Pair<String, suspend () -> String>?>(null) }
    var info by remember { mutableStateOf<String?>(null) }

    fun ask(text: String, block: suspend () -> String) { confirm = text to block }

    confirm?.let { (text, block) ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Confirmer") },
            text = { Text(text) },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    scope.launch {
                        info = try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { e.message ?: "Action impossible." }
                    }
                }) { Text("Confirmer") }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Annuler") } },
        )
    }

    suspend fun create(itemId: Long?, sheet: StockRegister.Sheet?): String {
        val model = sheet?.let { ParentModels.parentOf(it.product.articles, parents) }
        val draft = LoosePiece.draft(model, sheet?.product?.template, sheet?.product?.name ?: query)
        val id = purchases.createForLoosePiece(itemId, draft)
        onOpenArticle(id)
        return "Fiche brouillon n° $id créée. Annulable depuis le journal tant qu'elle reste en brouillon."
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Pièce sans fiche") },
        text = {
            LazyColumn(Modifier.heightIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                info?.let { item { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) } }
                val sheet = chosen
                if (sheet == null) {
                    item {
                        Text("Cherche le bijou que tu as en main : nom, couleur ou code de l'étiquette.", style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(value = query, onValueChange = { query = it }, singleLine = true, label = { Text("Bijou") })
                    }
                    items(LoosePiece.search(sheets, query), key = { it.product.key }) { s ->
                        TextButton(onClick = { chosen = s; info = null }) {
                            Text(s.title.take(60) + (s.variant.takeIf { it.isNotBlank() }?.let { " • $it" } ?: ""))
                        }
                    }
                    if (query.isNotBlank()) item {
                        HorizontalDivider()
                        TextButton(onClick = {
                            ask("Aucun achat connu : une fiche brouillon « ${query.trim().take(50)} » est créée sans ligne d'achat, coût à saisir.") { create(null, null) }
                        }) { Text("Pas dans la liste : fiche sans achat") }
                    }
                } else {
                    item {
                        Text(sheet.title, style = MaterialTheme.typography.titleSmall)
                        Text("Vérifie dans l'ordre : la première ligne qui correspond à ta pièce est la bonne.", style = MaterialTheme.typography.bodySmall)
                    }
                    items(LoosePiece.options(sheet)) { o ->
                        HorizontalDivider()
                        when (o) {
                            is Option.HasListing -> {
                                Text(
                                    "Fiche n° ${o.article.id} « ${o.article.title.take(40)} », ${o.article.status.label.lowercase()}" +
                                        (if (o.extra) ", en trop sur sa ligne" else "") + " : c'est peut-être déjà celle de ta pièce.",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                TextButton(onClick = { onOpenArticle(o.article.id) }) { Text("C'est elle : ouvrir, rien à créer") }
                            }
                            is Option.AwaitingShipment -> {
                                Text("Vendue le ${day.format(Date(o.sale.soldAt))}, colis à préparer : la pièce attend son envoi, rien à créer.", style = MaterialTheme.typography.bodySmall)
                                TextButton(onClick = { onOpenArticle(o.article.id) }) { Text("Ouvrir la fiche vendue") }
                            }
                            is Option.Returned -> {
                                Text(
                                    "Vendue le ${day.format(Date(o.sale.soldAt))} à ${Money.formatEuros(o.sale.salePriceCents)}, colis ${o.sale.shippingStatus.label.lowercase()} : " +
                                        "si la pièce t'est revenue, c'est un retour.",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                TextButton(onClick = {
                                    ask("Retour : la vente du ${day.format(Date(o.sale.soldAt))} passe « Annulée » (elle ne compte plus) et la fiche n° ${o.article.id} revient en stock. Réversible depuis la vente.") {
                                        container.articleRepository.setShippingStatus(o.sale.id, ShippingStatus.CANCELLED)
                                        "Vente annulée : la fiche n° ${o.article.id} est de nouveau en stock."
                                    }
                                }) { Text("Retour : annuler la vente") }
                            }
                            is Option.FreeSlot -> {
                                Text(
                                    "Commande du ${day.format(Date(o.lot.orderedAt))} : ${o.lot.remaining} pièce(s) sans fiche" +
                                        if (o.toCheck) ", peut-être une jumelle déjà vendue (vérifie le sachet)." else ".",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                TextButton(onClick = {
                                    ask("Une fiche brouillon est créée pour cette pièce, rattachée à la commande du ${day.format(Date(o.lot.orderedAt))}, au coût de ${Money.formatEuros(o.lot.landedUnitCents)}.") { create(o.lot.itemId, sheet) }
                                }) { Text("Créer la fiche sur cet achat") }
                            }
                            is Option.MissingSlot -> {
                                Text("Commande du ${day.format(Date(o.lot.orderedAt))} : ${o.lot.missing} pièce(s) marquée(s) manquante(s).", style = MaterialTheme.typography.bodySmall)
                                TextButton(onClick = {
                                    ask("Une pièce manquante de la commande du ${day.format(Date(o.lot.orderedAt))} est finalement reçue et prend une fiche brouillon (port réparti à nouveau).") { create(o.lot.itemId, sheet) }
                                }) { Text("Finalement reçue : créer la fiche") }
                            }
                            is Option.NoPurchase -> {
                                Text("Pièce jamais fichée et sans achat connu ici : fiche sans ligne d'achat, coût à saisir.", style = MaterialTheme.typography.bodySmall)
                                TextButton(onClick = {
                                    ask("Une fiche brouillon est créée d'après ce bijou, sans ligne d'achat ; son coût vaut 0 tant que tu ne l'as pas saisi.") { create(null, sheet) }
                                }) { Text("Créer la fiche sans achat") }
                            }
                        }
                    }
                    item { TextButton(onClick = { chosen = null }) { Text("Autre bijou") } }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fermer") } },
    )
}

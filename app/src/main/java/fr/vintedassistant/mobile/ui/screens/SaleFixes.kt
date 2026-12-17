package fr.vintedassistant.mobile.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.vintedassistant.mobile.domain.Article
import fr.vintedassistant.mobile.domain.ArticleStatus
import fr.vintedassistant.mobile.domain.Coherence
import fr.vintedassistant.mobile.domain.Money
import fr.vintedassistant.mobile.domain.Sale
import fr.vintedassistant.mobile.domain.SalePlatform
import fr.vintedassistant.mobile.domain.ShippingStatus
import fr.vintedassistant.mobile.domain.ReturnFlow
import fr.vintedassistant.mobile.domain.StockLedger
import fr.vintedassistant.mobile.domain.StockLot
import fr.vintedassistant.mobile.domain.StockOverview
import fr.vintedassistant.mobile.ui.PhotoThumb
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/**
 * Corrections d'une vente, partagées par l'écran Ventes et le contrôle de cohérence du Stock. Chaque correction dit
 * avant de partir ce qu'elle fait de la pièce : revenir en stock (et où), rester sortie, changer de lot.
 */
data class SaleActions(
    val status: (saleId: Long, status: ShippingStatus) -> Unit = { _, _ -> },
    val cancel: (saleId: Long) -> Unit = {},
    val delete: (saleId: Long) -> Unit = {},
    val lost: (saleId: Long, receivedCents: Long) -> Unit = { _, _ -> },
    val reportReturn: (saleId: Long, kind: String, reason: String) -> Unit = { _, _, _ -> },
    val returnTransit: (saleId: Long) -> Unit = {},
    val rejectReturn: (saleId: Long) -> Unit = {},
    val receiveReturn: (saleId: Long, condition: String, decision: ReturnFlow.Decision) -> Unit = { _, _, _ -> },
    val edit: (saleId: Long, priceCents: Long, feesCents: Long, buyer: String) -> Unit = { _, _, _, _ -> },
    /** « Ce n'est pas la bonne pièce » : la vente passe sur la fiche [articleId]. */
    val moveTo: (saleId: Long, articleId: Long) -> Unit = { _, _ -> },
    /** … ou sur une pièce sans fiche du lot [itemId] (une fiche est créée). */
    val moveToLot: (saleId: Long, itemId: Long) -> Unit = { _, _ -> },
    val ignoreIssue: (key: String) -> Unit = {},
)

/** Où est le lot d'une fiche : code étiquette et variante, pour reconnaître le sachet. */
fun lotLabel(article: Article?, stock: StockOverview?): String? {
    val id = article?.purchaseItemId ?: return null
    val product = stock?.products?.firstOrNull { p -> p.lots.any { it.itemId == id } } ?: return null
    val lot = product.lots.first { it.itemId == id }
    val variant = Coherence.variantOf(product.name)
    return listOfNotNull(lot.sku.takeIf { it.isNotBlank() }?.let { "code $it" }, variant.takeIf { it.isNotBlank() }?.let { "($it)" })
        .joinToString(" ").ifBlank { "commande ${lot.orderRef.takeLast(6)}" }
}

/** Ce qu'il advient de la pièce quand la vente ne la tient plus, dit avant de confirmer. */
fun releaseText(sale: Sale, article: Article?, live: List<String>): String {
    if (article == null) return "Cette vente n'a pas de fiche : aucune pièce ne revient en stock."
    val back = (live + if (live.isEmpty() || sale.platform !in live) listOf(sale.platform) else emptyList()).distinct()
    return "« ${article.title.take(50)} » revient dans ton stock" +
        (if (back.isNotEmpty()) ", de nouveau en vente sur ${back.joinToString(", ")} dans Étal. Vérifie sur ${sale.platform} que l'annonce est bien en ligne."
        else ", en brouillon.")
}

/** Menu « Corriger » d'une vente. */
@Composable
fun SaleFixDialog(
    sale: Sale,
    article: Article?,
    stock: StockOverview?,
    articles: List<Article>,
    actions: SaleActions,
    onDismiss: () -> Unit,
) {
    var step by remember { mutableStateOf("menu") }
    val live = LocalLivePlatforms.current[sale.articleId ?: -1L].orEmpty()
    when (step) {
        "edit" -> EditSaleDialog(sale, onDismiss) { p, f, b -> onDismiss(); actions.edit(sale.id, p, f, b) }
        "piece" -> PiecePickerDialog(sale, article, stock, articles, onDismiss, onArticle = { id -> onDismiss(); actions.moveTo(sale.id, id) },
            onLot = { itemId -> onDismiss(); actions.moveToLot(sale.id, itemId) })
        "lost" -> LostDialog(sale, onDismiss) { cents -> onDismiss(); actions.lost(sale.id, cents) }
        "dispute" -> ReturnReasonDialog(sale, onDismiss) { reason ->
            onDismiss(); actions.reportReturn(sale.id, ReturnFlow.DISPUTE, reason)
        }
        "unclaimed" -> ConfirmFix(
            "Colis non récupéré ?",
            "La cliente n'a pas retiré le colis au point relais : il revient vers toi. La vente compte toujours " +
                "jusqu'à réception constatée, puis elle s'annulera et la pièce reviendra en stock. " +
                "À réception, clique « Bien reçu » sur la plateforme pour permettre son remboursement.",
            "Enregistrer le retour", onDismiss,
        ) { onDismiss(); actions.reportReturn(sale.id, ReturnFlow.UNCLAIMED, "") }
        "receive" -> ReceiveReturnDialog(sale, onDismiss) { condition, decision ->
            onDismiss(); actions.receiveReturn(sale.id, condition, decision)
        }
        "cancel" -> ConfirmFix(
            "Vente annulée ou article retourné ?",
            "La vente ne comptera plus (chiffre d'affaires, bénéfice, livre des recettes). " + releaseText(sale, article, live),
            "Annuler la vente", onDismiss,
        ) { onDismiss(); actions.cancel(sale.id) }
        "delete" -> ConfirmFix(
            "Supprimer cette vente ?",
            "À faire pour une vente enregistrée en trop (doublon, mauvaise saisie). Elle disparaît de tes comptes. " + releaseText(sale, article, live) +
                (if (SalePlatform.of(sale.platform) == SalePlatform.EBAY) "\n\nVente eBay : si la commande existe chez eBay, la synchronisation peut la réenregistrer. " +
                    "Pour une commande annulée chez eBay, choisis plutôt « Vente annulée »." else ""),
            "Supprimer", onDismiss,
        ) { onDismiss(); actions.delete(sale.id) }
        else -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Corriger la vente") },
            text = {
                Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("« ${sale.title.take(60)} » • ${Money.formatEuros(sale.salePriceCents)}" + (if (sale.buyer.isNotBlank()) " • ${sale.buyer}" else ""),
                        style = MaterialTheme.typography.bodySmall)
                    article?.let { a ->
                        Text("Pièce : fiche n° ${a.id}" + (lotLabel(a, stock)?.let { ", lot $it" } ?: ""), style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (sale.counted) {
                        Text("État du colis", style = MaterialTheme.typography.labelLarge)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(ShippingStatus.TO_SHIP, ShippingStatus.SHIPPED, ShippingStatus.DELIVERED).forEach { st ->
                                FilterChip(selected = sale.shippingStatus == st, onClick = { onDismiss(); actions.status(sale.id, st) }, label = { Text(st.label) })
                            }
                        }
                        HorizontalDivider()
                    }
                    FixOption("Prix, frais ou acheteur", "Offre acceptée, prix lu sur une notification…") { step = "edit" }
                    if (sale.counted) {
                        FixOption("Ce n'est pas la bonne pièce", "Autre fiche, ou pièce d'un autre lot (doré au lieu d'argenté…). La pièce d'ici revient en stock.") { step = "piece" }
                        FixOption("Vente annulée ou article retourné", "Ne compte plus ; la pièce revient en stock.") { step = "cancel" }
                        if (sale.shippingStatus == ShippingStatus.SHIPPED || sale.shippingStatus == ShippingStatus.DELIVERED) {
                            FixOption("Cliente mécontente, retour", "Litige signalé, motif, renvoi, réception, remboursement.") { step = "dispute" }
                        }
                        if (sale.shippingStatus == ShippingStatus.SHIPPED) {
                            FixOption("Colis non récupéré", "Non retiré au point relais, en retour vers toi.") { step = "unclaimed" }
                        }
                        if (sale.shippingStatus == ShippingStatus.RETURN_DISPUTE) {
                            FixOption("Retour expédié par la cliente", "Le colis retour est en transit vers toi.") {
                                onDismiss(); actions.returnTransit(sale.id)
                            }
                            FixOption("Litige rejeté, vente maintenue", "La plateforme donne raison au vendeur, pas de remboursement.") {
                                onDismiss(); actions.rejectReturn(sale.id)
                            }
                        }
                        if (sale.inReturn) {
                            FixOption("Retour reçu", "Constater l'état, annuler et rembourser, décider pour la pièce.") { step = "receive" }
                        }
                        if (sale.shippingStatus != ShippingStatus.TO_SHIP && sale.shippingStatus != ShippingStatus.LOST) {
                            FixOption("Colis perdu", "La pièce ne revient pas ; tu dis ce que tu as touché.") { step = "lost" }
                        }
                    } else if (sale.shippingStatus == ShippingStatus.CANCELLED) {
                        FixOption("Rétablir la vente", "L'annulation était une erreur : la pièce repasse vendue, colis à expédier.") {
                            onDismiss(); actions.status(sale.id, ShippingStatus.TO_SHIP)
                        }
                    }
                    FixOption("Supprimer cette vente", "Doublon ou saisie en trop ; la pièce revient en stock.", danger = true) { step = "delete" }
                }
            },
            confirmButton = { TextButton(onClick = onDismiss) { Text("Fermer") } },
        )
    }
}

@Composable
private fun FixOption(title: String, hint: String, danger: Boolean = false, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth()) {
            Text(title, color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            Text(hint, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ConfirmFix(title: String, text: String, confirm: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Retour") } },
    )
}

@Composable
private fun EditSaleDialog(sale: Sale, onDismiss: () -> Unit, onSave: (Long, Long, String) -> Unit) {
    var price by remember { mutableStateOf(Money.formatPlain(sale.salePriceCents)) }
    var fees by remember { mutableStateOf(if (sale.feesCents > 0) Money.formatPlain(sale.feesCents) else "") }
    var buyer by remember { mutableStateOf(sale.buyer) }
    val p = Money.parseEuros(price)
    val f = if (fees.isBlank()) 0L else Money.parseEuros(fees)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Prix, frais, acheteur") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(price, { price = it }, label = { Text("Prix de vente (€)") }, singleLine = true, isError = p == null)
                OutlinedTextField(fees, { fees = it }, label = { Text("Frais payés par toi (€)") }, singleLine = true, isError = f == null)
                OutlinedTextField(buyer, { buyer = it }, label = { Text("Acheteur") }, singleLine = true)
            }
        },
        confirmButton = { TextButton(enabled = p != null && f != null, onClick = { onSave(p ?: 0, f ?: 0, buyer) }) { Text("Enregistrer") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Retour") } },
    )
}

@Composable
private fun LostDialog(sale: Sale, onDismiss: () -> Unit, onConfirm: (Long) -> Unit) {
    var choice by remember { mutableStateOf(0) }
    var other by remember { mutableStateOf("") }
    val amount = when (choice) { 0 -> sale.salePriceCents; 1 -> 0L; else -> Money.parseEuros(other) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Colis perdu") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("La pièce ne revient pas dans ton stock. Combien as-tu touché (ou vas-tu toucher) pour cette vente ?", style = MaterialTheme.typography.bodySmall)
                if (sale.onVinted) {
                    Text(
                        "Vinted : avec son bordereau, l'indemnité dépend du transporteur (jusqu'à 25 € chez Mondial Relay) et arrive quand la perte est confirmée. " +
                            "Pas encore payée : choisis « Rien », puis corrige le prix le jour où elle arrive.",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                listOf(
                    "Indemnisé du prix de la vente (${Money.formatEuros(sale.salePriceCents)})",
                    "Rien : je perds le coût de la pièce (${Money.formatEuros(sale.costCents)})",
                    "Un autre montant",
                ).forEachIndexed { i, label ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = choice == i, onClick = { choice = i })
                        Text(label, style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (choice == 2) OutlinedTextField(other, { other = it }, label = { Text("Montant touché (€)") }, singleLine = true, isError = amount == null)
            }
        },
        confirmButton = { TextButton(enabled = amount != null, onClick = { onConfirm(amount ?: 0) }) { Text("Enregistrer") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Retour") } },
    )
}

/**
 * « Ce n'est pas la bonne pièce » : fiches encore en stock (les plus proches du titre vendu d'abord), puis pièces sans
 * fiche des lots reçus. Le code du lot aide à reconnaître le sachet (doré et argenté ont des codes différents).
 */
@Composable
private fun PiecePickerDialog(
    sale: Sale,
    current: Article?,
    stock: StockOverview?,
    articles: List<Article>,
    onDismiss: () -> Unit,
    onArticle: (Long) -> Unit,
    onLot: (Long) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    val live = LocalLivePlatforms.current
    pending?.let { (text, go) ->
        ConfirmFix("Changer la pièce de la vente ?", text, "Changer", { pending = null }) { pending = null; go() }
        return
    }
    val words = StockLedger.normalize(query).split(' ').filter { it.isNotBlank() }
    fun matches(t: String) = StockLedger.normalize(t).let { n -> words.all { n.contains(it) } }
    val fiches = articles.filter { it.status.inStock && it.id != current?.id && matches(it.title) }
        .sortedByDescending { StockLedger.similarity(it.title, sale.title) }.take(40)
    val freeLots: List<Pair<String, StockLot>> = stock?.products.orEmpty().flatMap { p ->
        val name = p.template?.title ?: p.name
        p.lots.filter { it.received && it.remaining > 0 }.map { name to it }
    }.filter { (name, _) -> matches(name) }.sortedByDescending { (name, _) -> StockLedger.similarity(name, sale.title) }.take(20)
    val leaving = current?.let { "« ${it.title.take(45)} » revient dans ton stock." }.orEmpty()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Quelle pièce est partie ?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Vente « ${sale.title.take(50)} » ${Money.formatEuros(sale.salePriceCents)}", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(query, { query = it }, label = { Text("Chercher (ange doré…)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (fiches.isEmpty() && freeLots.isEmpty()) Text("Aucune pièce en stock ne correspond.", style = MaterialTheme.typography.bodySmall)
                    fiches.forEach { a ->
                        TextButton(onClick = {
                            pending = ("La vente passe sur « ${a.title.take(45)} » (fiche n° ${a.id}), qui sort du stock. $leaving") to { onArticle(a.id) }
                        }, modifier = Modifier.fillMaxWidth()) {
                            PhotoThumb(a.photos.firstOrNull(), size = 44.dp, modifier = Modifier.padding(end = 8.dp))
                            Column(Modifier.fillMaxWidth()) {
                                Text("${a.title.take(70)} • ${Money.formatEuros(a.priceCents)}", style = MaterialTheme.typography.bodySmall)
                                Text(
                                    listOfNotNull(
                                        a.status.display,
                                        live[a.id]?.distinct()?.takeIf { it.isNotEmpty() }?.joinToString(prefix = "en ligne sur "),
                                        lotLabel(a, stock)?.let { "lot $it" },
                                    ).joinToString(" • "),
                                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    if (freeLots.isNotEmpty()) Text("Pièces sans fiche", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 6.dp))
                    freeLots.forEach { (name, lot) ->
                        TextButton(onClick = {
                            pending = ("Une fiche est créée pour une pièce sans fiche de ce lot (${lot.sku.ifBlank { lot.orderRef.takeLast(6) }}), et la vente y passe. $leaving") to { onLot(lot.itemId) }
                        }, modifier = Modifier.fillMaxWidth()) {
                            Text(
                                "${name.take(60)}\n" + listOfNotNull(lot.sku.takeIf { it.isNotBlank() }?.let { "code $it" }, "reste ${lot.remaining}",
                                    "coût ${Money.formatEuros(lot.landedUnitCents)}").joinToString(" • "),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Annuler") } },
    )
}

/**
 * Même vente enregistrée deux fois ? Les deux ventes côte à côte (fiche, lot, où elle est en ligne) : l'utilisateur
 * supprime celle qui est en trop, ou garde les deux (vrai lot).
 */
@Composable
fun DuplicateSaleDialog(
    issue: Coherence.Issue,
    sales: List<Sale>,
    articles: List<Article>,
    stock: StockOverview?,
    actions: SaleActions,
    onDismiss: () -> Unit,
) {
    val pair = listOfNotNull(sales.firstOrNull { it.id == issue.pairId }, sales.firstOrNull { it.id == issue.otherId })
    val byId = articles.associateBy { it.id }
    val live = LocalLivePlatforms.current
    val time = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, Locale.FRANCE) }
    var confirm by remember { mutableStateOf<Sale?>(null) }
    confirm?.let { s ->
        val a = s.articleId?.let(byId::get)
        ConfirmFix("Supprimer cette vente ?", "Vente du ${time.format(Date(s.soldAt))}. " + releaseText(s, a, live[a?.id ?: -1L].orEmpty()), "Supprimer",
            { confirm = null }) { confirm = null; onDismiss(); actions.delete(s.id) }
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Même vente en double ?") },
        text = {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Garde celle dont la fiche est l'annonce vendue (même titre que dans la conversation de vente).", style = MaterialTheme.typography.bodySmall)
                pair.forEach { s ->
                    val a = s.articleId?.let(byId::get)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("« ${s.title.take(70)} »", style = MaterialTheme.typography.titleSmall)
                        Text("${Money.formatEuros(s.salePriceCents)} • ${time.format(Date(s.soldAt))} • ${s.shippingStatus.label}", style = MaterialTheme.typography.bodySmall)
                        Text(
                            listOfNotNull(
                                a?.let { "fiche n° ${it.id}" } ?: "sans fiche",
                                a?.vintedUrl?.takeIf { it.isNotBlank() }?.let { "reliée à une annonce Vinted" },
                                lotLabel(a, stock)?.let { "lot $it" },
                                "coût ${Money.formatEuros(s.costCents)}",
                            ).joinToString(" • "),
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(onClick = { confirm = s }, modifier = Modifier.fillMaxWidth()) {
                            Text("Supprimer celle-ci", color = MaterialTheme.colorScheme.error)
                        }
                    }
                    HorizontalDivider()
                }
                Button(onClick = { onDismiss(); actions.ignoreIssue(issue.key) }, modifier = Modifier.fillMaxWidth()) { Text("C'est un lot : garder les deux") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fermer") } },
    )
}

/** Lot mélangé : échanger les lots de deux fiches, rattacher la fiche au lot voisin, ou corriger son titre. */
@Composable
fun MixedLotDialog(
    issue: Coherence.Issue,
    articles: List<Article>,
    stock: StockOverview?,
    onSwap: (Article, Article) -> Unit,
    onLink: (Article, StockLot) -> Unit,
    onOpen: (Long) -> Unit,
    onIgnore: () -> Unit,
    onDismiss: () -> Unit,
) {
    val byId = articles.associateBy { it.id }
    val a = issue.articleId?.let(byId::get)
    val partner = issue.otherId?.let(byId::get)
    val lot = stock?.products.orEmpty().flatMap { it.lots }.firstOrNull { it.itemId == issue.itemId }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Lot mélangé") },
        text = {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(issue.text, style = MaterialTheme.typography.bodySmall)
                a?.let { Text("« ${it.title.take(60)} » : ${it.status.display.lowercase()}, lot ${lotLabel(it, stock) ?: "?"}", style = MaterialTheme.typography.labelSmall) }
                partner?.let { Text("« ${it.title.take(60)} » : ${it.status.display.lowercase()}, lot ${lotLabel(it, stock) ?: "?"}", style = MaterialTheme.typography.labelSmall) }
                Text("Regarde le code NH… sur le sachet de la pièce. Si le titre est juste, change le lot ; si c'est le lot, corrige le titre.",
                    style = MaterialTheme.typography.bodySmall)
                if (a != null && partner != null) {
                    Button(onClick = { onDismiss(); onSwap(a, partner) }, modifier = Modifier.fillMaxWidth()) { Text("Échanger les lots de ces deux fiches") }
                } else if (a != null && lot != null && lot.remaining > 0) {
                    Button(onClick = { onDismiss(); onLink(a, lot) }, modifier = Modifier.fillMaxWidth()) { Text("Passer la fiche dans le lot voisin") }
                }
                if (a != null) OutlinedButton(onClick = { onDismiss(); onOpen(a.id) }, modifier = Modifier.fillMaxWidth()) { Text("Le lot est juste : corriger le titre") }
                TextButton(onClick = { onDismiss(); onIgnore() }, modifier = Modifier.fillMaxWidth()) { Text("C'est bon comme ça, ne plus signaler") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fermer") } },
    )
}

/** Phrase du statut d'une vente pour sa carte. */
fun saleStateText(sale: Sale, article: Article?): String? = when (sale.shippingStatus) {
    ShippingStatus.CANCELLED -> "Vente annulée : non comptée." + if (article != null && article.status.inStock) " La pièce est de nouveau en stock." else ""
    ShippingStatus.LOST -> "Colis perdu : la pièce ne revient pas, vente comptée pour ${Money.formatEuros(sale.salePriceCents)} touché(s)."
    else -> if (article != null && article.status != ArticleStatus.SOLD) "Attention : la fiche n° ${article.id} est « ${article.status.display} » alors que cette vente la tient." else null
}


@Composable
private fun ReturnReasonDialog(sale: Sale, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var reason by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Cliente mécontente, retour") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "La vente compte toujours jusqu'à réception du retour. Note le motif signalé par la cliente.",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(reason, { reason = it }, label = { Text("Motif du litige") }, singleLine = false)
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(reason) }) { Text("Enregistrer le litige") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Retour") } },
    )
}

@Composable
private fun ReceiveReturnDialog(sale: Sale, onDismiss: () -> Unit, onConfirm: (String, ReturnFlow.Decision) -> Unit) {
    var condition by remember { mutableStateOf("") }
    var decision by remember { mutableStateOf(ReturnFlow.Decision.RESTOCK) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Retour reçu") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "La vente s'annule et ne compte plus, remboursement à faire sur la plateforme" +
                        (if (sale.returnKind == ReturnFlow.UNCLAIMED) ", « Bien reçu » à cliquer pour rembourser la cliente." else "."),
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(condition, { condition = it }, label = { Text("État constaté de la pièce") }, singleLine = false)
                ReturnFlow.Decision.entries.forEach { d ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = decision == d, onClick = { decision = d })
                        Text(d.label, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(condition, decision) }) { Text("Valider la réception") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Retour") } },
    )
}

@file:OptIn(ExperimentalMaterial3Api::class)

package fr.vintedassistant.mobile.ui.editor

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import fr.vintedassistant.mobile.domain.ArticleStatus
import fr.vintedassistant.mobile.domain.Conditions
import fr.vintedassistant.mobile.domain.Money
import fr.vintedassistant.mobile.ui.Field
import fr.vintedassistant.mobile.ui.MessageCard
import fr.vintedassistant.mobile.ui.PhotoThumb
import fr.vintedassistant.mobile.ui.SectionTitle
import fr.vintedassistant.mobile.ui.container
import fr.vintedassistant.mobile.ui.copyToClipboard
import fr.vintedassistant.mobile.ui.sharePhotos
import fr.vintedassistant.mobile.ui.screens.openVinted

@Composable
fun ArticleEditorScreen(
    articleId: Long,
    sessionKey: String,
    aiEnabled: Boolean,
    onClose: () -> Unit,
    /** Ouvre « Opla intégré » sur cette fiche. */
    onOpenOpla: (Long) -> Unit = {},
    /** Textes et lots de photos du bijou (référence). */
    onOpenLibrary: (String) -> Unit = {},
) {
    val vm: EditorViewModel = viewModel(key = sessionKey, factory = EditorViewModel.factory(articleId))
    val context = LocalContext.current
    val form by vm.form.collectAsStateWithLifecycle()
    val saved by vm.saved.collectAsStateWithLifecycle()
    val article by vm.article.collectAsStateWithLifecycle()
    val id by vm.id.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val info by vm.info.collectAsStateWithLifecycle()
    val listings by vm.listings.collectAsStateWithLifecycle()

    var confirmLeave by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var saleDialog by rememberSaveable { mutableStateOf(false) }
    val dirty = form != saved

    fun leave() {
        if (dirty) confirmLeave = true else onClose()
    }
    BackHandler { leave() }

    val pickPhotos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { uris ->
        vm.addPhotos(uris)
    }

    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text("Modifications non enregistrées") },
            text = { Text("Quitter sans enregistrer ?") },
            confirmButton = { TextButton(onClick = { confirmLeave = false; onClose() }) { Text("Quitter") } },
            dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text("Rester") } },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Supprimer l'article ?") },
            text = { Text("La fiche et ses photos seront supprimées. Les ventes déjà enregistrées sont conservées.") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; vm.delete(onClose) }) { Text("Supprimer") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Annuler") } },
        )
    }
    if (saleDialog) {
        SaleDialog(
            defaultPrice = form.price,
            onDismiss = { saleDialog = false },
            onConfirm = { price, fees, buyer, platform, payment, packaging ->
                val problem = vm.recordSale(price, fees, buyer, platform, payment, packaging)
                if (problem == null) saleDialog = false
                problem
            },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (id > 0) "Fiche article" else "Nouvel article") },
                navigationIcon = {
                    IconButton(onClick = { leave() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Retour") }
                },
                actions = {
                    if (id > 0) IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Filled.Delete, "Supprimer") }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            info?.let { MessageCard(it, vm::dismissInfo) }

            val current = article
            if (current != null) {
                Text("Statut", style = MaterialTheme.typography.labelLarge)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(ArticleStatus.entries.filter { it != ArticleStatus.SOLD }) { status ->
                        FilterChip(
                            selected = current.status == status,
                            onClick = { vm.setStatus(status) },
                            label = { Text(status.display) },
                        )
                    }
                }
                if (current.status == ArticleStatus.SOLD) Text("Vendu : voir l'onglet Ventes.", color = MaterialTheme.colorScheme.primary)
                ModelCard(current, onOpenLibrary = if (dirty) null else onOpenLibrary)
            }

            SectionTitle("Photos")
            if (current == null || current.photos.isEmpty()) {
                Text("Aucune photo.", style = MaterialTheme.typography.bodySmall)
            } else {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(current.photos, key = { it }) { name ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            PhotoThumb(name, size = 96.dp)
                            PhotoCheck(name)
                            TextButton(onClick = { vm.removePhoto(name) }) { Text("Retirer") }
                            TextButton(onClick = { vm.enhancePhoto(name) }, enabled = !busy) { Text("Améliorer") }
                        }
                    }
                }
            }
            OutlinedButton(
                onClick = { pickPhotos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                enabled = id > 0,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (id > 0) "Ajouter des photos" else "Enregistre la fiche pour ajouter des photos") }

            SectionTitle("Article")
            Field("Nom de l'article *", form.title, { v -> vm.edit { it.copy(title = v) } })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Field("Coût d'achat (€) *", form.cost, { v -> vm.edit { it.copy(cost = v) } }, Modifier.weight(1f), decimal = true)
                Field("Prix affiché (€) *", form.price, { v -> vm.edit { it.copy(price = v) } }, Modifier.weight(1f), decimal = true)
            }
            Field("Prix plancher (€), ton minimum en négociation", form.floorPrice, { v -> vm.edit { it.copy(floorPrice = v) } }, decimal = true)
            val cost = Money.parseEuros(form.cost)
            val price = Money.parseEuros(form.price)
            if (cost != null && price != null) {
                Text(
                    "Marge brute : ${Money.formatEuros(price - cost)}",
                    color = if (price >= cost) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
            }
            // Bénéfice net toutes charges (Coffre#25), au prix affiché et au prix plancher (offre la plus basse acceptée).
            val netSettings by androidx.compose.runtime.remember { context.container().settingsStore.settings }.collectAsStateWithLifecycle()
            if (cost != null && price != null && price > 0) {
                val offerContainer = context.container()
                val offerTerms by androidx.compose.runtime.remember { offerContainer.favoriteOffers.terms }.collectAsStateWithLifecycle(initialValue = null)
                val packaging = offerTerms?.packagingCents ?: netSettings.packagingDefaultCents
                val missing = fr.vintedassistant.mobile.domain.MarginFacts.forecast(cost, netSettings.packedWeightGrams)
                val estimate = "Estimation hors eBay, port payé par l'acheteur, emballage ${Money.formatEuros(packaging)} compris ; " +
                    "la vente enregistrée reprend les frais et l'emballage réels."
                fr.vintedassistant.mobile.ui.screens.NetMarginLine(
                    fr.vintedassistant.mobile.domain.NetMargin.compute(price, cost, 0, packaging, params = netSettings.netMargin), estimate, missing = missing,
                )
                val floor = Money.parseEuros(form.floorPrice)
                if (floor != null && floor in 1 until price) {
                    Text("Au prix plancher (${Money.formatEuros(floor)}) :", style = MaterialTheme.typography.labelMedium)
                    fr.vintedassistant.mobile.ui.screens.NetMarginLine(
                        fr.vintedassistant.mobile.domain.NetMargin.compute(floor, cost, 0, packaging, params = netSettings.netMargin), estimate, missing = missing,
                    )
                }
                val vault = androidx.compose.runtime.remember { fr.vintedassistant.mobile.data.ebay.EbayVault(context) }
                val shipping = fr.vintedassistant.mobile.domain.EbayShipping(vault.freeShippingCents, netSettings.ebayChargedCents, netSettings.ebayLabelCents)
                val sold = if (shipping.offeredCents > 0) fr.vintedassistant.mobile.domain.EbayPricing.withShipping(price, shipping.offeredCents) else price
                Text("Sur eBay, à ${Money.formatEuros(sold)}" + (if (shipping.incomeCents > 0) " + ${Money.formatEuros(shipping.incomeCents)} de port" else ", livraison offerte") + " :", style = MaterialTheme.typography.labelMedium)
                val net = shipping.net(sold, cost, packaging, netSettings.netMargin)
                if (net == null) Text("Coût moyen de l'étiquette à renseigner dans Réglages › Argent.", style = MaterialTheme.typography.bodySmall)
                else fr.vintedassistant.mobile.ui.screens.NetMarginLine(
                    net, "Étiquette ${Money.formatEuros(net.shippingCents)}, distincte du port facturé à l'acheteur, qui compte dans le montant encaissé.",
                    missing = missing,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Field("Marque", form.brand, { v -> vm.edit { it.copy(brand = v) } }, Modifier.weight(1f))
                Field("Taille, dimensions", form.size, { v -> vm.edit { it.copy(size = v) } }, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Field("Catégorie", form.category, { v -> vm.edit { it.copy(category = v) } }, Modifier.weight(1f))
                Field("Couleur", form.color, { v -> vm.edit { it.copy(color = v) } }, Modifier.weight(1f))
            }
            Field("Bénéfice net minimum d'une offre (%), vide : réglage général", form.minNet, { v -> vm.edit { it.copy(minNet = v) } }, decimal = true)
            Field("Matière", form.material, { v -> vm.edit { it.copy(material = v) } })
            Text("État", style = MaterialTheme.typography.labelLarge)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(Conditions.ALL) { c ->
                    FilterChip(
                        selected = form.condition == c,
                        onClick = { vm.edit { it.copy(condition = if (it.condition == c) "" else c) } },
                        label = { Text(c) },
                    )
                }
            }

            SectionTitle("Annonce")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.draft(useAi = false) }, enabled = !busy, modifier = Modifier.weight(1f)) {
                    Text("Rédiger (modèle)")
                }
                Button(onClick = { vm.draft(useAi = true) }, enabled = !busy && aiEnabled, modifier = Modifier.weight(1f)) {
                    Text("Rédiger avec l'IA")
                }
            }
            Field("Description", form.description, { v -> vm.edit { it.copy(description = v) } }, singleLine = false, minLines = 5)
            Field("Mots-clés", form.keywords, { v -> vm.edit { it.copy(keywords = v) } }, singleLine = false)
            Field("Lien de l'annonce Vinted, si elle y est (partage-le depuis Vinted)", form.vintedUrl, { v -> vm.edit { it.copy(vintedUrl = v) } })

            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button(onClick = { vm.save() }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                Text(if (dirty) "Enregistrer la fiche" else "Fiche enregistrée")
            }

            if (id > 0) {
                if (current != null) {
                    SellingPanel(
                        article = current,
                        listings = listings,
                        vintedText = vm.fullDescription(),
                        plainText = form.description.trim(),
                        busy = busy,
                        onPublished = vm::publishOn,
                        onRemoved = vm::removeFrom,
                        onRepublishedVinted = vm::markRepublished,
                        onOpenOpla = {
                            // Fiche modifiée et pas enregistrée : on ne la quitte pas sans le dire.
                            if (dirty) android.widget.Toast.makeText(context, "Enregistre d'abord la fiche.", android.widget.Toast.LENGTH_SHORT).show()
                            else onOpenOpla(id)
                        },
                    )
                    if (current.status == ArticleStatus.ONLINE) ShowcasePanel(current, listings, dirty)
                }

                if (current != null && current.status != ArticleStatus.SOLD) {
                    SectionTitle("Vente")
                    Button(onClick = { saleDialog = true }, modifier = Modifier.fillMaxWidth()) { Text("Marquer comme vendu") }
                }
                if (current != null && current.status == ArticleStatus.SOLD) {
                    // Pièce vendue : la vente qui la tient, et où la corriger (annulation, retour, doublon, mauvaise pièce).
                    val allSales by androidx.compose.runtime.remember { context.container().articleRepository.sales }.collectAsStateWithLifecycle(initialValue = emptyList())
                    val mine = allSales.filter { it.articleId == current.id }.sortedByDescending { it.soldAt }
                    SectionTitle("Vente")
                    if (mine.isEmpty()) {
                        Text("Fiche « Vendu » sans vente enregistrée : enregistre la vente, ou remets la fiche en vente si elle ne l'est pas.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    val day = androidx.compose.runtime.remember { java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM, java.util.Locale.FRANCE) }
                    mine.forEach { s ->
                        Text(
                            "Vendue le ${day.format(java.util.Date(s.soldAt))} sur ${s.platform}, ${Money.formatEuros(s.salePriceCents)}" +
                                (if (s.buyer.isNotBlank()) " à ${s.buyer}" else "") + " • colis : ${s.shippingStatus.label.lowercase()}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Text("Vente annulée, article retourné, vente en double ou mauvaise pièce : onglet Ventes, bouton « Corriger » de la vente.",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(32.dp))
        }
    }
}

@Composable
private fun SaleDialog(defaultPrice: String, onDismiss: () -> Unit, onConfirm: (String, String, String, String, String, String) -> String?) {
    val context = LocalContext.current
    val supplies by androidx.compose.runtime.remember { context.container().supplies.items }.collectAsStateWithLifecycle(initialValue = emptyList())
    val allSales by androidx.compose.runtime.remember { context.container().articleRepository.sales }.collectAsStateWithLifecycle(initialValue = emptyList())
    var packaging by rememberSaveable { mutableStateOf<String?>(null) }
    var price by rememberSaveable { mutableStateOf(defaultPrice) }
    var fees by rememberSaveable { mutableStateOf("") }
    var buyer by rememberSaveable { mutableStateOf("") }
    var platform by rememberSaveable { mutableStateOf(fr.vintedassistant.mobile.domain.SalePlatform.VINTED.name) }
    var payment by rememberSaveable { mutableStateOf("") }
    var problem by rememberSaveable { mutableStateOf<String?>(null) }
    val p = fr.vintedassistant.mobile.domain.SalePlatform.valueOf(platform)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Enregistrer la vente") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                fr.vintedassistant.mobile.ui.screens.PlatformPicker(p, payment.ifBlank { p.payment }) { np, pay ->
                    platform = np.name; payment = pay; packaging = null
                    // Depop : frais proposés d'après le prix (commission et PayPal), seulement si aucun montant n'est saisi.
                    if (np == fr.vintedassistant.mobile.domain.SalePlatform.DEPOP && fees.isBlank()) {
                        Money.parseEuros(price)?.let { fees = Money.formatPlain(fr.vintedassistant.mobile.domain.DepopFees.estimateCents(it)) }
                    }
                }
                // Emballage proposé : une pochette au prix de revient (rien en remise en main propre), modifiable.
                val auto = fr.vintedassistant.mobile.domain.Supplies.packagingCents(supplies, allSales, p.label)
                val shown = packaging ?: Money.formatPlain(auto)
                Field("Prix de vente final (€)", price, { price = it }, decimal = true)
                Field("Frais à ta charge (€) : boost, commission…", fees, { fees = it }, decimal = true)
                if (p == fr.vintedassistant.mobile.domain.SalePlatform.DEPOP) {
                    Text(fr.vintedassistant.mobile.domain.DepopFees.HINT, style = MaterialTheme.typography.labelSmall)
                }
                Field("Emballage (€) : pochette…", shown, { packaging = it }, decimal = true)
                if (packaging == null) Text(fr.vintedassistant.mobile.domain.Supplies.origin(supplies, allSales, p.label), style = MaterialTheme.typography.labelSmall)
                Field("Pseudo de l'acheteur (facultatif)", buyer, { buyer = it })
                problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                problem = onConfirm(price, fees, buyer, p.label, payment.takeIf { it != p.payment }.orEmpty(), packaging ?: Money.formatPlain(fr.vintedassistant.mobile.domain.Supplies.packagingCents(supplies, allSales, p.label)))
            }) { Text("Enregistrer") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } },
    )
}

/** Contrôle de la photo (taille, netteté, luminosité), calculé sur le téléphone ; rien n'est affiché si tout va bien. */
@Composable
private fun PhotoCheck(name: String) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val verdict by androidx.compose.runtime.produceState<fr.vintedassistant.mobile.domain.PhotoQuality.Verdict?>(null, name) {
        value = fr.vintedassistant.mobile.ui.editor.PhotoChecks.verdict(context, name)
    }
    val labels = verdict?.labels().orEmpty()
    if (labels.isNotEmpty()) {
        Text(
            labels.joinToString(", "),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.semantics { contentDescription = "Photo : " + labels.joinToString(", ") },
        )
    }
}

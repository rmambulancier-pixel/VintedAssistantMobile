package fr.vintedassistant.mobile.ui.ebay

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import fr.vintedassistant.mobile.data.ebay.EbayService
import fr.vintedassistant.mobile.domain.Ebay
import fr.vintedassistant.mobile.domain.EbayBulk
import fr.vintedassistant.mobile.domain.Money
import fr.vintedassistant.mobile.domain.SalePlatform
import fr.vintedassistant.mobile.ui.EtalColors
import fr.vintedassistant.mobile.ui.PhotoThumb
import fr.vintedassistant.mobile.ui.PlatformBadge
import fr.vintedassistant.mobile.ui.container
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private enum class Step(val label: String) {
    PREPARING("Préparation…"), READY("Prête"), MISSING("À compléter"), PUBLISHING("Publication…"),
    DONE("En ligne sur eBay"), ERROR("Erreur"), WAITING("En attente (limite eBay)"),
}

/** Une annonce prévue : groupe de fiches, catégorie et caractéristiques trouvées, état. */
private data class Line(
    val group: EbayBulk.Group,
    val elsewhere: List<String>,
    val step: Step = Step.PREPARING,
    val category: Ebay.Category? = null,
    val values: Map<String, String> = emptyMap(),
    val missing: List<String> = emptyList(),
    val message: String? = null,
    val selected: Boolean = true,
    /** Prix de l'annonce eBay (commun à toutes les pièces du modèle). */
    val priceCents: Long = group.priceCents,
)

/**
 * Tout le stock sur eBay : chaque fiche publiable (brouillon ou déjà en vente ailleurs, avec photo et prix) devient
 * une annonce eBay ; les pièces identiques forment une seule annonce à quantité. Étal choisit la catégorie proposée
 * par eBay et remplit les caractéristiques d'après la fiche. Rien ne part avant « Publier » ; une annonce
 * incomplète se termine à la main. [only] : seulement ces fiches (fin de la mise en vente express).
 */
@Composable
fun EbayBulkScreen(only: List<Long>?, modifier: Modifier, onOpenArticle: (Long) -> Unit) {
    val context = LocalContext.current
    val service = remember { context.container().ebay }
    val repo = remember { context.container().articleRepository }
    val scope = rememberCoroutineScope()
    val lines = remember { mutableStateListOf<Line>() }
    var loaded by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf<String?>(null) }
    var complete by remember { mutableStateOf<Line?>(null) }
    var pricing by remember { mutableStateOf<Line?>(null) }

    fun update(id: Long, change: (Line) -> Line) {
        val i = lines.indexOfFirst { it.group.lead.id == id }
        if (i >= 0) lines[i] = change(lines[i])
    }

    if (!service.vault.ready) {
        Column(modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("eBay n'est pas encore prêt", style = MaterialTheme.typography.titleMedium)
            Text("Réglages › eBay : connexion, conditions de vente et lieu d'expédition. Reviens ici ensuite.")
        }
        return
    }

    // Plan figé à l'ouverture, puis catégorie et caractéristiques cherchées pour chaque annonce, l'une après l'autre.
    LaunchedEffect(Unit) {
        val articles = repo.articles.first()
        val listings = repo.platformListings.first()
        val groups = EbayBulk.plan(articles, listings, only?.toSet(), repo.renewals.first())
        lines.clear()
        // Livraison offerte : prix proposé au palier « ,90 » port compris (le prix de la fiche ne paierait pas l'envoi).
        lines.addAll(groups.map { Line(it, EbayBulk.elsewhere(it, listings), priceCents = service.ebayPrice(it.priceCents)) })
        loaded = true
        for (g in groups) {
            val lead = g.lead
            // Modèle déjà en vente sur eBay : ses nouvelles pièces rejoignent l'annonce existante.
            if (g.existingSku != null) {
                update(lead.id) { it.copy(step = Step.READY) }
                continue
            }
            try {
                val prepared = service.prepare(lead)
                val category = prepared.category
                if (category == null) {
                    update(lead.id) { it.copy(step = Step.MISSING, message = "Aucune catégorie proposée par eBay pour ce titre.", selected = false) }
                    continue
                }
                val values = prepared.values
                val missing = prepared.missing
                update(lead.id) {
                    it.copy(
                        step = if (missing.isEmpty()) Step.READY else Step.MISSING, category = category, values = values,
                        missing = missing, selected = missing.isEmpty(),
                    )
                }
            } catch (e: Exception) {
                update(lead.id) { it.copy(step = Step.ERROR, message = e.message, selected = false) }
            }
        }
    }

    /** Publie l'annonce prévue [id] ; renvoie vrai si eBay signale une limite de vente. */
    suspend fun publishLine(id: Long, label: String): Boolean {
        val line = lines.firstOrNull { it.group.lead.id == id } ?: return false
        line.group.existingSku?.let { sku ->
            update(id) { it.copy(step = Step.PUBLISHING, message = label) }
            return try {
                val url = service.addPieces(sku, line.group.pieces)
                update(id) { it.copy(step = Step.DONE, message = url, selected = false) }
                false
            } catch (e: Exception) {
                update(id) { it.copy(step = Step.ERROR, message = Ebay.explain(e.message) ?: e.message) }
                false
            }
        }
        val category = line.category ?: run {
            update(id) { it.copy(step = Step.MISSING, message = "Catégorie à choisir.") }
            return false
        }
        update(id) { it.copy(step = Step.PUBLISHING, message = label) }
        return try {
            val lead = line.group.lead
            val url = service.publish(
                EbayService.Draft(
                    lead = lead, group = line.group.members, title = Ebay.title(lead),
                    descriptionHtml = Ebay.description(lead, lead.description.trim()),
                    categoryId = category.id, aspects = line.values, priceCents = line.priceCents,
                ),
            ) { p -> update(id) { it.copy(message = "$label : $p") } }
            update(id) { it.copy(step = Step.DONE, message = url, selected = false) }
            false
        } catch (e: Exception) {
            val limit = EbayBulk.isLimit(e.message)
            update(id) { it.copy(step = if (limit) Step.WAITING else Step.ERROR, message = Ebay.explain(e.message) ?: e.message) }
            limit
        }
    }

    fun publishAll() {
        running = true
        report = null
        scope.launch {
            var limit = false
            val todo = lines.filter { it.selected && it.step == Step.READY }.map { it.group.lead.id }
            for ((n, id) in todo.withIndex()) {
                if (limit) { update(id) { it.copy(step = Step.WAITING) }; continue }
                limit = publishLine(id, "Annonce ${n + 1} sur ${todo.size}")
            }
            running = false
            val done = lines.count { it.step == Step.DONE }
            val failed = lines.count { it.step == Step.ERROR }
            report = "$done annonce(s) en ligne sur eBay" +
                (if (failed > 0) ", $failed en erreur (bouton « Réessayer »)" else "") +
                (if (limit) ". eBay a signalé une limite de vente : les autres annonces attendent. Les nouveaux comptes sont plafonnés au début ; la limite se relève avec les ventes ou sur demande à eBay." else ".")
        }
    }

    fun retry(id: Long) {
        running = true
        scope.launch {
            publishLine(id, "Nouvel essai")
            running = false
            val done = lines.count { it.step == Step.DONE }
            val failed = lines.count { it.step == Step.ERROR }
            report = "$done annonce(s) en ligne sur eBay" + (if (failed > 0) ", $failed en erreur." else ".")
        }
    }

    complete?.let { line ->
        EbayPublishDialog(line.group.lead, line.group.lead.description.trim(), onDismiss = { complete = null }, priceCents = line.priceCents) { url ->
            update(line.group.lead.id) { it.copy(step = Step.DONE, message = url, selected = false) }
            complete = null
        }
    }

    pricing?.let { line ->
        var text by remember(line.group.lead.id) { mutableStateOf(Money.formatPlain(line.priceCents)) }
        val range = line.group.priceRange
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pricing = null },
            title = { Text("Prix sur eBay") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(line.group.lead.title, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Un seul prix pour les ${line.group.quantity} pièce(s) de ce modèle." +
                            (if (range.first != range.last) " Prix actuels de tes fiches : de ${Money.formatEuros(range.first)} à ${Money.formatEuros(range.last)}." else ""),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    fr.vintedassistant.mobile.ui.Field("Prix (€)", text, { text = it }, decimal = true)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val cents = Money.parseEuros(text)
                    if (cents != null && cents > 0) update(line.group.lead.id) { it.copy(priceCents = cents) }
                    pricing = null
                }) { Text("Valider") }
            },
            dismissButton = { TextButton(onClick = { pricing = null }) { Text("Annuler") } },
        )
    }

    val allArticles by repo.articles.collectAsStateWithLifecycle(initialValue = emptyList())
    val allRows by repo.platformListings.collectAsStateWithLifecycle(initialValue = emptyList())
    val renewals by repo.renewals.collectAsStateWithLifecycle(initialValue = emptyList())
    val duplicates = remember(allArticles, allRows, renewals) { EbayBulk.duplicates(allArticles, allRows, renewals) }
    val ready = lines.count { it.selected && it.step == Step.READY }
    val pieces = lines.filter { it.selected && it.step == Step.READY }.sumOf { it.group.quantity }
    val preparing = lines.count { it.step == Step.PREPARING }
    LazyColumn(modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = EtalColors.platform(SalePlatform.EBAY).copy(alpha = 0.12f)), modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(if (only != null) "Ces fiches sur eBay" else "Tout le stock sur eBay", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Chaque pièce en vente ou prête (photo et prix) devient une annonce eBay, même si elle est déjà sur Vinted ou Leboncoin. " +
                            "Les pièces identiques partagent une annonce à quantité. Catégorie et caractéristiques sont choisies d'après la fiche ; " +
                            "touche une annonce pour la vérifier ou la compléter.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        "Quand une pièce se vend ailleurs, l'annonce eBay baisse en quantité ou se retire toute seule. " +
                            "Quand elle se vend sur eBay, l'Accueil t'indique où la retirer.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (!loaded || preparing > 0) {
                        Text(if (loaded) "Préparation : ${lines.size - preparing}/${lines.size}" else "Recherche des fiches…", style = MaterialTheme.typography.labelMedium)
                        LinearProgressIndicator(
                            progress = { if (lines.isEmpty()) 0f else (lines.size - preparing).toFloat() / lines.size },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    report?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary) }
                    if (duplicates.isNotEmpty()) {
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("${duplicates.size} modèle(s) en double sur eBay", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "Des pièces ajoutées plus tard ont créé une deuxième annonce au lieu de rejoindre la première. " +
                                        "eBay interdit les annonces en double : « Fusionner » retire les annonces en trop et relève la quantité de la principale.",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                Button(onClick = {
                                    running = true
                                    scope.launch {
                                        report = try { "${service.mergeDuplicates()} modèle(s) fusionné(s) : une seule annonce eBay par modèle." }
                                        catch (e: Exception) { "Fusion interrompue : ${Ebay.explain(e.message) ?: e.message}" }
                                        running = false
                                    }
                                }, enabled = !running, modifier = Modifier.fillMaxWidth()) { Text("Fusionner") }
                            }
                        }
                    }
                    Button(
                        onClick = { publishAll() },
                        enabled = !running && ready > 0,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        Text(if (running) "Publication en cours…" else "Publier $ready annonce(s) prête(s) ($pieces pièce(s))")
                    }
                }
            }
        }
        if (loaded && lines.isEmpty()) {
            item {
                Text(
                    "Aucune fiche à publier : toutes les pièces avec photo et prix sont déjà sur eBay, ou il manque des photos.",
                    Modifier.padding(16.dp),
                )
            }
        }
        items(lines, key = { it.group.lead.id }) { line ->
            BulkRow(
                line = line,
                enabled = !running,
                onToggle = { checked -> update(line.group.lead.id) { it.copy(selected = checked) } },
                onComplete = { complete = line },
                onPrice = { pricing = line },
                onRetry = { retry(line.group.lead.id) },
                onOpenArticle = { onOpenArticle(line.group.lead.id) },
            )
        }
        item { Text(" ", Modifier.padding(bottom = 24.dp)) }
    }
}

@Composable
private fun BulkRow(line: Line, enabled: Boolean, onToggle: (Boolean) -> Unit, onComplete: () -> Unit, onPrice: () -> Unit, onRetry: () -> Unit, onOpenArticle: () -> Unit) {
    val lead = line.group.lead
    val color = when (line.step) {
        Step.READY, Step.DONE -> MaterialTheme.colorScheme.primary
        Step.MISSING, Step.WAITING -> MaterialTheme.colorScheme.tertiary
        Step.ERROR -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    ElevatedCard(Modifier.fillMaxWidth().clickable(enabled = enabled && line.step != Step.DONE) { onComplete() }) {
        Row(Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            PhotoThumb(lead.photos.firstOrNull(), size = 56.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(lead.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        Money.formatEuros(line.priceCents) + (if (line.group.quantity > 1) " • quantité ${line.group.quantity}" else ""),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    if (enabled && line.group.existingSku == null && line.step != Step.DONE && line.step != Step.PUBLISHING) {
                        TextButton(onClick = onPrice) { Text("Changer le prix") }
                    }
                }
                if (line.group.existingSku != null) {
                    Text(
                        "Déjà en vente sur eBay : quantité ${line.group.existingQuantity} → ${line.group.existingQuantity + line.group.quantity}",
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
                    )
                }
                val range = line.group.priceRange
                if (range.first != range.last) {
                    Text("Tes fiches : de ${Money.formatEuros(range.first)} à ${Money.formatEuros(range.last)}", style = MaterialTheme.typography.labelSmall)
                }
                if (line.elsewhere.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Déjà sur", style = MaterialTheme.typography.labelSmall)
                        line.elsewhere.forEach { PlatformBadge(it) }
                    }
                }
                line.category?.let { Text(it.path, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1) }
                Text(
                    line.step.label + when {
                        line.step == Step.MISSING && line.missing.isNotEmpty() -> " : " + line.missing.joinToString(", ")
                        line.message != null && line.step != Step.DONE -> " : " + line.message
                        else -> ""
                    },
                    style = MaterialTheme.typography.labelMedium, color = color, maxLines = 5,
                )
                if (line.step == Step.MISSING || line.step == Step.ERROR) {
                    Row {
                        if (line.step == Step.ERROR && (line.category != null || line.group.existingSku != null)) TextButton(onClick = onRetry, enabled = enabled) { Text("Réessayer") }
                        TextButton(onClick = onComplete, enabled = enabled) { Text("Compléter") }
                        TextButton(onClick = onOpenArticle) { Text("Fiche") }
                    }
                }
                if (line.step == Step.DONE && line.message != null) {
                    val context = LocalContext.current
                    TextButton(onClick = { openEbay(context, line.message) }) { Text("Voir l'annonce") }
                }
            }
            if (line.step == Step.READY) Checkbox(checked = line.selected, onCheckedChange = onToggle, enabled = enabled)
            else if (line.step == Step.DONE) Text("✓", color = Color(0xFF2E7D32), style = MaterialTheme.typography.titleLarge)
        }
    }
}

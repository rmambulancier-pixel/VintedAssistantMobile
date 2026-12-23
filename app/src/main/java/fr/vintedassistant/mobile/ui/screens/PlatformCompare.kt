package fr.vintedassistant.mobile.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.vintedassistant.mobile.domain.Article
import fr.vintedassistant.mobile.domain.EbayCheck
import fr.vintedassistant.mobile.domain.Money
import fr.vintedassistant.mobile.domain.PlatformTally
import fr.vintedassistant.mobile.domain.SalePlatform
import fr.vintedassistant.mobile.ui.EtalColors
import fr.vintedassistant.mobile.ui.PhotoThumb
import fr.vintedassistant.mobile.ui.editor.openListing
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Teinte d'une plateforme, éclaircie sur fond sombre pour rester lisible. */
@Composable
fun platformTint(p: SalePlatform): Color {
    val c = EtalColors.platform(p)
    return if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) androidx.compose.ui.graphics.lerp(c, Color.White, 0.35f) else c
}

/**
 * Annonces en ligne par plateforme, comptées comme la plateforme les compte (une annonce eBay à plusieurs pièces
 * compte une fois) : le nombre se compare d'un coup d'œil à celui de l'appli. Toucher une case ouvre la liste.
 */
@Composable
fun PlatformTiles(tallies: List<PlatformTally.Tally>, modifier: Modifier = Modifier, onOpen: ((SalePlatform) -> Unit)? = null) {
    // Cinq plateformes (Depop compris) ne tiennent pas sur une ligne de téléphone : rangées de trois.
    val perRow = if (tallies.size > 4) 3 else tallies.size.coerceAtLeast(1)
    val compact = perRow >= 3
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        tallies.chunked(perRow).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { t -> PlatformTile(t, compact, onOpen, Modifier.weight(1f)) }
                repeat(perRow - row.size) { androidx.compose.foundation.layout.Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun PlatformTile(t: PlatformTally.Tally, compact: Boolean, onOpen: ((SalePlatform) -> Unit)?, modifier: Modifier) {
    val tint = platformTint(t.platform)
    val body: @Composable () -> Unit = {
        Column(Modifier.padding(horizontal = if (compact) 8.dp else 10.dp, vertical = 8.dp)) {
            Text(t.platform.label, style = MaterialTheme.typography.labelMedium, color = tint, fontWeight = FontWeight.Bold, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            val word = if (t.listings > 1) "annonces" else "annonce"
            if (compact) {
                Text("${t.listings}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(word, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("${t.listings}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(word, Modifier.padding(bottom = 3.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            when {
                t.toRemove > 0 -> Text("${t.toRemove} ${PlatformTally.withdraw(t.platform).tile}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold, maxLines = 2)
                t.pieces != t.listings -> Text("pour ${t.pieces} pièce${if (t.pieces > 1) "s" else ""}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    val color = tint.copy(alpha = if (t.listings == 0) 0.06f else 0.12f)
    if (onOpen != null) {
        Surface(onClick = { onOpen(t.platform) }, shape = MaterialTheme.shapes.small, color = color, modifier = modifier) { body() }
    } else {
        Surface(shape = MaterialTheme.shapes.small, color = color, modifier = modifier) { body() }
    }
}

private val DAY = DateTimeFormatter.ofPattern("d MMM", Locale.FRANCE)

private fun since(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate().format(DAY)

/**
 * Comparaison avec une plateforme : chaque annonce qu'Étal croit en ligne, pour la retrouver dans l'appli de la
 * plateforme. Absente : « N'y est plus » la sort d'Étal (la fiche reste, en vente ailleurs ou en brouillon). eBay se
 * relit tout seul par son accès officiel ; Vinted se compare aussi depuis le dressing de Vinted intégré.
 */
@Composable
fun PlatformCompareDialog(
    platform: SalePlatform,
    articles: List<Article>,
    actions: StockActions,
    onDismiss: () -> Unit,
    /** Fiches dont le bijou a un réassort en route (Leboncoin : la pause suffit). */
    restocking: Set<Long> = emptySet(),
) {
    val context = LocalContext.current
    val live = LocalLiveListings.current
    val tally = remember(articles, live, platform) { PlatformTally.of(articles, live).firstOrNull { it.platform == platform } }
    val entries = tally?.entries.orEmpty()
    var confirm by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf<String?>(null) }
    var reviews by remember { mutableStateOf(actions.ebayReview()) }
    val byOffer = reviews.associateBy { it.offerId }
    val tint = platformTint(platform)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                when (entries.size) {
                    0 -> "${platform.label} : aucune annonce"
                    1 -> "${platform.label} : 1 annonce"
                    else -> "${platform.label} : ${entries.size} annonces"
                },
            )
        },
        text = {
            LazyColumn(Modifier.heightIn(max = 560.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            when (platform) {
                                SalePlatform.EBAY -> "Étal relit chaque annonce chez eBay toutes les deux heures : une annonce terminée sort d'Étal, " +
                                    "une quantité trop haute est baissée."
                                SalePlatform.DEPOP -> "Compare avec les articles en vente de ta boutique Depop. Une annonce qui n'y est plus : « N'y est plus » " +
                                    "la sort d'Étal (la fiche reste). Une annonce Depop absente ici : partage son lien vers Étal pour la relier à sa fiche."
                                SalePlatform.VINTED -> "Compare avec les articles actifs de ton dressing. Vinted intégré sait aussi le faire : " +
                                    "ouvre ton dressing, puis « Contrôler mes annonces »."
                                else -> "Compare avec « Mes annonces » de ${platform.label}. Une annonce qui n'y est plus : « N'y est plus »."
                            },
                            style = MaterialTheme.typography.bodySmall,
                        )
                        when (platform) {
                            SalePlatform.EBAY -> actions.checkEbay?.let { check ->
                                FilledTonalButton(
                                    enabled = !busy,
                                    onClick = {
                                        busy = true
                                        report = "Lecture des annonces chez eBay…"
                                        check { text, r -> report = text; reviews = r; busy = false }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                ) { Text(if (busy) "Vérification…" else "Vérifier avec eBay maintenant") }
                            }
                            SalePlatform.VINTED -> OutlinedButton(onClick = { onDismiss(); actions.openVinted() }, modifier = Modifier.fillMaxWidth()) {
                                Text("Ouvrir Vinted intégré")
                            }
                            SalePlatform.DEPOP -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { onDismiss(); actions.openDepop() }, modifier = Modifier.weight(1f)) { Text("Depop intégré") }
                                OutlinedButton(onClick = { openSellerApp(context, platform.label) }, modifier = Modifier.weight(1f)) { Text("Appli Depop") }
                            }
                            else -> OutlinedButton(onClick = { openSellerApp(context, platform.label) }, modifier = Modifier.fillMaxWidth()) {
                                Text("Ouvrir ${platform.label}")
                            }
                        }
                        report?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
                    }
                }
                if (entries.isEmpty()) {
                    item { Text("Plus aucune annonce en ligne sur ${platform.label} d'après Étal.", style = MaterialTheme.typography.bodyMedium) }
                }
                items(entries, key = { it.key }) { e ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 4.dp)) {
                            PhotoThumb(e.photo, size = 52.dp, corner = 10.dp)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(e.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(
                                    listOfNotNull(
                                        e.priceCents?.let { Money.formatEuros(it) },
                                        "depuis le ${since(e.since)}",
                                        e.pieces.takeIf { it > 1 }?.let { "$it pièces" },
                                    ).joinToString(" · "),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (e.soldIds.isNotEmpty()) {
                                    Text(
                                        if (e.pieces > 0) "${e.soldIds.size} vendue(s) : quantité à baisser"
                                        else PlatformTally.withdraw(platform, e.articleIds.any { it in restocking }).line,
                                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold,
                                    )
                                }
                                byOffer[e.offerId]?.let { r -> EbayVerdictLine(r) }
                            }
                        }
                        if (confirm == e.key) {
                            Text(
                                modifier = Modifier.padding(start = 62.dp),
                                text = PlatformTally.withdraw(platform).confirm + (if (e.articleIds.size > 1) " (${e.articleIds.size} pièces)" else ""),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Row(Modifier.padding(start = 62.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilledTonalButton(onClick = { confirm = null; actions.listingGone(e.articleIds, platform.label) }) { Text(PlatformTally.withdraw(platform).ok) }
                                TextButton(onClick = { confirm = null }) { Text("Annuler") }
                            }
                        } else {
                            // Boutons sous le texte de l'annonce, pas sous la photo : ils se lisent avec elle.
                            val pad = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp)
                            Row(Modifier.padding(start = 50.dp), horizontalArrangement = Arrangement.spacedBy(0.dp), verticalAlignment = Alignment.CenterVertically) {
                                TextButton(onClick = { openListing(context, platform, e.url) }, contentPadding = pad) { Text("Ouvrir", color = tint, maxLines = 1) }
                                TextButton(onClick = { onDismiss(); actions.openArticle(e.articleIds.first()) }, contentPadding = pad) { Text("Fiche", maxLines = 1) }
                                val review = byOffer[e.offerId]
                                if (platform == SalePlatform.EBAY && review?.verdict == EbayCheck.Verdict.TOO_FEW) {
                                    TextButton(enabled = !busy, onClick = {
                                        busy = true
                                        actions.alignEbay(e.offerId) { text, r -> report = text; reviews = r; busy = false }
                                    }) { Text("Aligner (${e.pieces})") }
                                }
                                TextButton(onClick = { confirm = e.key }, contentPadding = pad) { Text(PlatformTally.withdraw(platform).button, color = MaterialTheme.colorScheme.error, maxLines = 1, softWrap = false) }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fermer") } },
    )
}

/** Ce qu'eBay a dit de l'annonce au dernier contrôle. */
@Composable
private fun EbayVerdictLine(r: EbayCheck.Review) {
    val ok = r.verdict == EbayCheck.Verdict.OK
    val text = when (r.verdict) {
        EbayCheck.Verdict.OK -> "eBay : en ligne" + (r.available?.let { if (it > 1) ", $it disponibles" else ", $it disponible" } ?: "")
        EbayCheck.Verdict.TOO_FEW -> "eBay en propose ${r.available ?: 0}, Étal en a ${r.pieces}. Une commande pas encore payée en réserve peut-être une : vérifie dans eBay avant d'aligner."
        EbayCheck.Verdict.TOO_MANY -> "eBay en proposait ${r.available}, baissé à ${r.pieces}"
        else -> "eBay : ${r.verdict.label}"
    }
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        fontWeight = if (ok) FontWeight.Normal else FontWeight.Bold,
    )
}

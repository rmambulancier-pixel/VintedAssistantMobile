package fr.vintedassistant.mobile.ui.editor

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import fr.vintedassistant.mobile.domain.Article
import fr.vintedassistant.mobile.domain.ArticleStatus
import fr.vintedassistant.mobile.domain.LeboncoinAd
import fr.vintedassistant.mobile.domain.Money
import fr.vintedassistant.mobile.domain.MultiListing
import fr.vintedassistant.mobile.domain.PlatformListing
import fr.vintedassistant.mobile.domain.SalePlatform
import fr.vintedassistant.mobile.domain.SellerApps
import fr.vintedassistant.mobile.ui.Field
import fr.vintedassistant.mobile.ui.SectionTitle
import fr.vintedassistant.mobile.ui.container
import fr.vintedassistant.mobile.ui.copyToClipboard
import fr.vintedassistant.mobile.ui.screens.openSellerApp
import fr.vintedassistant.mobile.ui.screens.openVinted
import java.text.DateFormat
import kotlinx.coroutines.launch
import java.util.Date
import java.util.Locale

/** Envoie les photos à l'appli de la plateforme si elle est installée, sinon propose le choix de l'appli. */
fun sharePhotosTo(context: Context, platform: SalePlatform, uris: List<Uri>) = sharePhotosTo(context, SellerApps.packageOf(platform.label), uris)

fun sharePhotosTo(context: Context, pkg: String, uris: List<Uri>) {
    if (uris.isEmpty()) {
        Toast.makeText(context, "Aucune photo à partager", Toast.LENGTH_SHORT).show()
        return
    }
    val send = (if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris.first())
    else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris)))
        .setType("image/jpeg").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        context.startActivity(Intent(send).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: Exception) {
        context.startActivity(Intent.createChooser(send, "Envoyer les photos vers…").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/**
 * Mise en vente sur chaque plateforme : textes adaptés, photos, ouverture de l'appli, et suivi « publiée » /
 * « retirée ». Fiche vendue : liste des annonces encore en ligne ailleurs, à retirer.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SellingPanel(
    article: Article,
    listings: List<PlatformListing>,
    vintedText: String,
    /** Description seule, sans la ligne de mots-clés (inutile hors Vinted). */
    plainText: String,
    busy: Boolean,
    onPublished: (platform: String, priceCents: Long?, url: String) -> Unit,
    onRemoved: (platform: String) -> Unit,
    onRepublishedVinted: () -> Unit,
    /** Ouvre « Opla intégré » sur cette fiche (le site Opla dans Étal). */
    onOpenOpla: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val dateFormat = DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.FRANCE)
    var selected by rememberSaveable { mutableStateOf(SalePlatform.VINTED.name) }
    var publishDialog by rememberSaveable { mutableStateOf(false) }
    val platform = SalePlatform.valueOf(selected)
    val row = listings.firstOrNull { SalePlatform.of(it.platform) == platform }
    val live = listings.filter { it.live }

    // Vendue : les annonces encore en ligne ailleurs doivent être retirées (sinon deux acheteurs pour une pièce).
    if (article.status == ArticleStatus.SOLD && live.isNotEmpty()) {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Vendue : à retirer ailleurs", style = MaterialTheme.typography.titleSmall)
                live.forEach { l ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Encore en ligne sur ${l.platform}", Modifier.weight(1f).padding(top = 12.dp), style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = { openListing(context, SalePlatform.of(l.platform), l.url.ifBlank { article.vintedUrl }) }) { Text("Ouvrir") }
                        TextButton(onClick = { onRemoved(l.platform) }, enabled = !busy) { Text("C'est retiré") }
                    }
                }
            }
        }
    }

    SectionTitle("Mise en vente")
    Text(
        if (live.isEmpty()) "En vente nulle part pour l'instant."
        else "En ligne sur : " + live.joinToString(", ") { it.platform },
        style = MaterialTheme.typography.bodySmall,
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        MultiListing.PLATFORMS.forEach { p ->
            val on = live.any { SalePlatform.of(it.platform) == p }
            FilterChip(selected = p == platform, onClick = { selected = p.name }, label = { Text((if (on) "● " else "") + p.label) })
        }
    }
    Text(
        when {
            row == null -> "Pas encore publiée sur ${platform.label}."
            row.live -> "En ligne sur ${platform.label} depuis le ${dateFormat.format(Date(row.publishedAt))}" +
                (row.priceCents?.let { " à ${Money.formatEuros(it)}" } ?: "") + "."
            else -> "Retirée de ${platform.label} le ${dateFormat.format(Date(row.removedAt ?: row.publishedAt))}."
        },
        style = MaterialTheme.typography.bodyMedium,
    )
    if (platform == SalePlatform.LEBONCOIN) {
        Text(
            "Texte adapté : sans hashtags, prix en euros entiers (${LeboncoinAd.euros(article.priceCents)} €), état précisé. " + LeboncoinAd.shippingLine(platform),
            style = MaterialTheme.typography.bodySmall,
        )
    }
    if (platform == SalePlatform.OPLA) {
        Text(
            "Même titre et même prix que sur Vinted, description sans hashtags. « Opla intégré » ouvre le site Opla dans Étal " +
                "et y propose les photos de la fiche. Pour l'appli Opla, « Photos dans la galerie » les met dans l'album Étal. " +
                "Opla n'autorise aucun outil à publier à ta place : tu colles et tu publies toi-même.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
    val title = when (platform) {
        SalePlatform.VINTED -> article.title.trim()
        SalePlatform.OPLA -> fr.vintedassistant.mobile.domain.OplaAd.title(article)
        SalePlatform.DEPOP -> fr.vintedassistant.mobile.domain.DepopAd.title(article)
        else -> LeboncoinAd.from(article.copy(description = plainText)).title
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { copyToClipboard(context, "Titre", title) }, modifier = Modifier.weight(1f)) { Text("Copier le titre") }
        OutlinedButton(
            onClick = {
                copyToClipboard(context, "Description", when (platform) {
                    SalePlatform.VINTED -> vintedText
                    SalePlatform.OPLA -> fr.vintedassistant.mobile.domain.OplaAd.description(article.copy(description = vintedText))
                    SalePlatform.DEPOP -> fr.vintedassistant.mobile.domain.DepopAd.description(vintedText)
                    else -> LeboncoinAd.from(article.copy(description = plainText), today = java.time.LocalDate.now(), platform = platform).description
                })
            },
            modifier = Modifier.weight(1f),
        ) { Text("Copier la description") }
    }
    val galleryScope = androidx.compose.runtime.rememberCoroutineScope()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (platform == SalePlatform.OPLA && onOpenOpla != null) {
            OutlinedButton(onClick = onOpenOpla, modifier = Modifier.weight(1f)) { Text("Opla intégré") }
        } else {
            OutlinedButton(onClick = { openListing(context, platform, row?.url.orEmpty().ifBlank { if (platform == SalePlatform.VINTED) article.vintedUrl else "" }) }, modifier = Modifier.weight(1f)) {
                Text("Ouvrir ${platform.label.substringBefore(' ')}")
            }
        }
        if (platform == SalePlatform.OPLA) {
            // L'appli Opla n'apparaît pas dans le menu de partage : les photos passent par la galerie.
            OutlinedButton(enabled = article.photos.isNotEmpty(), onClick = {
                val store = context.container().photoStore
                galleryScope.launch {
                    val n = fr.vintedassistant.mobile.data.files.Gallery.save(context, article.photos.map { store.file(it) })
                    android.widget.Toast.makeText(
                        context,
                        if (n == 0) "Photos non copiées" else "${if (n == 1) "1 photo" else "$n photos"} dans la galerie, album ${fr.vintedassistant.mobile.data.files.Gallery.ALBUM}",
                        android.widget.Toast.LENGTH_SHORT,
                    ).show()
                }
            }, modifier = Modifier.weight(1f)) { Text("Photos dans la galerie") }
        } else {
            OutlinedButton(onClick = {
                val store = context.container().photoStore
                sharePhotosTo(context, platform, article.photos.map { store.shareUri(it) })
            }, modifier = Modifier.weight(1f)) { Text("Photos vers l'appli") }
        }
    }
    // eBay par l'API : publication et retrait depuis la fiche.
    val ebay = remember { context.container().ebay }
    val ebayScope = androidx.compose.runtime.rememberCoroutineScope()
    var ebayPublish by rememberSaveable { mutableStateOf(false) }
    var ebayInfo by rememberSaveable { mutableStateOf<String?>(null) }
    val apiEbay = platform == SalePlatform.EBAY && ebay.vault.ready
    if (platform == SalePlatform.EBAY) {
        Text(
            if (ebay.vault.ready) "eBay connecté : publication et retrait directement d'ici ; les ventes eBay s'enregistrent toutes seules."
            else "Pour publier d'ici, configurez eBay dans Réglages › eBay. En attendant : copier, coller, « C'est publié ».",
            style = MaterialTheme.typography.bodySmall,
        )
        ebayInfo?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
    }
    if (ebayPublish) {
        fr.vintedassistant.mobile.ui.ebay.EbayPublishDialog(article, plainText, onDismiss = { ebayPublish = false }) { url ->
            ebayPublish = false
            ebayInfo = "Annonce eBay en ligne : $url"
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (apiEbay && row?.live == true) {
            OutlinedButton(onClick = {
                ebayInfo = "Retrait en cours…"
                ebayScope.launch {
                    ebayInfo = runCatching { ebay.withdraw(article.id); "Annonce eBay retirée." }.getOrElse { it.message ?: "Retrait impossible." }
                }
            }, enabled = !busy, modifier = Modifier.weight(1f)) { Text("Retirer d'eBay") }
        } else if (apiEbay && article.status != ArticleStatus.SOLD) {
            Button(onClick = { ebayPublish = true }, enabled = !busy && article.photos.isNotEmpty(), modifier = Modifier.weight(1f)) { Text("Publier sur eBay…") }
        } else if (row?.live == true) {
            OutlinedButton(onClick = { onRemoved(platform.label) }, enabled = !busy, modifier = Modifier.weight(1f)) { Text("C'est retiré") }
            if (platform == SalePlatform.VINTED) {
                OutlinedButton(onClick = onRepublishedVinted, enabled = !busy, modifier = Modifier.weight(1f)) { Text("C'est republié") }
            } else {
                OutlinedButton(onClick = { publishDialog = true }, enabled = !busy, modifier = Modifier.weight(1f)) { Text("Prix ou lien") }
            }
        } else if (article.status != ArticleStatus.SOLD) {
            Button(onClick = { publishDialog = true }, enabled = !busy, modifier = Modifier.weight(1f)) { Text("C'est publié sur ${platform.label.substringBefore(' ')}") }
        }
    }

    if (publishDialog) {
        var price by rememberSaveable(selected) { mutableStateOf(Money.formatPlain(row?.priceCents ?: MultiListing.suggestedPriceCents(platform, article))) }
        var url by rememberSaveable(selected) { mutableStateOf(row?.url ?: if (platform == SalePlatform.VINTED) article.vintedUrl else "") }
        var error by rememberSaveable { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { publishDialog = false },
            title = { Text("Publiée sur ${platform.label}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Field("Prix affiché sur ${platform.label} (€)", price, { price = it }, decimal = true)
                    Field("Lien de l'annonce (facultatif)", url, { url = it })
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val cents = if (price.isBlank()) null else Money.parseEuros(price)
                    if (price.isNotBlank() && (cents == null || cents <= 0)) error = "Prix invalide (exemple : 10)."
                    else { publishDialog = false; onPublished(platform.label, cents, url) }
                }) { Text("Enregistrer") }
            },
            dismissButton = { TextButton(onClick = { publishDialog = false }) { Text("Annuler") } },
        )
    }
}

/** Ouvre une annonce dans l'appli de sa plateforme (ou le navigateur), sinon l'appli elle-même. */
fun openListing(context: Context, platform: SalePlatform, url: String) {
    when {
        platform == SalePlatform.VINTED -> openVinted(context, url.ifBlank { null })
        url.startsWith("https://") -> try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            openSellerApp(context, platform.label)
        }
        else -> openSellerApp(context, platform.label)
    }
}

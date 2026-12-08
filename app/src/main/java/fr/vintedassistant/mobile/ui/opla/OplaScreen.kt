package fr.vintedassistant.mobile.ui.opla

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.vintedassistant.mobile.domain.Article
import fr.vintedassistant.mobile.domain.Money
import fr.vintedassistant.mobile.domain.OplaAd
import fr.vintedassistant.mobile.domain.OplaPlan
import fr.vintedassistant.mobile.domain.PlatformTally
import fr.vintedassistant.mobile.domain.SalePlatform
import fr.vintedassistant.mobile.ui.MessageCard
import fr.vintedassistant.mobile.ui.PhotoThumb
import fr.vintedassistant.mobile.ui.container
import fr.vintedassistant.mobile.ui.copyToClipboard
import fr.vintedassistant.mobile.ui.editor.sharePhotosTo
import fr.vintedassistant.mobile.ui.screens.LocalLiveListings
import fr.vintedassistant.mobile.ui.screens.openSellerApp
import fr.vintedassistant.mobile.ui.screens.platformTint
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val DAY = DateTimeFormatter.ofPattern("d MMM", Locale.FRANCE)

/**
 * « Opla intégré » : chaque bijou en stock préparé pour l'appli Opla (photos, titre, description, prix), publié par
 * l'utilisateur lui-même. Opla interdit tout logiciel qui publie, modifie ou republie à la place de l'utilisateur sans
 * son accord écrit (conditions d'utilisation, article 17) : Étal ne touche pas au compte Opla, il prépare et note.
 */
@Composable
fun OplaScreen(
    articles: List<Article>?,
    modifier: Modifier,
    onOpenArticle: (Long) -> Unit,
    onPublished: (Long) -> Unit,
    onGone: (List<Long>) -> Unit,
    message: String? = null,
    onDismissMessage: () -> Unit = {},
    /** Bijou déplié à l'ouverture (captures d'écran). */
    initialOpen: String? = null,
) {
    val context = LocalContext.current
    val live = LocalLiveListings.current
    val plan = remember(articles, live) { articles?.let { OplaPlan.of(it, live) } }
    var open by rememberSaveable { mutableStateOf(initialOpen) }
    var confirm by rememberSaveable { mutableStateOf<String?>(null) }
    val tint = platformTint(SalePlatform.OPLA)

    LazyColumn(modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        message?.let { item { MessageCard(it, onDismissMessage) } }
        item {
            Surface(color = tint.copy(alpha = 0.10f), shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Étal prépare chaque annonce : photos, titre, description, prix. Tu la publies dans l'appli Opla, " +
                            "puis « C'est publié ».",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        "Opla interdit qu'un logiciel publie, modifie ou republie à ta place sans son accord écrit " +
                            "(conditions d'utilisation, article 17) : Étal ne touche pas à ton compte Opla.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = { openSellerApp(context, SalePlatform.OPLA.label) },
                        colors = ButtonDefaults.buttonColors(containerColor = tint, contentColor = Color.White),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Ouvrir Opla") }
                }
            }
        }
        if (plan == null) {
            item { CircularProgressIndicator(Modifier.padding(16.dp)) }
            return@LazyColumn
        }

        if (plan.toRemove.isNotEmpty()) {
            item { Section("Vendues, encore sur Opla", plan.toRemove.size, MaterialTheme.colorScheme.error) }
            items(plan.toRemove, key = { "r" + it.key }) { e ->
                LiveRow(e, sold = true, confirming = confirm == e.key, onConfirm = { confirm = e.key }, onCancel = { confirm = null },
                    onGone = { confirm = null; onGone(e.articleIds) }, onOpenArticle = onOpenArticle)
            }
        }

        item { Section("À publier sur Opla", plan.toPublish.size, tint) }
        if (plan.toPublish.isEmpty()) {
            item { Text("Tous tes bijoux en stock sont sur Opla.", style = MaterialTheme.typography.bodyMedium) }
        }
        items(plan.toPublish, key = { "p" + it.key }) { m ->
            ModelCard(m, expanded = open == m.key, onToggle = { open = if (open == m.key) null else m.key }, onPublished = {
                open = null
                onPublished(m.lead.id)
            })
        }

        item { Section("En ligne sur Opla", plan.live.size, MaterialTheme.colorScheme.primary) }
        if (plan.live.isEmpty()) {
            item { Text("Aucune annonce Opla notée pour l'instant.", style = MaterialTheme.typography.bodyMedium) }
        }
        items(plan.live, key = { "l" + it.key }) { e ->
            LiveRow(e, sold = false, confirming = confirm == e.key, onConfirm = { confirm = e.key }, onCancel = { confirm = null },
                onGone = { confirm = null; onGone(e.articleIds) }, onOpenArticle = onOpenArticle)
        }
        item { Text(" ", Modifier.padding(bottom = 24.dp)) }
    }
}

@Composable
private fun Section(title: String, count: Int, color: Color) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        Text("$count", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = color)
    }
}

/** Un bijou à publier : replié, sa photo et son prix ; déplié, les quatre gestes pour le mettre sur Opla. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelCard(m: OplaPlan.Model, expanded: Boolean, onToggle: () -> Unit, onPublished: () -> Unit) {
    val context = LocalContext.current
    val a = m.lead
    ElevatedCard(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PhotoThumb(a.photos.firstOrNull(), size = 56.dp, corner = 10.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(OplaAd.title(a), style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    Money.formatEuros(a.priceCents) + if (m.pieces.size > 1) " · ${m.pieces.size} pièces identiques" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(if (expanded) "Fermer" else "Préparer", style = MaterialTheme.typography.labelLarge, color = platformTint(SalePlatform.OPLA))
        }
        if (!expanded) return@ElevatedCard
        HorizontalDivider(Modifier.padding(horizontal = 12.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Step("1", "Les photos") {
                FilledTonalButton(
                    enabled = a.photos.isNotEmpty(),
                    onClick = {
                        val store = context.container().photoStore
                        sharePhotosTo(context, SalePlatform.OPLA, a.photos.map { store.shareUri(it) })
                    },
                ) { Text(if (a.photos.isEmpty()) "Pas de photo" else "Envoyer les ${a.photos.size} photos à Opla") }
            }
            Step("2", "Le texte, à coller champ par champ") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedButton(onClick = { copyToClipboard(context, "Titre", OplaAd.title(a)) }) { Text("Titre") }
                    OutlinedButton(onClick = { copyToClipboard(context, "Description", OplaAd.description(a)) }) { Text("Description") }
                    OutlinedButton(onClick = { copyToClipboard(context, "Prix", OplaAd.price(a)) }) { Text("Prix ${OplaAd.price(a)} €") }
                }
            }
            Step("3", "Publie dans Opla") {
                OutlinedButton(onClick = { openSellerApp(context, SalePlatform.OPLA.label) }) { Text("Ouvrir Opla") }
            }
            Step("4", "Note-le ici") {
                Button(onClick = onPublished) { Text("C'est publié sur Opla") }
            }
            if (m.pieces.size > 1) {
                Text(
                    "Une annonce pour les ${m.pieces.size} pièces : quand une se vend ailleurs, l'annonce Opla passe sur la suivante.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun Step(number: String, title: String, content: @Composable () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Surface(shape = MaterialTheme.shapes.small, color = platformTint(SalePlatform.OPLA).copy(alpha = 0.14f)) {
            Text(number, Modifier.padding(horizontal = 9.dp, vertical = 3.dp), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold,
                color = platformTint(SalePlatform.OPLA))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge)
            content()
        }
    }
}

/** Annonce Opla notée en ligne ; vendue : à retirer d'Opla. */
@Composable
private fun LiveRow(
    e: PlatformTally.Entry,
    sold: Boolean,
    confirming: Boolean,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    onGone: () -> Unit,
    onOpenArticle: (Long) -> Unit,
) {
    val context = LocalContext.current
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                PhotoThumb(e.photo, size = 48.dp, corner = 10.dp)
                Column(Modifier.weight(1f)) {
                    Text(e.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOfNotNull(
                            e.priceCents?.let { Money.formatEuros(it) },
                            "depuis le " + Instant.ofEpochMilli(e.since).atZone(ZoneId.systemDefault()).toLocalDate().format(DAY),
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (sold) {
                        Text("Vendue : retire l'annonce dans Opla", style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                    }
                }
            }
            if (confirming) {
                Text(
                    if (sold) "Annonce retirée d'Opla ?" else "Sortir cette annonce d'Étal ? La fiche reste en stock, en vente ailleurs ou en brouillon.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = onGone) { Text(if (sold) "Oui, c'est retiré" else "Oui, elle n'y est plus") }
                    TextButton(onClick = onCancel) { Text("Annuler") }
                }
            } else {
                Row(Modifier.padding(start = 52.dp)) {
                    TextButton(onClick = { openSellerApp(context, SalePlatform.OPLA.label) }) { Text("Ouvrir Opla", color = platformTint(SalePlatform.OPLA)) }
                    TextButton(onClick = { onOpenArticle(e.articleIds.first()) }) { Text("Fiche") }
                    TextButton(onClick = onConfirm) {
                        Text(if (sold) "C'est retiré" else "N'y est plus", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}

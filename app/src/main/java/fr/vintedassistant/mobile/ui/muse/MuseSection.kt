package fr.vintedassistant.mobile.ui.muse

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import fr.vintedassistant.mobile.VintedBoostApp
import fr.vintedassistant.mobile.data.muse.MuseLink
import fr.vintedassistant.mobile.data.muse.MuseSyncWorker
import fr.vintedassistant.mobile.domain.MuseCsv
import fr.vintedassistant.mobile.ui.SwitchRow
import fr.vintedassistant.mobile.ui.container
import fr.vintedassistant.mobile.ui.copyToClipboard
import fr.vintedassistant.mobile.ui.screens.appVersion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"

private fun when_(at: Long) = SimpleDateFormat("d MMM 'à' HH'h'mm", Locale.FRANCE).format(Date(at))

/** Réglages › Mes données : tout ce qui relie Étal à Muse (Drive, import de modifications, Tailscale). */
@Composable
fun MuseSection(onMessage: (String) -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as VintedBoostApp
    val link = context.container().muse
    val importer = context.container().museImporter
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var zipName by remember { mutableStateOf(link.zipUri?.let { displayName(context, it) }) }
    var syncOn by remember { mutableStateOf(link.syncEnabled) }
    var serverOn by remember { mutableStateOf(link.serverEnabled) }
    var preview by remember { mutableStateOf<Preview?>(null) }
    val sync by link.sync.collectAsStateWithLifecycle()
    val proposals by importer.proposals.collectAsStateWithLifecycle()
    val journal by importer.journal.collectAsStateWithLifecycle()

    fun send(uri: Uri) {
        busy = true
        scope.launch {
            try {
                val file = context.container().dataExport.build(appVersion(context))
                withContext(Dispatchers.IO) { link.overwrite(uri, file) }
                link.lastFullAt = System.currentTimeMillis()
                onMessage("Export envoyé dans ${zipName ?: "le fichier choisi"}.")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                onMessage("Envoi impossible : ${e.message ?: e.javaClass.simpleName}. Choisis de nouveau le fichier si besoin.")
            } finally { busy = false }
        }
    }

    val pickZip = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) { link.keep(uri); link.zipUri = uri; zipName = displayName(context, uri); send(uri) }
    }
    val pickEvents = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            link.keep(uri); link.eventsUri = uri; link.syncEnabled = true; syncOn = true
            MuseSyncWorker.schedule(context); MuseSyncWorker.now(context, force = true)
            if (link.zipUri == null) onMessage("Choisis aussi le fichier ZIP avec « Envoyer vers Drive ».")
        }
    }
    val openCsv = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val text = runCatching { withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } } }.getOrNull()
            if (text == null) { onMessage("Fichier illisible."); return@launch }
            val name = displayName(context, uri) ?: MuseCsv.FILE_NAME
            preview = Preview(text, name, importer.plan(text), null)
        }
    }

    // ---------- Drive ----------
    OutlinedButton(
        enabled = !busy,
        onClick = { link.zipUri?.let(::send) ?: pickZip.launch("etal-export.zip") },
        modifier = Modifier.fillMaxWidth(),
    ) { Text(if (busy) "Envoi…" else "Envoyer vers Drive") }
    Text(
        (zipName?.let { "Fichier : $it, remplacé à chaque envoi. " } ?: "La première fois, choisis Drive puis un dossier dédié (par exemple « Étal pour Muse ») : le même fichier sera ensuite remplacé à chaque envoi. ") +
            "Même contenu que l'export ZIP (format 3 : fournitures, descriptions complètes, adresses des annonces), sans pseudos d'acheteurs, notes de vente ni photos.",
        style = MaterialTheme.typography.bodySmall,
    )
    if (zipName != null) TextButton(onClick = { pickZip.launch("etal-export.zip") }) { Text("Changer de fichier") }

    SwitchRow(
        "Synchronisation automatique vers Drive", syncOn,
        { on ->
            if (on && link.eventsUri == null) pickEvents.launch("evenements.json")
            else {
                link.syncEnabled = on; syncOn = on
                if (on) { MuseSyncWorker.schedule(context); MuseSyncWorker.now(context, force = true) } else MuseSyncWorker.cancel(context)
            }
        },
        hint = "Déclenchée par les changements (vente, achat, ajout, prix, statut, quantité, annonce), 30 s après le dernier, " +
            "et au moins une fois par jour : ce n'est pas un flux continu. Sans réseau, nouvel essai automatique.",
    )
    sync?.let { s ->
        Text("${if (s.ok) "✓" else "⚠"} ${when_(s.at)} : ${s.text}", style = MaterialTheme.typography.bodySmall,
            color = if (s.ok) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
    }
    if (syncOn) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = { MuseSyncWorker.now(context, force = true); onMessage("Synchronisation demandée.") }) { Text("Synchroniser maintenant") }
        TextButton(onClick = { pickEvents.launch("evenements.json") }) { Text("Changer evenements.json") }
    }

    // ---------- Import ----------
    OutlinedButton(onClick = { openCsv.launch(arrayOf("text/*", "text/csv", "text/comma-separated-values", "application/octet-stream")) }, modifier = Modifier.fillMaxWidth()) {
        Text("Importer les modifications de Muse")
    }
    Text(
        "Ouvre ${MuseCsv.FILE_NAME} (dans Drive). Tu vois chaque modification avant de confirmer ; une ligne fautive et rien n'est appliqué. " +
            "Aucune fiche, vente ou annonce n'est supprimée, et le prix d'un article vendu ne change pas. Sauvegarde complète avant chaque import.",
        style = MaterialTheme.typography.bodySmall,
    )
    proposals.forEach { p ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Proposition de ${p.from}, ${when_(p.receivedAt)}", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(top = 12.dp))
            TextButton(onClick = {
                scope.launch {
                    val text = withContext(Dispatchers.IO) { p.file.readText() }
                    preview = Preview(text, p.from, importer.plan(text), p)
                }
            }) { Text("Voir") }
        }
    }
    if (journal.isNotEmpty()) {
        var showJournal by remember { mutableStateOf(false) }
        TextButton(onClick = { showJournal = !showJournal }) { Text(if (showJournal) "Masquer le journal des imports" else "Journal des imports (${journal.size})") }
        if (showJournal) journal.take(10).forEach { imp ->
            Text("${when_(imp.at)} · ${imp.source} · sauvegarde : ${imp.backup}", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 6.dp))
            imp.entries.forEach { e ->
                Row(Modifier.fillMaxWidth()) {
                    Text("${e.title} : ${fr.vintedassistant.mobile.domain.BatchCsv.diff(e.before, e.after).joinToString(", ")}",
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f).padding(top = 12.dp))
                    if (e.undoneAt != null) Text("annulée", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 12.dp))
                    else TextButton(onClick = {
                        scope.launch {
                            onMessage(if (importer.undo(imp.id, e.articleId)) "« ${e.title} » remise comme avant."
                            else "« ${e.title} » a changé depuis : annulation refusée pour ne rien écraser.")
                        }
                    }) { Text("Annuler") }
                }
            }
        }
    }

    // ---------- Tailscale ----------
    var localDenied by remember { mutableStateOf(false) }
    val askLocal = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        localDenied = !granted
        app.museServer.restart()
    }
    SwitchRow(
        "Accès direct de Muse (Tailscale)", serverOn,
        { on ->
            link.serverEnabled = on; serverOn = on
            if (on) {
                app.museServer.start()
                if (android.os.Build.VERSION.SDK_INT >= 37 &&
                    context.checkSelfPermission(LOCAL_NETWORK) != android.content.pm.PackageManager.PERMISSION_GRANTED
                ) askLocal.launch(LOCAL_NETWORK)
            } else app.museServer.stop()
        },
        hint = "Serveur local qui n'écoute que sur l'adresse Tailscale du téléphone, avec un jeton. Actif seulement pendant que l'appli tourne.",
    )
    if (serverOn && localDenied) Text(
        "Accès au réseau local refusé : Android 17 peut alors bloquer les connexions de Muse. Autorise-le dans Paramètres › Applis › Étal › Autorisations (Appareils à proximité).",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
    )
    if (serverOn) TailscalePanel(link, app, onMessage)

    preview?.let { p ->
        PreviewDialog(p, onDismiss = { preview = null }, onDiscard = p.proposal?.let { pr -> { importer.discard(pr); preview = null; onMessage("Proposition écartée.") } }) {
            scope.launch {
                try {
                    val imp = importer.apply(p.text, p.source, appVersion(context))
                    p.proposal?.let(importer::discard)
                    onMessage("${imp.entries.size} fiche(s) modifiée(s). Sauvegarde : ${imp.backup}")
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    onMessage("Rien n'a été appliqué : ${e.message ?: e.javaClass.simpleName}")
                }
                preview = null
            }
        }
    }
}

private data class Preview(val text: String, val source: String, val plan: MuseCsv.Plan, val proposal: fr.vintedassistant.mobile.data.muse.MuseImporter.Proposal?)

@Composable
private fun PreviewDialog(p: Preview, onDismiss: () -> Unit, onDiscard: (() -> Unit)?, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (p.plan.accepted) "${p.plan.lines.size} fiche(s) à modifier" else "Import refusé") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (p.plan.problems.isNotEmpty()) {
                    Text("Rien ne sera appliqué tant que ces lignes ne sont pas corrigées :", color = MaterialTheme.colorScheme.error)
                    p.plan.problems.forEach { Text("Ligne ${it.line} : ${it.message}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                    HorizontalDivider()
                }
                p.plan.lines.forEach { l ->
                    Text("Ligne ${l.line} · ${l.title}", style = MaterialTheme.typography.labelLarge)
                    l.columns.forEach { col ->
                        Text("$col : ${MuseCsv.display(l.before, col)} → ${MuseCsv.display(l.after, col)}", style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (p.plan.unchanged > 0) Text("${p.plan.unchanged} ligne(s) sans changement.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { if (p.plan.accepted) Button(onClick = onConfirm) { Text("Sauvegarder puis appliquer") } },
        dismissButton = {
            Row {
                if (onDiscard != null) TextButton(onClick = onDiscard) { Text("Écarter") }
                TextButton(onClick = onDismiss) { Text("Fermer") }
            }
        },
    )
}

@Composable
private fun TailscalePanel(link: MuseLink, app: VintedBoostApp, onMessage: (String) -> Unit) {
    val context = LocalContext.current
    val server by link.server.collectAsStateWithLifecycle()
    val client by link.client.collectAsStateWithLifecycle()
    var showToken by remember { mutableStateOf(false) }
    var confirmRegen by remember { mutableStateOf(false) }
    var refresh by remember { mutableStateOf(0) }
    val address = remember(server, refresh) { app.museServer.address() }
    Column(Modifier.padding(start = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Adresse : " + (address?.let { "http://$it:${link.port}" } ?: "Tailscale non connecté sur ce téléphone"), style = MaterialTheme.typography.bodyMedium)
        server?.let { Text("Serveur, ${when_(it.at)} : ${it.text}", style = MaterialTheme.typography.bodySmall) }
        Text("Dernière connexion de Muse : " + (client?.let { "${when_(it.at)}, ${if (it.ok) "réussie" else "refusée"} (${it.text})" } ?: "aucune"),
            style = MaterialTheme.typography.bodySmall)
        Text("Jeton : " + if (showToken) link.token() else "••••••••", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { showToken = !showToken }) { Text(if (showToken) "Masquer" else "Afficher") }
            TextButton(onClick = { copyToClipboard(context, "Jeton Muse", link.token()) }) { Text("Copier") }
            TextButton(onClick = { confirmRegen = true }) { Text("Nouveau jeton") }
        }
        var showLog by remember { mutableStateOf(false) }
        TextButton(onClick = { showLog = !showLog; refresh++ }) { Text(if (showLog) "Masquer le journal d'accès" else "Journal d'accès") }
        if (showLog) {
            val lines = remember(refresh) { app.museServer.accessLog(30) }
            if (lines.isEmpty()) Text("Aucun accès.", style = MaterialTheme.typography.bodySmall)
            lines.forEach { o ->
                Text("${when_(o.optLong("at"))} · ${o.optString("ip")} · ${o.optString("method")} ${o.optString("path")} → ${o.optInt("code")}",
                    style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            }
        }
    }
    if (confirmRegen) AlertDialog(
        onDismissRequest = { confirmRegen = false },
        title = { Text("Nouveau jeton ?") },
        text = { Text("L'ancien jeton cesse de marcher tout de suite : il faudra donner le nouveau à Muse.") },
        confirmButton = { Button(onClick = { link.regenerateToken(); confirmRegen = false; showToken = true; onMessage("Nouveau jeton créé.") }) { Text("Remplacer") } },
        dismissButton = { TextButton(onClick = { confirmRegen = false }) { Text("Annuler") } },
    )
}

private fun displayName(context: android.content.Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }
}.getOrNull()

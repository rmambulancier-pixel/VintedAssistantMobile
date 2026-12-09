package fr.vintedassistant.mobile.ui.screens

import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import fr.vintedassistant.mobile.MainActivity
import fr.vintedassistant.mobile.data.Backup
import fr.vintedassistant.mobile.reminders.AutoBackup
import fr.vintedassistant.mobile.ui.SectionTitle
import fr.vintedassistant.mobile.ui.container
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** Réglages : sauvegarde complète, envoi vers Drive ou e-mail, restauration. */
@Composable
fun BackupSection(onMessage: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf<String?>(null) }
    var last by remember { mutableStateOf(AutoBackup.last(context)) }
    var prepared by remember { mutableStateOf<Backup.Info?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val format = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.FRANCE) }

    fun task(label: String, block: suspend () -> Unit) {
        busy = label
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalArgumentException) {
                error = e.message ?: "Fichier refusé."
            } catch (e: Exception) {
                error = "Opération impossible : ${e.message ?: e.javaClass.simpleName}."
            } finally {
                busy = null
            }
        }
    }

    // Sauvegarde chiffrée : mot de passe demandé pour l'envoi, ou à la restauration d'un fichier chiffré.
    var askPassword by remember { mutableStateOf<String?>(null) } // "envoi" ou "restauration"
    var encryptedUri by remember { mutableStateOf<android.net.Uri?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) task("Lecture…") {
            val head = context.contentResolver.openInputStream(uri)?.use { it.readNBytesCompat(16) } ?: throw IllegalArgumentException("Fichier illisible.")
            if (fr.vintedassistant.mobile.data.CryptoBox.isEncrypted(head)) {
                encryptedUri = uri; askPassword = "restauration"
            } else {
                val input = context.contentResolver.openInputStream(uri) ?: throw IllegalArgumentException("Fichier illisible.")
                prepared = input.use { context.container().backup.prepare(it) }
            }
        }
    }
    askPassword?.let { mode ->
        PasswordDialog(confirm = mode == "envoi", onDismiss = { askPassword = null; encryptedUri = null }) { pw ->
            askPassword = null
            if (mode == "envoi") task("Chiffrement…") {
                val plain = context.container().backup.saveToCache(appVersion(context))
                val out = java.io.File(plain.parentFile, plain.nameWithoutExtension + ".etal")
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    plain.inputStream().use { i -> out.outputStream().buffered().use { o -> fr.vintedassistant.mobile.data.CryptoBox.encrypt(i, o, pw) } }
                    plain.delete()
                }
                java.util.Arrays.fill(pw, ' ')
                context.startActivity(context.container().dataExport.shareIntent(out, "application/octet-stream"))
            } else {
                val uri = encryptedUri ?: return@PasswordDialog
                encryptedUri = null
                task("Déchiffrement…") {
                    val clear = java.io.File(context.cacheDir, "restauration-dechiffree.zip")
                    try {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            val input = context.contentResolver.openInputStream(uri) ?: throw IllegalArgumentException("Fichier illisible.")
                            input.use { i -> clear.outputStream().buffered().use { o -> fr.vintedassistant.mobile.data.CryptoBox.decrypt(i, o, pw) } }
                        }
                        prepared = clear.inputStream().use { context.container().backup.prepare(it) }
                    } finally {
                        clear.delete()
                        java.util.Arrays.fill(pw, ' ')
                    }
                }
            }
        }
    }

    SectionTitle("Sauvegarde")
    Text(
        last?.let { (at, name) -> "Dernière sauvegarde : ${format.format(Date(at))}, dans $name." }
            ?: "Aucune sauvegarde pour l'instant. Une sauvegarde automatique est faite chaque jour où quelque chose change.",
        style = MaterialTheme.typography.bodySmall,
    )
    Button(
        enabled = busy == null,
        onClick = {
            task("Sauvegarde…") {
                val backup = context.container().backup
                val fingerprint = backup.fingerprint()
                val name = backup.saveToDownloads(appVersion(context), keep = AutoBackup.KEEP)
                AutoBackup.remember(context, name, fingerprint = fingerprint)
                last = AutoBackup.last(context)
                onMessage("Sauvegarde enregistrée dans $name.")
            }
        },
        modifier = Modifier.fillMaxWidth(),
    ) { Text(busy ?: "Sauvegarder maintenant") }
    OutlinedButton(
        enabled = busy == null,
        onClick = {
            task("Préparation…") {
                val file = context.container().backup.saveToCache(appVersion(context))
                context.startActivity(context.container().dataExport.shareIntent(file))
            }
        },
        modifier = Modifier.fillMaxWidth(),
    ) { Text("Envoyer une sauvegarde (Drive, e-mail…)") }
    OutlinedButton(
        enabled = busy == null,
        onClick = { askPassword = "envoi" },
        modifier = Modifier.fillMaxWidth(),
    ) { Text("Envoyer une sauvegarde chiffrée (mot de passe)") }
    OutlinedButton(
        enabled = busy == null,
        onClick = { pick.launch(arrayOf("*/*")) },
        modifier = Modifier.fillMaxWidth(),
    ) { Text("Restaurer une sauvegarde") }
    Text(
        "La sauvegarde contient tout : fiches, photos, achats, ventes, bordereaux et réglages. Elle est refaite chaque jour " +
            "où quelque chose change ; les ${AutoBackup.KEEP} plus récentes restent dans Téléchargements/VintedAssistant, même si l'application est désinstallée.\n\n" +
            "Copie sur ton compte Google : fiches, ventes, achats et réglages partent aussi avec la sauvegarde Android du téléphone " +
            "(Paramètres › Système › Sauvegarde, « Sauvegarde Google One » activée). Elle revient seule en réinstallant Étal ou sur un nouveau téléphone. " +
            "Sans les photos (trop lourdes pour cette copie : garde une sauvegarde ZIP pour elles) ni les clés eBay, à ressaisir.",
        style = MaterialTheme.typography.bodySmall,
    )

    prepared?.let { info ->
        AlertDialog(
            onDismissRequest = { prepared = null; context.container().backup.discardPrepared() },
            title = { Text("Restaurer cette sauvegarde ?") },
            text = {
                Text(
                    "Sauvegarde du ${format.format(Date(info.createdAt))} (version ${info.appVersion}) : " +
                        "${info.articles} fiche(s), ${info.sales} vente(s), ${info.orders} commande(s), ${info.files} photo(s) et bordereau(x).\n\n" +
                        "Toutes les données actuelles seront remplacées. Une copie de sécurité de l'état actuel est enregistrée " +
                        "avant, dans Téléchargements/VintedAssistant. L'application redémarre ensuite.",
                )
            },
            confirmButton = {
                TextButton(enabled = busy == null, onClick = {
                    task("Restauration…") {
                        val backup = context.container().backup
                        backup.saveToDownloads(appVersion(context), prefix = "avant-restauration")
                        backup.restorePrepared()
                        restartApp(context)
                    }
                }) { Text(busy ?: "Restaurer") }
            },
            dismissButton = {
                TextButton(onClick = { prepared = null; context.container().backup.discardPrepared() }) { Text("Annuler") }
            },
        )
    }
    error?.let {
        AlertDialog(
            onDismissRequest = { error = null },
            title = { Text("Sauvegarde") },
            text = { Text(it) },
            confirmButton = { TextButton(onClick = { error = null }) { Text("OK") } },
        )
    }
}

/** Relance l'application sur une base neuve (après restauration, la base actuelle est fermée). */
fun restartApp(context: Context) {
    val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    context.startActivity(intent)
    Runtime.getRuntime().exit(0)
}

private fun java.io.InputStream.readNBytesCompat(n: Int): ByteArray {
    val buf = ByteArray(n); var read = 0
    while (read < n) { val k = read(buf, read, n - read); if (k < 0) break; read += k }
    return buf.copyOf(read)
}

/** Mot de passe de sauvegarde ; [confirm] : saisi deux fois (création). */
@Composable
private fun PasswordDialog(confirm: Boolean, onDismiss: () -> Unit, onOk: (CharArray) -> Unit) {
    var a by remember { mutableStateOf("") }
    var b by remember { mutableStateOf("") }
    val ok = a.length >= 8 && (!confirm || a == b)
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (confirm) "Mot de passe de la sauvegarde" else "Sauvegarde chiffrée") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                androidx.compose.material3.OutlinedTextField(a, { a = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Mot de passe (8 caractères au moins)") },
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                if (confirm) {
                    androidx.compose.material3.OutlinedTextField(b, { b = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Le même, encore") },
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                    Text("Sans ce mot de passe, la sauvegarde est illisible, même pour Étal. Note-le à part.", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(enabled = ok, onClick = { onOk(a.toCharArray()) }) { Text("OK") } },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Annuler") } },
    )
}

package fr.vintedassistant.mobile.ui.catalog

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import fr.vintedassistant.mobile.R
import fr.vintedassistant.mobile.domain.Catalog
import fr.vintedassistant.mobile.ui.container
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Réglages, Catalogue : un PDF des pièces en vente (photos, titres, prix), à envoyer à un client, une boutique
 * ou un dépôt-vente. Fabriqué sur le téléphone, partagé par la feuille de partage d'Android.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CatalogSection(onMessage: (String) -> Unit) {
    val context = LocalContext.current
    val articles by context.container().articleRepository.articles.collectAsState(initial = emptyList())
    val prefs = remember { context.getSharedPreferences("catalog", Context.MODE_PRIVATE) }
    var title by remember { mutableStateOf(prefs.getString("title", null) ?: Catalog.Options().title) }
    var footer by remember { mutableStateOf(prefs.getString("footer", "") ?: "") }
    var prices by remember { mutableStateOf(prefs.getBoolean("prices", true)) }
    var sort by remember { mutableStateOf(Catalog.Sort.entries.getOrElse(prefs.getInt("sort", 0)) { Catalog.Sort.NEWEST }) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val options = Catalog.Options(title = title.ifBlank { Catalog.Options().title }, showPrices = prices, sort = sort, footer = footer)
    val chosen = Catalog.select(articles, options)

    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Image(painterResource(R.drawable.illu_catalog), contentDescription = null, modifier = Modifier.size(72.dp))
                Column(Modifier.weight(1f)) {
                    Text("Catalogue PDF", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "${chosen.size} pièce(s) en vente avec photo, ${Catalog.pages(chosen).size} page(s). " +
                            "À envoyer à une boutique, un dépôt-vente ou un client.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            OutlinedTextField(title, { title = it }, label = { Text("Titre") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(footer, { footer = it }, label = { Text("Bas de page (contact, envoi…)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Catalog.Sort.entries.forEach { s -> FilterChip(selected = sort == s, onClick = { sort = s }, label = { Text(s.label) }) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Afficher les prix", Modifier.weight(1f))
                Switch(checked = prices, onCheckedChange = { prices = it })
            }
            Button(
                enabled = !busy && chosen.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().height(48.dp),
                onClick = {
                    prefs.edit().putString("title", title).putString("footer", footer).putBoolean("prices", prices).putInt("sort", sort.ordinal).apply()
                    busy = true
                    scope.launch {
                        try {
                            val out = File(context.cacheDir, "exports/catalogue-etal.pdf")
                            val store = context.container().photoStore
                            val n = withContext(Dispatchers.IO) { CatalogPdf.write(chosen, options, { store.file(it) }, out) }
                            share(context, out)
                            onMessage("Catalogue prêt : $n page(s).")
                        } catch (e: Exception) {
                            onMessage("Catalogue impossible : ${e.message ?: "erreur inconnue"}")
                        } finally {
                            busy = false
                        }
                    }
                },
            ) { Text(if (busy) "Fabrication…" else "Créer et partager le catalogue") }
        }
    }
}

private fun share(context: Context, file: File) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val send = Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, uri)
        .putExtra(Intent.EXTRA_SUBJECT, "Catalogue").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, "Envoyer le catalogue").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

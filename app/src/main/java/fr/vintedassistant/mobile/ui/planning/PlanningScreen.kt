package fr.vintedassistant.mobile.ui.planning

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.vintedassistant.mobile.domain.Article
import fr.vintedassistant.mobile.domain.SalesTiming
import fr.vintedassistant.mobile.reminders.SlotReminder
import fr.vintedassistant.mobile.ui.PhotoThumb
import fr.vintedassistant.mobile.ui.container
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val DAYS = listOf("Lun", "Mar", "Mer", "Jeu", "Ven", "Sam", "Dim")

/** Couvertures déjà utilisées par fiche (fichier privé) : pour proposer une photo qui n'a pas encore servi. */
private class CoverLog(dir: File) {
    private val file = File(dir, "couvertures.json")
    private val data: JSONObject = runCatching { JSONObject(file.readText()) }.getOrDefault(JSONObject())
    fun used(id: Long): Set<String> = data.optJSONArray(id.toString())?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }.orEmpty()
    fun add(id: Long, photo: String) {
        val a = data.optJSONArray(id.toString()) ?: org.json.JSONArray().also { data.put(id.toString(), it) }
        if (photo !in used(id)) a.put(photo)
        runCatching { file.writeText(data.toString()) }
    }
}

/**
 * Planification : ventes par jour, heure et catégorie ; meilleur créneau par catégorie avec rappel ; rotation de la
 * photo de couverture des fiches qui stagnent, en proposant une photo qui n'a pas encore servi de couverture.
 */
@Composable
fun PlanningScreen(articles: List<Article>?, modifier: Modifier, onOpenArticle: (Long) -> Unit) {
    val context = LocalContext.current
    val c = remember { context.container() }
    val scope = rememberCoroutineScope()
    val sales by c.articleRepository.sales.collectAsStateWithLifecycle(initialValue = emptyList())
    val summary = remember(sales) { SalesTiming.summarize(sales) }
    // Lecture du journal hors du fil d'affichage : la rotation apparaît dès qu'il est lu.
    val covers by produceState<CoverLog?>(null) { value = withContext(Dispatchers.IO) { CoverLog(context.filesDir) } }
    var status by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableStateOf(0) }
    val stale = remember(articles, refresh) {
        articles.orEmpty().filter { it.status.inStock && it.photos.size >= 2 }.sortedBy { it.lastVisibleAt ?: it.createdAt }.take(40)
    }

    LazyColumn(modifier.fillMaxSize().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Card(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Quand tu vends (${summary.total} ventes datées)", style = MaterialTheme.typography.titleSmall)
                    Bars(DAYS, summary.byWeekday.toList())
                    Bars((0 until 24).map { if (it % 3 == 0) "${it}h" else "" }, summary.byHour.toList(), height = 60)
                    summary.overall?.let { Text("Toutes catégories : ${it.label} (${it.sharePct} % des ventes).", style = MaterialTheme.typography.bodySmall) }
                    status?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
                }
            }
        }
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Meilleurs créneaux par catégorie", style = MaterialTheme.typography.titleSmall)
                    if (summary.slots.isEmpty()) Text("Il faut au moins ${SalesTiming.MIN_SALES} ventes datées par catégorie.", style = MaterialTheme.typography.bodySmall)
                    summary.slots.forEach { s ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${s.category} : ${s.label}, ${s.sales} ventes sur ${s.total} (${s.sharePct} %)", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = {
                                val at = SalesTiming.nextStart(s, System.currentTimeMillis())
                                SlotReminder.schedule(context, s.category, s.label, at)
                                status = "Rappel « ${s.category} » le " + SimpleDateFormat("EEEE d MMMM 'à' HH'h'", Locale.FRANCE).format(Date(at)) + "."
                            }) { Text("Me rappeler") }
                        }
                    }
                    if (summary.byCategory.isNotEmpty()) {
                        Text("Par catégorie : " + summary.byCategory.joinToString(" · ") { "${it.first} ${it.second}" }, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        item { Text("Rotation de couverture (fiches les plus anciennes en ligne)", style = MaterialTheme.typography.titleSmall) }
        val log = covers ?: return@LazyColumn
        items(stale, key = { it.id }) { a ->
            val used = log.used(a.id) + a.photos.first()
            val next = a.photos.drop(1).firstOrNull { it !in used } ?: a.photos.getOrNull(1)
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PhotoThumb(a.photos.first(), size = 44.dp)
                Text("→", style = MaterialTheme.typography.bodySmall)
                PhotoThumb(next, size = 44.dp)
                Column(Modifier.weight(1f)) {
                    Text(a.title, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${used.size.coerceAtMost(a.photos.size)} sur ${a.photos.size} photos déjà en couverture",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = {
                    scope.launch {
                        withContext(Dispatchers.IO) { log.add(a.id, a.photos.first()) }
                        // Rotation jusqu'à la photo proposée (la première passe en dernier à chaque tour).
                        val steps = a.photos.indexOf(next).coerceAtLeast(1)
                        val ok = withContext(Dispatchers.IO) { (1..steps).all { c.articleRepository.rotateMainPhoto(a.id) } }
                        status = if (ok) "Nouvelle couverture pour « ${a.title.take(40)} ». Republie l'annonce pour qu'elle se voie." else "Couverture inchangée."
                        refresh++
                    }
                }) { Text("Changer") }
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun Bars(labels: List<String>, values: List<Int>, height: Int = 48) {
    val max = (values.maxOrNull() ?: 0).coerceAtLeast(1)
    Row(Modifier.fillMaxWidth().height(height.dp + 16.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
        values.forEachIndexed { i, v ->
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.Bottom, horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.fillMaxWidth().height((height * v / max).dp).background(MaterialTheme.colorScheme.primary))
                Text(labels[i], style = MaterialTheme.typography.labelSmall, maxLines = 1)
            }
        }
    }
}

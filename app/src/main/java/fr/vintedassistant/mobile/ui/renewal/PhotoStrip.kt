package fr.vintedassistant.mobile.ui.renewal

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import fr.vintedassistant.mobile.domain.PhotoEdit
import fr.vintedassistant.mobile.ui.PhotoThumb
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Actions sur une suite de photos : celles d'un lot libre, ou celles de la fiche à publier. */
class PhotoActions(
    val move: suspend (name: String, by: Int) -> Unit,
    val remove: suspend (name: String) -> Unit,
    val edit: suspend (name: String, edit: PhotoEdit) -> Unit,
)

/** Photos numérotées dans l'ordre du partage. Sans [actions], elles se regardent seulement. */
@Composable
fun PhotoStrip(photos: List<String>, actions: PhotoActions?) {
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    fun run(done: () -> Unit = {}, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                action()
                error = null
                done()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = "Photo non modifiée : ${e.message ?: "erreur inconnue"}"
            } finally {
                busy = false
            }
        }
    }
    val name = editing
    if (name != null && actions != null) {
        PhotoEditorDialog(name, busy, onDismiss = { editing = null }) { edit -> run(done = { editing = null }) { actions.edit(name, edit) } }
    }
    Column {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(photos, key = { _, it -> it }) { i, photo ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    PhotoThumb(photo, size = 112.dp)
                    if (actions == null) Text("${i + 1}", style = MaterialTheme.typography.labelMedium)
                    else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { run { actions.move(photo, -1) } }, enabled = i > 0 && !busy) {
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Avancer la photo ${i + 1}")
                            }
                            Text("${i + 1}", style = MaterialTheme.typography.labelLarge)
                            IconButton(onClick = { run { actions.move(photo, 1) } }, enabled = i < photos.lastIndex && !busy) {
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Reculer la photo ${i + 1}")
                            }
                        }
                        TextButton(onClick = { editing = photo }, enabled = !busy) { Text("Retoucher") }
                        TextButton(onClick = { run { actions.remove(photo) } }, enabled = !busy) { Text("Retirer") }
                    }
                }
            }
        }
        error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    }
}

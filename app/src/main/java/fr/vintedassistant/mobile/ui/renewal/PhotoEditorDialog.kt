package fr.vintedassistant.mobile.ui.renewal

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import fr.vintedassistant.mobile.data.files.PhotoEditing
import fr.vintedassistant.mobile.domain.CropRect
import fr.vintedassistant.mobile.domain.PhotoEdit
import fr.vintedassistant.mobile.domain.PhotoQuality
import fr.vintedassistant.mobile.ui.container

/** Retouche d'une photo en plein écran. Rien n'est écrit avant « Enregistrer ». */
@Composable
fun PhotoEditorDialog(fileName: String, busy: Boolean, onDismiss: () -> Unit, onSave: (PhotoEdit) -> Unit) {
    val store = LocalContext.current.container().photoStore
    val source by produceState<Bitmap?>(null, fileName) { value = store.thumbnail(fileName, 1600) }
    Dialog(onDismissRequest = { if (!busy) onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            val bitmap = source
            if (bitmap == null) Column(Modifier.safeDrawingPadding().padding(16.dp)) {
                Text("Ouverture de la photo…")
                TextButton(onClick = onDismiss) { Text("Fermer") }
            } else PhotoEditor(bitmap, busy, Modifier.safeDrawingPadding(), onDismiss, onSave)
        }
    }
}

@Composable
fun PhotoEditor(source: Bitmap, busy: Boolean, modifier: Modifier, onDismiss: () -> Unit, onSave: (PhotoEdit) -> Unit, start: PhotoEdit = PhotoEdit()) {
    var edit by remember { mutableStateOf(start) }
    val turned = remember(source, edit.turns) { PhotoEditing.turn(source, edit.turns) }
    val filter = remember(edit.light, edit.contrast) { ColorFilter.colorMatrix(ColorMatrix(PhotoEditing.colorMatrix(edit).array)) }
    val box = edit.crop.pixels(turned.width, turned.height)
    Column(modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            val density = LocalDensity.current
            val scale = with(density) { minOf(maxWidth.toPx() / turned.width, maxHeight.toPx() / turned.height) }
            val shown = with(density) { Modifier.size((turned.width * scale).toDp(), (turned.height * scale).toDp()) }
            Image(turned.asImageBitmap(), "Photo à retoucher", shown, colorFilter = filter)
            CropFrame(edit.crop, shown) { edit = edit.copy(crop = it) }
        }
        Text(
            "${box.width} × ${box.height} pixels" +
                if (maxOf(box.width, box.height) < PhotoQuality.EBAY_MIN) ", trop petite pour eBay (${PhotoQuality.EBAY_MIN} au moins)" else "",
            style = MaterialTheme.typography.bodySmall,
            color = if (maxOf(box.width, box.height) < PhotoQuality.EBAY_MIN) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(onClick = { edit = edit.turned() }) { Text("Tourner") }
            OutlinedButton(onClick = { edit = edit.copy(crop = CropRect.centered(turned.width, turned.height, 1f)) }) { Text("Carré") }
            OutlinedButton(onClick = { edit = edit.copy(crop = CropRect.centered(turned.width, turned.height, 4f / 5f)) }) { Text("4:5") }
            OutlinedButton(onClick = { edit = edit.copy(crop = CropRect()) }) { Text("Entière") }
        }
        Text("Luminosité ${edit.light}", style = MaterialTheme.typography.labelLarge)
        Slider(edit.light.toFloat(), { edit = edit.copy(light = it.toInt()) }, valueRange = -60f..60f)
        Text("Contraste ${edit.contrast}", style = MaterialTheme.typography.labelLarge)
        Slider(edit.contrast.toFloat(), { edit = edit.copy(contrast = it.toInt()) }, valueRange = -40f..60f)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onDismiss, enabled = !busy) { Text("Annuler") }
            TextButton(onClick = { edit = PhotoEdit() }, enabled = !busy && !edit.isNone) { Text("Réinitialiser") }
            Button(onClick = { onSave(edit) }, enabled = !busy && !edit.isNone, modifier = Modifier.weight(1f)) { Text(if (busy) "Enregistrement…" else "Enregistrer") }
        }
    }
}

/** Cadre de recadrage : un coin se tire, l'intérieur déplace tout le cadre. */
@Composable
private fun CropFrame(crop: CropRect, modifier: Modifier, onChange: (CropRect) -> Unit) {
    val current by rememberUpdatedState(crop)
    val change by rememberUpdatedState(onChange)
    Canvas(
        modifier.pointerInput(Unit) {
            var handle: CropRect.Handle? = null
            detectDragGestures(
                onDragStart = { at -> handle = handleAt(current, at, Size(size.width.toFloat(), size.height.toFloat()), 40.dp.toPx()) },
                onDrag = { input, by ->
                    handle?.let {
                        input.consume()
                        change(current.drag(it, by.x / size.width, by.y / size.height))
                    }
                },
            )
        },
    ) {
        val topLeft = Offset(crop.left * size.width, crop.top * size.height)
        val area = Size(crop.width * size.width, crop.height * size.height)
        val shade = Color.Black.copy(alpha = 0.55f)
        drawRect(shade, size = Size(size.width, topLeft.y))
        drawRect(shade, Offset(0f, topLeft.y + area.height), Size(size.width, size.height - topLeft.y - area.height))
        drawRect(shade, Offset(0f, topLeft.y), Size(topLeft.x, area.height))
        drawRect(shade, Offset(topLeft.x + area.width, topLeft.y), Size(size.width - topLeft.x - area.width, area.height))
        drawRect(Color.White, topLeft, area, style = Stroke(2.dp.toPx()))
        for (x in listOf(topLeft.x, topLeft.x + area.width)) for (y in listOf(topLeft.y, topLeft.y + area.height)) {
            drawCircle(Color.White, 8.dp.toPx(), Offset(x, y))
        }
    }
}

private fun handleAt(crop: CropRect, at: Offset, size: Size, reach: Float): CropRect.Handle? {
    val corners = mapOf(
        CropRect.Handle.TOP_LEFT to Offset(crop.left * size.width, crop.top * size.height),
        CropRect.Handle.TOP_RIGHT to Offset(crop.right * size.width, crop.top * size.height),
        CropRect.Handle.BOTTOM_LEFT to Offset(crop.left * size.width, crop.bottom * size.height),
        CropRect.Handle.BOTTOM_RIGHT to Offset(crop.right * size.width, crop.bottom * size.height),
    )
    corners.minByOrNull { (it.value - at).getDistance() }?.takeIf { (it.value - at).getDistance() <= reach }?.let { return it.key }
    val inside = at.x / size.width in crop.left..crop.right && at.y / size.height in crop.top..crop.bottom
    return if (inside) CropRect.Handle.MOVE else null
}

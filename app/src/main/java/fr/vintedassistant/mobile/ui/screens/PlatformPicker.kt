package fr.vintedassistant.mobile.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import fr.vintedassistant.mobile.domain.Sale
import fr.vintedassistant.mobile.domain.SalePlatform

/** Plateforme de la vente et mode d'encaissement (le mode suit la plateforme tant qu'on ne le change pas). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlatformPicker(platform: SalePlatform, payment: String, onChange: (SalePlatform, String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Vendu sur", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SalePlatform.FOR_SALE.forEach { p ->
                FilterChip(selected = p == platform, onClick = { onChange(p, p.payment) }, label = { Text(p.label) })
            }
        }
        Text("Encaissé par", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SalePlatform.payments(platform).forEach { m ->
                FilterChip(selected = m == payment, onClick = { onChange(platform, m) }, label = { Text(m) })
            }
        }
    }
}

/** Correction de la plateforme d'une vente déjà enregistrée. */
@Composable
fun SalePlatformDialog(sale: Sale, onDismiss: () -> Unit, onSave: (platform: String, payment: String, packagingCents: Long?) -> Unit) {
    var platform by remember { mutableStateOf(SalePlatform.of(sale.platform)) }
    var payment by remember { mutableStateOf(sale.paymentLabel) }
    var packaging by remember { mutableStateOf(fr.vintedassistant.mobile.domain.Money.formatPlain(sale.packagingCents)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Plateforme et emballage") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(sale.title, style = MaterialTheme.typography.bodySmall)
                PlatformPicker(platform, payment) { p, m -> platform = p; payment = m }
                fr.vintedassistant.mobile.ui.Field("Emballage (€) : pochette…", packaging, { packaging = it }, decimal = true)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(platform.label, payment.takeIf { it != platform.payment }.orEmpty(), fr.vintedassistant.mobile.domain.Money.parseEuros(packaging.ifBlank { "0" }))
            }) { Text("Enregistrer") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } },
    )
}

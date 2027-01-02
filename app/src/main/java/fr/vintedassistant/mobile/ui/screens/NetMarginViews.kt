package fr.vintedassistant.mobile.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import fr.vintedassistant.mobile.data.AppSettings
import fr.vintedassistant.mobile.domain.Finance
import fr.vintedassistant.mobile.domain.MarginFacts
import fr.vintedassistant.mobile.domain.NetMargin
import fr.vintedassistant.mobile.domain.Sale
import fr.vintedassistant.mobile.reminders.RepublishReminder
import fr.vintedassistant.mobile.ui.Field
import java.time.Instant
import java.time.ZoneId

private val Green = Color(0xFF2E7D32)
private val Orange = Color(0xFFE65100)
/** Fond sombre : mêmes teintes, éclaircies pour rester lisibles. */
private val GreenOnDark = Color(0xFF7DD69B)
private val OrangeOnDark = Color(0xFFF5B54A)

@Composable
private fun dark() = MaterialTheme.colorScheme.surface.luminance() < 0.5f

@Composable
fun netMarginColor(level: NetMargin.Level): Color = when (level) {
    NetMargin.Level.GREEN -> if (dark()) GreenOnDark else Green
    NetMargin.Level.ORANGE -> if (dark()) OrangeOnDark else Orange
    NetMargin.Level.RED -> MaterialTheme.colorScheme.error
    NetMargin.Level.NONE -> MaterialTheme.colorScheme.outline
}

/**
 * « 62,7 % net · orange (sous la cible) » : le mot accompagne toujours la couleur. [missing] : charges inconnues, voir
 * [MarginFacts] ; le pourcentage est alors annoncé comme estimé, et absent sans coût d'achat.
 */
fun netMarginSummary(b: NetMargin.Breakdown, missing: List<String> = emptyList()): String {
    if (b.percentText == null) return "Bénéfice net : sans objet (prix nul)"
    val pct = MarginFacts.percent(b, missing) ?: return "Bénéfice net : non calculé, coût d'achat manquant"
    val word = when (b.level) {
        NetMargin.Level.GREEN -> "vert, au-dessus de la cible de ${NetMargin.formatPercent(b.targetBp)}"
        NetMargin.Level.ORANGE -> "orange, sous la cible de ${NetMargin.formatPercent(b.targetBp)}"
        NetMargin.Level.RED -> "rouge, sous le plancher de ${NetMargin.formatPercent(b.floorBp)}"
        NetMargin.Level.NONE -> "sans objet"
    }
    return if (missing.isEmpty()) "Bénéfice net toutes charges : $pct ($word)" else "Bénéfice net : $pct ($word). À confirmer : ${missing.joinToString(", ")}"
}

/** Pourcentage coloré ; un appui déplie le détail du calcul. [note] : précision sous le détail (estimation…). */
@Composable
fun NetMarginLine(b: NetMargin.Breakdown, note: String? = null, startOpen: Boolean = false, missing: List<String> = emptyList()) {
    var open by rememberSaveable { mutableStateOf(startOpen) }
    Column(Modifier.fillMaxWidth().clickable { open = !open }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            netMarginSummary(b, missing) + if (open || MarginFacts.COST in missing) "" else " ▸ détail",
            color = if (MarginFacts.COST in missing) MaterialTheme.colorScheme.error else netMarginColor(b.level),
            style = MaterialTheme.typography.bodyMedium,
        )
        if (open && MarginFacts.COST !in missing) {
            b.lines().forEach { Text(if (missing.isEmpty()) it else it.replace(" %)", " % estimé)"), style = MaterialTheme.typography.bodySmall) }
            note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

/** Synthèse du mois en cours et de l'année civile, en tête de l'écran Ventes. */
@Composable
fun NetMarginPeriodCard(sales: List<Sale>, params: NetMargin.Params, now: Long = System.currentTimeMillis()) {
    val zone = ZoneId.systemDefault()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    // En début de mois ou d'année la période en cours est vide : la précédente reste affichée.
    val lastMonth = today.minusMonths(1)
    val periods = remember(sales, today) {
        fun day(s: Sale) = Instant.ofEpochMilli(s.soldAt).atZone(zone).toLocalDate()
        val dated = sales.filter { it.dateKnown }
        fun inMonth(d: java.time.LocalDate) = dated.filter { day(it).year == d.year && day(it).month == d.month }
        fun inYear(y: Int) = dated.filter { day(it).year == y }
        listOf(
            "Ce mois-ci" to inMonth(today), "Le mois dernier" to inMonth(lastMonth),
            "Depuis le 1er janvier" to inYear(today.year), "Année ${today.year - 1}" to inYear(today.year - 1),
        ).filter { (label, list) -> list.isNotEmpty() || label == "Ce mois-ci" || label == "Depuis le 1er janvier" }
    }
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Bénéfice net, toutes charges comprises", style = MaterialTheme.typography.titleSmall)
            Text("Ventes conclues sur la période, au prix de vente. L'argent reçu est dans « Fonds des ventes ».", style = MaterialTheme.typography.bodySmall)
            periods.forEach { (label, list) ->
                Text(label, style = MaterialTheme.typography.labelLarge)
                if (list.isEmpty()) Text("Aucune vente sur la période.", style = MaterialTheme.typography.bodyMedium)
                else NetMarginLine(remember(list, params) { NetMargin.ofPeriod(list, params) }, missing = MarginFacts.gaps(list, sales))
            }
            Text(
                "Vert au-dessus de ${NetMargin.formatPercent(params.targetBp)}, orange de ${NetMargin.formatPercent(params.floorBp)} " +
                    "à ${NetMargin.formatPercent(params.targetBp)}, rouge sous ${NetMargin.formatPercent(params.floorBp)}. " +
                    "Cotisations ${Finance.formatRate(params.effectiveContributionBp)}" + (if (params.acre) " (ACRE)" else "") +
                    ", impôt ${Finance.formatRate(params.effectiveTaxBp)} : modifiables dans Réglages, Bénéfice net.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Réglages du bénéfice net : ACRE, impôt, autorisation des notifications d'alerte. */
@Composable
fun NetMarginSettingsSection(settings: AppSettings, onUpdate: ((AppSettings) -> AppSettings) -> Unit, onMessage: (String) -> Unit) {
    val context = LocalContext.current
    val params = settings.netMargin
    var tax by rememberSaveable { mutableStateOf(Finance.formatRate(settings.netTaxRateBp).removeSuffix(" %")) }
    var allowed by remember { mutableStateOf(RepublishReminder.canNotify(context)) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        allowed = RepublishReminder.canNotify(context)
        onMessage(if (granted) "Alertes de bénéfice net autorisées." else "Sans autorisation des notifications, les alertes orange et rouge restent visibles dans Ventes et sur les fiches, mais aucune notification ne s'affiche.")
    }
    var floor by rememberSaveable { mutableStateOf(if (settings.netFloorBp == 0) "" else Finance.formatRate(settings.netFloorBp).removeSuffix(" %")) }
    var target by rememberSaveable { mutableStateOf(if (settings.netTargetBp == 0) "" else Finance.formatRate(settings.netTargetBp).removeSuffix(" %")) }
    var taxFree by rememberSaveable { mutableStateOf(if (settings.netTaxFreeCents == 0L) "" else (settings.netTaxFreeCents / 100).toString()) }
    Text(
        if (params.floorBp <= 0 && params.targetBp <= 0) "Seuils non réglés : pas de couleur ni d'alerte. Saisis plancher et cible."
        else "Plancher ${NetMargin.formatPercent(params.floorBp)}, cible ${NetMargin.formatPercent(params.targetBp)} du prix, toutes charges comprises. " +
            "Notification immédiate si une vente ou une fiche passe orange ou rouge.",
        style = MaterialTheme.typography.bodyMedium,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Field("Plancher (%)", floor, { floor = it }, Modifier.weight(1f), decimal = true)
        Field("Cible (%)", target, { target = it }, Modifier.weight(1f), decimal = true)
    }
    Field("Chiffre d'affaires annuel sans impôt, estimation (€)", taxFree, { taxFree = it.filter(Char::isDigit).take(7) }, number = true)
    OutlinedButton(onClick = {
        val f = if (floor.isBlank()) 0 else Finance.parseRatePercent(floor)
        val t = if (target.isBlank()) 0 else Finance.parseRatePercent(target)
        val e = taxFree.toLongOrNull() ?: 0L
        if (f == null || t == null || f > t) onMessage("Plancher et cible entre 0 et 100, le plancher au plus égal à la cible.")
        else {
            onUpdate { it.copy(netFloorBp = f, netTargetBp = t, netTaxFreeCents = e * 100) }
            onMessage("Seuils enregistrés sur le téléphone.")
        }
    }, modifier = Modifier.fillMaxWidth()) { Text("Enregistrer les seuils") }
    Text("Ces valeurs restent sur le téléphone : elles ne sont ni dans le code ni sur GitHub.", style = MaterialTheme.typography.bodySmall)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            "ACRE, première année : cotisations ${Finance.formatRate(NetMargin.ACRE_RATE_BP)} au lieu de ${Finance.formatRate(NetMargin.NORMAL_RATE_BP)}",
            Modifier.weight(1f),
        )
        Switch(
            checked = settings.netAcre,
            onCheckedChange = { on -> onUpdate { it.copy(netAcre = on) } },
            modifier = Modifier.semantics { contentDescription = "ACRE première année" },
        )
    }
    Field("Impôt, en % du chiffre d'affaires", tax, { tax = it }, decimal = true)
    OutlinedButton(onClick = {
        val bp = Finance.parseRatePercent(tax)
        if (bp == null) onMessage("Taux d'impôt invalide (exemple : 0 ou 1).")
        else { onUpdate { it.copy(netTaxRateBp = bp) }; onMessage("Impôt du bénéfice net : ${Finance.formatRate(bp)}.") }
    }, modifier = Modifier.fillMaxWidth()) { Text("Enregistrer l'impôt") }
    Text(NetMargin.taxNote(params), style = MaterialTheme.typography.bodySmall)
    if (!allowed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Text("Notifications non autorisées : les alertes ne s'afficheront pas.", color = MaterialTheme.colorScheme.error)
        OutlinedButton(onClick = { ask.launch(Manifest.permission.POST_NOTIFICATIONS) }, modifier = Modifier.fillMaxWidth()) {
            Text("Autoriser les alertes de bénéfice net")
        }
    }
}

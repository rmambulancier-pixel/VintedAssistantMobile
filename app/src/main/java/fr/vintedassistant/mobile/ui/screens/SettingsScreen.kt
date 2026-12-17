@file:OptIn(ExperimentalMaterial3Api::class)

package fr.vintedassistant.mobile.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import fr.vintedassistant.mobile.ai.AiAvailability
import fr.vintedassistant.mobile.data.AppSettings
import fr.vintedassistant.mobile.domain.Finance
import fr.vintedassistant.mobile.reminders.RepublishReminder
import fr.vintedassistant.mobile.ui.Field
import fr.vintedassistant.mobile.ui.container
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import fr.vintedassistant.mobile.ui.SectionTitle
import fr.vintedassistant.mobile.ui.copyToClipboard
import fr.vintedassistant.mobile.data.importer.ExportReport
import fr.vintedassistant.mobile.domain.Money
import fr.vintedassistant.mobile.notifications.VintedNotificationListener
import android.net.Uri
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.LifecycleResumeEffect

@Composable
fun SettingsScreen(
    settings: AppSettings,
    aiStatus: AiAvailability?,
    modifier: Modifier,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
    onCheckAi: () -> Unit,
    onDownloadAi: () -> Unit,
    onMessage: (String) -> Unit,
    exportReport: ExportReport?,
    onPickExport: (Uri) -> Unit,
    onConfirmExport: () -> Unit,
    onDismissExport: () -> Unit,
    onOpenActivity: () -> Unit,
) {
    val context = LocalContext.current
    val pickExport = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onPickExport(uri)
    }
    var notificationsOn by remember { mutableStateOf(VintedNotificationListener.isEnabled(context)) }
    LifecycleResumeEffect(Unit) {
        notificationsOn = VintedNotificationListener.isEnabled(context)
        onPauseOrDispose { }
    }
    exportReport?.let { report ->
        AlertDialog(
            onDismissRequest = onDismissExport,
            title = { Text("Export Vinted lu") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (report.isHtml) {
                        val sold = report.sold
                        Text("${report.listings.size} annonce(s) avec ${report.listings.sumOf { it.photoPaths.size }} photo(s).")
                        Text(
                            "${sold.datings.size} article(s) vendu(s) retrouvé(s) dans les commandes, pour " +
                                Money.formatEuros(sold.datings.sumOf { it.priceCents }) + "." +
                                (if (sold.unmatched.isNotEmpty()) " ${sold.unmatched.size} commande(s) sans annonce correspondante." else "") +
                                (if (sold.ignored > 0) " ${sold.ignored} commande(s) ignorée(s) (annulée ou antérieure à ta première annonce)." else ""),
                        )
                        Text("${report.deleted.size} ancienne(s) annonce(s) supprimée(s) (republications) : non importées.")
                        Text(
                            "Les fiches existantes sont retrouvées par leur numéro d'annonce Vinted : pas de doublon, " +
                                "rien de ce que tu as saisi n'est écrasé. Les ventes reçoivent leur vraie date et leur vrai montant.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    } else {
                        Text("${report.candidates.size} article(s) reconnu(s) dans ${report.files.size} fichier(s).")
                        report.candidates.take(5).forEach { Text("• ${it.title}" + (it.priceCents?.let { p -> " (${Money.formatEuros(p)})" } ?: "")) }
                        Text(
                            "Les articles déjà présents (même nom, même prix) ne seront pas dupliqués. " +
                                "Le format de l'export n'est pas documenté par Vinted : si le résultat est faux, " +
                                "copie la structure et transmets-la pour adapter l'import.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    TextButton(onClick = { copyToClipboard(context, "Structure de l'export", report.structureText()) }) {
                        Text("Copier la structure (sans tes données)")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onConfirmExport, enabled = report.candidates.isNotEmpty() || report.isHtml) { Text("Importer") }
            },
            dismissButton = { TextButton(onClick = onDismissExport) { Text("Annuler") } },
        )
    }
    LaunchedEffect(Unit) { onCheckAi() }

    var rate by rememberSaveable { mutableStateOf(Finance.formatRate(settings.contributionRateBp).removeSuffix(" %")) }
    var floor by rememberSaveable { mutableStateOf(if (settings.profitFloorBp == 0) "" else fr.vintedassistant.mobile.domain.ProfitAlert.percent(settings.profitFloorBp).removeSuffix(" %")) }
    var target by rememberSaveable { mutableStateOf(if (settings.profitTargetBp == 0) "" else fr.vintedassistant.mobile.domain.ProfitAlert.percent(settings.profitTargetBp).removeSuffix(" %")) }
    var minAge by rememberSaveable { mutableStateOf(settings.republishMinAgeDays.toString()) }
    var maxDay by rememberSaveable { mutableStateOf(settings.republishMaxPerDay.toString()) }
    var hour by rememberSaveable { mutableStateOf(settings.reminderHour.toString()) }
    var stagnant by rememberSaveable { mutableStateOf(settings.stagnantDays.toString()) }
    var drop by rememberSaveable { mutableStateOf(settings.priceDropPercent.toString()) }
    val platforms = fr.vintedassistant.mobile.domain.MultiListing.PLATFORMS
    var markups by rememberSaveable { mutableStateOf(platforms.map { (settings.markups[it] ?: 0).toString() }) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }

    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            onUpdate { it.copy(reminderEnabled = true) }
            onMessage("Rappel activé.")
        } else {
            onMessage("Sans autorisation des notifications, le rappel ne peut pas s'afficher.")
        }
    }

    Column(
        modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SectionTitle("Apparence")
        AppearanceSection(settings, onUpdate)
        SectionTitle("Catalogue")
        fr.vintedassistant.mobile.ui.catalog.CatalogSection(onMessage)

        SectionTitle("eBay")
        fr.vintedassistant.mobile.ui.ebay.EbaySettingsSection(onMessage)
        SectionTitle("Plateformes de vente")
        Text(
            if (notificationsOn) "Lecture des notifications (Vinted, Leboncoin, eBay) : activée." else "Lecture des notifications des plateformes : désactivée.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { openNotificationAccess(context) }, modifier = Modifier.weight(1f)) {
                Text(if (notificationsOn) "Gérer l'accès" else "Autoriser")
            }
            OutlinedButton(onClick = onOpenActivity, modifier = Modifier.weight(1f)) { Text("Activité des plateformes") }
        }
        OutlinedButton(onClick = { pickExport.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) }, modifier = Modifier.fillMaxWidth()) {
            Text("Importer mon export de données Vinted (ZIP)")
        }
        Text(
            "Demande l'export sur vinted.fr : Mes paramètres, Paramètres de confidentialité, Gérer les données du compte. " +
                "Vinted l'envoie par e-mail, parfois après plusieurs jours.",
            style = MaterialTheme.typography.bodySmall,
        )
        Text("Vinted intégré (bêta) : désormais en haut de l'onglet Stock.", style = MaterialTheme.typography.bodySmall)
        var journal by remember { mutableStateOf(false) }
        val log by context.container().incidents.entries.collectAsState()
        OutlinedButton(onClick = { journal = true }, modifier = Modifier.fillMaxWidth()) {
            val r = fr.vintedassistant.mobile.domain.IncidentLog.readiness(log, System.currentTimeMillis())
            Text("Journal de Vinted intégré" + if (r.fills > 0) " • série ${r.streak.coerceAtMost(20)}/20 • ${r.incidents7d} incident(s) en 7 j" else "")
        }
        if (journal) fr.vintedassistant.mobile.ui.vinted.IncidentJournalDialog(onDismiss = { journal = false })
        var errorsOpen by remember { mutableStateOf(false) }
        val errorEntries by fr.vintedassistant.mobile.data.ErrorStore.get(context).entries.collectAsState()
        OutlinedButton(onClick = { errorsOpen = true }, modifier = Modifier.fillMaxWidth()) {
            val week = errorEntries.count { System.currentTimeMillis() - it.at < 7L * 24 * 3600 * 1000 }
            Text("Suivi des erreurs" + if (errorEntries.isNotEmpty()) " • $week sur 7 jours" else "")
        }
        if (errorsOpen) ErrorJournalDialog(onDismiss = { errorsOpen = false })
        var pacingOpen by remember { mutableStateOf(false) }
        OutlinedButton(onClick = { pacingOpen = true }, modifier = Modifier.fillMaxWidth()) { Text("Cadencement des tâches automatiques") }
        if (pacingOpen) SchedulerDialog(onDismiss = { pacingOpen = false })

        SectionTitle("Fiscalité")
        FiscalSection(onMessage)

        SectionTitle("Finances")
        Field("Taux de cotisations sociales (%)", rate, { rate = it }, decimal = true)
        Text(
            "0 pour un particulier. Micro-entrepreneur : saisis le taux applicable à ton activité (vérifie-le sur le site de l'Urssaf).",
            style = MaterialTheme.typography.bodySmall,
        )
        SectionTitle("Alerte bénéfice net")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field("Plancher (%)", floor, { floor = it }, Modifier.weight(1f), decimal = true)
            Field("Cible (%)", target, { target = it }, Modifier.weight(1f), decimal = true)
        }
        ProfitStatus(settings)

        SectionTitle("Republication")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field("Âge minimal (jours)", minAge, { minAge = it }, Modifier.weight(1f), number = true)
            Field("Maximum par jour", maxDay, { maxDay = it }, Modifier.weight(1f), number = true)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field("Stagnant après (jours)", stagnant, { stagnant = it }, Modifier.weight(1f), number = true)
            Field("Baisse suggérée (%)", drop, { drop = it }, Modifier.weight(1f), number = true)
        }

        SectionTitle("Majoration par plateforme (%)")
        Text(
            "Prix d'annonce d'un modèle validé = prix de référence + majoration, arrondi à l'euro supérieur. 0 % par défaut.",
            style = MaterialTheme.typography.bodySmall,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            platforms.forEachIndexed { i, p ->
                Field(p.label, markups[i], { v -> markups = markups.toMutableList().also { it[i] = v } }, Modifier.weight(1f), number = true)
            }
        }

        SectionTitle("Rappel quotidien")
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Me rappeler les annonces à republier", Modifier.weight(1f))
            Switch(
                checked = settings.reminderEnabled,
                onCheckedChange = { enabled ->
                    if (!enabled) {
                        onUpdate { it.copy(reminderEnabled = false) }
                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !RepublishReminder.canNotify(context)) {
                        askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        onUpdate { it.copy(reminderEnabled = true) }
                    }
                },
            )
        }
        Field("Heure du rappel (0 à 23)", hour, { hour = it }, number = true)
        Text(
            "Android peut décaler un peu la notification pour économiser la batterie. Le rappel ne republie rien lui-même.",
            style = MaterialTheme.typography.bodySmall,
        )

        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button(
            onClick = {
                val parsedRate = Finance.parseRatePercent(rate)
                val parsedFloor = if (floor.isBlank()) 0 else Finance.parseRatePercent(floor)
                val parsedTarget = if (target.isBlank()) 0 else Finance.parseRatePercent(target)
                val profitOk = parsedFloor != null && parsedTarget != null && (parsedFloor == 0 && parsedTarget == 0 || parsedFloor in 1..parsedTarget)
                val values = listOf(minAge, maxDay, hour, stagnant, drop).map { it.trim().toIntOrNull() }
                val parsedMarkups = markups.map { it.trim().ifEmpty { "0" }.toIntOrNull()?.takeIf { v -> v in 0..fr.vintedassistant.mobile.domain.ParentModels.MAX_MARKUP } }
                if (!profitOk) {
                    error = "Alerte bénéfice : plancher et cible entre 0 et 100, le plancher au plus égal à la cible (les deux vides pour l'éteindre)."
                } else if (parsedRate == null || values.any { it == null } || parsedMarkups.any { it == null }) {
                    error = "Vérifie les valeurs : nombres entiers, taux entre 0 et 100, majorations entre 0 et ${fr.vintedassistant.mobile.domain.ParentModels.MAX_MARKUP}."
                } else {
                    error = null
                    onUpdate {
                        it.copy(
                            contributionRateBp = parsedRate,
                            profitFloorBp = parsedFloor!!,
                            profitTargetBp = parsedTarget!!,
                            republishMinAgeDays = values[0]!!,
                            republishMaxPerDay = values[1]!!,
                            reminderHour = values[2]!!,
                            stagnantDays = values[3]!!,
                            priceDropPercent = values[4]!!,
                            platformMarkups = fr.vintedassistant.mobile.domain.ParentModels.formatMarkups(platforms.zip(parsedMarkups.map { m -> m!! }).toMap()),
                        )
                    }
                    onMessage("Réglages enregistrés.")
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Enregistrer les réglages") }

        SectionTitle("Intelligence artificielle")
        fr.vintedassistant.mobile.ui.SwitchRow("Utiliser l'IA sur le téléphone", settings.aiEnabled, { v -> onUpdate { it.copy(aiEnabled = v) } })
        Text(aiStatus?.label ?: "Vérification…", style = MaterialTheme.typography.bodyMedium)
        Text(
            "Gemini Nano tourne sur le téléphone : gratuit, hors ligne, rien n'est envoyé sur Internet. " +
                "API encore en bêta chez Google, validée officiellement en anglais : la qualité en français est à juger. " +
                "Sans IA, les modèles de texte prennent le relais.",
            style = MaterialTheme.typography.bodySmall,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onCheckAi, modifier = Modifier.weight(1f)) { Text("Revérifier") }
            Button(onClick = onDownloadAi, enabled = aiStatus == AiAvailability.DOWNLOADABLE, modifier = Modifier.weight(1f)) {
                Text("Télécharger le modèle")
            }
        }

        SectionTitle("Mes données")
        val exportScope = androidx.compose.runtime.rememberCoroutineScope()
        var exporting by remember { mutableStateOf(false) }
        OutlinedButton(
            enabled = !exporting,
            onClick = {
                exporting = true
                exportScope.launch {
                    try {
                        val export = context.container().dataExport
                        val file = export.build(appVersion(context))
                        context.startActivity(export.shareIntent(file))
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        onMessage("Export impossible.")
                    } finally {
                        exporting = false
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (exporting) "Préparation…" else "Exporter mes données (ZIP)") }
        Text(
            "Crée un fichier ZIP avec un rapport lisible (ventes par mois, stock, points à vérifier) et toutes tes " +
                "fiches, ventes et achats, sans photos, sans pseudos d'acheteurs ni messages. Choisis ensuite où l'envoyer.",
            style = MaterialTheme.typography.bodySmall,
        )

        OutlinedButton(
            onClick = {
                exportScope.launch {
                    try {
                        val c = context.container()
                        val csv = fr.vintedassistant.mobile.domain.Reports.monthCsv(c.articleRepository.sales.first(), settings.contributionRateBp, System.currentTimeMillis())
                        val dir = java.io.File(context.cacheDir, "exports").apply { mkdirs() }
                        val file = java.io.File(dir, "ventes-" + java.time.YearMonth.now() + ".csv")
                        // BOM : Excel lit ainsi les accents correctement.
                        file.writeText("\uFEFF" + csv, Charsets.UTF_8)
                        context.startActivity(c.dataExport.shareIntent(file, "text/csv"))
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        onMessage("Export impossible.")
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Exporter les ventes du mois (CSV)") }
        Text("Tableau des ventes du mois en cours (date, prix, coût, frais, cotisations, bénéfice), pour tes déclarations.", style = MaterialTheme.typography.bodySmall)

        SectionTitle("Muse")
        fr.vintedassistant.mobile.ui.muse.MuseSection(onMessage)

        SectionTitle("Objectif et point du matin")
        Field(
            "Objectif de chiffre d'affaires par mois (€), 0 pour aucun",
            settings.monthlyGoalEuros.toString(),
            { v -> onUpdate { it.copy(monthlyGoalEuros = v.filter(Char::isDigit).take(6).toIntOrNull() ?: 0) } },
            number = true,
        )
        fr.vintedassistant.mobile.ui.SwitchRow("Point du matin vers 9 h et bilan le dimanche", settings.briefEnabled, { on -> onUpdate { it.copy(briefEnabled = on) } },
            hint = "Avec, si besoin, les notifications à boutons : annonces qui stagnent et réassort.")
        Text(
            "Une seule notification le matin : colis à déposer, annonces à republier, stock à mettre en vente, favoris à relancer, bijoux à racheter. " +
                "Désactivé, seul le rappel des colis urgents reste.",
            style = MaterialTheme.typography.bodySmall,
        )

        BackupSection(onMessage)

        SectionTitle("À propos")
        Text(
            "Étal ${appVersion(context)}. Toutes les données restent sur ce téléphone. " +
                "Vinted et Leboncoin : l'application ne se connecte pas à tes comptes ; elle prépare, tu publies. " +
                "eBay : connexion par l'API officielle, avec ton accord ; une annonce part quand tu appuies sur « Publier », " +
                "et la synchronisation ne fait que lire tes ventes et retirer ou réduire une annonce dont la pièce est vendue.",
            style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(32.dp))
    }
}

/** Version installée, lue dans le paquet : permet de vérifier quelle APK tourne sur le téléphone. */
fun appVersion(context: android.content.Context): String = try {
    context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"
} catch (e: Exception) {
    "?"
}

/**
 * Compteur DAC7 de l'année civile et registres exportables (livre des recettes, registre des achats).
 * Repères chiffrés seulement : le statut et la déclaration se voient avec l'Urssaf ou un comptable.
 */
@Composable
private fun FiscalSection(onMessage: (String) -> Unit) {
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val c = context.container()
    val sales by c.articleRepository.sales.collectAsState(initial = emptyList())
    val year = java.time.LocalDate.now().year
    val years = remember(sales) {
        fr.vintedassistant.mobile.domain.Fiscal.platformsOf(sales, year).map { fr.vintedassistant.mobile.domain.Fiscal.year(sales, year, it) }
    }
    years.forEach { y ->
        Text(fr.vintedassistant.mobile.domain.Fiscal.text(y), style = MaterialTheme.typography.bodyMedium,
            color = if (y.reached) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
        androidx.compose.material3.LinearProgressIndicator(
            progress = { (maxOf(y.salesPercent, y.revenuePercent) / 100f).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth(),
        )
    }
    val undated = years.sumOf { it.undated }
    Text(
        "Chaque plateforme compte ses propres ventes pour DAC7 : 30 ventes ou plus de 2 000 € sur l'année civile " +
            "(l'un ou l'autre), et transmet alors ses données à l'administration. Ce n'est pas un impôt. L'achat pour revendre " +
            "est en revanche une activité commerciale : statut et déclaration à voir avec l'Urssaf ou un comptable. " +
            "Le livre des recettes indique la plateforme et le mode d'encaissement de chaque vente." +
            (if (undated > 0) " $undated vente(s) importée(s) sans date exacte sont comptées à la date d'import." else ""),
        style = MaterialTheme.typography.bodySmall,
    )
    fun share(name: String, content: String) {
        val dir = java.io.File(context.cacheDir, "exports").apply { mkdirs() }
        val file = java.io.File(dir, name).apply { writeText(content, Charsets.UTF_8) }
        context.startActivity(c.dataExport.shareIntent(file, "text/csv"))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = {
            scope.launch {
                try { share("livre-des-recettes-$year.csv", fr.vintedassistant.mobile.domain.Fiscal.receiptsCsv(c.articleRepository.sales.first(), year)) }
                catch (e: Exception) { onMessage("Export impossible.") }
            }
        }, modifier = Modifier.weight(1f)) { Text("Livre des recettes") }
        OutlinedButton(onClick = {
            scope.launch {
                try {
                    val zone = java.time.ZoneId.of("Europe/Paris")
                    val orders = c.purchaseRepository.orders.first().map { o ->
                        fr.vintedassistant.mobile.domain.Fiscal.Purchase(
                            java.time.Instant.ofEpochMilli(o.orderedAt).atZone(zone).toLocalDate(), o.supplier, o.orderRef,
                            o.itemsTotalCents, o.shippingCents, o.feesCents, o.items.sumOf { it.quantity },
                        )
                    }
                    val supplies = c.supplies.items.first().map { fr.vintedassistant.mobile.domain.Fiscal.supplyLine(it) }
                    share("registre-des-achats-$year.csv", fr.vintedassistant.mobile.domain.Fiscal.purchasesCsv(orders + supplies, year))
                } catch (e: Exception) { onMessage("Export impossible.") }
            }
        }, modifier = Modifier.weight(1f)) { Text("Registre des achats") }
    }
}


/** Taux de bénéfice net du mois en cours, coloré selon plancher et cible. */
@Composable
private fun ProfitStatus(settings: AppSettings) {
    val sales by LocalContext.current.container().articleRepository.sales.collectAsState(initial = emptyList())
    val pa = fr.vintedassistant.mobile.domain.ProfitAlert
    if (!pa.enabled(settings.profitFloorBp, settings.profitTargetBp)) {
        Text(
            "Éteinte. Saisis plancher et cible : Étal te prévient tout de suite quand une vente, ou le mois, passe sous la cible " +
                "(orange) ou sous le plancher (rouge). Bénéfice net = prix − achat − frais − emballage − cotisations ; " +
                "les valeurs restent sur le téléphone.",
            style = MaterialTheme.typography.bodySmall,
        )
        return
    }
    val month = java.time.YearMonth.now(java.time.ZoneId.of("Europe/Paris"))
    val r = remember(sales, settings) { pa.monthRateBp(sales, month, settings.contributionRateBp) }
    if (r == null) { Text("Aucune vente ce mois-ci.", style = MaterialTheme.typography.bodySmall); return }
    val lv = pa.level(r, settings.profitFloorBp, settings.profitTargetBp)
    val color = when (lv) {
        fr.vintedassistant.mobile.domain.ProfitAlert.Level.RED -> androidx.compose.ui.graphics.Color(0xFFC62828)
        fr.vintedassistant.mobile.domain.ProfitAlert.Level.ORANGE -> androidx.compose.ui.graphics.Color(0xFFEF6C00)
        else -> androidx.compose.ui.graphics.Color(0xFF2E7D32)
    }
    Text("Ce mois : ${pa.percent(r)} de bénéfice net", color = color, style = MaterialTheme.typography.bodyLarge)
    Text("Cotisations comptées au taux saisi ci-dessus (${Finance.formatRate(settings.contributionRateBp)}).", style = MaterialTheme.typography.bodySmall)
}

/** Thème clair, sombre ou automatique, et couleurs du fond d'écran en option. */
@Composable
private fun AppearanceSection(settings: AppSettings, onUpdate: ((AppSettings) -> AppSettings) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("Automatique", "Clair", "Sombre").forEachIndexed { i, label ->
            androidx.compose.material3.FilterChip(
                selected = settings.themeMode == i,
                onClick = { onUpdate { it.copy(themeMode = i) } },
                label = { Text(label) },
            )
        }
    }
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
        fr.vintedassistant.mobile.ui.SwitchRow(
            "Couleurs du fond d'écran", settings.dynamicColor, { on -> onUpdate { it.copy(dynamicColor = on) } },
            hint = "Remplace le vert sapin et le corail d'Étal par les teintes de ton téléphone.",
        )
    }
}

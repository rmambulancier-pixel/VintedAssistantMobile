@file:OptIn(ExperimentalMaterial3Api::class)

package fr.vintedassistant.mobile.ui.screens

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.Manifest
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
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
    page: String? = null,
    onPage: (String?) -> Unit = {},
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

    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            onUpdate { it.copy(reminderEnabled = true) }
            onMessage("Rappel activé.")
        } else {
            onMessage("Sans autorisation des notifications, le rappel ne peut pas s'afficher.")
        }
    }
    val theme = SettingsPage.entries.firstOrNull { it.name == page }
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        when (theme) {
            null -> SettingsHome(settings, aiStatus, notificationsOn, onPage)
            SettingsPage.ARGENT -> MoneyPage(settings, onUpdate, onMessage)
            SettingsPage.PLATEFORMES -> PlatformsPage(settings, onUpdate, onMessage, notificationsOn, onOpenActivity) {
                pickExport.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
            }
            SettingsPage.REPUBLICATION -> RepublishPage(settings, onUpdate) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !RepublishReminder.canNotify(context)) {
                    askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else onUpdate { it.copy(reminderEnabled = true) }
            }
            SettingsPage.MUSE -> fr.vintedassistant.mobile.ui.muse.MuseSection(onMessage)
            SettingsPage.SAUVEGARDE -> DataPage(onMessage)
            SettingsPage.APPARENCE -> {
                SectionTitle("Apparence")
                AppearanceSection(settings, onUpdate)
                SectionTitle("Intelligence artificielle")
                fr.vintedassistant.mobile.ui.SwitchRow("Utiliser l'IA sur le téléphone", settings.aiEnabled, { v -> onUpdate { it.copy(aiEnabled = v) } })
                Text(aiStatus?.label ?: "Vérification…", style = MaterialTheme.typography.bodyMedium)
                Hint(
                    "Gemini Nano tourne sur le téléphone : gratuit, hors ligne, rien n'est envoyé sur Internet. " +
                        "API encore en bêta chez Google, validée officiellement en anglais : la qualité en français est à juger. " +
                        "Sans IA, les modèles de texte prennent le relais.",
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onCheckAi, modifier = Modifier.weight(1f)) { Text("Revérifier") }
                    Button(onClick = onDownloadAi, enabled = aiStatus == AiAvailability.DOWNLOADABLE, modifier = Modifier.weight(1f)) {
                        Text("Télécharger le modèle")
                    }
                }
            }
            SettingsPage.DIAGNOSTIC -> DiagnosticPage(settings, onUpdate)
            SettingsPage.APROPOS -> Text(
                "Étal ${appVersion(context)}. Toutes les données restent sur ce téléphone. " +
                    "Vinted et Leboncoin : l'application ne se connecte pas à tes comptes ; elle prépare, tu publies. " +
                    "Opla et Depop intégrés : le site dans Étal, la publication reste ton geste. " +
                    "eBay : connexion par l'API officielle, avec ton accord ; une annonce part quand tu appuies sur « Publier », " +
                    "et la synchronisation ne fait que lire tes ventes et retirer ou réduire une annonce dont la pièce est vendue.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Spacer(Modifier.height(32.dp))
    }
}

/** Les thèmes des réglages : un sommaire, puis une page par thème. */
enum class SettingsPage(val title: String) {
    ARGENT("Argent et fiscalité"),
    PLATEFORMES("Plateformes"),
    REPUBLICATION("Republication et rappels"),
    MUSE("Muse"),
    SAUVEGARDE("Sauvegarde et données"),
    APPARENCE("Apparence et IA"),
    DIAGNOSTIC("Diagnostic"),
    APROPOS("À propos"),
}

fun settingsPageTitle(page: String?): String? = SettingsPage.entries.firstOrNull { it.name == page }?.title

@Composable
private fun Hint(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Champ enregistré dès que sa valeur est valide ; sinon l'erreur s'affiche sous le champ. */
@Composable
internal fun AutoField(
    label: String,
    initial: String,
    error: String,
    modifier: Modifier = Modifier,
    decimal: Boolean = false,
    text: Boolean = false,
    save: (String) -> Boolean,
) {
    var value by rememberSaveable(label) { mutableStateOf(initial) }
    var bad by rememberSaveable(label) { mutableStateOf(false) }
    Column(modifier) {
        Field(label, value, { value = it; bad = !save(it) }, decimal = decimal, number = !decimal && !text)
        if (bad) Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
}

internal fun intIn(text: String, range: IntRange): Int? = text.trim().toIntOrNull()?.takeIf { it in range }

@Composable
private fun SettingsHome(settings: AppSettings, aiStatus: AiAvailability?, notificationsOn: Boolean, onPage: (String?) -> Unit) {
    val context = LocalContext.current
    val c = context.container()
    val sales by c.articleRepository.sales.collectAsStateWithLifecycle(initialValue = emptyList())
    val errors by fr.vintedassistant.mobile.data.ErrorStore.get(context).entries.collectAsStateWithLifecycle()
    val log by c.incidents.entries.collectAsStateWithLifecycle()
    val now = System.currentTimeMillis()
    val year = java.time.LocalDate.now().year
    val reached = remember(sales) {
        fr.vintedassistant.mobile.domain.Fiscal.platformsOf(sales, year)
            .map { fr.vintedassistant.mobile.domain.Fiscal.year(sales, year, it) }.filter { it.reached }.map { it.platform }
    }
    val nm = settings.netMargin
    val money = listOf(
        "cotisations ${Finance.formatRate(nm.effectiveContributionBp)}" + if (nm.acre) " (ACRE)" else "",
        "bénéfice ${fr.vintedassistant.mobile.domain.NetMargin.formatPercent(nm.floorBp).removeSuffix(" %")}/${fr.vintedassistant.mobile.domain.NetMargin.formatPercent(nm.targetBp)}",
        if (reached.isEmpty()) "DAC7 : aucun seuil atteint" else "DAC7 atteint : " + reached.joinToString(", "),
    ).joinToString(" · ")
    val muse = c.muse
    val week = errors.count { now - it.at < 7L * 24 * 3600 * 1000 }
    val incidents = fr.vintedassistant.mobile.domain.IncidentLog.readiness(log, now).incidents7d
    val I = androidx.compose.material.icons.Icons.Filled
    val rows: List<Triple<SettingsPage, String, androidx.compose.ui.graphics.vector.ImageVector?>> = listOf(
        Triple(SettingsPage.ARGENT, money, null),
        Triple(SettingsPage.PLATEFORMES, "Vinted, Leboncoin, eBay, Opla, Depop · lecture des notifications " + if (notificationsOn) "activée" else "désactivée", I.Share),
        Triple(SettingsPage.REPUBLICATION, "Dès ${settings.republishMinAgeDays} j, ${settings.republishMaxPerDay} par jour · " +
            (if (settings.reminderEnabled) "rappel à ${settings.reminderHour} h" else "rappel éteint") +
            " · point du matin " + if (settings.briefEnabled) "activé" else "éteint", I.Refresh),
        Triple(SettingsPage.MUSE, "Import des modifications · accès direct " + if (muse.serverEnabled) "activé" else "désactivé", I.Person),
        Triple(SettingsPage.SAUVEGARDE, "Sauvegarde, restauration, export de tes données", I.Lock),
        Triple(SettingsPage.APPARENCE, listOf("thème automatique", "thème clair", "thème sombre")[settings.themeMode.coerceIn(0, 2)] +
            " · IA " + if (settings.aiEnabled) (aiStatus?.label?.lowercase() ?: "activée") else "désactivée", I.Face),
        Triple(SettingsPage.DIAGNOSTIC, "$week erreur(s) sur 7 jours · $incidents incident(s) de Vinted intégré", I.Build),
        Triple(SettingsPage.APROPOS, "Étal ${appVersion(context)}", I.Info),
    )
    SettingsMenu(rows, onPage)
}

/** Sommaire des réglages : une carte par thème, avec sa ligne d'état. */
@Composable
internal fun SettingsMenu(rows: List<Triple<SettingsPage, String, androidx.compose.ui.graphics.vector.ImageVector?>>, onPage: (String?) -> Unit) {
    rows.forEach { (page, summary, icon) ->
        androidx.compose.material3.Card(
            onClick = { onPage(page.name) },
            modifier = Modifier.fillMaxWidth(),
            colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        ) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.foundation.layout.Box(
                    Modifier.size(40.dp).androidx_clip(),
                    contentAlignment = Alignment.Center,
                ) {
                    if (icon != null) androidx.compose.material3.Icon(icon, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                    else Text("€", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                }
                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                    Text(page.title, style = MaterialTheme.typography.titleMedium)
                    Text(summary.replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.AutoMirrored.Filled.KeyboardArrowRight, null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun Modifier.androidx_clip(): Modifier =
    this.then(Modifier.background(MaterialTheme.colorScheme.primaryContainer, androidx.compose.foundation.shape.CircleShape))

@Composable
private fun MoneyPage(settings: AppSettings, onUpdate: ((AppSettings) -> AppSettings) -> Unit, onMessage: (String) -> Unit) {
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    SectionTitle("Bénéfice net")
    NetMarginSettingsSection(settings, onUpdate, onMessage)

    SectionTitle("Offres sur favoris")
    AutoField("Frais de plateforme estimés (%), 0 si aucun", Money.formatPlain(settings.offerFeeBp.toLong()), "Entre 0 et 50.") { t ->
        fr.vintedassistant.mobile.domain.Finance.parseRatePercent(t.ifBlank { "0" })?.takeIf { it <= 5_000 }?.let { v -> onUpdate { it.copy(offerFeeBp = v) }; true } ?: false
    }
    Hint("Une offre ne descend jamais sous le bénéfice net plancher réglé ci-dessus, ni sous celui de la fiche s'il est rempli. Plancher vide : l'offre est bloquée.")

    SectionTitle("Emballage et port")
    fun euros(t: String) = Money.parseEuros(t.ifBlank { "0" })?.takeIf { it in 0..10_000 }
    AutoField("Emballage par colis (€), sans fourniture en stock", Money.formatPlain(settings.packagingDefaultCents), "Entre 0 et 100.") { t ->
        euros(t)?.let { v -> onUpdate { it.copy(packagingDefaultCents = v) }; true } ?: false
    }
    AutoField("Poids moyen d'un colis fermé (g), vide si non pesé", if (settings.packedWeightGrams > 0) settings.packedWeightGrams.toString() else "", "Nombre entier entre 0 et 30 000.") { t ->
        intIn(t.ifBlank { "0" }, 0..30_000)?.let { v -> onUpdate { it.copy(packedWeightGrams = v) }; true } ?: false
    }
    Hint("Vinted : port vendeur 0 €, payé par l'acheteur.")
    AutoField("Leboncoin, Opla, Depop : envoi à ta charge (€)", Money.formatPlain(settings.offerShippingCents), "Entre 0 et 100.") { t ->
        euros(t)?.let { v -> onUpdate { it.copy(offerShippingCents = v) }; true } ?: false
    }
    AutoField("eBay : port facturé à l'acheteur (€)", Money.formatPlain(settings.ebayChargedCents), "Entre 0 et 100.") { t ->
        euros(t)?.let { v -> onUpdate { it.copy(ebayChargedCents = v) }; true } ?: false
    }
    AutoField("eBay : coût moyen d'une étiquette (€), à renseigner", if (settings.ebayLabelCents > 0) Money.formatPlain(settings.ebayLabelCents) else "", "Entre 0 et 100.") { t ->
        euros(t)?.let { v -> onUpdate { it.copy(ebayLabelCents = v) }; true } ?: false
    }
    Hint("L'étiquette est ce que tu paies, le port facturé ce que tu encaisses.")
    val offered = remember { context.container().ebay.vault.freeShippingCents }
    fr.vintedassistant.mobile.domain.EbayAutopilot.paused(
        fr.vintedassistant.mobile.domain.EbayShipping(offered, settings.ebayChargedCents, settings.ebayLabelCents), settings.netMargin,
    )?.let {
        Text("Pilote eBay, baisses et offres automatiques en pause : $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }

    SectionTitle("Objectif")
    AutoField("Chiffre d'affaires par mois (€), 0 pour aucun", settings.monthlyGoalEuros.toString(), "Nombre entier entre 0 et 100 000.") { t ->
        intIn(t.ifBlank { "0" }, 0..100_000)?.let { v -> onUpdate { it.copy(monthlyGoalEuros = v) }; true } ?: false
    }

    SectionTitle("DAC7 et registres")
    FiscalSection(onMessage)
    OutlinedButton(
        onClick = {
            scope.launch {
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
    ) { Text("Ventes du mois (CSV)") }
    Hint("Tableau des ventes du mois en cours (date, prix, coût, frais, cotisations, bénéfice), pour tes déclarations.")
}

@Composable
private fun PlatformCard(title: String, content: @Composable () -> Unit) {
    androidx.compose.material3.Card(
        modifier = Modifier.fillMaxWidth(),
        colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun PlatformsPage(
    settings: AppSettings,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
    onMessage: (String) -> Unit,
    notificationsOn: Boolean,
    onOpenActivity: () -> Unit,
    onPickExport: () -> Unit,
) {
    val context = LocalContext.current
    PlatformCard("Notifications des plateformes") {
        Text(
            if (notificationsOn) "Lecture des notifications (Vinted, Leboncoin, eBay) : activée." else "Lecture des notifications des plateformes : désactivée.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { openNotificationAccess(context) }, modifier = Modifier.weight(1f)) {
                Text(if (notificationsOn) "Gérer l'accès" else "Autoriser")
            }
            OutlinedButton(onClick = onOpenActivity, modifier = Modifier.weight(1f)) { Text("Activité") }
        }
    }
    PlatformCard("Vinted") {
        OutlinedButton(onClick = onPickExport, modifier = Modifier.fillMaxWidth()) { Text("Importer mon export de données (ZIP)") }
        Hint(
            "Demande l'export sur vinted.fr : Mes paramètres, Paramètres de confidentialité, Gérer les données du compte. " +
                "Vinted l'envoie par e-mail, parfois après plusieurs jours. Vinted intégré (bêta) est en haut de l'onglet Stock.",
        )
    }
    PlatformCard("eBay") { fr.vintedassistant.mobile.ui.ebay.EbaySettingsSection(onMessage) }
    PlatformCard("Opla et Depop intégrés") {
        fun beta(on: Boolean, where: String, off: () -> Unit) {
            if (on) off() else onMessage("Active « Remplir » depuis $where, après l'avertissement.")
        }
        fr.vintedassistant.mobile.ui.SwitchRow("« Remplir » d'Opla intégré (bêta)", settings.betaOplaAccepted,
            { v -> beta(!v, "Opla intégré") { onUpdate { it.copy(betaOplaAccepted = false) } } },
            hint = "S'active dans Opla intégré, après l'avertissement ; se coupe ici.")
        fr.vintedassistant.mobile.ui.SwitchRow("« Remplir » de Depop intégré (bêta)", settings.betaDepopAccepted,
            { v -> beta(!v, "Depop intégré > Aide") { onUpdate { it.copy(betaDepopAccepted = false) } } },
            hint = "S'active dans Depop intégré > Aide, après l'avertissement ; se coupe ici.")
    }
    PlatformCard("Majoration du prix par plateforme (%)") {
        Hint("Prix d'annonce d'un modèle validé = prix de référence + majoration, arrondi à l'euro supérieur. 0 % par défaut.")
        val platforms = fr.vintedassistant.mobile.domain.MultiListing.PLATFORMS
        val max = fr.vintedassistant.mobile.domain.ParentModels.MAX_MARKUP
        var values by rememberSaveable { mutableStateOf(platforms.map { (settings.markups[it] ?: 0).toString() }) }
        var bad by rememberSaveable { mutableStateOf(false) }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            platforms.forEachIndexed { i, p ->
                Field(p.label, values[i], { v ->
                    values = values.toMutableList().also { it[i] = v }
                    val parsed = values.map { intIn(it.ifBlank { "0" }, 0..max) }
                    bad = parsed.any { it == null }
                    if (!bad) onUpdate { s -> s.copy(platformMarkups = fr.vintedassistant.mobile.domain.ParentModels.formatMarkups(platforms.zip(parsed.map { it!! }).toMap())) }
                }, Modifier.weight(1f), number = true)
            }
        }
        if (bad) Text("Majorations : nombres entiers entre 0 et $max.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun RepublishPage(settings: AppSettings, onUpdate: ((AppSettings) -> AppSettings) -> Unit, onEnableReminder: () -> Unit) {
    SectionTitle("Republication")
    val pacer = LocalContext.current.container().pacer
    var windows by remember { mutableStateOf(pacer.config.windows) }
    RepublishRhythm(settings, windows, onUpdate) { windows = it; pacer.save(pacer.config.copy(windows = it)) }

    SectionTitle("Rappel quotidien")
    fr.vintedassistant.mobile.ui.SwitchRow("Me rappeler les annonces à republier", settings.reminderEnabled, { enabled ->
        if (!enabled) onUpdate { it.copy(reminderEnabled = false) } else onEnableReminder()
    })
    AutoField("Heure du rappel (0 à 23)", settings.reminderHour.toString(), "Heure entre 0 et 23.") { t ->
        intIn(t, 0..23)?.let { v -> onUpdate { it.copy(reminderHour = v) }; true } ?: false
    }
    Hint("Android peut décaler un peu la notification pour économiser la batterie. Le rappel ne republie rien lui-même.")

    SectionTitle("Point du matin")
    fr.vintedassistant.mobile.ui.SwitchRow("Point du matin vers 9 h et bilan le dimanche", settings.briefEnabled, { on -> onUpdate { it.copy(briefEnabled = on) } },
        hint = "Avec, si besoin, les notifications à boutons : annonces qui stagnent et réassort.")
    Hint(
        "Une seule notification le matin : colis à déposer, annonces à republier, stock à mettre en vente, favoris à relancer, bijoux à racheter. " +
            "Désactivé, seul le rappel des colis urgents reste.",
    )
}

@Composable
private fun DataPage(onMessage: (String) -> Unit) {
    val context = LocalContext.current
    BackupSection(onMessage)
    AccountingSection(onMessage)
    SectionTitle("Export")
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var exporting by remember { mutableStateOf(false) }
    OutlinedButton(
        enabled = !exporting,
        onClick = {
            exporting = true
            scope.launch {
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
    Hint(
        "Crée un fichier ZIP avec un rapport lisible (ventes par mois, stock, points à vérifier) et toutes tes " +
            "fiches, ventes et achats, sans photos, sans pseudos d'acheteurs ni messages. Choisis ensuite où l'envoyer.",
    )
}

@Composable
private fun DiagnosticPage(settings: AppSettings, onUpdate: ((AppSettings) -> AppSettings) -> Unit) {
    val context = LocalContext.current
    CadenceSection(settings, onUpdate)
    SectionTitle("Journaux")
    var journal by remember { mutableStateOf(false) }
    val log by context.container().incidents.entries.collectAsStateWithLifecycle()
    OutlinedButton(onClick = { journal = true }, modifier = Modifier.fillMaxWidth()) {
        val r = fr.vintedassistant.mobile.domain.IncidentLog.readiness(log, System.currentTimeMillis())
        Text("Journal de Vinted intégré" + if (r.fills > 0) " • série ${r.streak.coerceAtMost(20)}/20 • ${r.incidents7d} incident(s) en 7 j" else "")
    }
    if (journal) fr.vintedassistant.mobile.ui.vinted.IncidentJournalDialog(onDismiss = { journal = false })
    var errorsOpen by remember { mutableStateOf(false) }
    val errorEntries by fr.vintedassistant.mobile.data.ErrorStore.get(context).entries.collectAsStateWithLifecycle()
    OutlinedButton(onClick = { errorsOpen = true }, modifier = Modifier.fillMaxWidth()) {
        val week = errorEntries.count { System.currentTimeMillis() - it.at < 7L * 24 * 3600 * 1000 }
        Text("Suivi des erreurs" + if (errorEntries.isNotEmpty()) " • $week sur 7 jours" else "")
    }
    if (errorsOpen) ErrorJournalDialog(onDismiss = { errorsOpen = false })
    var pacingOpen by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { pacingOpen = true }, modifier = Modifier.fillMaxWidth()) { Text("Cadencement des tâches automatiques") }
    if (pacingOpen) SchedulerDialog(onDismiss = { pacingOpen = false })
    SectionTitle("Centre")
    val centre = fr.vintedassistant.mobile.exchange.CentreExchange.lastRead(context)
    Text(
        if (centre.isBlank()) "Ligne d'Étal publiée pour l'application Centre ; pas encore lue."
        else "Ligne d'Étal publiée pour l'application Centre ; dernière lecture : $centre.",
        style = MaterialTheme.typography.bodyMedium,
    )
    SectionTitle("Rapprochement des virements")
    val fundsStatus = remember { fr.vintedassistant.mobile.data.FundsSync.lastStatus(context) }
    val fundsStamp = remember { java.text.SimpleDateFormat("d MMM 'à' HH'h'mm", java.util.Locale.FRANCE) }
    Text(
        fundsStatus?.line { fundsStamp.format(java.util.Date(it)) } ?: "Pas encore de rapprochement : il se lance à l'ouverture de l'accueil ou de Ventes.",
        style = MaterialTheme.typography.bodyMedium,
        color = if (fundsStatus?.ok == false) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
    )
    SectionTitle("Exemplaire suivant")
    Text(fr.vintedassistant.mobile.data.NextPieceRunner.lastLog(context).ifBlank {
        "Aucune relance depuis la 1.76.4 : la prochaine vente d'un bijou qui a une pièce en réserve préparera l'exemplaire suivant."
    }, style = MaterialTheme.typography.bodyMedium)
    SectionTitle("Fusion des brouillons en double")
    Text(fr.vintedassistant.mobile.data.DraftMergeRunner.lastLog(context).ifBlank {
        "Aucune fusion : chaque bijou a au plus un brouillon. Vérifié à chaque démarrage."
    }, style = MaterialTheme.typography.bodyMedium)
    SectionTitle("Copies avant migration")
    val dbFile = context.getDatabasePath(fr.vintedassistant.mobile.data.local.VintedBoostDatabase.FILE_NAME)
    val dbVersion = remember { fr.vintedassistant.mobile.data.local.PreMigrationBackup.schemaVersion(dbFile) }
    val copies = remember {
        fr.vintedassistant.mobile.data.local.PreMigrationBackup.list(java.io.File(context.filesDir, fr.vintedassistant.mobile.data.local.PreMigrationBackup.DIR))
    }
    val stamp = remember { java.text.SimpleDateFormat("d MMM yyyy 'à' HH'h'mm", java.util.Locale.FRANCE) }
    Text(
        "Étal ${appVersion(context)} • base en version ${dbVersion ?: "?"} (attendue ${fr.vintedassistant.mobile.data.local.VintedBoostDatabase.VERSION})",
        style = MaterialTheme.typography.bodyMedium,
    )
    Text(
        if (copies.isEmpty()) "Aucune copie : aucune migration n'a eu lieu depuis la 1.75, ou la copie a échoué."
        else copies.joinToString("\n") { c ->
            "Base v${c.version} copiée le ${stamp.format(java.util.Date(c.at))} • ${"%.1f".format(java.util.Locale.FRANCE, c.bytes / 1_048_576.0)} Mo"
        },
        style = MaterialTheme.typography.bodyMedium,
    )
    Hint("Copie brute faite juste avant chaque migration, dans le dossier privé d'Étal ; les 3 plus récentes sont gardées.")
    Hint("Depop intégré a son propre « Diagnostic » dans sa barre du haut.")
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
    val sales by c.articleRepository.sales.collectAsStateWithLifecycle(initialValue = emptyList())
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

package fr.vintedassistant.mobile.ui.ebay

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import fr.vintedassistant.mobile.data.ebay.EbayClient
import fr.vintedassistant.mobile.data.ebay.EbayService
import fr.vintedassistant.mobile.data.ebay.EbaySyncWorker
import fr.vintedassistant.mobile.domain.Article
import fr.vintedassistant.mobile.domain.Ebay
import fr.vintedassistant.mobile.domain.Money
import fr.vintedassistant.mobile.ui.Field
import fr.vintedassistant.mobile.ui.SectionTitle
import fr.vintedassistant.mobile.ui.container
import kotlinx.coroutines.launch

/** Réglages › eBay : clés du compte développeur, connexion, conditions de vente, lieu d'expédition, synchronisation. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EbaySettingsSection(onMessage: (String) -> Unit) {
    val context = LocalContext.current
    val service = remember { context.container().ebay }
    val vault = service.vault
    val scope = rememberCoroutineScope()
    var clientId by remember { mutableStateOf(vault.clientId) }
    var secret by remember { mutableStateOf("") }
    var ruName by remember { mutableStateOf(vault.ruName) }
    var postal by remember { mutableStateOf(vault.postalCode) }
    var city by remember { mutableStateOf(vault.city) }
    var login by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) }
    var policies by remember { mutableStateOf<EbayClient.Policies?>(null) }
    var tick by remember { mutableStateOf(0) }
    var showSetup by remember { mutableStateOf(!vault.hasKeys) }

    fun run(label: String, block: suspend () -> Unit) {
        busy = label
        scope.launch {
            try { block() } catch (e: Exception) { onMessage(e.message ?: "eBay : erreur inconnue.") } finally { busy = null; tick++ }
        }
    }

    fun loadPolicies() = run("Lecture des conditions de vente…") {
        val p = service.client.policies()
        policies = p
        // Une seule règle de chaque sorte : choisie d'office.
        if (vault.fulfillmentPolicy.isBlank()) p.fulfillment.singleOrNull()?.let { vault.fulfillmentPolicy = it.id }
        if (vault.paymentPolicy.isBlank()) p.payment.singleOrNull()?.let { vault.paymentPolicy = it.id }
        if (vault.returnPolicy.isBlank()) p.returns.singleOrNull()?.let { vault.returnPolicy = it.id }
    }

    if (login) {
        // Une reconnexion garde la lecture des statistiques si elle avait été autorisée.
        val withStats = vault.statsGranted
        EbayLoginDialog(
            url = service.client.authorizeUrl(stats = withStats),
            onCode = { code ->
                login = false
                run("Connexion à eBay…") {
                    service.client.exchangeCode(code, stats = withStats)
                    EbaySyncWorker.schedule(context)
                    onMessage("Compte eBay connecté.")
                    loadPolicies()
                }
            },
            onDismiss = { login = false },
        )
    }

    @Suppress("UNUSED_EXPRESSION") tick
    val status = when {
        !vault.hasKeys -> "Non configuré"
        !vault.connected -> "Clés enregistrées, compte non connecté"
        !vault.policiesReady -> "Connecté : choisir les conditions de vente"
        !vault.locationReady -> "Connecté : indiquer le lieu d'expédition"
        else -> "Prêt à publier"
    }
    Text("État : $status", style = MaterialTheme.typography.bodyMedium,
        color = if (vault.ready) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
    busy?.let { Text(it, style = MaterialTheme.typography.bodySmall); LinearProgressIndicator(Modifier.fillMaxWidth()) }

    TextButton(onClick = { showSetup = !showSetup }) { Text(if (showSetup) "Masquer les clés et la marche à suivre" else "Clés et marche à suivre") }
    if (showSetup) {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Text(
                "1. developer.ebay.com : créez un compte (gratuit), puis un jeu de clés « Production ».\n" +
                    "2. « Alerts & Notifications » (Production) : choisissez l'exemption « je n'utilise que mon propre compte » ; " +
                    "sans cela, les clés restent désactivées.\n" +
                    "3. « User Tokens » : créez un RuName (« Get a token from eBay via your application ») ; " +
                    "« Auth accepted URL » : n'importe quelle page https (par exemple https://github.com) ; cochez « OAuth enabled ».\n" +
                    "4. Recopiez ici App ID, Cert ID et le RuName, puis « Se connecter ».",
                Modifier.padding(10.dp), style = MaterialTheme.typography.bodySmall,
            )
        }
        Field("App ID (Client ID)", clientId, { clientId = it })
        Field(if (vault.hasKeys) "Cert ID (enregistré, laisser vide pour le garder)" else "Cert ID (Client Secret)", secret, { secret = it })
        Field("RuName (eBay Redirect URL name)", ruName, { ruName = it })
        OutlinedButton(onClick = {
            vault.clientId = clientId; vault.ruName = ruName
            if (secret.isNotBlank()) vault.clientSecret = secret
            secret = ""; tick++
            onMessage("Clés eBay enregistrées (chiffrées sur ce téléphone).")
        }, modifier = Modifier.fillMaxWidth()) { Text("Enregistrer les clés") }
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { login = true }, enabled = vault.hasKeys && busy == null, modifier = Modifier.weight(1f)) {
            Text(if (vault.connected) "Se reconnecter" else "Se connecter à eBay")
        }
        if (vault.connected) OutlinedButton(onClick = { vault.disconnect(); tick++ }, modifier = Modifier.weight(1f)) { Text("Se déconnecter") }
    }

    if (vault.connected) {
        SectionTitle("Conditions de vente")
        Text("eBay les exige pour publier : livraison, paiement, retours. Elles se créent sur ebay.fr, dans le Gestionnaire des conditions de vente.",
            style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = { openEbay(context, "https://www.ebay.fr/bp/manage") }, modifier = Modifier.fillMaxWidth()) {
            Text("Ouvrir mes conditions de vente sur ebay.fr")
        }
        OutlinedButton(onClick = { loadPolicies() }, enabled = busy == null, modifier = Modifier.fillMaxWidth()) { Text("Lire mes conditions de vente") }
        policies?.let { p ->
            @Composable
            fun pick(label: String, list: List<EbayClient.Policy>, current: String, set: (String) -> Unit) {
                Text(label + if (list.isEmpty()) " : aucune, à créer sur ebay.fr" else "", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    list.forEach { pol -> FilterChip(selected = pol.id == current, onClick = { set(pol.id); tick++ }, label = { Text(pol.name) }) }
                }
            }
            pick("Livraison", p.fulfillment, vault.fulfillmentPolicy) { vault.fulfillmentPolicy = it }
            pick("Paiement", p.payment, vault.paymentPolicy) { vault.paymentPolicy = it }
            pick("Retours", p.returns, vault.returnPolicy) { vault.returnPolicy = it }
        }
        SectionTitle("Lieu d'expédition")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field("Code postal", postal, { postal = it }, Modifier.weight(1f), number = true)
            Field("Ville", city, { city = it }, Modifier.weight(1.6f))
        }
        OutlinedButton(onClick = {
            vault.postalCode = postal; vault.city = city
            run("Lieu d'expédition…") { service.client.ensureLocation(postal, city); vault.locationReady = true; onMessage("Lieu d'expédition enregistré sur eBay.") }
        }, enabled = busy == null && postal.length >= 5 && city.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
            Text(if (vault.locationReady) "Lieu enregistré ✓ (mettre à jour)" else "Enregistrer le lieu d'expédition")
        }
        SectionTitle("Synchronisation")
        Text(vault.lastSyncReport.ifBlank { "Ventes eBay lues toutes les 30 minutes environ, et après chaque vente enregistrée ailleurs." },
            style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = { run("Synchronisation…") { onMessage(service.sync()) } }, enabled = busy == null, modifier = Modifier.fillMaxWidth()) {
            Text("Synchroniser maintenant")
        }
        EbayPausedCard(service)
        if (vault.ready) EbayAutopilotSection(busy == null) { label, block -> run(label, block) }
    }
}

/** Rappel, avec le champ à remplir, quand un réglage manquant met en pause les baisses et les offres automatiques. */
@Composable
internal fun EbayPausedCard(service: EbayService) {
    val store = LocalContext.current.container().settingsStore
    val s by store.settings.collectAsStateWithLifecycle()
    val shipping = fr.vintedassistant.mobile.domain.EbayShipping(service.vault.freeShippingCents, s.ebayChargedCents, s.ebayLabelCents)
    val why = fr.vintedassistant.mobile.domain.EbayAutopilot.paused(shipping, s.netMargin) ?: return
    EbayPausedContent(why, askLabel = shipping.paidCents == null) { cents -> store.update { it.copy(ebayLabelCents = cents) } }
}

@Composable
internal fun EbayPausedContent(why: String, askLabel: Boolean, onSave: (Long) -> Unit) {
    var label by remember { mutableStateOf("") }
    val cents = Money.parseEuros(label)?.takeIf { it in 1..10_000 }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Baisses et offres automatiques en pause", style = MaterialTheme.typography.titleSmall)
            Text("Raison : $why", style = MaterialTheme.typography.bodySmall)
            Text("Le reste continue : remises en ligne, publications, et tout ce que tu valides toi-même.", style = MaterialTheme.typography.bodySmall)
            if (askLabel) {
                Field("Coût moyen d'une étiquette (€)", label, { label = it }, decimal = true)
                Button(onClick = { cents?.let(onSave) }, enabled = cents != null, modifier = Modifier.fillMaxWidth()) { Text("Enregistrer") }
            }
        }
    }
}

/**
 * Actions eBay préparées : interrupteurs désactivés par défaut. Une fois par jour, Étal prépare la liste et prévient ;
 * rien ne part chez eBay avant « Valider et lancer ».
 */
@Composable
internal fun EbayAutopilotSection(enabled: Boolean, run: (String, suspend () -> Unit) -> Unit) {
    val context = LocalContext.current
    val service = remember { context.container().ebay }
    var tick by remember { mutableStateOf(0) }
    @Suppress("UNUSED_EXPRESSION") tick
    val format = remember { java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT, java.util.Locale.FRANCE) }
    SectionTitle("Automatismes eBay")
    Text(
        "Active ce que tu veux confier à Étal : il s'en occupe une fois par jour et te prévient.",
        style = MaterialTheme.typography.bodySmall,
    )
    fr.vintedassistant.mobile.ui.SwitchRow(
        "Lancer sans me demander", fr.vintedassistant.mobile.data.ebay.EbayAutopilotPrefs.auto(context),
        { on -> fr.vintedassistant.mobile.data.ebay.EbayAutopilotPrefs.setAuto(context, on); tick++ },
        hint = "Une baisse ou une offre sous ta marge plancher, et une fiche avec une mention à vérifier, attendent toujours ta validation. " +
            "Désactivé : Étal prépare la liste, rien ne part sans toi.",
    )
    val options = listOf(
        Triple(fr.vintedassistant.mobile.data.ebay.EbayAutopilotPrefs.OFFERS, "Offres aux acheteurs intéressés",
            "Une offre à environ −10 % (2 jours) aux personnes qui ont mis l'annonce en favori ou au panier ; une fois par semaine au plus par annonce, jamais sous ton coût + 1 €."),
        Triple(fr.vintedassistant.mobile.data.ebay.EbayAutopilotPrefs.RELIST, "Remise en ligne des annonces qui stagnent",
            "Après 21 jours sans vente, l'annonce est terminée puis republiée aussitôt : nouvelle annonce, badge « À peine mis en vente ». " +
                "Jamais une annonce suivie par des acheteurs (ils la perdraient). 5 par jour au plus, toujours sous ta limite de vente eBay et tes 150 annonces gratuites du mois."),
        Triple(fr.vintedassistant.mobile.data.ebay.EbayAutopilotPrefs.DROPS, "Baisse des prix qui stagnent",
            "Après 21 jours sans vente, environ −10 %. Avec la remise en ligne activée, les deux alternent : remise en ligne, puis baisse si rien ne bouge. Jamais sous le prix plancher de la fiche ni sous le coût + 1 €."),
        Triple(fr.vintedassistant.mobile.data.ebay.EbayAutopilotPrefs.PUBLISH, "Publication des fiches complètes",
            "Les fiches avec photos et prix partent sur eBay (ou rejoignent l'annonce de leur modèle). Celles dont eBay demande une précision restent à compléter dans « Tout sur eBay »."),
    )
    options.forEach { (key, title, hint) ->
        fr.vintedassistant.mobile.ui.SwitchRow(
            title, fr.vintedassistant.mobile.data.ebay.EbayAutopilotPrefs.isOn(context, key),
            { on ->
                fr.vintedassistant.mobile.data.ebay.EbayAutopilotPrefs.set(context, key, on)
                if (on) fr.vintedassistant.mobile.data.ebay.EbayAutopilotWorker.schedule(context)
                tick++
            },
            hint = hint,
        )
    }
    fr.vintedassistant.mobile.data.ebay.EbayAutopilotPrefs.lastReport(context)?.let { (at, text) ->
        Text("Dernier passage, ${format.format(java.util.Date(at))} :\n$text", style = MaterialTheme.typography.bodySmall)
    }
    var proposal by remember { mutableStateOf<List<String>?>(null) }
    val prefs = fr.vintedassistant.mobile.data.ebay.EbayAutopilotPrefs
    proposal?.let { lines ->
        AlertDialog(
            onDismissRequest = { proposal = null },
            title = { Text(if (lines.isEmpty()) "Rien à valider" else "Valider ces actions eBay ?") },
            text = { Text(lines.joinToString("\n").ifBlank { "Aucune action à faire pour l'instant." }, Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = {
                TextButton(onClick = {
                    proposal = null
                    if (lines.isNotEmpty()) run("Passage validé…") {
                val c = context
                val report = service.autopilot(
                    offers = prefs.isOn(c, prefs.OFFERS),
                    drops = prefs.isOn(c, prefs.DROPS),
                    publish = prefs.isOn(c, prefs.PUBLISH),
                    relist = prefs.isOn(c, prefs.RELIST),
                    marks = prefs.tracker(c),
                )
                fr.vintedassistant.mobile.data.ebay.EbayAutopilotPrefs.saveReport(c, report.lines().joinToString("\n").ifBlank { "Rien à faire pour l'instant." })
                tick++
                    }
                }) { Text(if (lines.isEmpty()) "Fermer" else "Valider et lancer") }
            },
            dismissButton = if (lines.isEmpty()) null else ({ TextButton(onClick = { proposal = null }) { Text("Annuler") } }),
        )
    }
    OutlinedButton(
        onClick = {
            run("Préparation de la liste…") {
                proposal = service.preview(
                    offers = prefs.isOn(context, prefs.OFFERS), drops = prefs.isOn(context, prefs.DROPS),
                    publish = prefs.isOn(context, prefs.PUBLISH), relist = prefs.isOn(context, prefs.RELIST), marks = prefs.tracker(context),
                )
            }
        },
        enabled = enabled && fr.vintedassistant.mobile.data.ebay.EbayAutopilotPrefs.anyOn(context),
        modifier = Modifier.fillMaxWidth(),
    ) { Text("Préparer et relire") }
}

/** Page de consentement eBay : l'utilisateur s'y connecte lui-même ; le code d'autorisation est récupéré au retour. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun EbayLoginDialog(url: String, onCode: (String) -> Unit, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Connexion à eBay", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = onDismiss) { Text("Fermer") }
            }
            var done by remember { mutableStateOf(false) }
            AndroidView(modifier = Modifier.fillMaxSize(), factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    CookieManager.getInstance().setAcceptCookie(true)
                    webViewClient = object : WebViewClient() {
                        private fun grab(u: Uri): Boolean {
                            val host = u.host.orEmpty()
                            val code = runCatching { u.getQueryParameter("code") }.getOrNull()
                            // Retour vers l'adresse « Auth accepted URL » choisie, ou vers la page de réussite d'eBay
                            // (« Authorization successfully completed ») quand l'adresse par défaut d'eBay est restée.
                            val ebaySuccess = host.contains("ebay.") && u.getQueryParameter("isAuthSuccessful") == "true"
                            if (!done && code != null && (!host.contains("ebay.") || ebaySuccess)) { done = true; onCode(code); return true }
                            return false
                        }
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = grab(request.url)
                        override fun onPageStarted(view: WebView, u: String?, favicon: android.graphics.Bitmap?) { u?.let { if (grab(Uri.parse(it))) view.stopLoading() } }
                    }
                    loadUrl(url)
                }
            })
        }
    }
}

/**
 * Publication d'une fiche sur eBay : catégorie suggérée par eBay, caractéristiques demandées (pré-remplies
 * d'après la fiche), titre, prix, regroupement des fiches identiques en une annonce à quantité. Rien ne part
 * avant « Publier ».
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EbayPublishDialog(article: Article, body: String, onDismiss: () -> Unit, priceCents: Long? = null, onDone: (String) -> Unit) {
    val context = LocalContext.current
    val service = remember { context.container().ebay }
    val all by context.container().articleRepository.articles.collectAsStateWithLifecycle(initialValue = emptyList())
    val rows by context.container().articleRepository.platformListings.collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()
    var categories by remember { mutableStateOf<List<Ebay.Category>?>(null) }
    var category by remember { mutableStateOf<Ebay.Category?>(null) }
    var aspects by remember { mutableStateOf<List<Ebay.Aspect>>(emptyList()) }
    val values = remember { mutableStateMapOf<String, String>() }
    var title by remember { mutableStateOf(Ebay.title(article)) }
    var price by remember { mutableStateOf(Money.formatPlain(priceCents ?: service.ebayPrice(article.priceCents))) }
    var group by remember { mutableStateOf(true) }
    var step by remember { mutableStateOf<String?>("Recherche de la catégorie…") }
    var error by remember { mutableStateOf<String?>(null) }
    var publishing by remember { mutableStateOf(false) }
    val onEbay = remember(rows) { rows.filter { it.live && it.platform == "eBay" }.map { it.articleId }.toSet() }
    val twins = remember(all, onEbay) { Ebay.twins(article, all, onEbay) }
    // Modèle déjà en vente sur eBay : cette pièce (et ses jumelles) rejoint l'annonce existante, pas de doublon.
    val renewals by context.container().articleRepository.renewals.collectAsStateWithLifecycle(initialValue = null)
    val existing = remember(all, rows, renewals) {
        if (all.isEmpty() || renewals == null) null
        else fr.vintedassistant.mobile.domain.EbayBulk.plan(all, rows, only = (listOf(article) + twins).map { it.id }.toSet(), renewals = renewals.orEmpty())
            .firstOrNull { it.existingSku != null }
    }
    if (existing != null) {
        var adding by remember { mutableStateOf(false) }
        var failure by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { if (!adding) onDismiss() },
            title = { Text("Déjà en vente sur eBay") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Ce modèle a déjà une annonce eBay (quantité ${existing.existingQuantity}, ${existing.priceCents.let { Money.formatEuros(it) }}).")
                    Text(
                        "Les ${existing.quantity} pièce(s) de cette fiche et de ses jumelles s'y ajoutent : quantité ${existing.existingQuantity + existing.quantity}. " +
                            "eBay interdit deux annonces pour le même objet.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    failure?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = {
                TextButton(enabled = !adding, onClick = {
                    adding = true
                    scope.launch {
                        try { onDone(service.addPieces(existing.existingSku!!, existing.pieces)) }
                        catch (e: Exception) { failure = Ebay.explain(e.message) ?: e.message; adding = false }
                    }
                }) { Text(if (adding) "Ajout…" else "Ajouter à l'annonce") }
            },
            dismissButton = { TextButton(onClick = onDismiss, enabled = !adding) { Text("Annuler") } },
        )
        return
    }
    // Prix commun du modèle (le plus répandu parmi ses fiches), proposé une fois les jumelles connues.
    var pricedFromTwins by remember { mutableStateOf(priceCents != null) }
    LaunchedEffect(twins) {
        if (!pricedFromTwins && twins.isNotEmpty()) {
            price = Money.formatPlain(fr.vintedassistant.mobile.domain.EbayBulk.defaultPrice(listOf(article) + twins))
            pricedFromTwins = true
        }
    }

    LaunchedEffect(Unit) {
        try {
            val q = article.title.split(Regex("\\s+")).take(6).joinToString(" ")
            val list = service.client.categories(q)
            categories = list
            category = list.firstOrNull()
            step = null
        } catch (e: Exception) { error = e.message; step = null }
    }
    LaunchedEffect(category) {
        val c = category ?: return@LaunchedEffect
        try {
            step = "Caractéristiques de la catégorie…"
            val list = service.client.aspects(c.id)
            aspects = list
            list.forEach { a -> if (values[a.name].isNullOrBlank()) Ebay.guess(a, article)?.let { values[a.name] = it } }
            step = null
        } catch (e: Exception) { error = e.message; step = null }
    }

    AlertDialog(
        onDismissRequest = { if (!publishing) onDismiss() },
        title = { Text("Publier sur eBay") },
        text = {
            Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                step?.let { Text(it, style = MaterialTheme.typography.bodySmall); LinearProgressIndicator(Modifier.fillMaxWidth()) }
                Field("Titre (80 caractères au plus)", title, { title = it.take(Ebay.TITLE_MAX) })
                Text("${title.length}/80", style = MaterialTheme.typography.labelSmall)
                Field("Prix (€)", price, { price = it }, decimal = true)
                if (twins.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { group = !group }) {
                        Checkbox(checked = group, onCheckedChange = { group = it })
                        val prices = (listOf(article) + twins).map { it.priceCents }
                        Text("Regrouper avec ${twins.size} fiche(s) du même modèle : une annonce, quantité ${twins.size + 1}" +
                            (if (prices.distinct().size > 1) " (prix actuels de ${Money.formatEuros(prices.min())} à ${Money.formatEuros(prices.max())} : un seul prix sur eBay)" else ""),
                            style = MaterialTheme.typography.bodyMedium)
                    }
                }
                categories?.let { list ->
                    SectionTitle("Catégorie")
                    if (list.isEmpty()) Text("Aucune suggestion d'eBay pour ce titre.", style = MaterialTheme.typography.bodySmall)
                    list.take(6).forEach { c ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { category = c }) {
                            RadioButton(selected = category?.id == c.id, onClick = { category = c })
                            Text(c.path, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                val shown = aspects.filter { it.required } + aspects.filter { !it.required }.take(6)
                if (shown.isNotEmpty()) SectionTitle("Caractéristiques")
                shown.forEach { a ->
                    Field(a.name + if (a.required) " *" else "", values[a.name].orEmpty(), { values[a.name] = it })
                    val typed = values[a.name].orEmpty().lowercase()
                    val proposals = a.values.filter { typed.isBlank() || it.lowercase().contains(typed) }.take(6)
                    if (proposals.isNotEmpty() && proposals.none { it == values[a.name] }) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            proposals.forEach { v -> AssistChip(onClick = { values[a.name] = v }, label = { Text(v) }) }
                        }
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            val missing = aspects.filter { it.required && values[it.name].isNullOrBlank() }
            TextButton(enabled = !publishing && category != null && missing.isEmpty() && title.isNotBlank(), onClick = {
                val cents = Money.parseEuros(price)
                if (cents == null || cents <= 0) { error = "Prix invalide."; return@TextButton }
                publishing = true; error = null
                scope.launch {
                    try {
                        val url = service.publish(
                            EbayService.Draft(
                                lead = article, group = if (group) twins else emptyList(), title = title.trim(),
                                descriptionHtml = Ebay.description(article, body), categoryId = category!!.id,
                                aspects = values.toMap(), priceCents = cents,
                            ),
                        ) { step = it }
                        step = null
                        onDone(url)
                    } catch (e: Exception) {
                        error = e.message; step = null
                    } finally { publishing = false }
                }
            }) { Text(if (publishing) "Publication…" else "Publier") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !publishing) { Text("Annuler") } },
    )
}

/** Ouvre une annonce eBay (appli eBay si installée). */
fun openEbay(context: android.content.Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

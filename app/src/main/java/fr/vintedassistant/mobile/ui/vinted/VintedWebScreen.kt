@file:OptIn(ExperimentalMaterial3Api::class)

package fr.vintedassistant.mobile.ui.vinted

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import fr.vintedassistant.mobile.domain.Article
import fr.vintedassistant.mobile.domain.IncidentLog
import fr.vintedassistant.mobile.data.importer.ImportedListing
import fr.vintedassistant.mobile.data.importer.PageImport
import androidx.compose.runtime.rememberCoroutineScope
import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import fr.vintedassistant.mobile.domain.ListingTemplates
import fr.vintedassistant.mobile.domain.Money
import fr.vintedassistant.mobile.domain.VintedLinks
import fr.vintedassistant.mobile.ui.container
import fr.vintedassistant.mobile.ui.copyToClipboard

private const val HOME = "https://www.vinted.fr/"
private const val SELL = "https://www.vinted.fr/items/new"
private val ALLOWED_HOSTS = Regex("""(^|\.)(vinted\.[a-z.]{2,6}|accounts\.google\.com|appleid\.apple\.com|facebook\.com)$""")

/** État de la page partagé avec le WebView (photos prêtes, sélecteur de fichiers en attente). */
internal class WebSession {
    var pendingPhotos: List<Uri> = emptyList()
    var pageLoaded: CompletableDeferred<Unit>? = null
    /** Trace de la page (console, chargements en erreur), jointe au diagnostic. */
    val trace = fr.vintedassistant.mobile.ui.web.WebTrace()
    var fileCallback: ValueCallback<Array<Uri>>? = null
    var webView: WebView? = null
}

/**
 * BÊTA « Vinted intégré » : vinted.fr dans l'application, connexion faite par l'utilisateur lui-même.
 * L'application ne voit pas le mot de passe et ne lit pas les cookies. Aucune action n'est faite seule :
 * chaque remplissage part d'un appui de l'utilisateur, et c'est lui qui appuie sur « Ajouter » dans Vinted.
 * Fonctionne uniquement application ouverte, téléphone déverrouillé.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun VintedWebScreen(
    articles: List<Article>?,
    initialArticleId: Long?,
    accepted: Boolean,
    modifier: Modifier,
    onAccept: () -> Unit,
    onPublished: (Article) -> Unit,
    onLinkArticle: (Long, String) -> Unit,
    onClose: () -> Unit,
    queue: List<Long> = emptyList(),
    origins: Map<Long, fr.vintedassistant.mobile.ui.PieceOrigin> = emptyMap(),
    onFavoritesRead: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val session = remember { WebSession() }
    var selectedId by rememberSaveable { mutableStateOf(initialArticleId) }
    var menu by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var currentUrl by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var diagnostic by remember { mutableStateOf<String?>(null) }
    var reporting by remember { mutableStateOf(false) }
    var filling by remember { mutableStateOf(false) }
    // Fiche remplie hors série, en attente de « Ajouter » : la nouvelle annonce lui est reliée dès qu'elle s'affiche.
    var watchPublish by remember { mutableStateOf<Long?>(null) }
    var hidden by remember { mutableStateOf<org.json.JSONObject?>(null) }
    var hiddenSeen by remember { mutableStateOf("") }
    // Dernier dressing ouvert : « Elle est en ligne » y cherche la nouvelle annonce.
    var dressingUrl by rememberSaveable { mutableStateOf("") }
    // Anciennes annonces peut-être restées en ligne (doublons) : relues après chaque changement.
    var leftoverTick by remember { mutableStateOf(0) }
    val leftovers = remember(leftoverTick) { VintedLeftovers.list(context) }
    // Moment où la suppression de l'ancienne annonce a commencé : « Suivante » ignoré juste après (relevé du
    // 5 décembre : un appui de trop sur « Elle est en ligne » a touché « Suivante », apparu à la même place).
    var deleteSince by remember { mutableStateOf(0L) }
    var confirmSkipDelete by remember { mutableStateOf(false) }
    var checkDoubles by remember { mutableStateOf<List<VintedLeftovers.Entry>>(emptyList()) }
    LaunchedEffect(currentUrl) {
        // Boîte invisible de Vinted : propre à chaque page (même texte d'une suppression à l'autre).
        hiddenSeen = ""
        if (Regex("/member/\\d+").containsMatchIn(currentUrl)) dressingUrl = currentUrl.substringBefore('?')
    }
    var unknownListings by remember { mutableStateOf<List<fr.vintedassistant.mobile.data.importer.ImportedListing>>(emptyList()) }
    var journal by remember { mutableStateOf(false) }
    var photosReady by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()
    var importJob by remember { mutableStateOf<Job?>(null) }
    // Contrôle du dressing : fiches qu'Étal croit sur Vinted et absentes des annonces actives.
    var check by remember { mutableStateOf<fr.vintedassistant.mobile.domain.ListingCheck.VintedGap?>(null) }
    var importProgress by remember { mutableStateOf<String?>(null) }

    val candidates = articles.orEmpty().filter { it.status.inStock }
    val article = candidates.firstOrNull { it.id == selectedId }

    val chooser = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uris = WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
        session.fileCallback?.onReceiveValue(if (result.resultCode == Activity.RESULT_OK) uris else null)
        session.fileCallback = null
    }

    BackHandler {
        val web = session.webView
        if (web != null && web.canGoBack()) web.goBack() else onClose()
    }
    DisposableEffect(Unit) {
        onDispose {
            session.fileCallback?.onReceiveValue(null)
            session.webView?.destroy()
            session.webView = null
        }
    }

    if (!accepted) {
        BetaWarning(modifier, onAccept, onClose)
        return
    }

    diagnostic?.let { text ->
        AlertDialog(
            onDismissRequest = { diagnostic = null },
            title = { Text("Diagnostic de la page") },
            text = { Text(text.take(3000), Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = {
                TextButton(onClick = { copyToClipboard(context, "Diagnostic", text); diagnostic = null }) { Text("Copier") }
            },
            dismissButton = { TextButton(onClick = { diagnostic = null }) { Text("Fermer") } },
        )
    }

    if (journal) IncidentJournalDialog(onDismiss = { journal = false })

    // Journal : chaque remplissage et chaque accroc y sont notés, pour les transmettre et mesurer la fiabilité.
    val incidents = context.container().incidents
    val version = remember { fr.vintedassistant.mobile.ui.screens.appVersion(context) }
    fun log(kind: IncidentLog.Kind, ok: Boolean, message: String, data: org.json.JSONObject? = null, note: String = "") {
        incidents.add(IncidentLog.Entry(System.currentTimeMillis(), kind, ok, version, IncidentLog.pathOf(currentUrl), message, data?.toString() ?: "", note))
    }

    suspend fun fillInner(a: Article, rotatePhotos: Boolean, rec: org.json.JSONObject, finish: (Boolean, String) -> Unit) {
        val draft = ListingTemplates.draft(a)
        // Saison des cadeaux (15 novembre – 24 décembre) : mention « idée cadeau » et mots-clés de Noël.
        val today = java.time.LocalDate.now()
        val description = fr.vintedassistant.mobile.domain.Growth.seasonal(a.description.ifBlank { draft.description }, today)
        val tags = fr.vintedassistant.mobile.domain.Growth.seasonalTags(a.keywords.ifBlank { draft.keywords }, today)
        val full = if (tags.isBlank() || description.contains(tags)) description else "$description\n\n$tags"
        val web = session.webView ?: return

        // « Remplir » ne marche que sur le formulaire « Vendre » : on l'ouvre et on attend qu'il soit chargé.
        if (!currentUrl.contains("/items/new")) {
            status = "Ouverture du formulaire « Vendre »…"
            web.loadUrl(SELL)
            delay(1500)
        }
        var ready = false
        for (attempt in 0 until 2) {
            for (i in 0 until 40) {
                if (web.evalJs(VintedPageScripts.formReady) == "1") { ready = true; break }
                delay(300)
            }
            if (ready) break
            // Journal du 4 décembre : page « /session-refresh » (session Vinted renouvelée) au lieu du formulaire.
            // Le formulaire est rouvert une fois, le temps que Vinted termine.
            rec.put("reopenedFrom", IncidentLog.pathOf(currentUrl))
            status = "Vinted renouvelle ta session : réouverture du formulaire « Vendre »…"
            web.loadUrl(SELL)
            delay(2_500)
        }
        rec.put("formReady", ready)
        if (!ready) {
            status = "Le formulaire « Vendre » n'est pas encore chargé (connexion lente ou page de connexion). Réessaie « Remplir » dans un instant."
            finish(false, "Formulaire « Vendre » pas chargé après 12 s")
            return
        }
        web.evaluateJavascript(VintedPageScripts.dialogFix, null)
        // Photos : le sélecteur de Vinted reçoit directement celles de la fiche.
        if (a.photos.isNotEmpty()) {
            val store = context.container().photoStore
            // Republication : la photo principale change d'une semaine à l'autre (jamais deux annonces identiques).
            val photos = if (rotatePhotos && a.photos.size > 1) {
                val k = ((System.currentTimeMillis() / (7L * 24 * 3600 * 1000)) % a.photos.size).toInt().coerceAtLeast(1)
                a.photos.drop(k) + a.photos.take(k)
            } else a.photos
            session.pendingPhotos = photos.map { store.shareUri(it) }
            photosReady = photos.size
            val before = web.evalJs(VintedPageScripts.photoCount)?.toIntOrNull() ?: 0
            rec.put("photosExpected", photos.size).put("photosBefore", before)
            if (before >= photos.size) {
                rec.put("photosShown", before).put("photosOk", true)
                session.pendingPhotos = emptyList(); photosReady = 0
            } else {
                // Photos déposées directement dans le champ fichier (réduites à 1600 px, sans métadonnées).
                val staged = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    photos.mapNotNull { name ->
                        store.thumbnail(name, 1600)?.let { bmp ->
                            val out = java.io.ByteArrayOutputStream()
                            bmp.compress(Bitmap.CompressFormat.JPEG, 88, out)
                            android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
                        }
                    }
                }
                staged.forEachIndexed { i, b64 -> web.evalJs(VintedPageScripts.stagePhoto(b64, first = i == 0)) }
                val dropped = if (staged.isEmpty()) "aucune photo lisible" else web.evalJs(VintedPageScripts.dropPhotos)
                rec.put("photosDropped", dropped)
                var shown = 0
                for (i in 0 until 20) {
                    shown = web.evalJs(VintedPageScripts.photoCount)?.toIntOrNull() ?: 0
                    if (shown >= before + photos.size) break
                    delay(500)
                }
                rec.put("photosShown", shown)
                val ok = shown >= photos.size
                rec.put("photosOk", ok)
                if (ok) { session.pendingPhotos = emptyList(); photosReady = 0 }
                // Sinon les photos restent prêtes : « Ajouter des photos » dans Vinted les reçoit directement.
            }
        }
        val textRaw = web.evalJs(VintedPageScripts.fill(a.title, full, ""))
        rec.put("text", textRaw?.let { runCatching { org.json.JSONObject(it) }.getOrNull() } ?: org.json.JSONObject.NULL)
        val filled = VintedPageScripts.fillSummary(textRaw)
        status = "$filled Catégorie en cours…"
        val c = CategoryGuess.of(a)
        web.evalJs(VintedPageScripts.categoryStart(c.query, c.leaves, c.gender, c.avoid))
        var result: org.json.JSONObject? = null
        for (i in 0 until 100) {
            delay(300)
            val raw = web.evalJs(VintedPageScripts.categoryResult)
            val json = raw?.let { runCatching { org.json.JSONObject(it) }.getOrNull() }
            if (json != null && json.optBoolean("done")) { result = json; break }
        }
        status = filled + " " + CategoryGuess.summary(result)
        rec.put("categoryQuery", c.query)
        rec.put("category", result ?: org.json.JSONObject().put("ok", false).put("error", "pas de réponse de la page en 30 s"))
        if (result == null || !result.optBoolean("ok")) {
            if (result != null) diagnostic = result.toString(2)
            finish(false, "Catégorie non choisie : " + (result?.optString("error") ?: "pas de réponse de la page"))
            return
        }
        // Détails apparus avec la catégorie : pour qui, marque, état, couleur, matériau.
        delay(800)
        web.evalJs(VintedPageScripts.detailsStart(DetailsGuess.fields(a)))
        var details: org.json.JSONObject? = null
        for (i in 0 until 300) {
            delay(300)
            val json = web.evalJs(VintedPageScripts.detailsResult)?.let { runCatching { org.json.JSONObject(it) }.getOrNull() }
            if (json != null && json.optBoolean("done")) { details = json; break }
        }
        // Prix en dernier : point décimal d'abord (« 9.50 »), virgule si Vinted ne le comprend pas.
        val cents = a.priceCents
        val dot = (cents / 100).toString() + (if (cents % 100 == 0L) "" else "." + (cents % 100).toString().padStart(2, '0'))
        // Un menu resté ouvert garde le clavier : le prix tapé n'arrive pas dans son champ (« NaN € »).
        web.evalJs(VintedPageScripts.closeDialogs)
        var closed = ""
        for (i in 0 until 12) { delay(300); closed = web.evalJs(VintedPageScripts.closedResult).orEmpty(); if (closed.isNotEmpty()) break }
        rec.put("menusClosedBeforePrice", closed)
        var priceOk = false
        val priceTries = org.json.JSONArray()
        rec.put("priceTries", priceTries)
        // Chaque essai est relu, et la méthode qui marche est notée.
        rec.put("priceProbe", web.evalJs(VintedPageScripts.priceProbe)?.let { runCatching { org.json.JSONObject(it) }.getOrNull() } ?: org.json.JSONObject.NULL)
        val comma = dot.replace('.', ',')
        fun good(shown: String): Boolean {
            val digits = shown.filter { it.isDigit() }
            // Le prix affiché doit correspondre à celui de la fiche (« 9,00 € » pour 9), pas seulement contenir un chiffre.
            return digits.isNotEmpty() && !shown.contains("NaN", ignoreCase = true) && !shown.contains("ERREUR") &&
                digits.trimStart('0').startsWith((cents / 100).toString())
        }
        // Journal du 5 décembre : les « NaN € » venaient d'une double sortie du champ (voir SINGLE_BLUR). Chaque
        // méthode remplace désormais tout le contenu du champ et n'en sort qu'une fois : plus besoin de le vider
        // avant (le vider le faisait sortir une fois de plus). Méthode 5 (focus, frappe, sortie, avec des pauses)
        // d'abord, les autres en secours.
        val tries = listOf(comma to 5, dot to 5, comma to 2, comma to 3, comma to 0, comma to 4, dot to 1)
        for ((v, method) in tries) {
            val before = web.evalJs(VintedPageScripts.readPrice).orEmpty()
            val set = if (method == 5) {
                web.evalJs(VintedPageScripts.priceStep("focus")); delay(400)
                web.evalJs(VintedPageScripts.priceStep("type", v)); delay(400)
                web.evalJs(VintedPageScripts.priceStep("blur")).orEmpty()
            } else web.evalJs(VintedPageScripts.setPrice(v, method))
            delay(1_000)
            val shown = web.evalJs(VintedPageScripts.readPrice).orEmpty()
            priceTries.put(org.json.JSONObject().put("typed", v).put("method", method).put("before", before).put("set", set ?: "").put("shown", shown))
            if (good(shown)) { priceOk = true; rec.put("priceMethod", method); break }
            // Après un échec, portrait du champ pour comprendre ce que le composant a retenu.
            if (priceTries.length() == 1) rec.put("priceProbeAfter", web.evalJs(VintedPageScripts.priceProbe)?.let { runCatching { org.json.JSONObject(it) }.getOrNull() } ?: org.json.JSONObject.NULL)
        }
        rec.put("package", web.evalJs(VintedPageScripts.packageSmall))
        rec.put("details", details ?: org.json.JSONObject().put("error", "pas de réponse de la page en 90 s"))
        rec.put("priceOk", priceOk)
        status = DetailsGuess.summary(details) + (if (priceOk) "" else " Prix à saisir à la main.")
        if (details == null || DetailsGuess.hasGaps(details)) details?.let { diagnostic = it.toString(2) }
        // Sans faute : tous les champs relevés sont bons (photos, texte, catégorie, détails, prix).
        val problems = IncidentLog.fieldsOf(IncidentLog.Entry(0, IncidentLog.Kind.FILL, true, "", data = rec.toString()))
            .filter { !it.second }.map { it.first }
        val clean = details != null && problems.isEmpty()
        finish(clean, if (clean) "Tout rempli" else "À reprendre : " + (problems.ifEmpty { listOf("détails sans réponse") }).joinToString(", "))
    }

    /** Remplit le formulaire « Vendre » avec la fiche [a] et note le résultat de chaque champ dans le journal. */
    suspend fun fillListing(a: Article, rotatePhotos: Boolean = false) {
        val started = System.currentTimeMillis()
        val rec = org.json.JSONObject()
            .put("article", org.json.JSONObject().put("id", a.id).put("title", a.title).put("category", a.category)
                .put("brand", a.brand).put("condition", a.condition).put("color", a.color).put("priceCents", a.priceCents)
                .put("photos", a.photos.size).put("republication", rotatePhotos))
            .put("series", if (queue.isEmpty()) org.json.JSONObject.NULL else "${queue.indexOf(a.id) + 1}/${queue.size}")
        fun finish(ok: Boolean, message: String) {
            rec.put("seconds", (System.currentTimeMillis() - started) / 1000)
            log(IncidentLog.Kind.FILL, ok, message, rec)
        }
        // Un seul remplissage à la fois : deux « Remplir » en parallèle se refermaient mutuellement leurs menus
        // (relevé du 19 novembre : 5 remplissages lancés dans la même minute).
        if (filling) { status = "Remplissage déjà en cours, patiente quelques secondes."; return }
        filling = true
        try { fillInner(a, rotatePhotos, rec, ::finish) } finally { filling = false }
        if (queue.isEmpty()) watchPublish = a.id
    }

    // --- Republication en série : l'application remplit, l'utilisateur touche « Ajouter » puis « Supprimer ». ---
    var queueIndex by rememberSaveable { mutableStateOf(if (queue.isEmpty()) -1 else 0) }
    var phase by rememberSaveable { mutableStateOf(SeriesPhase.IDLE) }
    var oldUrl by rememberSaveable { mutableStateOf("") }
    var sawOld by rememberSaveable { mutableStateOf(false) }
    var doneCount by rememberSaveable { mutableStateOf(0) }
    var skippedCount by rememberSaveable { mutableStateOf(0) }
    var seriesStartedAt by rememberSaveable { mutableStateOf(System.currentTimeMillis()) }
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val inSeries = queueIndex in queue.indices

    fun startCurrent() {
        val id = queue.getOrNull(queueIndex) ?: return
        val a = articles.orEmpty().firstOrNull { it.id == id } ?: return
        selectedId = id
        photosReady = 0
        session.pendingPhotos = emptyList()
        oldUrl = a.vintedUrl.substringBefore('?')
        sawOld = false
        phase = SeriesPhase.FILLING
        scope.launch {
            // Photo principale décalée seulement pour une republication ; une première mise en vente garde l'ordre choisi.
            fillListing(a, rotatePhotos = a.firstPublishedAt != null)
            phase = SeriesPhase.WAIT_PUBLISH
            haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
            // « Ajouter » amené à l'écran et entouré : il ne reste qu'à vérifier et toucher.
            var spot = "absent"
            for (i in 0 until 4) {
                spot = session.webView?.evalJs(VintedPageScripts.spotlight("publish")).orEmpty()
                if (spot == "ok") break
                delay(600)
            }
            status = "Annonce ${queueIndex + 1} sur ${queue.size} : " + (status ?: "") +
                (if (spot == "ok") " Vérifie, puis touche « Ajouter », entouré en orange." else " Vérifie, puis touche « Ajouter » en bas du formulaire.") +
                (if (a.firstPublishedAt != null) " L'ancienne annonce s'ouvrira ensuite, bouton « Supprimer » prêt." else "")
        }
    }

    fun next(skipped: Boolean = false) {
        if (skipped) skippedCount++ else doneCount++
        queueIndex++
        haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
        if (queueIndex in queue.indices) startCurrent() else {
            phase = SeriesPhase.IDLE
            val minutes = ((System.currentTimeMillis() - seriesStartedAt) / 60_000).coerceAtLeast(1)
            status = "Série terminée : $doneCount annonce(s) en $minutes min" +
                (if (skippedCount > 0) ", $skippedCount passée(s)" else "") + ". Pense à vérifier ton dressing."
        }
    }

    fun onNewListing(url: String) {
        val a = article ?: return
        log(IncidentLog.Kind.PUBLISH, true, "Nouvelle annonce reliée à sa fiche")
        onPublished(a)
        onLinkArticle(a.id, url)
        val old = oldUrl
        if (old.isBlank() || VintedLinks.itemId(old) == null) {
            status = if (a.firstPublishedAt == null) "Annonce publiée et reliée à sa fiche. Suivante…"
                else "Nouvelle annonce enregistrée. Pas d'ancienne annonce connue : supprime-la toi-même si elle existe."
            next()
        } else {
            phase = SeriesPhase.WAIT_DELETE
            sawOld = false
            deleteSince = System.currentTimeMillis()
            status = "Nouvelle annonce enregistrée. Ouverture de l'ancienne : touche « Supprimer », entouré en orange, puis confirme."
            session.webView?.loadUrl(old)
        }
    }

    // Hors série : après « Ajouter », Vinted ouvre la nouvelle annonce ; elle est reliée à la fiche remplie.
    // Relevé du 27 novembre : collier chapelet doré « En ligne » sans lien, publié après un simple « Remplir ».
    LaunchedEffect(currentUrl, watchPublish) {
        val id = watchPublish ?: return@LaunchedEffect
        if (inSeries) { watchPublish = null; return@LaunchedEffect }
        val itemId = VintedLinks.itemId(currentUrl) ?: return@LaunchedEffect
        if (currentUrl.contains("/edit")) return@LaunchedEffect
        val known = articles.orEmpty().mapNotNull { VintedLinks.itemId(it.vintedUrl) }.toSet()
        if (itemId in known) return@LaunchedEffect
        val a = articles.orEmpty().firstOrNull { it.id == id } ?: return@LaunchedEffect
        // Seulement sa propre annonce (boutons Modifier/Supprimer) et au titre de la fiche.
        var own = false
        for (i in 0 until 10) {
            delay(500)
            val r = session.webView?.evalJs(VintedPageScripts.ownListing).orEmpty()
            if (r.startsWith("1|")) {
                own = fr.vintedassistant.mobile.domain.StockLedger.similarity(r.substringAfter('|'), a.title) >= 0.6
                break
            }
        }
        if (!own) return@LaunchedEffect
        watchPublish = null
        onPublished(a)
        onLinkArticle(a.id, currentUrl.substringBefore('?'))
        log(IncidentLog.Kind.PUBLISH, true, "Nouvelle annonce reliée à sa fiche (hors série)")
        status = "Annonce publiée et reliée à « ${a.title.take(50)} »."
    }

    LaunchedEffect(articles != null) {
        if (articles != null && inSeries && phase == SeriesPhase.IDLE && doneCount == 0) startCurrent()
    }
    LaunchedEffect(currentUrl, phase) {
        when (phase) {
            SeriesPhase.WAIT_PUBLISH -> {
                val id = VintedLinks.itemId(currentUrl)
                // Annonce déjà reliée à une autre fiche : ce n'est pas la nouvelle (relevé du 4 décembre : une annonce
                // existante, ouverte pendant la série, avait été reliée à la fiche en cours).
                val knownIds = articles.orEmpty().filter { it.id != article?.id }.mapNotNull { VintedLinks.itemId(it.vintedUrl) }.toSet()
                if (id != null && !currentUrl.contains("/edit") && id != VintedLinks.itemId(oldUrl) && id !in knownIds) onNewListing(currentUrl.substringBefore('?'))
                else if (currentUrl.contains("/member/")) {
                    // Après « Ajouter », Vinted peut revenir au dressing au lieu d'ouvrir la nouvelle annonce :
                    // on y cherche l'annonce la plus récente au même titre, inconnue de l'application.
                    val web = session.webView
                    val a = article
                    if (web != null && a != null) {
                        val known = articles.orEmpty().mapNotNull { VintedLinks.itemId(it.vintedUrl) }.toSet()
                        status = "Recherche de la nouvelle annonce dans ton dressing…"
                        val (found, seen) = findNewOnDressing(web, a.title, known, stillWanted = { phase == SeriesPhase.WAIT_PUBLISH })
                        if (phase == SeriesPhase.WAIT_PUBLISH) {
                            if (found != null) onNewListing(found)
                            else {
                                status = "Nouvelle annonce pas encore dans le dressing. Ouvre-la, puis touche « Elle est en ligne »."
                                log(IncidentLog.Kind.PUBLISH, false, "Retour au dressing après « Ajouter », nouvelle annonce non repérée",
                                    seen.put("title", a.title).put("known", known.size))
                            }
                        }
                    }
                }
            }
            SeriesPhase.WAIT_DELETE -> {
                val oldId = VintedLinks.itemId(oldUrl)
                if (oldId != null && VintedLinks.itemId(currentUrl) == oldId) {
                    if (!sawOld) {
                        sawOld = true
                        // Boîtes de Vinted rendues visibles dans la page (la confirmation de « Supprimer » restait parfois
                        // transparente et bloquait les appuis).
                        session.webView?.evaluateJavascript(VintedPageScripts.dialogFix, null)
                        // Bouton « Supprimer » amené à l'écran et entouré, seulement sur sa propre annonce. Jamais touché ici.
                        for (i in 0 until 8) {
                            delay(500)
                            if (phase != SeriesPhase.WAIT_DELETE || VintedLinks.itemId(currentUrl) != oldId) break
                            val own = session.webView?.evalJs(VintedPageScripts.ownListing).orEmpty()
                            if (!own.startsWith("1|")) continue
                            if (session.webView?.evalJs(VintedPageScripts.spotlight("delete")) == "ok") break
                        }
                    }
                } else if (sawOld && currentUrl.isNotBlank() && !currentUrl.contains("/edit")) {
                    status = "Ancienne annonce supprimée. Annonce suivante…"
                    log(IncidentLog.Kind.DELETE, true, "Ancienne annonce supprimée, détection automatique")
                    next()
                }
            }
            else -> Unit
        }
    }

    // Boîte de Vinted invisible (ex. confirmation de « Supprimer », écran grisé sans rien de lisible) :
    // l'application l'affiche en fenêtre Android. Le bouton choisi par l'utilisateur est cliqué, rien d'autre.
    LaunchedEffect(Unit) {
        while (true) {
            delay(1200)
            val web = session.webView ?: continue
            // Pas pendant un remplissage ou un import ; une page encore « en chargement » n'empêche pas la boîte.
            if (filling || importJob != null || hidden != null) continue
            val raw = web.evalJs(VintedPageScripts.hiddenModal).orEmpty()
            if (raw.isBlank()) { hiddenSeen = ""; continue }
            val o = runCatching { org.json.JSONObject(raw) }.getOrNull() ?: continue
            if (o.optString("text") == hiddenSeen) continue
            hiddenSeen = o.optString("text")
            hidden = o
            log(IncidentLog.Kind.PAGE, true, "Boîte Vinted invisible affichée en fenêtre : " + o.optString("text").take(80), o)
        }
    }
    if (confirmSkipDelete) {
        AlertDialog(
            onDismissRequest = { confirmSkipDelete = false },
            title = { Text("Ancienne annonce pas supprimée") },
            text = {
                Text(
                    "L'ancienne annonce n'a pas encore été ouverte, donc pas supprimée. Si tu passes, elle restera en ligne en " +
                        "double sur Vinted. Étal la garde dans la liste des anciennes annonces à supprimer.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmSkipDelete = false
                    sawOld = false
                    session.webView?.loadUrl(oldUrl)
                    status = "Ancienne annonce en cours d'ouverture : touche « Supprimer », entouré en orange, puis confirme."
                }) { Text("Ouvrir l'ancienne") }
            },
            dismissButton = {
                TextButton(onClick = {
                    confirmSkipDelete = false
                    log(IncidentLog.Kind.DELETE, false, "Ancienne annonce passée sans suppression",
                        org.json.JSONObject().put("sawOld", false).put("oldId", VintedLinks.itemId(oldUrl) ?: 0))
                    VintedLinks.itemId(oldUrl)?.let { VintedLeftovers.add(context, it, article?.title.orEmpty()); leftoverTick++ }
                    next()
                }) { Text("Passer quand même") }
            },
        )
    }

    hidden?.let { o ->
        val buttons = o.optJSONArray("buttons") ?: org.json.JSONArray()
        // Fermée sans choisir : la boîte de la page est fermée aussi (« Annuler »), sinon elle reste invisible
        // par-dessus la page et chaque nouvel appui sur « Supprimer » semble ne rien faire.
        fun closeHidden() {
            val cancel = (0 until buttons.length()).map { buttons.getJSONObject(it) }
                .firstOrNull { Regex("annuler|fermer|cancel|retour", RegexOption.IGNORE_CASE).containsMatchIn(it.optString("t")) }
            if (cancel != null) session.webView?.evaluateJavascript(VintedPageScripts.clickModalButton(cancel.optInt("i")), null)
            hiddenSeen = ""
            hidden = null
        }
        AlertDialog(
            onDismissRequest = { closeHidden() },
            title = { Text("Vinted demande") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(o.optString("text"), style = MaterialTheme.typography.bodyMedium)
                    Text("Cette fenêtre de Vinted ne s'affichait pas dans la page. Choisis ici :", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    for (i in 0 until buttons.length()) {
                        val b = buttons.getJSONObject(i)
                        val label = b.optString("t")
                        val danger = Regex("supprim|delete", RegexOption.IGNORE_CASE).containsMatchIn(label)
                        OutlinedButton(
                            onClick = {
                                session.webView?.evaluateJavascript(VintedPageScripts.clickModalButton(b.optInt("i")), null)
                                // Suppression confirmée sur une ancienne annonce restée en double : elle quitte la liste.
                                if (danger) VintedLinks.itemId(currentUrl)?.let { id ->
                                    if (leftovers.any { it.id == id }) { VintedLeftovers.remove(context, id); leftoverTick++ }
                                }
                                hidden = null
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(label, color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { closeHidden() }) { Text("Fermer") } },
        )
    }

    // Dressing ouvert : annonces en ligne que l'application ne connaît pas (créées directement sur Vinted).
    LaunchedEffect(currentUrl, loading) {
        unknownListings = emptyList()
        if (loading || !currentUrl.contains("/member/")) return@LaunchedEffect
        delay(2500)
        val web = session.webView ?: return@LaunchedEffect
        val known = articles.orEmpty().mapNotNull { VintedLinks.itemId(it.vintedUrl) }.toSet()
        val doubles = VintedLeftovers.ids(context)
        unknownListings = readGrid(web).filter { it.itemId !in known && it.itemId !in doubles && !it.soldBadge }
    }

    if (reporting) {
        ReportDialog(onDismiss = { reporting = false }) { reason, note ->
            reporting = false
            val path = IncidentLog.pathOf(currentUrl)
            val data = org.json.JSONObject()
                .put("reason", reason)
                .put("status", status ?: "")
                .put("article", article?.let { org.json.JSONObject().put("id", it.id).put("title", it.title).put("category", it.category).put("condition", it.condition).put("color", it.color) } ?: org.json.JSONObject.NULL)
                .put("series", if (inSeries) org.json.JSONObject().put("index", queueIndex + 1).put("size", queue.size).put("phase", phase.name)
                    .put("oldId", VintedLinks.itemId(oldUrl) ?: 0).put("sawOld", sawOld) else org.json.JSONObject.NULL)
            val web = session.webView
            // État de la page joint, sauf sur la messagerie (pseudos, contenu des échanges).
            if (web == null || IncidentLog.privatePage(path)) {
                log(IncidentLog.Kind.REPORT, false, reason, data.put("page", "non relevée"), note)
            } else {
                web.evaluateJavascript(VintedPageScripts.diagnostic) { raw ->
                    val page = VintedPageScripts.decode(raw)?.let { runCatching { org.json.JSONObject(it) }.getOrNull() }
                    log(IncidentLog.Kind.REPORT, false, reason, data.put("page", page ?: "illisible"), note)
                }
            }
            Toast.makeText(context, "Noté. Envoie le journal quand tu veux : bouton « Journal ».", Toast.LENGTH_LONG).show()
        }
    }

    Column(modifier) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (inSeries) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Série ${queueIndex + 1}/${queue.size} : " + when (phase) {
                            SeriesPhase.FILLING -> "remplissage…"
                            SeriesPhase.WAIT_PUBLISH -> "touche « Ajouter »"
                            SeriesPhase.WAIT_DELETE -> "supprime l'ancienne"
                            SeriesPhase.IDLE -> "prêt"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.weight(1f),
                    )
                    if (phase == SeriesPhase.WAIT_PUBLISH) TextButton(onClick = {
                        log(IncidentLog.Kind.PUBLISH, true, "Annonce passée sans publier")
                        status = "Annonce passée."
                        next(skipped = true)
                    }) { Text("Passer") }
                    when (phase) {
                        SeriesPhase.WAIT_PUBLISH -> TextButton(onClick = {
                            val id = VintedLinks.itemId(currentUrl)
                            // Passage à la main : la détection automatique de la nouvelle annonce a manqué.
                            log(IncidentLog.Kind.PUBLISH, false, "« Elle est en ligne » touché à la main" + (if (id == null) ", pas sur une page d'annonce" else ""))
                            if (id != null && id != VintedLinks.itemId(oldUrl)) onNewListing(currentUrl.substringBefore('?'))
                            else {
                                // Pas sur une annonce : la nouvelle est cherchée dans le dressing (ouvert au besoin).
                                val web = session.webView
                                val a = article
                                if (web != null && a != null && currentUrl.contains("/member/")) {
                                    status = "Recherche de la nouvelle annonce dans ton dressing…"
                                    scope.launch {
                                        val known = articles.orEmpty().mapNotNull { VintedLinks.itemId(it.vintedUrl) }.toSet()
                                        val (found, _) = findNewOnDressing(web, a.title, known, tries = 4, stillWanted = { phase == SeriesPhase.WAIT_PUBLISH })
                                        if (phase != SeriesPhase.WAIT_PUBLISH) return@launch
                                        if (found != null) onNewListing(found)
                                        else status = "Toujours pas dans le dressing. Ouvre la nouvelle annonce, puis touche « Elle est en ligne »."
                                    }
                                } else if (web != null && dressingUrl.isNotBlank()) {
                                    status = "Ouverture de ton dressing pour y chercher la nouvelle annonce…"
                                    web.loadUrl(dressingUrl)
                                } else {
                                    status = "Ouvre la nouvelle annonce dans Vinted (ton dressing), puis touche à nouveau « Elle est en ligne »."
                                }
                            }
                        }) { Text("Elle est en ligne") }
                        SeriesPhase.WAIT_DELETE -> TextButton(onClick = {
                            if (System.currentTimeMillis() - deleteSince < 2_500) {
                                status = "Supprime d'abord l'ancienne annonce : bouton « Supprimer » entouré en orange."
                                return@TextButton
                            }
                            if (!sawOld) { confirmSkipDelete = true; return@TextButton }
                            log(IncidentLog.Kind.DELETE, false, "« Suivante » touché à la main : sortie de l'ancienne annonce non détectée",
                                org.json.JSONObject().put("sawOld", sawOld).put("oldId", VintedLinks.itemId(oldUrl) ?: 0))
                            // Suppression pas vue : l'ancienne annonce est gardée « à vérifier » ; le contrôle des annonces l'effacera
                            // de la liste si elle n'est plus en ligne.
                            VintedLinks.itemId(oldUrl)?.let { VintedLeftovers.add(context, it, article?.title.orEmpty()); leftoverTick++ }
                            next()
                        }) { Text("Suivante") }
                        else -> Unit
                    }
                    TextButton(onClick = { queueIndex = queue.size; phase = SeriesPhase.IDLE; status = "Série arrêtée." }) { Text("Arrêter") }
                }
                androidx.compose.material3.LinearProgressIndicator(
                    progress = {
                        val step = when (phase) { SeriesPhase.FILLING -> 0.15f; SeriesPhase.WAIT_PUBLISH -> 0.5f; SeriesPhase.WAIT_DELETE -> 0.8f; SeriesPhase.IDLE -> 0f }
                        ((queueIndex + step) / queue.size).coerceIn(0f, 1f)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.secondary,
                )
                if (phase == SeriesPhase.WAIT_DELETE && oldUrl.isNotBlank()) {
                    // Secours : si « Supprimer » ne répond pas ici, l'ancienne annonce s'ouvre dans l'appli Vinted.
                    OutlinedButton(
                        onClick = {
                            // Relevé de la page au moment du secours (boîtes ouvertes, bouton « Supprimer ») : la cause se lit dans le journal.
                            val web = session.webView
                            if (web != null) web.evaluateJavascript(VintedPageScripts.diagnostic) { raw ->
                                val page = VintedPageScripts.decode(raw)?.let { runCatching { org.json.JSONObject(it) }.getOrNull() }
                                log(IncidentLog.Kind.DELETE, false, "« Supprimer » ne répond pas : ancienne annonce ouverte dans l'appli Vinted",
                                    org.json.JSONObject().put("sawOld", sawOld).put("hiddenSeen", hiddenSeen.take(80)).put("page", page ?: "illisible"))
                            } else log(IncidentLog.Kind.DELETE, false, "« Supprimer » ne répond pas : ancienne annonce ouverte dans l'appli Vinted")
                            try {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(oldUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                status = "Supprime l'ancienne annonce dans l'appli Vinted, reviens ici, puis touche « Suivante »."
                            } catch (e: Exception) { status = "Impossible d'ouvrir l'appli Vinted." }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("« Supprimer » ne répond pas ? Ouvrir dans l'appli Vinted") }
                }
            }
            if (leftovers.isNotEmpty() && !inSeries) {
                val first = leftovers.first()
                androidx.compose.material3.Card(
                    colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(8.dp)) {
                        Text(
                            "${leftovers.size} ancienne(s) annonce(s) peut-être encore en ligne en double : « ${first.title.take(50)} »" +
                                (if (leftovers.size > 1) " et ${leftovers.size - 1} autre(s)" else "") + ". « Contrôler mes annonces » (dans ton dressing) vérifie.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Row {
                            TextButton(onClick = { session.webView?.loadUrl(first.url); status = "Si elle est en ligne, touche « Supprimer » puis confirme." }) { Text("Ouvrir") }
                            TextButton(onClick = { VintedLeftovers.remove(context, first.id); leftoverTick++ }) { Text("Déjà supprimée") }
                        }
                    }
                }
            }
            Box {
                OutlinedButton(onClick = { menu = true }, modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        article?.let { fr.vintedassistant.mobile.ui.PhotoThumb(it.photos.firstOrNull() ?: origins[it.id]?.supplierImage, size = 40.dp) }
                        Text(article?.let { "${it.title} • ${Money.formatEuros(it.priceCents)}" + (origins[it.id]?.variant?.takeIf { v -> v.isNotBlank() }?.let { v -> " • $v" } ?: "") }
                            ?: "Choisir l'article à publier")
                    }
                }
                if (menu) {
                    fr.vintedassistant.mobile.ui.ArticlePickerDialog(candidates, origins, onDismiss = { menu = false }) { a ->
                        selectedId = a.id; menu = false; photosReady = 0; session.pendingPhotos = emptyList()
                    }
                }
            }
            check?.let { gap -> VintedCheckDialog(gap, checkDoubles, onOpenDouble = { url -> check = null; session.webView?.loadUrl(url) }, onDismiss = { check = null }) { ids ->
                scope.launch {
                    context.container().articleRepository.forgetVinted(ids)
                    status = "${ids.size} fiche(s) retirée(s) de Vinted dans Étal. Elles restent en vente sur leurs autres plateformes."
                    check = null
                }
            } }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = {
                    val web = session.webView ?: return@OutlinedButton
                    scope.launch {
                        val text = web.evalJs(VintedPageScripts.pageText).orEmpty()
                        val offers = context.container().favoriteOffers
                        val r = offers.ingestPage(text)
                        if (r.read == 0) status = "Aucun favori lu sur cette page. Ouvre tes notifications Vinted, fais défiler la liste, puis réessaie."
                        else {
                            fr.vintedassistant.mobile.reminders.OfferReminder.schedule(context)
                            onFavoritesRead("${r.read} favori(s) lu(s), ${r.added} nouvelle(s) offre(s), ${r.already} déjà dans Offres sur favoris" +
                                (if (r.unknownTitles > 0) ", ${r.unknownTitles} titre(s) à rattacher" else "") + ".")
                        }
                    }
                }) { Text("Lire mes favoris") }
                Button(
                    enabled = importJob == null,
                    onClick = {
                        val web = session.webView ?: return@Button
                        importJob = scope.launch {
                            try {
                                status = runImport(context, web, session, currentUrl) { importProgress = it }
                            } catch (e: CancellationException) {
                                status = "Import arrêté. Ce qui a déjà été importé est conservé."
                                throw e
                            } catch (e: Exception) {
                                status = "Import interrompu par une erreur. Ce qui a déjà été importé est conservé."
                            } finally {
                                importProgress = null
                                importJob = null
                            }
                        }
                    },
                ) { Text(if (currentUrl.contains("/items/")) "Importer cette annonce" else "Importer tout mon dressing") }
                if (currentUrl.contains("/member/")) Button(
                    enabled = importJob == null,
                    onClick = {
                        val web = session.webView ?: return@Button
                        importJob = scope.launch {
                            try {
                                importProgress = "Lecture des annonces actives…"
                                val trace = org.json.JSONObject()
                                val read = readActive(web, trace)
                                log(IncidentLog.Kind.PAGE, read != null, "Contrôle des annonces : ${read?.size ?: 0} annonce(s) active(s) lue(s)", trace)
                                if (read == null) {
                                    status = "Aucune annonce lue sur cette page. Un relevé de la page est noté dans le journal de Vinted intégré : " +
                                        "exporte tes données (Réglages) et envoie-moi le ZIP."
                                } else {
                                    val repo = context.container().articleRepository
                                    // Anciennes annonces en double : celles qui ne sont plus en ligne quittent la liste ;
                                    // les autres sont montrées à part, jamais comptées comme annonces à importer.
                                    val doubles = VintedLeftovers.keepActive(context, read.map { it.itemId }.toSet())
                                    leftoverTick++
                                    checkDoubles = doubles
                                    val kept = read.filter { r -> doubles.none { it.id == r.itemId } }
                                    check = fr.vintedassistant.mobile.domain.ListingCheck.vintedGap(
                                        repo.articles.first(), repo.platformListings.first(),
                                        kept.map { it.itemId }.toSet(), kept.map { it.title },
                                    )
                                }
                            } catch (e: Exception) {
                                status = "Contrôle interrompu : ${e.message ?: "erreur"}"
                            } finally {
                                importProgress = null
                                importJob = null
                            }
                        }
                    },
                ) { Text("Contrôler mes annonces") }
                OutlinedButton(onClick = { session.webView?.loadUrl(SELL) }) { Text("Vendre") }
                Button(
                    enabled = article != null && !filling,
                    onClick = {
                        val a = article ?: return@Button
                        scope.launch { fillListing(a) }
                    },
                ) { Text(if (filling) "Remplissage…" else "Remplir") }
                OutlinedButton(onClick = { reporting = true }) { Text("Signaler") }
                OutlinedButton(onClick = { journal = true }) { Text("Journal") }
                OutlinedButton(
                    enabled = article != null && article.photos.isNotEmpty(),
                    onClick = {
                        val a = article ?: return@OutlinedButton
                        val store = context.container().photoStore
                        session.pendingPhotos = a.photos.map { store.shareUri(it) }
                        photosReady = a.photos.size
                        status = "${a.photos.size} photo(s) prête(s) : appuie sur « Ajouter des photos » dans Vinted."
                    },
                ) { Text(if (photosReady > 0) "Photos prêtes ($photosReady)" else "Préparer les photos") }
                OutlinedButton(enabled = article != null, onClick = {
                    article?.let(onPublished)
                    status = "Enregistré comme publié ici."
                }) { Text("C'est publié") }
                OutlinedButton(
                    enabled = article != null && VintedLinks.isVintedUrl(currentUrl) && currentUrl.contains("/items/"),
                    onClick = {
                        val a = article ?: return@OutlinedButton
                        onLinkArticle(a.id, currentUrl.substringBefore('?'))
                        status = "Lien de l'annonce associé à la fiche."
                    },
                ) { Text("Lier cette page") }
                OutlinedButton(onClick = {
                    // L'étape de la série en tête : on sait où elle s'est arrêtée, pas seulement sur quelle page.
                    val series = if (inSeries) "SÉRIE ${queueIndex + 1}/${queue.size}, étape $phase, ancienne annonce : " +
                        "${VintedLinks.itemId(oldUrl) ?: "aucune"}, ancienne vue : $sawOld\nMESSAGE : ${status ?: ""}\n" else "HORS SÉRIE\nMESSAGE : ${status ?: ""}\n"
                    val web = session.webView
                    web?.evaluateJavascript(VintedPageScripts.diagnostic) { r ->
                        web.evaluateJavascript(fr.vintedassistant.mobile.ui.web.WebDiagScripts.display) { d ->
                            val text = "Étal $version · Vinted intégré\n" + series +
                                (VintedPageScripts.decode(r) ?: "Diagnostic impossible sur cette page.") +
                                "\nAFFICHAGE ${VintedPageScripts.decode(d) ?: "relevé impossible"}\nTRACE ${session.trace.json()}\nAPPAREIL\n" +
                                fr.vintedassistant.mobile.data.DeviceReport.describe(context)
                            diagnostic = text
                            fr.vintedassistant.mobile.data.ErrorStore.get(context).record(
                                fr.vintedassistant.mobile.domain.ErrorLog.Source.REPORT, "Diagnostic Vinted intégré",
                                where = fr.vintedassistant.mobile.ui.web.WebTrace.pathOf(currentUrl), detail = text,
                            )
                        }
                    }
                }) { Text("Diagnostic") }
                OutlinedButton(onClick = {
                    // Copie de la page pour diagnostic : sans scripts ni styles, adresse, e-mails et téléphones retirés.
                    session.webView?.evaluateJavascript(fr.vintedassistant.mobile.ui.purchases.SupplierPageScripts.pageCopy) { r ->
                        val html = VintedPageScripts.decode(r)
                        if (html.isNullOrBlank()) { status = "Copie de la page impossible."; return@evaluateJavascript }
                        scope.launch {
                            try {
                                val file = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    val dir = java.io.File(context.cacheDir, "exports").apply { mkdirs() }
                                    java.io.File(dir, "page-vinted.html").apply { writeText(html) }
                                }
                                context.startActivity(context.container().dataExport.shareIntent(file, "text/html"))
                            } catch (e: Exception) {
                                status = "Copie de la page impossible."
                            }
                        }
                    }
                }) { Text("Envoyer la page") }
                TextButton(onClick = {
                    CookieManager.getInstance().removeAllCookies(null)
                    WebStorage.getInstance().deleteAllData()
                    session.webView?.loadUrl(HOME)
                    status = "Session Vinted effacée de l'application."
                }) { Text("Se déconnecter") }
            }
            if (unknownListings.isNotEmpty() && importJob == null) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
                    Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "${unknownListings.size} annonce(s) du dressing absente(s) de l'application : " +
                                unknownListings.take(3).joinToString { it.title.take(40) } + (if (unknownListings.size > 3) "…" else ""),
                            Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                        )
                        TextButton(onClick = {
                            val web = session.webView ?: return@TextButton
                            importJob = scope.launch {
                                try { status = runImport(context, web, session, currentUrl) { importProgress = it } + " Rattache-les ensuite à leur achat dans Stock, Registre et contrôle." }
                                catch (e: CancellationException) { status = "Import arrêté."; throw e }
                                catch (e: Exception) { status = "Import interrompu par une erreur." }
                                finally { importProgress = null; importJob = null; unknownListings = emptyList() }
                            }
                        }) { Text("Importer") }
                    }
                }
            }
            importProgress?.let { p ->
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                    Row(Modifier.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(p, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { importJob?.cancel() }) { Text("Arrêter") }
                    }
                }
            }
            status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        }

        AndroidView(
            modifier = Modifier.fillMaxWidth().weight(1f),
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = true
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            val uri = request.url
                            val host = uri.host?.lowercase().orEmpty()
                            if (uri.scheme == "https" && ALLOWED_HOSTS.containsMatchIn(host)) return false
                            // Tout le reste (liens externes, autres schémas) s'ouvre hors de l'application.
                            try {
                                ctx.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            } catch (e: Exception) {
                                Toast.makeText(ctx, "Lien non ouvert", Toast.LENGTH_SHORT).show()
                            }
                            return true
                        }

                        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                            session.trace.page("début", url)
                            loading = true
                            currentUrl = url.orEmpty()
                        }

                        // Vinted change de page sans recharger (navigation interne) : on suit l'adresse quand même.
                        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                            currentUrl = url.orEmpty()
                        }

                        // Erreur de chargement de la page principale (pas des images ni des publicités) : notée.
                        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
                            session.trace.error(request, error)
                            if (request.isForMainFrame) log(IncidentLog.Kind.PAGE, false, "Page non chargée : ${error.description} (code ${error.errorCode})")
                        }

                        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: android.webkit.WebResourceResponse) {
                            session.trace.http(request, response.statusCode)
                            if (request.isForMainFrame && response.statusCode >= 400) {
                                val path = IncidentLog.pathOf(request.url.toString())
                                // Annonce supprimée ou vendue (404) : normal, noté pour information seulement.
                                val gone = response.statusCode == 404 && path.startsWith("/items/")
                                log(IncidentLog.Kind.PAGE, gone, (if (gone) "Annonce introuvable (supprimée ?) : " else "Vinted a répondu ${response.statusCode} sur ") + path)
                            }
                        }

                        override fun onPageFinished(view: WebView, url: String?) {
                            view.evaluateJavascript(VintedPageScripts.dialogFix, null)
                            loading = false
                            currentUrl = url.orEmpty()
                            session.pageLoaded?.complete(Unit)
                        }
                    }
                    webChromeClient = object : WebChromeClient() {
                        override fun onConsoleMessage(consoleMessage: android.webkit.ConsoleMessage): Boolean {
                            session.trace.console(consoleMessage)
                            return false
                        }

                        // Confirmations de la page (« Supprimer cette annonce ? ») : affichées en fenêtre Android.
                        // Sans cela, une confirmation qui ne peut pas s'afficher est refusée sans rien dire.
                        override fun onJsConfirm(view: WebView, url: String?, message: String?, result: android.webkit.JsResult): Boolean {
                            return try {
                                android.app.AlertDialog.Builder(ctx).setMessage(message.orEmpty())
                                    .setPositiveButton("OK") { _, _ -> result.confirm() }
                                    .setNegativeButton("Annuler") { _, _ -> result.cancel() }
                                    .setOnCancelListener { result.cancel() }.show()
                                true
                            } catch (e: Exception) { false }
                        }

                        override fun onJsAlert(view: WebView, url: String?, message: String?, result: android.webkit.JsResult): Boolean {
                            return try {
                                android.app.AlertDialog.Builder(ctx).setMessage(message.orEmpty())
                                    .setPositiveButton("OK") { _, _ -> result.confirm() }
                                    .setOnCancelListener { result.confirm() }.show()
                                true
                            } catch (e: Exception) { false }
                        }

                        override fun onShowFileChooser(
                            webView: WebView,
                            filePathCallback: ValueCallback<Array<Uri>>,
                            fileChooserParams: FileChooserParams,
                        ): Boolean {
                            session.fileCallback?.onReceiveValue(null)
                            val ready = session.pendingPhotos
                            if (ready.isNotEmpty()) {
                                // Photos de la fiche fournies directement, sans passer par la galerie.
                                filePathCallback.onReceiveValue(ready.toTypedArray())
                                session.pendingPhotos = emptyList()
                                photosReady = 0
                                status = "${ready.size} photo(s) envoyée(s) au formulaire."
                                return true
                            }
                            session.fileCallback = filePathCallback
                            return try {
                                chooser.launch(fileChooserParams.createIntent())
                                true
                            } catch (e: Exception) {
                                session.fileCallback = null
                                false
                            }
                        }
                    }
                    session.webView = this
                    val start = article?.vintedUrl?.takeIf { VintedLinks.isVintedUrl(it) }
                        ?: if (article?.status == fr.vintedassistant.mobile.domain.ArticleStatus.DRAFT) SELL else HOME
                    loadUrl(start)
                }
            },
        )
    }
}

@Composable
private fun BetaWarning(modifier: Modifier, onAccept: () -> Unit, onClose: () -> Unit) {
    Column(modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Module bêta : Vinted intégré", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Ce module ouvre vinted.fr dans l'application et peut, à ta demande, remplir le formulaire " +
                        "de vente et y joindre les photos de la fiche. C'est le principe des extensions comme Bleam.",
                )
                Text(
                    "Risque : les conditions d'utilisation de Vinted (section 6) interdisent les outils externes " +
                        "non autorisés. Vinted peut restreindre ou suspendre un compte. Tu l'utilises sous ta responsabilité.",
                )
                Text(
                    "Garde-fous : tu te connectes toi-même, l'application ne voit ni ton mot de passe ni tes cookies, " +
                        "rien n'est publié ni envoyé sans ton appui dans Vinted, aucune protection n'est contournée " +
                        "(si Vinted affiche une vérification, c'est toi qui la fais), pas de messages en masse. " +
                        "Fonctionne application ouverte et téléphone déverrouillé uniquement.",
                )
            }
        }
        Button(onClick = onAccept, modifier = Modifier.fillMaxWidth()) { Text("J'ai compris, activer la bêta") }
        OutlinedButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text("Ne pas activer") }
    }
}


// ---------------------------------------------------------------------------------------------
// Import des annonces depuis les pages Vinted ouvertes par l'utilisateur.
// Lecture seule : défilement, filtre « Actifs » / « Vendus », ouverture de chaque annonce.
// Aucune modification sur Vinted. Pauses entre les pages pour ne pas surcharger le site.
// ---------------------------------------------------------------------------------------------

internal suspend fun WebView.evalJs(script: String): String? = suspendCancellableCoroutine { cont ->
    evaluateJavascript(script) { raw -> if (cont.isActive) cont.resume(VintedPageScripts.decode(raw)) }
}

private enum class SeriesPhase { IDLE, FILLING, WAIT_PUBLISH, WAIT_DELETE }

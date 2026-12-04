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
private class WebSession {
    var pendingPhotos: List<Uri> = emptyList()
    var pageLoaded: CompletableDeferred<Unit>? = null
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
        for (i in 0 until 40) {
            if (web.evalJs(VintedPageScripts.formReady) == "1") { ready = true; break }
            delay(300)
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
        // Journal du 28/11 : une fois « NaN € » affiché, chaque essai s'ajoute à ce texte ; les seules réussites ont
        // suivi un essai qui avait vidé le champ. Chaque essai part donc d'un champ vidé et relu vide.
        suspend fun clearPrice(): String {
            var shown = web.evalJs(VintedPageScripts.readPrice).orEmpty()
            var n = 0
            while (shown.isNotEmpty() && n < 3) {
                web.evalJs(VintedPageScripts.setPrice("", 2)); delay(700)
                shown = web.evalJs(VintedPageScripts.readPrice).orEmpty()
                if (shown.isNotEmpty()) {
                    web.evalJs(VintedPageScripts.priceStep("focus")); delay(350)
                    web.evalJs(VintedPageScripts.priceStep("type", "")); delay(350)
                    web.evalJs(VintedPageScripts.priceStep("blur")); delay(700)
                    shown = web.evalJs(VintedPageScripts.readPrice).orEmpty()
                }
                n++
            }
            return shown
        }
        fun good(shown: String): Boolean {
            val digits = shown.filter { it.isDigit() }
            // Le prix affiché doit correspondre à celui de la fiche (« 9,00 € » pour 9), pas seulement contenir un chiffre.
            return digits.isNotEmpty() && !shown.contains("NaN", ignoreCase = true) && !shown.contains("ERREUR") &&
                digits.trimStart('0').startsWith((cents / 100).toString())
        }
        // Méthode 5 : saisie en trois temps (focus, frappe, sortie) avec des pauses ; puis les anciennes méthodes.
        // Journal du 4/12 (38 remplissages) : les deux seules réussites après un « NaN € » ont suivi un essai qui
        // laissait le champ vide (et non « NaN »), et la réussite venait de l'essai juste après, méthode 3 ou 2.
        // Depuis la 1.12, la méthode 3 laissait bien le champ vide, mais l'essai suivant était la méthode 0, qui
        // échoue toujours. Ordre revu : après la méthode 3, de nouveau 3 puis 2, sans vider le champ entre les deux.
        val tries = listOf(comma to 5, dot to 5, comma to 2, dot to 2, comma to 3, comma to 3, comma to 2, comma to 3, dot to 0, comma to 4, dot to 1)
            .fold(mutableListOf<Pair<String, Int>>()) { acc, t -> if (acc.lastOrNull() == t && t.second != 3) acc else acc.apply { add(t) } }
        var lastShown: String? = null
        for ((v, method) in tries) {
            // Champ laissé vide par l'essai précédent : c'est l'état qui a précédé les réussites ; on ne le touche pas.
            val before = if (lastShown == "") "" else clearPrice()
            val set = if (method == 5) {
                web.evalJs(VintedPageScripts.priceStep("focus")); delay(400)
                web.evalJs(VintedPageScripts.priceStep("type", v)); delay(400)
                web.evalJs(VintedPageScripts.priceStep("blur")).orEmpty()
            } else web.evalJs(VintedPageScripts.setPrice(v, method))
            delay(1_000)
            val shown = web.evalJs(VintedPageScripts.readPrice).orEmpty()
            lastShown = shown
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
                        val wanted = fr.vintedassistant.mobile.domain.StockLedger.normalize(a.title)
                        var found: String? = null
                        for (i in 0 until 6) {
                            delay(1500)
                            if (phase != SeriesPhase.WAIT_PUBLISH) break
                            found = readGrid(web)
                                .filter { it.itemId !in known && fr.vintedassistant.mobile.domain.StockLedger.normalize(it.title) == wanted }
                                .maxByOrNull { it.itemId }?.url
                            if (found != null) break
                        }
                        if (phase == SeriesPhase.WAIT_PUBLISH) {
                            if (found != null) onNewListing(found)
                            else {
                                status = "Nouvelle annonce non repérée dans le dressing. Ouvre-la, puis touche « Elle est en ligne »."
                                log(IncidentLog.Kind.PUBLISH, false, "Retour au dressing après « Ajouter », nouvelle annonce non repérée",
                                    org.json.JSONObject().put("title", a.title).put("known", known.size))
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
            if (filling || importJob != null || loading || hidden != null) continue
            val raw = web.evalJs(VintedPageScripts.hiddenModal).orEmpty()
            if (raw.isBlank()) { hiddenSeen = ""; continue }
            val o = runCatching { org.json.JSONObject(raw) }.getOrNull() ?: continue
            if (o.optString("text") == hiddenSeen) continue
            hiddenSeen = o.optString("text")
            hidden = o
            log(IncidentLog.Kind.PAGE, true, "Boîte Vinted invisible affichée en fenêtre : " + o.optString("text").take(80), o)
        }
    }
    hidden?.let { o ->
        val buttons = o.optJSONArray("buttons") ?: org.json.JSONArray()
        AlertDialog(
            onDismissRequest = { hidden = null },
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
                                hidden = null
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(label, color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { hidden = null }) { Text("Fermer") } },
        )
    }

    // Dressing ouvert : annonces en ligne que l'application ne connaît pas (créées directement sur Vinted).
    LaunchedEffect(currentUrl, loading) {
        unknownListings = emptyList()
        if (loading || !currentUrl.contains("/member/")) return@LaunchedEffect
        delay(2500)
        val web = session.webView ?: return@LaunchedEffect
        val known = articles.orEmpty().mapNotNull { VintedLinks.itemId(it.vintedUrl) }.toSet()
        unknownListings = readGrid(web).filter { it.itemId !in known && !it.soldBadge }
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
                            else status = "Ouvre la nouvelle annonce dans Vinted (ton dressing), puis touche à nouveau « Elle est en ligne »."
                        }) { Text("Elle est en ligne") }
                        SeriesPhase.WAIT_DELETE -> TextButton(onClick = {
                            log(IncidentLog.Kind.DELETE, false, "« Suivante » touché à la main : sortie de l'ancienne annonce non détectée",
                                org.json.JSONObject().put("sawOld", sawOld).put("oldId", VintedLinks.itemId(oldUrl) ?: 0))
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
                            log(IncidentLog.Kind.DELETE, false, "« Supprimer » ne répond pas : ancienne annonce ouverte dans l'appli Vinted")
                            try {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(oldUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                status = "Supprime l'ancienne annonce dans l'appli Vinted, reviens ici, puis touche « Suivante »."
                            } catch (e: Exception) { status = "Impossible d'ouvrir l'appli Vinted." }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("« Supprimer » ne répond pas ? Ouvrir dans l'appli Vinted") }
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
            check?.let { gap -> VintedCheckDialog(gap, onDismiss = { check = null }) { ids ->
                scope.launch {
                    context.container().articleRepository.forgetVinted(ids)
                    status = "${ids.size} fiche(s) retirée(s) de Vinted dans Étal. Elles restent en vente sur leurs autres plateformes."
                    check = null
                }
            } }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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
                                    check = fr.vintedassistant.mobile.domain.ListingCheck.vintedGap(
                                        repo.articles.first(), repo.platformListings.first(),
                                        read.map { it.itemId }.toSet(), read.map { it.title },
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
                    session.webView?.evaluateJavascript(VintedPageScripts.diagnostic) { r ->
                        diagnostic = series + (VintedPageScripts.decode(r) ?: "Diagnostic impossible sur cette page.")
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
                            loading = true
                            currentUrl = url.orEmpty()
                        }

                        // Vinted change de page sans recharger (navigation interne) : on suit l'adresse quand même.
                        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                            currentUrl = url.orEmpty()
                        }

                        // Erreur de chargement de la page principale (pas des images ni des publicités) : notée.
                        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
                            if (request.isForMainFrame) log(IncidentLog.Kind.PAGE, false, "Page non chargée : ${error.description} (code ${error.errorCode})")
                        }

                        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: android.webkit.WebResourceResponse) {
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

private const val MAX_DETAILED = 100

private suspend fun WebView.evalJs(script: String): String? = suspendCancellableCoroutine { cont ->
    evaluateJavascript(script) { raw -> if (cont.isActive) cont.resume(VintedPageScripts.decode(raw)) }
}

private suspend fun loadAndWait(web: WebView, session: WebSession, url: String): Boolean {
    val done = CompletableDeferred<Unit>()
    session.pageLoaded = done
    web.loadUrl(url)
    val ok = withTimeoutOrNull(25_000) { done.await() } != null
    session.pageLoaded = null
    return ok
}

/** Fait défiler le dressing jusqu'à ce que plus aucune annonce ne se charge. */
private suspend fun scrollToEnd(web: WebView) {
    var last = -1
    var stable = 0
    repeat(40) {
        val count = web.evalJs(VintedPageScripts.scrollAndCount)?.toIntOrNull() ?: 0
        if (count == last) stable++ else stable = 0
        last = count
        if (stable >= 2) return
        delay(1_500)
    }
}

/**
 * Annonces actives du dressing affiché : onglet « Actifs » choisi, page déroulée jusqu'au bout, cartes « Vendu »
 * écartées. Null si l'onglet n'a pas pu être choisi ou si rien n'a été lu (on ne conclut rien d'une page vide).
 */
private suspend fun readActive(web: WebView, trace: org.json.JSONObject): List<ImportedListing>? {
    // Filtre « Actifs » déjà choisi : on n'y touche pas (un second appui peut le décocher et recharger la grille).
    val state = web.evalJs(VintedPageScripts.filterState("actifs")) ?: "absent"
    trace.put("filter", state)
    if (state == "unselected") web.evalJs(VintedPageScripts.clickFilter("actifs"))
    val shown = waitForItems(web)
    trace.put("shown", shown)
    if (shown > 0) scrollToEnd(web)
    val grid = readGrid(web)
    trace.put("read", grid.size).put("soldBadges", grid.count { it.soldBadge })
    val active = grid.filter { !it.soldBadge }
    if (active.isEmpty()) {
        web.evalJs(VintedPageScripts.dressingProbe)?.let { runCatching { trace.put("probe", org.json.JSONObject(it)) } }
        return null
    }
    return active
}

/** Attend que des annonces s'affichent (connexion lente : jusqu'à 20 secondes). Renvoie leur nombre. */
private suspend fun waitForItems(web: WebView): Int {
    repeat(40) {
        val n = web.evalJs(VintedPageScripts.itemCount)?.toIntOrNull() ?: 0
        if (n > 0) return n
        delay(500)
    }
    return 0
}

@Composable
private fun VintedCheckDialog(
    gap: fr.vintedassistant.mobile.domain.ListingCheck.VintedGap,
    onDismiss: () -> Unit,
    onApply: (List<Long>) -> Unit,
) {
    val chosen = remember(gap) { androidx.compose.runtime.mutableStateMapOf<Long, Boolean>().apply { gap.missing.forEach { put(it.id, true) } } }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Contrôle de tes annonces Vinted") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Actives sur Vinted et connues d'Étal : ${gap.matched}." + (if (gap.unknown > 0) " Inconnues d'Étal : ${gap.unknown} (« Importer » les relie)." else ""))
                if (gap.missing.isEmpty()) {
                    Text("Tout concorde : chaque fiche qu'Étal croit sur Vinted y est bien en ligne.")
                } else {
                    Text(
                        "${gap.missing.size} fiche(s) qu'Étal croit sur Vinted ne sont pas dans tes annonces actives. " +
                            "Vérifie l'onglet « Vendus » de Vinted : une vente non enregistrée se saisit dans la fiche. " +
                            "Les autres sont retirées de Vinted dans Étal (lien effacé) et restent en vente ailleurs.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    gap.missing.forEach { a ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.material3.Checkbox(checked = chosen[a.id] == true, onCheckedChange = { chosen[a.id] = it })
                            Text("#${a.id} ${a.title.take(60)} (${fr.vintedassistant.mobile.domain.Money.formatEuros(a.priceCents)})", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = {
            val ids = chosen.filterValues { it }.keys.toList()
            TextButton(enabled = ids.isNotEmpty(), onClick = { onApply(ids) }) { Text("Retirer de Vinted (${ids.size})") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Fermer") } },
    )
}

private suspend fun readGrid(web: WebView): List<ImportedListing> =
    web.evalJs(VintedPageScripts.grid)?.let { runCatching { PageImport.parseGrid(it) }.getOrNull() }.orEmpty()

private suspend fun runImport(
    context: Context,
    web: WebView,
    session: WebSession,
    currentUrl: String,
    progress: (String) -> Unit,
): String {
    val repository = context.container().articleRepository

    // Page d'une seule annonce.
    if (currentUrl.contains("/items/")) {
        progress("Lecture de l'annonce…")
        val listing = web.evalJs(VintedPageScripts.item)?.let { runCatching { PageImport.parseItem(it) }.getOrNull() }
            ?: return "Annonce non reconnue sur cette page. Lance le diagnostic et transmets-le."
        val result = repository.upsertImported(listing, sold = false)
        val photos = repository.attachRemotePhotos(result.articleId, listing.imageUrls)
        return (if (result.created) "Annonce importée" else "Fiche mise à jour") + " : ${listing.title}" +
            (if (photos > 0) ", $photos photo(s)." else ".")
    }

    if (!currentUrl.contains("/member/")) {
        return "Ouvre d'abord ton profil Vinted (ton dressing, là où s'affichent tes annonces), puis relance l'import."
    }
    val profileUrl = currentUrl

    // 1. Annonces en vente.
    progress("Chargement des annonces en vente…")
    val activeState = web.evalJs(VintedPageScripts.filterState("actifs"))
    if (activeState == "unselected") web.evalJs(VintedPageScripts.clickFilter("actifs"))
    waitForItems(web)
    scrollToEnd(web)
    val activeGrid = readGrid(web)

    // 2. Annonces vendues.
    progress("Chargement des annonces vendues…")
    val soldFilter = web.evalJs(VintedPageScripts.clickFilter("vendus")) == "true"
    val soldGrid = if (soldFilter) {
        delay(2_500)
        waitForItems(web)
        scrollToEnd(web)
        readGrid(web)
    } else emptyList()
    // Onglet « Vendus » réellement différent de « Actifs » : sinon le clic n'a rien changé, on ne s'y fie pas.
    val soldTabOk = soldFilter && soldGrid.map { it.itemId }.toSet() != activeGrid.map { it.itemId }.toSet()
    // Vendue : lue dans l'onglet « Vendus », ou carte portant le badge « Vendu » (quel que soit l'onglet).
    val soldList = ((if (soldTabOk) soldGrid else emptyList()) + (activeGrid + soldGrid).filter { it.soldBadge })
        .distinctBy { it.itemId }
    val soldIds = soldList.map { it.itemId }.toSet()
    val active = activeGrid.filter { it.itemId !in soldIds }
    val activeIds = active.map { it.itemId }.toSet()
    val all = active.map { it to false } + soldList.map { it to true }
    if (all.isEmpty()) {
        loadAndWait(web, session, profileUrl)
        return "Aucune annonce trouvée sur cette page. Lance le diagnostic sur ton dressing et transmets-le."
    }

    // 3. Doublons d'avant : annonces republiées, annonces vendues lues comme en ligne.
    progress("Vérification des doublons…")
    val activeFilter = activeState == "selected" || activeState == "unselected"
    val fix = repository.reconcileImport(activeIds, soldIds, reliable = activeFilter && soldTabOk)

    // 4. Fiches de base. Une annonce vendue inconnue ne crée une vente que lors du tout premier import :
    // ensuite, la vente est déjà enregistrée (notification ou export Vinted) et serait comptée deux fois.
    val scan = activeIds + soldIds
    val taken = HashSet<Long>()
    val createSold = repository.sales.first().isEmpty()
    var created = 0
    var soldUnknown = 0
    all.forEach { (listing, isSold) ->
        if (listing.itemId in fix.skipItemIds) return@forEach
        val res = repository.upsertImported(listing, isSold, scan, taken, createSold, soldIds)
        if (res.created) created++
        if (res.articleId == 0L) soldUnknown++
    }

    // 4. Détail de chaque annonce (description, marque, taille, état, photos).
    var detailed = 0
    var photos = 0
    val toDetail = all.filter { it.first.itemId !in fix.skipItemIds }.take(MAX_DETAILED)
    toDetail.forEachIndexed { index, (listing, isSold) ->
        progress("Fiche ${index + 1} / ${toDetail.size} : ${listing.title}")
        if (!loadAndWait(web, session, listing.url)) return@forEachIndexed
        delay(1_500)
        val item = web.evalJs(VintedPageScripts.item)?.let { runCatching { PageImport.parseItem(it) }.getOrNull() }
        if (item != null && item.itemId == listing.itemId) {
            val merged = item.copy(
                favorites = item.favorites ?: listing.favorites,
                views = item.views ?: listing.views,
                priceCents = item.priceCents ?: listing.priceCents,
            )
            val result = repository.upsertImported(merged, isSold, scan, null, createSold)
            if (result.articleId != 0L) {
                photos += repository.attachRemotePhotos(result.articleId, merged.imageUrls.ifEmpty { listing.imageUrls })
                detailed++
            }
        } else {
            val res = repository.upsertImported(listing, isSold, scan, null, createSold)
            if (res.articleId != 0L) photos += repository.attachRemotePhotos(res.articleId, listing.imageUrls, max = 1)
        }
        delay(2_000)
    }
    loadAndWait(web, session, profileUrl)

    return buildString {
        append("${active.size} en vente et ${soldList.size} vendue(s) trouvées ; ")
        append("$created nouvelle(s) fiche(s), $detailed complétée(s), $photos photo(s) téléchargée(s).")
        if (fix.merged + fix.removed > 0) append(" Doublons corrigés : ${fix.merged} fusionné(s), ${fix.removed} retiré(s).")
        if (fix.markedSold > 0) append(" ${fix.markedSold} fiche(s) passée(s) en vendue, sans vente rattachée : voir Registre et contrôle.")
        if (soldUnknown > 0) append(" $soldUnknown vente(s) sans fiche correspondante, non ajoutée(s) pour ne pas doubler tes ventes.")
        if (!soldTabOk) append(" Onglet « Vendus » non lu : seules les cartes marquées « Vendu » ont été vues comme vendues.")
        if (all.size > MAX_DETAILED) append(" Détail limité aux $MAX_DETAILED premières : relance pour la suite.")
        append(" Complète le coût d'achat de chaque fiche pour avoir tes marges.")
    }
}

private enum class SeriesPhase { IDLE, FILLING, WAIT_PUBLISH, WAIT_DELETE }

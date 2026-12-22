package fr.vintedassistant.mobile.ui.depop

import android.annotation.SuppressLint
import kotlinx.coroutines.flow.first
import android.app.Activity
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.JsResult
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import fr.vintedassistant.mobile.data.files.Gallery
import fr.vintedassistant.mobile.domain.Article
import fr.vintedassistant.mobile.domain.ArticleStatus
import fr.vintedassistant.mobile.domain.DepopSite
import fr.vintedassistant.mobile.domain.Money
import fr.vintedassistant.mobile.domain.PhotoHandout
import fr.vintedassistant.mobile.domain.SalePlatform
import fr.vintedassistant.mobile.domain.DepopDiagnosis
import fr.vintedassistant.mobile.ui.vinted.evalJs
import fr.vintedassistant.mobile.ui.ArticlePickerDialog
import fr.vintedassistant.mobile.ui.PieceOrigin
import fr.vintedassistant.mobile.ui.container
import fr.vintedassistant.mobile.ui.copyToClipboard
import fr.vintedassistant.mobile.ui.screens.LocalLiveListings
import fr.vintedassistant.mobile.ui.screens.platformTint
import kotlinx.coroutines.launch

/** Ce que le WebView partage avec l'écran : la page, et le choix de fichiers qui attend sa réponse. */
private class DepopSession {
    var webView: WebView? = null
    var fileCallback: ValueCallback<Array<Uri>>? = null
    var multiple = false
    var galleryIntent: Intent? = null
    var handout: PhotoHandout<Uri>? = null
}

/**
 * « Depop intégré » : le site depop.com dans Étal. L'utilisateur s'y connecte et y publie lui-même ; Étal fait ce que
 * font une galerie et un presse-papiers : il propose les photos de la fiche quand la page demande des photos, copie
 * la description (titre court en première ligne, au plus cinq hashtags) et le prix, et note l'annonce publiée.
 * Aucun script ne remplit ni ne lit les pages : les conditions de Depop interdisent les robots et l'accès automatisé
 * non autorisés. Depop dit que la publication sur son site se fait surtout sur ordinateur : la « Version ordinateur »
 * (désactivée d'office depuis 1.65.2 : elle peut faire échouer la vérification Cloudflare) présente Étal comme un navigateur d'ordinateur, comme le ferait Chrome.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun DepopWebScreen(
    articles: List<Article>?,
    origins: Map<Long, PieceOrigin>,
    modifier: Modifier,
    onOpenArticle: (Long) -> Unit,
    onPublished: (articleId: Long, url: String) -> Unit,
    onClose: () -> Unit,
    initialArticleId: Long? = null,
    /** Bêta « Remplir » acceptée après l'avertissement (conditions de Depop). */
    betaAccepted: Boolean = false,
    onBeta: (Boolean) -> Unit = {},
    /** Annonces reprises : (fiche, lien) confirmés par l'utilisateur. */
    onImported: (List<Pair<Long, String>>) -> Unit = {},
    /** Captures d'écran sur la JVM : un cadre à la place du site. */
    preview: Boolean = false,
) {
    val context = LocalContext.current
    val live = LocalLiveListings.current
    val session = remember { DepopSession() }
    val scope = rememberCoroutineScope()
    val tint = platformTint(SalePlatform.DEPOP)
    var selectedId by rememberSaveable { mutableStateOf(initialArticleId) }
    var desktop by rememberSaveable { mutableStateOf(false) }
    var help by rememberSaveable { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    var askPhotos by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var loadingSince by remember { mutableStateOf(0L) }
    val events = remember { androidx.compose.runtime.mutableStateListOf<DepopDiagnosis.Event>() }
    var diagnosis by remember { mutableStateOf<Pair<List<String>, String>?>(null) }
    var stuck by remember { mutableStateOf(false) }
    fun note(kind: String, text: String) {
        events += DepopDiagnosis.Event(System.currentTimeMillis(), kind, text.take(160))
        if (events.size > 60) events.removeAt(0)
    }
    var currentUrl by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var filling by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var survey by remember { mutableStateOf<String?>(null) }

    // Fiches déjà en ligne sur Depop : à ne pas republier.
    val onDepop = remember(live) {
        live.filter { it.live && SalePlatform.of(it.platform) == SalePlatform.DEPOP }.map { it.articleId }.toSet()
    }
    // Première fiche en vente ou en brouillon qui n'est pas encore sur Depop, choisie d'office.
    LaunchedEffect(articles, onDepop) {
        if (selectedId == null) {
            selectedId = articles?.firstOrNull { (it.status == ArticleStatus.ONLINE || it.status == ArticleStatus.DRAFT) && it.id !in onDepop }?.id
        }
    }
    val article = articles?.firstOrNull { it.id == selectedId }
    val currentArticle by rememberUpdatedState(article)

    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uris = WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
        session.fileCallback?.onReceiveValue(if (result.resultCode == Activity.RESULT_OK) uris else null)
        session.fileCallback = null
    }

    fun cancelChooser() {
        session.fileCallback?.onReceiveValue(null)
        session.fileCallback = null
    }

    fun openGallery() {
        val intent = session.galleryIntent ?: return cancelChooser()
        try { gallery.launch(intent) } catch (e: Exception) { cancelChooser(); status = "Galerie non ouverte." }
    }

    fun deliver(uris: List<Uri>) {
        session.fileCallback?.onReceiveValue(uris.toTypedArray())
        session.fileCallback = null
    }

    // Photos de la fiche, sur demande de la page et après le choix de l'utilisateur : toutes d'un coup si la page en
    // accepte plusieurs, sinon une par appui. Depop prend jusqu'à quatre photos.
    fun giveFichePhotos() {
        val a = article
        if (a == null || a.photos.isEmpty()) return openGallery()
        val store = context.container().photoStore
        val uris = a.photos.take(4).map { store.shareUri(it) }
        if (session.multiple || uris.size == 1) {
            session.handout = null
            deliver(uris)
            status = if (uris.size == 1) "La photo de la fiche est dans le formulaire." else "Les ${uris.size} photos de la fiche sont dans le formulaire."
            return
        }
        val h = session.handout?.takeIf { it.articleId == a.id } ?: PhotoHandout(a.id, uris).also { session.handout = it }
        val rank = h.nextRank
        deliver(h.take(multiple = false))
        status = if (rank < h.total) "Photo $rank sur ${h.total}. Touche encore l'ajout de photo dans Depop pour la suivante."
        else "Photo $rank sur ${h.total} : toutes les photos de la fiche sont dans le formulaire."
    }

    fun copy(label: String, text: String, done: String) {
        copyToClipboard(context, label, text)
        status = done
    }

    fun publish() {
        val a = article ?: return
        val url = DepopSite.productUrl(currentUrl).orEmpty()
        onPublished(a.id, url)
        session.handout = null
        val next = articles?.firstOrNull { (it.status == ArticleStatus.ONLINE || it.status == ArticleStatus.DRAFT) && it.id !in onDepop && it.id != a.id }
        selectedId = next?.id
        status = (if (url.isNotBlank()) "Annonce Depop notée avec son lien. " else "Annonce Depop notée. Partage-lui son lien plus tard pour l'ouvrir d'ici. ") +
            (next?.let { "Suivant : « ${it.title.take(50)} »." } ?: "Plus rien à publier sur Depop.")
    }

    fun pasteLink() {
        val clip = runCatching { context.getSystemService(ClipboardManager::class.java)?.primaryClip }.getOrNull()
        val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
        val link = DepopSite.linkIn(text)
        if (link == null) status = "Aucun lien copié. Sur le lien (e-mail de connexion, annonce) : appui long, « Copier l'adresse du lien »."
        else { session.webView?.loadUrl(link); status = null }
    }

    fun toGallery() {
        val a = article ?: return
        val store = context.container().photoStore
        scope.launch {
            val n = Gallery.save(context, a.photos.map { store.file(it) })
            status = if (n == 0) "Photos non copiées dans la galerie."
            else (if (n == 1) "1 photo copiée" else "$n photos copiées") + " dans la galerie, album ${Gallery.ALBUM}, pour l'appli Depop."
        }
    }

    // Bêta « Remplir » : photos de la fiche déposées si le formulaire n'en a pas, puis description et prix s'ils sont
    // vides. Rien n'est publié : l'utilisateur choisit catégorie et état, vérifie, puis publie dans Depop.
    fun fill(a: Article) {
        val web = session.webView ?: return
        if (!DepopSite.isSellForm(currentUrl)) { status = "« Remplir » marche dans le formulaire de vente : touche « Vendre » d'abord."; return }
        filling = true
        scope.launch {
            try {
                var photos = ""
                if (a.photos.isNotEmpty()) {
                    val st = web.evalJs(DepopPageScripts.photoState)?.let { runCatching { org.json.JSONObject(it) }.getOrNull() }
                    if ((st?.optInt("inputs") ?: 0) > 0 && (st?.optInt("shown") ?: 0) == 0) {
                        val store = context.container().photoStore
                        // Réduites à 1600 px et réencodées : sans les métadonnées des fichiers d'origine.
                        val staged = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            a.photos.take(4).mapNotNull { n ->
                                store.thumbnail(n, 1600)?.let { bmp ->
                                    val out = java.io.ByteArrayOutputStream()
                                    bmp.compress(Bitmap.CompressFormat.JPEG, 88, out)
                                    android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
                                }
                            }
                        }
                        staged.forEachIndexed { i, b -> web.evalJs(DepopPageScripts.stagePhoto(b, first = i == 0)) }
                        val dropped = web.evalJs(DepopPageScripts.dropPhotos)
                        photos = if (dropped?.toIntOrNull() != null) "$dropped photo(s) déposée(s). " else "Photos non déposées ($dropped) : touche l'ajout de photos. "
                    }
                }
                // 1.77.1 : remplissage complet d'après le relevé de Nuage (21 déc. 2026). Jamais « Post » ni brouillon.
                val prefs = context.getSharedPreferences(DEPOP_PREFS, android.content.Context.MODE_PRIVATE)
                val shipping = prefs.getLong(K_SHIPPING, -1L).takeIf { it >= 0 }
                val sku = run {
                    val c = context.container()
                    val stock = fr.vintedassistant.mobile.domain.StockLedger.build(c.purchaseRepository.orders.first(), c.articleRepository.articles.first())
                    stock.productOf(a)?.lots?.firstNotNullOfOrNull { l -> l.sku.takeIf { it.isNotBlank() } } ?: "ETAL-${a.id}"
                }
                val v = fr.vintedassistant.mobile.domain.DepopForm.values(a, DepopSite.fieldPrice(a), sku, shipping)
                val payload = org.json.JSONObject()
                    .put("description", DepopSite.description(a)).put("group", v.group).put("category", v.category).put("brand", v.brand)
                    .put("condition", v.condition ?: "").put("type", v.type ?: "").put("colors", org.json.JSONArray(v.colors))
                    .put("styles", org.json.JSONArray(v.styles)).put("occasions", org.json.JSONArray(v.occasions)).put("age", v.age ?: "")
                    .put("sku", v.sku).put("price", v.price).put("shipping", v.shippingPrice ?: "")
                note("remplir", "début : ${v.group} > ${v.category}, ${v.type ?: "type ?"}, ${v.condition ?: "état ?"}")
                val start = web.evalJs(DepopPageScripts.fillAll(payload))?.let { runCatching { org.json.JSONObject(it) }.getOrNull() }
                if (start?.optBoolean("notSell") == true) { status = "Pas sur le formulaire de vente : touche « Vendre »."; note("remplir", "pas sur le formulaire"); return@launch }
                var res: org.json.JSONObject? = null
                for (i in 0 until 75) {
                    kotlinx.coroutines.delay(400)
                    val raw = web.evalJs(DepopPageScripts.fillAllResult)
                    res = raw?.let { runCatching { org.json.JSONObject(it) }.getOrNull() }
                    if (res?.optString("state") == "done") break
                }
                val steps = res?.optJSONArray("steps")
                val lines = (0 until (steps?.length() ?: 0)).map { i -> steps!!.getJSONArray(i).let { "${it.getString(0)} : ${it.getString(1)}" } }
                lines.forEach { note("remplir", it) }
                val ok = lines.count { it.endsWith(": ok") || it.endsWith(": gardé") }
                val bad = lines.filterNot { it.endsWith(": ok") || it.endsWith(": gardé") }
                status = photos + (if (res?.optString("state") != "done") "Remplissage pas terminé en 30 s. " else "") +
                    "$ok champ(s) remplis sur ${lines.size}." +
                    (if (bad.isNotEmpty()) " À faire à la main : " + bad.joinToString(" ; ") { it.substringBefore(" : ") } + " (détail dans « Diagnostic »)." else "") +
                    " Vérifie, puis « Save as a draft » ou « Post » : c'est toi qui publies."
            } catch (e: Exception) {
                status = "Remplissage interrompu : ${e.message ?: "erreur"}."
            } finally { filling = false }
        }
    }

    fun takeSurvey() {
        val web = session.webView ?: return
        scope.launch {
            val page = web.evalJs(DepopPageScripts.survey)
            survey = "Étal ${fr.vintedassistant.mobile.ui.screens.appVersion(context)} · Depop intégré\nPAGE ${page ?: "relevé impossible"}"
        }
    }

    // Diagnostic : relevé de la page (taille du texte affiché seulement) et verdict en clair.
    fun diagnose() {
        scope.launch {
            val chars = session.webView?.evalJs("(function(){return String(document.body?document.body.innerText.trim().length:0);})();")
                ?.trim('"')?.toIntOrNull()
            if (session.webView?.evalJs(DepopDiagnosis.CHECK_FAILED_JS)?.contains("1") == true) note("vérification", "échec de la vérification de sécurité")
            val f = DepopDiagnosis.Facts(currentUrl, loading, if (loading) System.currentTimeMillis() - loadingSince else 0, chars, desktop, events.toList())
            val v = DepopDiagnosis.verdict(f)
            diagnosis = v to DepopDiagnosis.report(fr.vintedassistant.mobile.ui.screens.appVersion(context), f, v)
        }
    }

    // Ça coince : chargement de plus de 20 s, ou page blanche 6 s après la fin du chargement.
    LaunchedEffect(loading, currentUrl) {
        stuck = false
        if (preview) return@LaunchedEffect
        if (loading) { kotlinx.coroutines.delay(20_000); if (loading) stuck = true }
        else {
            kotlinx.coroutines.delay(6_000)
            val chars = session.webView?.evalJs("(function(){return String(document.body?document.body.innerText.trim().length:0);})();")
                ?.trim('"')?.toIntOrNull()
            val h = currentUrl.substringAfter("://").substringBefore('/')
            val failed = session.webView?.evalJs(DepopDiagnosis.CHECK_FAILED_JS)?.contains("1") == true
            if (failed) note("vérification", "échec de la vérification de sécurité")
            if (chars == 0 || failed || h.endsWith("accounts.google.com")) stuck = true
        }
    }

    BackHandler {
        val web = session.webView
        if (web != null && web.canGoBack()) web.goBack() else onClose()
    }
    DisposableEffect(Unit) {
        onDispose {
            session.fileCallback?.onReceiveValue(null)
            session.fileCallback = null
            session.webView?.destroy()
            session.webView = null
            runCatching { CookieManager.getInstance().flush() }
        }
    }

    diagnosis?.let { (verdict, report) ->
        AlertDialog(
            onDismissRequest = { diagnosis = null },
            title = { Text("Diagnostic Depop") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    verdict.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    Text(report, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                TextButton(onClick = { session.webView?.reload(); diagnosis = null; note("action", "recharger") }) { Text("Recharger") }
            },
            dismissButton = {
                TextButton(onClick = { copyToClipboard(context, "Diagnostic Depop", report); diagnosis = null; status = "Rapport copié : colle-le-moi dans Claude." }) { Text("Copier le rapport") }
            },
        )
    }
    if (help) DepopHelpDialog(betaAccepted, onBeta) { help = false }
    if (importing && articles != null) {
        DepopImportDialog(articles, live, origins, onDismiss = { importing = false }) { pairs ->
            importing = false
            onImported(pairs)
            status = "${pairs.size} annonce(s) Depop reliée(s) à leur fiche."
        }
    }
    survey?.let { text ->
        AlertDialog(
            onDismissRequest = { survey = null },
            title = { Text("Relevé de la page Depop") },
            text = { Text(text.take(4000), Modifier.verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodySmall) },
            confirmButton = { TextButton(onClick = { copyToClipboard(context, "Relevé", text); survey = null; status = "Relevé copié : colle-le-moi dans Claude." }) { Text("Copier") } },
            dismissButton = { TextButton(onClick = { survey = null }) { Text("Fermer") } },
        )
    }
    if (picking && articles != null) {
        ArticlePickerDialog(
            articles.filter { it.id !in onDepop },
            origins,
            onDismiss = { picking = false },
        ) { a -> selectedId = a.id; session.handout = null; picking = false; status = "Bijou choisi : « ${a.title.take(50)} »." }
    }
    if (askPhotos) {
        AlertDialog(
            onDismissRequest = { askPhotos = false; cancelChooser() },
            title = { Text("Photos pour Depop") },
            text = { Text("Mettre les photos de « ${article?.title?.take(50).orEmpty()} » ? Depop en prend quatre au plus.") },
            confirmButton = { Button(onClick = { askPhotos = false; giveFichePhotos() }) { Text("Photos de la fiche") } },
            dismissButton = { TextButton(onClick = { askPhotos = false; openGallery() }) { Text("Galerie") } },
        )
    }

    Column(modifier) {
        // Navigation et mode d'affichage.
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AssistChip(onClick = { session.webView?.loadUrl(DepopSite.SELL) }, label = { Text("Vendre") })
            AssistChip(onClick = { session.webView?.loadUrl(DepopSite.HUB) }, label = { Text("Selling Hub") })
            AssistChip(onClick = { session.webView?.loadUrl(DepopSite.HOME) }, label = { Text("Accueil") })
            AssistChip(onClick = { diagnose() }, label = { Text("Diagnostic") })
            FilterChip(selected = desktop, onClick = {
                desktop = !desktop
                session.webView?.let { w ->
                    w.settings.userAgentString = if (desktop) DepopSite.desktopAgent(android.webkit.WebSettings.getDefaultUserAgent(context)) else null
                    w.settings.useWideViewPort = desktop
                    w.settings.loadWithOverviewMode = desktop
                    w.reload()
                }
            }, label = { Text("Version ordinateur") })
            AssistChip(onClick = { importing = true }, label = { Text("Reprendre des annonces") })
            if (betaAccepted) AssistChip(onClick = { takeSurvey() }, label = { Text("Relevé") })
            AssistChip(onClick = { pasteLink() }, label = { Text("Coller un lien") })
            AssistChip(onClick = { help = true }, label = { Text("Aide") })
        }
        // Bijou choisi et ce qu'Étal peut copier.
        Surface(color = tint.copy(alpha = 0.10f), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            article?.let { "${it.title} · ${Money.formatEuros(it.priceCents)}" } ?: "Aucun bijou choisi",
                            style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        if (article != null) Text(
                            "${article.photos.size} photo(s)" + if (article.id in onDepop) " · déjà sur Depop" else "",
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = { picking = true }) { Text("Changer") }
                }
                if (article != null) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    // 1.77.2 : toujours visible ; bêta coupée, il ouvre l'aide sur l'interrupteur.
                    Button(onClick = { if (betaAccepted) fill(article) else help = true }, enabled = !filling) { Text(if (filling) "Remplissage…" else "Remplir") }
                    OutlinedButton(onClick = {
                        copy("Description", DepopSite.description(article), "Description copiée (titre en première ligne). Dans Depop, touche la description et colle.")
                    }) { Text("Description") }
                    OutlinedButton(onClick = {
                        val p = Money.formatPlain(article.priceCents)
                        copy("Prix", p, "Prix copié : $p. Dans Depop, touche le prix et colle.")
                    }) { Text("Prix") }
                    Button(onClick = { publish() }, enabled = article.id !in onDepop) { Text("C'est publié") }
                    OutlinedButton(onClick = { toGallery() }) { Text("Photos dans la galerie") }
                    TextButton(onClick = { onOpenArticle(article.id) }) { Text("Fiche") }
                }
                status?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary) }
            }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (stuck) {
            Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Ça coince ?", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onErrorContainer)
                    TextButton(onClick = { stuck = false; diagnose() }) { Text("Diagnostic") }
                    TextButton(onClick = { stuck = false }) { Text("Ignorer") }
                }
            }
        }
        if (preview) {
            Box(Modifier.fillMaxWidth().weight(1f).background(MaterialTheme.colorScheme.surfaceVariant)) {
                Text("depop.com", Modifier.align(Alignment.Center), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            AndroidView(
                modifier = Modifier.fillMaxWidth().weight(1f),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = true
                        if (desktop) {
                            settings.userAgentString = DepopSite.desktopAgent(settings.userAgentString)
                            settings.useWideViewPort = true
                            settings.loadWithOverviewMode = true
                        }
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                if (!request.isForMainFrame) return false
                                val uri = request.url
                                if (DepopSite.staysInApp(uri.scheme, uri.host)) return false
                                try {
                                    ctx.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                } catch (e: Exception) {
                                    Toast.makeText(ctx, "Lien non ouvert", Toast.LENGTH_SHORT).show()
                                }
                                return true
                            }

                            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                                loading = true
                                loadingSince = System.currentTimeMillis()
                                currentUrl = url.orEmpty()
                                note("page", DepopDiagnosis.clean(url))
                            }

                            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                                currentUrl = url.orEmpty()
                            }

                            override fun onPageFinished(view: WebView, url: String?) {
                                loading = false
                                currentUrl = url.orEmpty()
                                note("chargée", DepopDiagnosis.clean(url))
                                if (DepopSite.isMagicLinkPage(url)) status = DepopSite.MAGIC_HINT
                            }

                            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: android.webkit.WebResourceResponse) {
                                if (request.isForMainFrame) note("http", "${response.statusCode} ${DepopDiagnosis.clean(request.url.toString())}")
                            }

                            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                                note("moteur", "affichage arrêté")
                                status = "L'affichage de Depop s'est arrêté. Ferme et rouvre Depop intégré."
                                session.webView = null
                                return true
                            }

                            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                if (request.isForMainFrame) {
                                    note("réseau", "${error.errorCode} ${error.description}")
                                    loading = false
                                    status = "Page Depop non chargée (${error.description}). Vérifie la connexion, puis « Vendre » ou retour."
                                }
                            }
                        }
                        webChromeClient = object : WebChromeClient() {
                            override fun onConsoleMessage(m: android.webkit.ConsoleMessage): Boolean {
                                if (m.messageLevel() == android.webkit.ConsoleMessage.MessageLevel.ERROR &&
                                    !DepopSite.consoleNoise(m.message().orEmpty())) note("console", m.message().orEmpty())
                                return true
                            }

                            override fun onJsConfirm(view: WebView, url: String?, message: String?, result: JsResult): Boolean = try {
                                android.app.AlertDialog.Builder(ctx).setMessage(message.orEmpty())
                                    .setPositiveButton("OK") { _, _ -> result.confirm() }
                                    .setNegativeButton("Annuler") { _, _ -> result.cancel() }
                                    .setOnCancelListener { result.cancel() }.show()
                                true
                            } catch (e: Exception) { false }

                            override fun onJsAlert(view: WebView, url: String?, message: String?, result: JsResult): Boolean = try {
                                android.app.AlertDialog.Builder(ctx).setMessage(message.orEmpty())
                                    .setPositiveButton("OK") { _, _ -> result.confirm() }
                                    .setOnCancelListener { result.confirm() }.show()
                                true
                            } catch (e: Exception) { false }

                            // La page demande des photos : Étal propose celles de la fiche choisie, ou la galerie.
                            override fun onShowFileChooser(
                                webView: WebView,
                                filePathCallback: ValueCallback<Array<Uri>>,
                                fileChooserParams: FileChooserParams,
                            ): Boolean {
                                session.fileCallback?.onReceiveValue(null)
                                session.fileCallback = filePathCallback
                                session.multiple = fileChooserParams.mode == FileChooserParams.MODE_OPEN_MULTIPLE
                                session.galleryIntent = runCatching { fileChooserParams.createIntent() }.getOrNull()
                                val a = currentArticle
                                if (a != null && a.photos.isNotEmpty()) askPhotos = true
                                else {
                                    if (a == null) status = "Choisis le bijou en haut : Étal proposera ses photos."
                                    openGallery()
                                }
                                return true
                            }
                        }
                        session.webView = this
                        loadUrl(DepopSite.SELL)
                    }
                },
            )
        }
    }
}

@Composable
private fun DepopHelpDialog(betaActive: Boolean, onBeta: (Boolean) -> Unit, onDone: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("Depop intégré") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Le site Depop, dans Étal. Connecte-toi à ton compte la première fois : la connexion reste.")
                Text(
                    "Pour publier : choisis le bijou en haut, touche « Vendre ». Quand Depop demande des photos, Étal propose " +
                        "celles de la fiche (quatre au plus). « Description » copie le texte avec le titre en première ligne " +
                        "(Depop n'a pas de champ titre) ; « Prix » copie le prix. Tu choisis catégorie et état, tu publies dans " +
                        "Depop, puis « C'est publié » ici : l'annonce est comptée dans l'encadré Depop.",
                )
                Text(
                    "Connecte-toi en version mobile : la vérification de sécurité de Depop peut échouer en « Version ordinateur ». " +
                        "Une fois connecté, si la création d'annonce n'apparaît pas, active « Version ordinateur » (page plus large, " +
                        "pince pour zoomer) ou ouvre le « Selling Hub » puis « Drafts ».",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "Connexion : Google refuse sa connexion dans les navigateurs intégrés aux applis, prends l'e-mail et le mot " +
                        "de passe. Si Depop envoie un lien par e-mail, copie-le (appui long) puis « Coller un lien ». Si rien ne " +
                        "passe, « Photos dans la galerie » met les photos dans l'album Étal pour l'appli Depop.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text("Bêta « Remplir »", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Les conditions de Depop interdisent les robots et l'accès automatisé non autorisés. Activée, la bêta dépose " +
                        "les photos de la fiche et remplit description, catégorie, marque, état, type, couleurs, styles, prix et envoi " +
                        "quand tu touches « Remplir ». Elle ne publie jamais et n'enregistre pas de brouillon : tu vérifies et tu publies. Le risque pour le compte est le même qu'avec Muse ; " +
                        "Opla a déjà refusé des annonces remplies ainsi. À tes risques, désactivable ici.",
                    style = MaterialTheme.typography.bodySmall,
                )
                androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Activer « Remplir »", Modifier.weight(1f))
                    androidx.compose.material3.Switch(checked = betaActive, onCheckedChange = onBeta)
                }
                // 1.77.1 : prix d'envoi demandé à l'acheteur, rempli par « Remplir » ; vide = champ laissé tel quel.
                val ctx = LocalContext.current
                val prefs = remember { ctx.getSharedPreferences(DEPOP_PREFS, android.content.Context.MODE_PRIVATE) }
                var ship by remember {
                    mutableStateOf(prefs.getLong(K_SHIPPING, -1L).takeIf { it >= 0 }?.let { fr.vintedassistant.mobile.domain.Money.formatPlain(it) } ?: "")
                }
                androidx.compose.material3.OutlinedTextField(
                    value = ship,
                    onValueChange = { t ->
                        ship = t
                        val cents = fr.vintedassistant.mobile.domain.Money.parseEuros(t)
                        prefs.edit().apply { if (t.isBlank() || cents == null) remove(K_SHIPPING) else putLong(K_SHIPPING, cents) }.apply()
                    },
                    label = { Text("Prix d'envoi Depop (€), vide : non rempli") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { TextButton(onClick = onDone) { Text("Compris") } },
    )
}


/** Reprise d'annonces Depop créées hors d'Étal : liens collés, fiche proposée pour chacun, confirmation. */
@Composable
private fun DepopImportDialog(
    articles: List<Article>,
    live: List<fr.vintedassistant.mobile.domain.PlatformListing>,
    origins: Map<Long, PieceOrigin>,
    onDismiss: () -> Unit,
    onConfirm: (List<Pair<Long, String>>) -> Unit,
) {
    val context = LocalContext.current
    var text by remember { mutableStateOf("") }
    var choice by remember { mutableStateOf<Map<String, Long?>>(emptyMap()) }
    var picking by remember { mutableStateOf<String?>(null) }
    val rows = remember(text, articles, live) { fr.vintedassistant.mobile.domain.DepopLinks.plan(text, articles, live) }
    fun chosen(r: fr.vintedassistant.mobile.domain.DepopLinks.Row) = if (choice.containsKey(r.url)) choice[r.url] else r.articleId
    val ready = rows.mapNotNull { r -> chosen(r)?.let { it to r.url } }
    picking?.let { url ->
        ArticlePickerDialog(articles, origins, onDismiss = { picking = null }) { a -> choice = choice + (url to a.id); picking = null }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Reprendre des annonces Depop") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Colle les liens des annonces Depop (ceux que Muse t'a donnés), un par ligne, avec le prix sur la ligne si tu l'as. " +
                        "Étal propose la fiche de chacune ; rien n'est noté avant « Relier ».",
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        val clip = runCatching { context.getSystemService(ClipboardManager::class.java)?.primaryClip }.getOrNull()
                        text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                    }) { Text("Coller") }
                    if (text.isNotEmpty()) TextButton(onClick = { text = ""; choice = emptyMap() }) { Text("Effacer") }
                }
                androidx.compose.material3.OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text("Liens") }, minLines = 3, maxLines = 6)
                if (text.isNotBlank() && rows.isEmpty()) Text("Aucun lien d'annonce Depop nouveau dans ce texte.", style = MaterialTheme.typography.bodySmall)
                rows.forEach { r ->
                    val id = chosen(r)
                    val a = articles.firstOrNull { it.id == id }
                    Column(Modifier.fillMaxWidth()) {
                        Text(r.words.ifBlank { r.url }, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                a?.let { "→ n° ${it.id} « ${it.title.take(40)} » ${Money.formatEuros(it.priceCents)}" } ?: "→ aucune fiche trouvée",
                                Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                                color = if (a == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                            )
                            TextButton(onClick = { picking = r.url }) { Text("Choisir") }
                            if (a != null) TextButton(onClick = { choice = choice + (r.url to null) }) { Text("Ignorer") }
                        }
                    }
                }
            }
        },
        confirmButton = { Button(onClick = { onConfirm(ready) }, enabled = ready.isNotEmpty()) { Text("Relier (${ready.size})") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } },
    )
}

/** Réglage de Depop intégré : prix d'envoi demandé à l'acheteur (centimes), rempli par « Remplir » s'il est fixé. */
internal const val DEPOP_PREFS = "depop_integre"
internal const val K_SHIPPING = "envoi_cents"

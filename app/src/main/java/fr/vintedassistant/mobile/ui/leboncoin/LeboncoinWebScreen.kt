package fr.vintedassistant.mobile.ui.leboncoin

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import fr.vintedassistant.mobile.domain.Article
import fr.vintedassistant.mobile.domain.LeboncoinAd
import fr.vintedassistant.mobile.domain.PlatformLinks
import fr.vintedassistant.mobile.domain.SalePlatform
import fr.vintedassistant.mobile.domain.SellerApps
import fr.vintedassistant.mobile.ui.container
import fr.vintedassistant.mobile.ui.copyToClipboard
import fr.vintedassistant.mobile.ui.vinted.VintedPageScripts
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** Réglages d'une plateforme ouverte dans la fenêtre intégrée. */
private class WebPlatform(val platform: SalePlatform, val deposit: String, val allowed: Regex, val myListings: String?, val myListingsHint: String)

private fun webPlatform(p: SalePlatform) = when (p) {
    SalePlatform.FACEBOOK -> WebPlatform(
        p, "https://www.facebook.com/marketplace/create/item",
        Regex("""(^|\.)(facebook\.com|messenger\.com|fbcdn\.net)$"""),
        "https://www.facebook.com/marketplace/you/selling", "« Mes annonces » s'ouvre avec le bouton du même nom.",
    )
    // captcha-delivery.com : vérification anti-robots de Leboncoin, à faire par l'utilisateur dans la fenêtre.
    else -> WebPlatform(
        SalePlatform.LEBONCOIN, "https://www.leboncoin.fr/deposer-une-annonce",
        Regex("""(^|\.)(leboncoin\.fr|captcha-delivery\.com|accounts\.google\.com|appleid\.apple\.com|facebook\.com)$"""),
        null, "Ouvrez « Mes annonces » depuis le menu de Leboncoin (☰).",
    )
}

private class LbcSession {
    var webView: WebView? = null
    var pendingPhotos: List<Uri> = emptyList()
    var fileCallback: ValueCallback<Array<Uri>>? = null
}

/**
 * « Leboncoin intégré » : leboncoin.fr dans l'application, connexion faite par l'utilisateur lui-même (l'appli ne
 * voit pas le mot de passe). « Remplir » complète les champs de l'étape affichée à partir de la fiche ; l'utilisateur
 * passe lui-même d'une étape à l'autre et appuie lui-même sur le bouton de publication. Aucun clic de validation,
 * aucune navigation automatique, aucune lecture des messages, aucun envoi en série.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun LeboncoinWebScreen(articles: List<Article>?, initialArticleId: Long?, modifier: Modifier, onClose: () -> Unit, platform: SalePlatform = SalePlatform.LEBONCOIN) {
    val cfg = remember(platform) { webPlatform(platform) }
    val name = cfg.platform.label.substringBefore(' ')
    var found by remember { mutableStateOf<List<PlatformLinks.Match>?>(null) }
    val context = LocalContext.current
    val session = remember { LbcSession() }
    val scope = rememberCoroutineScope()
    var selectedId by rememberSaveable { mutableStateOf(initialArticleId) }
    var menu by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var filling by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var diagnostic by remember { mutableStateOf<String?>(null) }
    var intro by rememberSaveable { mutableStateOf(true) }
    var pageUrl by remember { mutableStateOf("") }
    var compact by rememberSaveable { mutableStateOf(false) }

    val candidates = articles.orEmpty().filter { it.status.inStock }
    val article = candidates.firstOrNull { it.id == selectedId }
    val ad = article?.let { LeboncoinAd.from(it, today = java.time.LocalDate.now(), platform = cfg.platform) }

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

    if (intro) {
        AlertDialog(
            onDismissRequest = { intro = false },
            title = { Text("$name intégré") },
            text = {
                Text(
                    "Connectez-vous vous-même à $name, ouvrez « Déposer une annonce », puis touchez « Remplir » à chaque étape. " +
                        "L'appli complète le titre, la description, le prix, l'état et les photos de la fiche. Vous passez les étapes " +
                        "et vous publiez vous-même : rien ne part sans vous.\n\n" +
                        "« Lire mes annonces » relie vos annonces en ligne à vos fiches, depuis la page que vous avez ouverte.\n\n" +
                        "Rappel : revendre des bijoux achetés pour la revente relève d'une activité professionnelle. " +
                        "Un compte particulier risque une suspension ; un statut pro (SIRET) est fait pour ça.",
                )
            },
            confirmButton = { TextButton(onClick = { intro = false }) { Text("J'ai compris") } },
        )
    }

    diagnostic?.let { text ->
        AlertDialog(
            onDismissRequest = { diagnostic = null },
            title = { Text("Diagnostic de l'étape") },
            text = { Text(text.take(3000), Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton(onClick = { copyToClipboard(context, "Diagnostic Leboncoin", text); diagnostic = null }) { Text("Copier") } },
            dismissButton = { TextButton(onClick = { diagnostic = null }) { Text("Fermer") } },
        )
    }

    found?.let { matches ->
        AlertDialog(
            onDismissRequest = { found = null },
            title = { Text("${matches.size} annonce(s) lue(s) sur $name") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val known = matches.count { it.article != null }
                    Text("$known reliée(s) à une fiche, ${matches.size - known} sans fiche correspondante.", style = MaterialTheme.typography.bodySmall)
                    matches.forEach { m ->
                        Text(
                            "• ${m.found.title.take(60)}" + (m.found.priceCents?.let { " (${it / 100} €)" } ?: "") +
                                (m.article?.let { "\n   → fiche « ${it.title.take(50)} »" } ?: "\n   → aucune fiche"),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = matches.any { it.article != null }, onClick = {
                    val todo = matches.filter { it.article != null }
                    found = null
                    scope.launch {
                        val repo = context.container().articleRepository
                        var ok = 0
                        todo.forEach { m -> runCatching { repo.syncListing(m.article!!.id, cfg.platform.label, m.found.url, m.found.priceCents) }.onSuccess { ok++ } }
                        status = "$ok annonce(s) $name reliée(s) à leur fiche (lien et prix)."
                    }
                }) { Text("Relier") }
            },
            dismissButton = { TextButton(onClick = { found = null }) { Text("Fermer") } },
        )
    }

    suspend fun prepareFiles(a: Article): List<String> {
        val store = context.container().photoStore
        session.pendingPhotos = a.photos.map { store.shareUri(it) }
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            a.photos.mapNotNull { name ->
                store.thumbnail(name, 1600)?.let { bmp ->
                    val out = java.io.ByteArrayOutputStream()
                    bmp.compress(Bitmap.CompressFormat.JPEG, 88, out)
                    android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
                }
            }
        }
    }

    fun fill() {
        val a = article ?: return
        val listing = ad ?: return
        val web = session.webView ?: return
        if (filling) return
        filling = true
        scope.launch {
            try {
                val raw = web.evalJs(LeboncoinScripts.fill(listing.title, listing.description, listing.priceEuros))
                val res = raw?.let { runCatching { org.json.JSONObject(it) }.getOrNull() }
                val done = mutableListOf<String>()
                val issues = mutableListOf<String>()
                fun field(key: String, name: String) {
                    val v = res?.optString(key).orEmpty()
                    when {
                        v.isEmpty() -> Unit
                        v == "ok" || v == "déjà" || v == "cliqué" -> done += name
                        else -> issues += "$name ($v)"
                    }
                }
                field("title", "titre"); field("description", "description"); field("price", "prix"); field("condition", "état neuf")
                if (res?.has("titleCut") == true) issues += "titre coupé à ${res.optInt("titleCut")} caractères"
                // Photos : déposées dans le champ fichier de l'étape, s'il y en a un.
                if ((web.evalJs(LeboncoinScripts.photoInputs)?.toIntOrNull() ?: 0) > 0 && a.photos.isNotEmpty()) {
                    val before = web.evalJs(LeboncoinScripts.photoCount)?.toIntOrNull() ?: 0
                    if (before < a.photos.size) {
                        val staged = prepareFiles(a)
                        staged.forEachIndexed { i, b64 -> web.evalJs(VintedPageScripts.stagePhoto(b64, first = i == 0)) }
                        web.evalJs(VintedPageScripts.dropPhotos)
                        var shown = before
                        for (i in 0 until 16) { delay(500); shown = web.evalJs(LeboncoinScripts.photoCount)?.toIntOrNull() ?: 0; if (shown >= before + staged.size) break }
                        if (shown > before) done += "${shown - before} photo(s)"
                        else issues += "photos : touchez « Ajouter des photos » dans la page, celles de la fiche seront proposées directement"
                    } else done += "photos déjà là"
                }
                status = when {
                    res == null -> "Rien trouvé à remplir sur cette page. Ouvrez « Déposer une annonce »."
                    done.isEmpty() && issues.isEmpty() -> "Aucun champ connu à cette étape. Choisissez vous-même (catégorie : ${listing.category}), " +
                        "touchez « Continuer », puis « Remplir » à l'étape suivante. Si un champ attendu n'est pas rempli, envoyez-moi le diagnostic."
                    else -> (if (done.isNotEmpty()) "Rempli : ${done.joinToString(", ")}." else "") +
                        (if (issues.isNotEmpty()) " À vérifier : ${issues.joinToString(" ; ")}." else "") +
                        " Vérifiez, puis passez à l'étape suivante vous-même."
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                status = "Remplissage interrompu : ${e.message ?: "erreur inconnue"}."
            } finally {
                filling = false
            }
        }
    }

    fun sharePhotos(a: Article) {
        val store = context.container().photoStore
        val uris = ArrayList(a.photos.map { store.shareUri(it) })
        if (uris.isEmpty()) { Toast.makeText(context, "Pas de photo sur cette fiche", Toast.LENGTH_SHORT).show(); return }
        val send = Intent(Intent.ACTION_SEND_MULTIPLE).setType("image/jpeg").putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            context.startActivity(Intent(send).setPackage(SellerApps.packageOf(cfg.platform.label)))
        } catch (e: Exception) {
            context.startActivity(Intent.createChooser(send, "Envoyer les photos").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    Column(modifier) {
        if (compact) {
            TextButton(onClick = { compact = false }, modifier = Modifier.fillMaxWidth()) { Text("▼ Afficher les outils") }
        } else Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { menu = true }, modifier = Modifier.weight(1f)) {
                    Text(article?.title?.take(32) ?: "Choisir une fiche", maxLines = 1)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    candidates.forEach { c ->
                        DropdownMenuItem(text = { Text("${c.title.take(40)} • ${LeboncoinAd.euros(c.priceCents)} €") }, onClick = { selectedId = c.id; menu = false; status = null })
                    }
                }
                Button(onClick = ::fill, enabled = article != null && !filling) { Text(if (filling) "…" else "Remplir") }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(onClick = { compact = true }) { Text("▲ Agrandir") }
                TextButton(onClick = { session.webView?.loadUrl(cfg.deposit) }) { Text("Déposer une annonce") }
                cfg.myListings?.let { url -> TextButton(onClick = { session.webView?.loadUrl(url) }) { Text("Mes annonces") } }
                TextButton(onClick = {
                    scope.launch {
                        val raw = session.webView?.evalJs(LeboncoinScripts.readListings(PlatformLinks.adPattern(cfg.platform)!!.pattern))
                        val list = runCatching { org.json.JSONArray(raw ?: "[]") }.getOrNull()
                        val items = (0 until (list?.length() ?: 0)).map { i ->
                            val o = list!!.getJSONObject(i)
                            PlatformLinks.Found(o.optString("url"), o.optString("title"), PlatformLinks.parsePrice(o.optString("price")))
                        }
                        if (items.isEmpty()) status = "Aucune annonce lue sur cette page. ${cfg.myListingsHint} Puis « Lire mes annonces »."
                        else found = PlatformLinks.match(items, articles.orEmpty())
                    }
                }) { Text("Lire mes annonces") }
                TextButton(onClick = { session.webView?.evaluateJavascript(LeboncoinScripts.fixLayout) { r -> status = "Remise en page : ${VintedPageScripts.decode(r)}" } }) { Text("Recadrer") }
                if (ad != null && article != null) {
                    TextButton(onClick = { copyToClipboard(context, "Titre", ad.title) }) { Text("Copier titre") }
                    TextButton(onClick = { copyToClipboard(context, "Description", ad.description) }) { Text("Copier description") }
                    TextButton(onClick = { copyToClipboard(context, "Prix", ad.priceEuros.toString()) }) { Text("Prix ${ad.priceEuros} €") }
                    TextButton(onClick = { sharePhotos(article) }) { Text("Photos vers l'appli") }
                    TextButton(onClick = {
                        scope.launch {
                            runCatching { context.container().articleRepository.publishOn(article.id, cfg.platform.label, ad.priceEuros * 100, "") }
                                .onSuccess { status = "« ${article.title.take(40)} » noté comme publié sur $name à ${ad.priceEuros} €. Le prix se corrige dans la fiche." }
                                .onFailure { status = "Enregistrement impossible." }
                        }
                    }) { Text("C'est publié") }
                }
                TextButton(onClick = {
                    scope.launch {
                        val d = session.webView?.evalJs(LeboncoinScripts.diagnostic)
                        val host = runCatching { Uri.parse(pageUrl).host }.getOrNull().orEmpty()
                        diagnostic = "{\"host\":\"$host\",\"status\":${org.json.JSONObject.quote(status.orEmpty())},\"page\":${d ?: "null"}}"
                    }
                }) { Text("Diagnostic") }
            }
            status?.let { s ->
                Card(Modifier.fillMaxWidth()) { Text(s, Modifier.padding(10.dp), style = MaterialTheme.typography.bodySmall) }
            }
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
                            if (!request.isForMainFrame) return false
                            val uri = request.url
                            val host = uri.host?.lowercase().orEmpty()
                            if (uri.scheme == "https" && cfg.allowed.containsMatchIn(host)) return false
                            try {
                                ctx.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            } catch (e: Exception) {
                                Toast.makeText(ctx, "Lien non ouvert", Toast.LENGTH_SHORT).show()
                            }
                            return true
                        }

                        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) { loading = true; pageUrl = url.orEmpty() }
                        override fun onPageFinished(view: WebView, url: String?) {
                            loading = false; pageUrl = url.orEmpty()
                            // Page de connexion coupée en haut dans la fenêtre intégrée : remise en page après affichage.
                            view.postDelayed({ view.evaluateJavascript(LeboncoinScripts.fixLayout, null) }, 900)
                            view.postDelayed({ view.evaluateJavascript(LeboncoinScripts.fixLayout, null) }, 2500)
                        }
                        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) { pageUrl = url.orEmpty() }

                        // Page principale refusée ou non chargée : la raison exacte est affichée (page blanche sinon).
                        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
                            if (request.isForMainFrame) status = "Page non chargée (${request.url.host}) : ${error.description} (code ${error.errorCode})."
                        }
                        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: android.webkit.WebResourceResponse) {
                            if (request.isForMainFrame && response.statusCode >= 400) {
                                status = "Leboncoin a répondu ${response.statusCode} sur ${request.url.host}${request.url.path.orEmpty()}" +
                                    (if (response.statusCode == 403) " : accès refusé à la fenêtre intégrée. Utilisez le kit (copier, photos vers l'appli)." else ".")
                            }
                        }
                    }
                    webChromeClient = object : WebChromeClient() {
                        override fun onShowFileChooser(
                            webView: WebView,
                            filePathCallback: ValueCallback<Array<Uri>>,
                            fileChooserParams: FileChooserParams,
                        ): Boolean {
                            session.fileCallback?.onReceiveValue(null)
                            val ready = session.pendingPhotos.ifEmpty {
                                article?.photos?.map { context.container().photoStore.shareUri(it) }.orEmpty()
                            }
                            if (ready.isNotEmpty()) {
                                // Photos de la fiche choisie, données directement au formulaire.
                                filePathCallback.onReceiveValue(ready.toTypedArray())
                                session.pendingPhotos = emptyList()
                                status = "${ready.size} photo(s) de la fiche envoyée(s) au formulaire."
                                return true
                            }
                            session.fileCallback = filePathCallback
                            return try {
                                chooser.launch(fileChooserParams.createIntent()); true
                            } catch (e: Exception) {
                                session.fileCallback = null; false
                            }
                        }
                    }
                    session.webView = this
                    loadUrl(cfg.deposit)
                }
            },
        )
    }
}

private suspend fun WebView.evalJs(script: String): String? = suspendCancellableCoroutine { cont ->
    evaluateJavascript(script) { raw -> if (cont.isActive) cont.resume(VintedPageScripts.decode(raw)) }
}

package fr.vintedassistant.mobile.ui.depop

import android.annotation.SuppressLint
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
 * (activée d'office) présente Étal comme un navigateur d'ordinateur, comme le ferait Chrome.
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
    /** Captures d'écran sur la JVM : un cadre à la place du site. */
    preview: Boolean = false,
) {
    val context = LocalContext.current
    val live = LocalLiveListings.current
    val session = remember { DepopSession() }
    val scope = rememberCoroutineScope()
    val tint = platformTint(SalePlatform.DEPOP)
    var selectedId by rememberSaveable { mutableStateOf(initialArticleId) }
    var desktop by rememberSaveable { mutableStateOf(true) }
    var help by rememberSaveable { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    var askPhotos by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var currentUrl by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }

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
        if (link == null) status = "Aucun lien Depop copié. Sur le lien (e-mail de connexion, annonce) : appui long, « Copier l'adresse du lien »."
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

    if (help) DepopHelpDialog { help = false }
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
            FilterChip(selected = desktop, onClick = {
                desktop = !desktop
                session.webView?.let { w ->
                    w.settings.userAgentString = if (desktop) DepopSite.desktopAgent(android.webkit.WebSettings.getDefaultUserAgent(context)) else null
                    w.settings.useWideViewPort = desktop
                    w.settings.loadWithOverviewMode = desktop
                    w.reload()
                }
            }, label = { Text("Version ordinateur") })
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
                                currentUrl = url.orEmpty()
                            }

                            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                                currentUrl = url.orEmpty()
                            }

                            override fun onPageFinished(view: WebView, url: String?) {
                                loading = false
                                currentUrl = url.orEmpty()
                            }

                            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                if (request.isForMainFrame) {
                                    loading = false
                                    status = "Page Depop non chargée (${error.description}). Vérifie la connexion, puis « Vendre » ou retour."
                                }
                            }
                        }
                        webChromeClient = object : WebChromeClient() {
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
private fun DepopHelpDialog(onDone: () -> Unit) {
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
                    "Depop prévoit la publication sur son site surtout pour ordinateur : « Version ordinateur » est activée " +
                        "d'office, la page est plus large, pince pour zoomer. Si la création d'annonce n'apparaît pas, ouvre le " +
                        "« Selling Hub » puis « Drafts ».",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "Connexion : Google refuse sa connexion dans les navigateurs intégrés aux applis, prends l'e-mail et le mot " +
                        "de passe. Si Depop envoie un lien par e-mail, copie-le (appui long) puis « Coller un lien ». Si rien ne " +
                        "passe, « Photos dans la galerie » met les photos dans l'album Étal pour l'appli Depop.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "Étal ne remplit ni ne lit les pages Depop : les conditions de Depop interdisent les robots et l'accès " +
                        "automatisé non autorisés. Tout se fait par tes appuis.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDone) { Text("Compris") } },
    )
}

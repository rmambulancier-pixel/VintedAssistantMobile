package fr.vintedassistant.mobile.ui.opla

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.util.Base64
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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import fr.vintedassistant.mobile.data.files.Gallery
import fr.vintedassistant.mobile.domain.Article
import fr.vintedassistant.mobile.domain.ArticleStatus
import fr.vintedassistant.mobile.domain.Money
import fr.vintedassistant.mobile.domain.OplaAd
import fr.vintedassistant.mobile.domain.OplaPlan
import fr.vintedassistant.mobile.domain.OplaSite
import fr.vintedassistant.mobile.domain.PhotoHandout
import fr.vintedassistant.mobile.domain.PlatformTally
import fr.vintedassistant.mobile.domain.SalePlatform
import fr.vintedassistant.mobile.ui.PhotoThumb
import fr.vintedassistant.mobile.ui.container
import fr.vintedassistant.mobile.ui.copyToClipboard
import fr.vintedassistant.mobile.ui.screens.LocalLiveListings
import fr.vintedassistant.mobile.ui.screens.platformTint
import fr.vintedassistant.mobile.ui.vinted.evalJs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val DAY = DateTimeFormatter.ofPattern("d MMM", Locale.FRANCE)

/** Ce que le WebView partage avec l'écran : la page, et le choix de fichiers qui attend sa réponse. */
private class OplaSession {
    var webView: WebView? = null
    var fileCallback: ValueCallback<Array<Uri>>? = null
    var multiple = false
    var galleryIntent: Intent? = null
    var handout: PhotoHandout<Uri>? = null
    val trace = fr.vintedassistant.mobile.ui.web.WebTrace()
}

/**
 * « Opla intégré » : le site opla.co dans Étal, comme « Vinted intégré ». L'utilisateur s'y connecte et y publie
 * lui-même. Différence voulue avec Vinted : aucun script pour remplir le formulaire ni pour lire les pages (seule une correction
 * d'affichage des fenêtres de choix, [OplaPageScripts.displayFix]). Les
 * conditions d'utilisation d'Opla (article 17) interdisent, sans son accord écrit, tout logiciel ou script qui agit
 * sur Opla à la place de l'utilisateur, création d'annonce comprise. Étal fait ce que font une galerie et un
 * presse-papiers : il propose les photos de la fiche quand la page demande des photos, copie le titre, la
 * description et le prix, et note ce que l'utilisateur déclare publié ou retiré.
 *
 * Bêta « Remplir », activée par l'utilisateur en connaissant ce risque (comme Vinted intégré) : à son appui, les photos
 * de la fiche sont déposées et les champs vides du titre, de la description et du prix remplis ([OplaPageScripts]).
 * La publication reste toujours un geste de l'utilisateur dans Opla.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun OplaWebScreen(
    articles: List<Article>?,
    modifier: Modifier,
    introSeen: Boolean,
    onIntroSeen: () -> Unit,
    onOpenArticle: (Long) -> Unit,
    onPublished: (articleId: Long, url: String) -> Unit,
    onGone: (List<Long>) -> Unit,
    onClose: () -> Unit,
    message: String? = null,
    onDismissMessage: () -> Unit = {},
    initialArticleId: Long? = null,
    /** Bêta « Remplir » acceptée (risque expliqué dans l'aide). */
    betaAccepted: Boolean = false,
    onBeta: (Boolean) -> Unit = {},
    /** Captures d'écran sur la JVM : un cadre à la place du site. */
    preview: Boolean = false,
) {
    val context = LocalContext.current
    val live = LocalLiveListings.current
    val plan = remember(articles, live) { articles?.let { OplaPlan.of(it, live) } }
    val session = remember { OplaSession() }
    val scope = rememberCoroutineScope()
    var selectedId by rememberSaveable { mutableStateOf(initialArticleId) }
    var board by rememberSaveable { mutableStateOf(false) }
    var intro by rememberSaveable { mutableStateOf(!introSeen) }
    var askPhotos by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var currentUrl by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var filling by remember { mutableStateOf(false) }
    // Dernier remplissage (ce qui a été trouvé ou non), joint au relevé de la page.
    var lastFill by remember { mutableStateOf("") }
    var survey by remember { mutableStateOf<String?>(null) }
    // Fiche remplie par « Remplir » : si Opla affiche ensuite « C'est en ligne ! », Étal la note publiée.
    var filledId by remember { mutableStateOf<Long?>(null) }
    val tint = platformTint(SalePlatform.OPLA)

    // Premier bijou à publier choisi d'office : la barre est prête dès l'ouverture.
    LaunchedEffect(plan) {
        if (selectedId == null) selectedId = plan?.toPublish?.firstOrNull()?.lead?.id
    }
    val article = articles?.firstOrNull { it.id == selectedId }
    val model = plan?.toPublish?.firstOrNull { m -> m.pieces.any { it.id == selectedId } }
    val onOpla = plan?.live?.any { selectedId in it.articleIds } == true
    val canPublish = article != null && !onOpla && (article.status == ArticleStatus.ONLINE || article.status == ArticleStatus.DRAFT)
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
        try {
            gallery.launch(intent)
        } catch (e: Exception) {
            cancelChooser()
            status = "Galerie non ouverte."
        }
    }

    fun deliver(uris: List<Uri>) {
        session.fileCallback?.onReceiveValue(uris.toTypedArray())
        session.fileCallback = null
    }

    // Photos de la fiche, sur demande de la page et après le choix de l'utilisateur : toutes d'un coup si la page en
    // accepte plusieurs, sinon une par appui, dans l'ordre de la fiche.
    fun giveFichePhotos() {
        val a = article
        if (a == null || a.photos.isEmpty()) return openGallery()
        val store = context.container().photoStore
        val uris = a.photos.map { store.shareUri(it) }
        if (session.multiple || uris.size == 1) {
            session.handout = null
            deliver(uris)
            status = if (uris.size == 1) "La photo de la fiche est dans le formulaire." else "Les ${uris.size} photos de la fiche sont dans le formulaire."
            return
        }
        val h = session.handout?.takeIf { it.articleId == a.id } ?: PhotoHandout(a.id, uris).also { session.handout = it }
        val rank = h.nextRank
        deliver(h.take(multiple = false))
        status = if (rank < h.total) "Photo $rank sur ${h.total} dans le formulaire. Touche encore l'ajout de photo dans Opla pour la suivante."
        else "Photo $rank sur ${h.total} : toutes les photos de la fiche sont dans le formulaire."
    }

    fun pick(a: Article) {
        selectedId = a.id
        session.handout = null
        status = "Bijou choisi : « ${a.title.take(50)} »."
    }

    fun copy(label: String, text: String, done: String) {
        copyToClipboard(context, label, text)
        status = done
    }

    fun publish() {
        val a = article ?: return
        val url = OplaSite.productUrl(currentUrl).orEmpty()
        onPublished(a.id, url)
        session.handout = null
        val next = plan?.toPublish?.firstOrNull { m -> m.pieces.none { it.id == a.id } }
        selectedId = next?.lead?.id
        status = (if (url.isNotBlank()) "Lien de l'annonce noté. " else "") +
            (next?.let { "Suivant : « ${it.lead.title.take(50)} ». Touche « Vendre » pour une nouvelle annonce." } ?: "Plus rien à publier sur Opla.")
    }

    fun pasteLink() {
        val clip = runCatching { context.getSystemService(ClipboardManager::class.java)?.primaryClip }.getOrNull()
        val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
        val link = OplaSite.linkIn(text)
        if (link == null) {
            status = "Aucun lien Opla copié. Sur le lien (e-mail de connexion, annonce) : appui long, « Copier l'adresse du lien », puis reviens ici."
        } else {
            session.webView?.loadUrl(link)
            status = null
        }
    }

    fun toGallery() {
        val a = article ?: return
        val store = context.container().photoStore
        scope.launch {
            val n = Gallery.save(context, a.photos.map { store.file(it) })
            status = if (n == 0) "Photos non copiées dans la galerie."
            else (if (n == 1) "1 photo copiée" else "$n photos copiées") + " dans la galerie, album ${Gallery.ALBUM} : pour publier dans l'appli Opla, choisis-les là."
        }
    }

    // Bêta « Remplir » : photos de la fiche déposées si le formulaire n'en a pas encore, puis champs vides remplis.
    // Rien n'est publié : l'utilisateur vérifie, complète et publie dans Opla.
    suspend fun fillForm(a: Article) {
        val web = session.webView ?: return
        // Seulement dans le formulaire de vente : ailleurs, le seul champ photo est la recherche par photo d'Opla.
        if (!OplaSite.isSellForm(currentUrl)) {
            status = "« Remplir » marche seulement dans le formulaire de vente : touche « Vendre » d'abord."
            return
        }
        filling = true
        val rec = JSONObject().put("article", a.id)
        try {
            val photoParts = mutableListOf<String>()
            if (a.photos.isNotEmpty()) {
                val before = web.evalJs(OplaPageScripts.photoState)?.let { runCatching { JSONObject(it) }.getOrNull() }
                val inputs = before?.optInt("inputs") ?: 0
                val shown = before?.optInt("shown") ?: 0
                rec.put("photosBefore", shown).put("fileInputs", inputs)
                if (inputs > 0 && shown == 0) {
                    val store = context.container().photoStore
                    // Réduites à 1600 px et réencodées : sans les métadonnées des fichiers d'origine.
                    val staged = withContext(Dispatchers.IO) {
                        a.photos.mapNotNull { name ->
                            store.thumbnail(name, 1600)?.let { bmp ->
                                val out = ByteArrayOutputStream()
                                bmp.compress(Bitmap.CompressFormat.JPEG, 88, out)
                                Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                            }
                        }
                    }
                    staged.forEachIndexed { i, b64 -> web.evalJs(OplaPageScripts.stagePhoto(b64, first = i == 0)) }
                    val dropped = if (staged.isEmpty()) "0" else web.evalJs(OplaPageScripts.dropPhotos)
                    var now = 0
                    for (i in 0 until 16) {
                        now = web.evalJs(OplaPageScripts.photoState)?.let { runCatching { JSONObject(it).optInt("shown") }.getOrNull() } ?: 0
                        if (now >= staged.size) break
                        delay(500)
                    }
                    rec.put("photosDropped", dropped).put("photosShown", now)
                    photoParts += OplaFill.photos(staged.size, dropped, now)
                }
            }
            val raw = web.evalJs(OplaPageScripts.fill(OplaAd.title(a), OplaAd.description(a), OplaAd.fieldPrice(a)))
            val r = raw?.let { runCatching { JSONObject(it) }.getOrNull() }
            rec.put("text", r ?: JSONObject.NULL)
            // Le site peut effacer un prix qu'il ne reconnaît pas en sortie de champ : on relit ce qui reste.
            var kept: String? = null
            if (r?.optString("price") == "filled") {
                delay(700)
                kept = web.evalJs(OplaPageScripts.priceValue)
                rec.put("priceAfter", kept ?: JSONObject.NULL)
            }
            // Menus du formulaire (catégorie, état, marque, remise, poids) : chaque option touchée par script, fenêtre
            // visible ou non. Ce qui n'est pas trouvé est laissé, avec les options vues, pour le relevé.
            val choices = org.json.JSONArray()
            val picked = mutableListOf<String>()
            val missed = mutableListOf<String>()
            for (pk in fr.vintedassistant.mobile.domain.OplaChoices.pickers(a)) {
                val one = JSONObject().put("label", pk.label)
                val opened = web.evalJs(OplaPageScripts.openPicker(pk.label))
                one.put("open", opened ?: JSONObject.NULL)
                if (opened != "ok" || pk.levels.any { it.isEmpty() }) {
                    if (opened == "ok") one.put("close", web.evalJs(OplaPageScripts.closePicker) ?: JSONObject.NULL)
                    if (!pk.optional) missed += pk.label.lowercase()
                    choices.put(one); continue
                }
                delay(700)
                val path = mutableListOf<String>()
                var ok = true
                pk.levels.forEachIndexed { i, pats ->
                    if (!ok) return@forEachIndexed
                    val res = web.evalJs(OplaPageScripts.pickOption(pats, pk.firstIfNone && i == pk.levels.lastIndex))
                        ?.let { runCatching { JSONObject(it) }.getOrNull() }
                    one.put("level$i", res ?: JSONObject.NULL)
                    if (res?.optBoolean("ok") == true) { path += res.optString("picked"); delay(600) } else ok = false
                }
                one.put("settle", web.evalJs(OplaPageScripts.settlePicker) ?: JSONObject.NULL)
                if (ok) picked += pk.label.lowercase() + " " + path.joinToString(" › ")
                else {
                    if (!pk.optional) missed += pk.label.lowercase()
                    // Une fenêtre déjà refermée par un choix validé n'a pas à l'être deux fois.
                    if (web.evalJs(OplaPageScripts.settlePicker) == "ouverte") one.put("close", web.evalJs(OplaPageScripts.closePicker) ?: JSONObject.NULL)
                }
                delay(400)
                choices.put(one)
            }
            rec.put("pickers", choices)
            filledId = a.id
            status = OplaFill.summary(photoParts, r, OplaAd.fieldPrice(a)).replace(" Vérifie, complète catégorie et état, puis publie dans Opla.", "") +
                (if (picked.isNotEmpty()) " Choisi : " + picked.joinToString(" ; ") + "." else "") +
                (if (missed.isNotEmpty()) " À choisir toi-même : " + missed.joinToString(", ") + "." else "") +
                " Vérifie tout, puis touche « Publier l'article » dans Opla." +
                (if (kept != null && kept != "absent" && kept.isBlank()) " Attention : Opla a effacé le prix, tape-le ou touche « Prix » et colle." else "")
        } catch (e: Exception) {
            rec.put("error", e.message ?: e.javaClass.simpleName)
            fr.vintedassistant.mobile.data.ErrorStore.record(context, fr.vintedassistant.mobile.domain.ErrorLog.Source.WEB, "Remplir (Opla)", e, OplaSite.productUrl(currentUrl) ?: currentUrl.substringBefore('?'))
            status = "Remplissage interrompu : ${e.message ?: "erreur"}."
        } finally {
            lastFill = rec.toString()
            filling = false
        }
    }

    fun takeSurvey() {
        val web = session.webView ?: return
        scope.launch {
            val page = web.evalJs(OplaPageScripts.survey)
            val display = web.evalJs(fr.vintedassistant.mobile.ui.web.WebDiagScripts.display)
            val text = "Étal ${fr.vintedassistant.mobile.ui.screens.appVersion(context)} · Opla intégré\nREMPLISSAGE ${lastFill.ifBlank { "aucun" }}\n" +
                "PAGE ${page ?: "relevé impossible"}\nAFFICHAGE ${display ?: "relevé impossible"}\nTRACE ${session.trace.json()}\n" +
                "APPAREIL\n" + fr.vintedassistant.mobile.data.DeviceReport.describe(context)
            survey = text
            // Gardé aussi dans le suivi des erreurs : il part avec le rapport complet.
            fr.vintedassistant.mobile.data.ErrorStore.get(context).record(
                fr.vintedassistant.mobile.domain.ErrorLog.Source.REPORT, "Relevé Opla intégré", where = fr.vintedassistant.mobile.ui.web.WebTrace.pathOf(currentUrl), detail = text,
            )
        }
    }

    // Publication faite par l'utilisateur dans Opla (page /sell/published) : notée sans attendre « C'est publié ».
    LaunchedEffect(currentUrl) {
        val id = filledId
        if (id != null && currentUrl.contains("/sell/published")) {
            filledId = null
            if (article?.id == id && canPublish) {
                publish()
                status = "Opla affiche « C'est en ligne ! » : noté dans Étal. " + status.orEmpty()
            }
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

    if (intro) OplaHelpDialog(betaAccepted, onBeta) { intro = false; onIntroSeen() }

    survey?.let { text ->
        AlertDialog(
            onDismissRequest = { survey = null },
            title = { Text("Relevé de la page Opla") },
            text = { Text(text.take(4000), Modifier.verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodySmall) },
            confirmButton = {
                TextButton(onClick = {
                    copyToClipboard(context, "Relevé", text)
                    survey = null
                    status = "Relevé copié : colle-le-moi dans Claude pour ajuster le remplissage."
                }) { Text("Copier") }
            },
            dismissButton = { TextButton(onClick = { survey = null }) { Text("Fermer") } },
        )
    }

    if (board && plan != null) {
        AlertDialog(
            onDismissRequest = { board = false },
            title = { Text("Tes bijoux et Opla") },
            text = {
                OplaBoard(
                    plan, selectedId, Modifier.heightIn(max = 560.dp),
                    onPick = { a -> board = false; pick(a) },
                    onOpenListing = { url ->
                        board = false
                        session.webView?.loadUrl(url.takeIf { OplaSite.isOplaHost(Uri.parse(it).host) } ?: OplaSite.LISTINGS)
                    },
                    onOpenArticle = onOpenArticle,
                    onGone = onGone,
                )
            },
            confirmButton = { TextButton(onClick = { board = false }) { Text("Fermer") } },
        )
    }

    if (askPhotos) {
        val a = article
        val n = a?.photos?.size ?: 0
        val rank = session.handout?.takeIf { a != null && it.articleId == a.id }?.nextRank ?: 1
        val oneByOne = !session.multiple && n > 1
        AlertDialog(
            onDismissRequest = { askPhotos = false; cancelChooser() },
            title = { Text("Photos pour Opla") },
            text = {
                Text(
                    when {
                        a == null -> ""
                        n == 1 -> "La photo de « ${a.title.take(60)} »."
                        oneByOne -> "Ici, Opla prend une photo à la fois : photo $rank sur $n de « ${a.title.take(60)} ». " +
                            "Pour la suivante, touche encore l'ajout de photo dans Opla."
                        else -> "Les $n photos de « ${a.title.take(60)} », dans l'ordre de la fiche."
                    },
                )
            },
            confirmButton = {
                Button(onClick = { askPhotos = false; giveFichePhotos() }) {
                    Text(if (oneByOne) "Photo $rank sur $n" else "Photos de la fiche")
                }
            },
            dismissButton = { TextButton(onClick = { askPhotos = false; openGallery() }) { Text("Galerie") } },
        )
    }

    Column(modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(
                onClick = { board = true },
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PhotoThumb(article?.photos?.firstOrNull(), size = 40.dp)
                    Column(Modifier.weight(1f)) {
                        Text(
                            article?.let { OplaAd.title(it) } ?: "Choisir le bijou à publier",
                            style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            when {
                                article == null -> "${plan?.toPublish?.size ?: 0} à publier sur Opla"
                                else -> listOfNotNull(
                                    Money.formatEuros(article.priceCents),
                                    model?.pieces?.size?.takeIf { it > 1 }?.let { "$it pièces identiques" },
                                    "déjà sur Opla".takeIf { onOpla },
                                    "plus en stock".takeIf { article.status != ArticleStatus.ONLINE && article.status != ArticleStatus.DRAFT },
                                ).joinToString(" · ")
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                    Text("Changer", style = MaterialTheme.typography.labelLarge, color = tint)
                }
            }
            plan?.toRemove?.takeIf { it.isNotEmpty() }?.let { gone ->
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth().clickable { board = true },
                ) {
                    Text(
                        (if (gone.size == 1) "1 bijou vendu est encore sur Opla" else "${gone.size} bijoux vendus sont encore sur Opla") +
                            " : retire l'annonce, puis « C'est retiré ».",
                        Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }
            // Les trois textes à coller, toujours visibles : c'est ce qui sert le plus pendant la saisie.
            val copyPadding = PaddingValues(horizontal = 8.dp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (betaAccepted) {
                    Button(
                        enabled = article != null && !filling && !preview,
                        contentPadding = copyPadding,
                        modifier = Modifier.weight(1.25f),
                        colors = ButtonDefaults.buttonColors(containerColor = tint, contentColor = Color.White),
                        onClick = { article?.let { a -> scope.launch { fillForm(a) } } },
                    ) { Text(if (filling) "En cours…" else "Remplir", maxLines = 1) }
                }
                OutlinedButton(enabled = article != null, contentPadding = copyPadding, modifier = Modifier.weight(if (betaAccepted) 0.9f else 1f), onClick = {
                    article?.let { copy("Titre", OplaAd.title(it), "Titre copié. Dans Opla, touche le champ du titre et colle.") }
                }) { Text("Titre", maxLines = 1) }
                OutlinedButton(enabled = article != null, contentPadding = copyPadding, modifier = Modifier.weight(if (betaAccepted) 1.25f else 1.3f), onClick = {
                    article?.let { copy("Description", OplaAd.description(it), "Description copiée. Dans Opla, touche le champ de description et colle.") }
                }) { Text("Description", maxLines = 1) }
                OutlinedButton(enabled = article != null, contentPadding = copyPadding, modifier = Modifier.weight(if (betaAccepted) 0.8f else 1.2f), onClick = {
                    article?.let { a ->
                        val p = OplaAd.fieldPrice(a)
                        copy("Prix", p, "Prix copié : $p. Dans Opla, touche le champ du prix et colle.")
                    }
                }) { Text(article?.takeIf { !betaAccepted }?.let { "Prix ${Money.formatEuros(it.priceCents)}" } ?: "Prix", maxLines = 1) }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = { session.webView?.loadUrl(OplaSite.SELL) }) { Text("Vendre") }
                Button(
                    enabled = canPublish,
                    onClick = ::publish,
                    colors = ButtonDefaults.buttonColors(containerColor = tint, contentColor = Color.White),
                ) { Text("C'est publié") }
                OutlinedButton(onClick = { session.webView?.loadUrl(OplaSite.LISTINGS) }) { Text("Mes annonces") }
                OutlinedButton(onClick = { session.webView?.loadUrl(OplaSite.MESSAGES) }) { Text("Messages") }
                OutlinedButton(onClick = ::pasteLink) { Text("Coller un lien") }
                OutlinedButton(enabled = article?.photos?.isNotEmpty() == true, onClick = ::toGallery) { Text("Photos dans la galerie") }
                if (betaAccepted) OutlinedButton(onClick = ::takeSurvey) { Text("Relevé") }
                TextButton(onClick = { intro = true }) { Text(if (betaAccepted) "Aide et bêta" else "Aide") }
            }
            message?.let { m ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(m, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    TextButton(onClick = onDismissMessage) { Text("OK") }
                }
            }
            status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        }

        if (preview) {
            Box(Modifier.fillMaxWidth().weight(1f).background(MaterialTheme.colorScheme.surfaceVariant)) {
                Text("opla.co", Modifier.align(Alignment.Center), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            AndroidView(
                modifier = Modifier.fillMaxWidth().weight(1f),
                factory = { ctx ->
                    WebView(ctx).apply {
                        // Le site d'Opla en a besoin pour s'afficher. Hors bêta, Étal n'y ajoute qu'une correction d'affichage.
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
                                if (OplaSite.staysInApp(uri.scheme, uri.host)) return false
                                // Boutiques d'applis, réseaux sociaux, autres schémas : hors d'Étal.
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

                            // Le site change de page sans recharger : l'adresse suivie reste la bonne.
                            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                                currentUrl = url.orEmpty()
                            }

                            override fun onPageFinished(view: WebView, url: String?) {
                                // Sans elle, les fenêtres de choix (catégorie…) restent invisibles sous un voile gris.
                                view.evaluateJavascript(OplaPageScripts.displayFix) { r -> session.trace.note("correction d'affichage : ${r ?: "?"}") }
                                loading = false
                                currentUrl = url.orEmpty()
                            }

                            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: android.webkit.WebResourceResponse) {
                                session.trace.http(request, response.statusCode)
                            }

                            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                session.trace.error(request, error)
                                if (request.isForMainFrame) {
                                    loading = false
                                    status = "Page Opla non chargée (${error.description}). Vérifie la connexion, puis « Vendre » ou retour."
                                }
                            }
                        }
                        webChromeClient = object : WebChromeClient() {
                            override fun onConsoleMessage(consoleMessage: android.webkit.ConsoleMessage): Boolean {
                                session.trace.console(consoleMessage)
                                return false
                            }

                            // Confirmations du site (« Supprimer l'annonce ? ») : en fenêtre Android, sinon refusées sans rien dire.
                            override fun onJsConfirm(view: WebView, url: String?, message: String?, result: JsResult): Boolean = try {
                                android.app.AlertDialog.Builder(ctx).setMessage(message.orEmpty())
                                    .setPositiveButton("OK") { _, _ -> result.confirm() }
                                    .setNegativeButton("Annuler") { _, _ -> result.cancel() }
                                    .setOnCancelListener { result.cancel() }.show()
                                true
                            } catch (e: Exception) {
                                false
                            }

                            override fun onJsAlert(view: WebView, url: String?, message: String?, result: JsResult): Boolean = try {
                                android.app.AlertDialog.Builder(ctx).setMessage(message.orEmpty())
                                    .setPositiveButton("OK") { _, _ -> result.confirm() }
                                    .setOnCancelListener { result.confirm() }.show()
                                true
                            } catch (e: Exception) {
                                false
                            }

                            // La page demande des photos (l'utilisateur a touché l'ajout de photos d'Opla) : Étal propose
                            // celles de la fiche choisie, ou la galerie. Rien n'est envoyé sans ce choix.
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
                                // Photos de la fiche proposées seulement pour une annonce, pas pour la recherche par photo.
                                if (a != null && a.photos.isNotEmpty() && OplaSite.isSellForm(currentUrl)) {
                                    askPhotos = true
                                } else {
                                    if (a == null && OplaSite.isSellForm(currentUrl)) status = "Choisis le bijou en haut : Étal proposera ses photos."
                                    openGallery()
                                }
                                return true
                            }
                        }
                        session.webView = this
                        loadUrl(OplaSite.SELL)
                    }
                },
            )
        }
    }
}

@Composable
private fun OplaHelpDialog(betaActive: Boolean, onBeta: (Boolean) -> Unit, onDone: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("Opla intégré") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Le site Opla, dans Étal. Connecte-toi à ton compte Opla la première fois : la connexion reste.")
                Text(
                    "Pour publier : choisis le bijou en haut, touche « Vendre ». Quand tu touches l'ajout de photos dans Opla, " +
                        "Étal propose celles de la fiche. Titre, description et prix se copient d'un appui. Tu complètes " +
                        "catégorie et état, tu publies, puis « C'est publié » dans Étal.",
                )
                Text(
                    "Connexion : Google bloque sa connexion dans les navigateurs intégrés aux applis, prends plutôt l'e-mail. " +
                        "Si Opla t'envoie un lien par e-mail, copie-le (appui long) puis « Coller un lien ». Si la connexion " +
                        "ne passe pas, « Photos dans la galerie » met les photos dans l'album Étal pour l'appli Opla.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Surface(
                    color = if (betaActive) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.errorContainer,
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(if (betaActive) "Bêta « Remplir » : active" else "Bêta « Remplir »", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Un appui sur « Remplir » dépose les photos de la fiche et remplit le titre, la description et le prix " +
                                "dans le formulaire de vente d'Opla. Tu vérifies, tu complètes et tu publies toi-même.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            "Risque : l'article 17 des conditions d'utilisation d'Opla interdit ce type d'outil sans leur accord " +
                                "écrit. Opla prévoit un avertissement, puis des sanctions s'il reste sans effet. Si Opla t'avertit, " +
                                "arrête la bêta ici.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            "Garde-fous : rien ne se fait sans ton appui sur « Remplir ». Étal ne publie jamais, n'envoie ni " +
                                "message ni offre, ne lit ni mot de passe ni cookie, et ne contourne aucune protection.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (betaActive) {
                            OutlinedButton(onClick = { onBeta(false) }) { Text("Arrêter la bêta") }
                        } else {
                            Button(onClick = { onBeta(true) }) { Text("J'ai compris, activer la bêta") }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDone) { Text("Fermer") } },
    )
}

/** Les bijoux face à Opla : vendus encore en ligne (à retirer), à publier, en ligne. */
@Composable
internal fun OplaBoard(
    plan: OplaPlan.Plan,
    selectedId: Long?,
    modifier: Modifier,
    onPick: (Article) -> Unit,
    onOpenListing: (String) -> Unit,
    onOpenArticle: (Long) -> Unit,
    onGone: (List<Long>) -> Unit,
) {
    var confirm by remember { mutableStateOf<String?>(null) }
    val tint = platformTint(SalePlatform.OPLA)
    LazyColumn(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (plan.toRemove.isNotEmpty()) {
            item { BoardSection("Vendus, encore sur Opla", plan.toRemove.size, MaterialTheme.colorScheme.error) }
            items(plan.toRemove, key = { "r" + it.key }) { e ->
                BoardLiveRow(
                    e, sold = true, confirming = confirm == "r" + e.key,
                    onConfirm = { confirm = "r" + e.key }, onCancel = { confirm = null },
                    onGone = { confirm = null; onGone(e.articleIds) },
                    onOpen = { onOpenListing(e.url) }, onOpenArticle = onOpenArticle,
                )
            }
        }
        item { BoardSection("À publier", plan.toPublish.size, tint) }
        if (plan.toPublish.isEmpty()) {
            item { Text("Tous tes bijoux en stock sont sur Opla.", style = MaterialTheme.typography.bodyMedium) }
        }
        items(plan.toPublish, key = { "p" + it.key }) { m ->
            BoardModelRow(m, selected = m.pieces.any { it.id == selectedId }) { onPick(m.lead) }
        }
        item { BoardSection("En ligne sur Opla", plan.live.size, MaterialTheme.colorScheme.primary) }
        if (plan.live.isEmpty()) {
            item { Text("Aucune annonce Opla notée pour l'instant.", style = MaterialTheme.typography.bodyMedium) }
        }
        items(plan.live, key = { "l" + it.key }) { e ->
            BoardLiveRow(
                e, sold = false, confirming = confirm == "l" + e.key,
                onConfirm = { confirm = "l" + e.key }, onCancel = { confirm = null },
                onGone = { confirm = null; onGone(e.articleIds) },
                onOpen = { onOpenListing(e.url) }, onOpenArticle = onOpenArticle,
            )
        }
    }
}

@Composable
private fun BoardSection(title: String, count: Int, color: Color) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        Text("$count", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = color)
    }
}

@Composable
private fun BoardModelRow(m: OplaPlan.Model, selected: Boolean, onPick: () -> Unit) {
    val tint = platformTint(SalePlatform.OPLA)
    Surface(
        color = if (selected) tint.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onPick),
    ) {
        Row(Modifier.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            PhotoThumb(m.lead.photos.firstOrNull(), size = 44.dp, corner = 8.dp)
            Column(Modifier.weight(1f)) {
                Text(OplaAd.title(m.lead), style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    Money.formatEuros(m.lead.priceCents) + if (m.pieces.size > 1) " · ${m.pieces.size} pièces identiques" else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (selected) Text("Choisi", style = MaterialTheme.typography.labelMedium, color = tint)
        }
    }
}

/** Annonce Opla notée en ligne ; vendue : à retirer d'Opla. */
@Composable
private fun BoardLiveRow(
    e: PlatformTally.Entry,
    sold: Boolean,
    confirming: Boolean,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    onGone: () -> Unit,
    onOpen: () -> Unit,
    onOpenArticle: (Long) -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                PhotoThumb(e.photo, size = 44.dp, corner = 8.dp)
                Column(Modifier.weight(1f)) {
                    Text(e.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOfNotNull(
                            e.priceCents?.let { Money.formatEuros(it) },
                            "depuis le " + Instant.ofEpochMilli(e.since).atZone(ZoneId.systemDefault()).toLocalDate().format(DAY),
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (sold) {
                        Text("Vendu : retire l'annonce sur Opla", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                    }
                }
            }
            if (confirming) {
                Text(
                    if (sold) "Annonce retirée d'Opla ?" else "Sortir cette annonce d'Étal ? La fiche reste en stock, en vente ailleurs ou en brouillon.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = onGone) { Text(if (sold) "Oui, c'est retiré" else "Oui, elle n'y est plus") }
                    TextButton(onClick = onCancel) { Text("Annuler") }
                }
            } else {
                Row(Modifier.padding(start = 46.dp)) {
                    TextButton(onClick = onOpen) { Text("Ouvrir", color = platformTint(SalePlatform.OPLA)) }
                    TextButton(onClick = { onOpenArticle(e.articleIds.first()) }) { Text("Fiche") }
                    TextButton(onClick = onConfirm) { Text(if (sold) "C'est retiré" else "N'y est plus", color = MaterialTheme.colorScheme.error) }
                }
            }
        }
    }
}

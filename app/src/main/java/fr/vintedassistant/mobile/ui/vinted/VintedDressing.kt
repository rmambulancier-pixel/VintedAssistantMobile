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

/*
 * Dressing Vinted : import des annonces (une page d'annonce, ou tout le dressing avec ses onglets Actifs et Vendus),
 * contrôle des annonces que l'appli croit en ligne. Sorti de VintedWebScreen.kt (1.36) pour alléger l'écran.
 */

private const val MAX_DETAILED = 100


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
internal suspend fun readActive(web: WebView, trace: org.json.JSONObject): List<ImportedListing>? {
    // Filtre « Actifs » déjà choisi : on n'y touche pas (un second appui peut le décocher et recharger la grille).
    val state = web.evalJs(VintedPageScripts.filterState("actifs")) ?: "absent"
    trace.put("filter", state)
    if (state == "unselected") web.evalJs(VintedPageScripts.clickFilter("actifs"))
    val shown = waitForItems(web)
    trace.put("shown", shown)
    if (shown > 0) scrollToEnd(web)
    val raw = web.evalJs(VintedPageScripts.grid)
    val grid = raw?.let { runCatching { PageImport.parseGrid(it) }.getOrNull() }.orEmpty()
    trace.put("read", grid.size).put("soldBadges", grid.count { it.soldBadge })
    val active = grid.filter { !it.soldBadge }
    if (active.isEmpty()) {
        // Forme de la lecture (cartes trouvées, erreur du script, adresses masquées) : aucun titre ni prix.
        trace.put("grid", raw?.let { r ->
            runCatching {
                val o = org.json.JSONObject(r)
                org.json.JSONObject().put("cards", o.optJSONArray("items")?.length() ?: 0)
                    .put("error", o.optString("error")).put("sample", o.optJSONArray("sample"))
            }.getOrNull()
        } ?: "aucune réponse du script")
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
internal fun VintedCheckDialog(
    gap: fr.vintedassistant.mobile.domain.ListingCheck.VintedGap,
    doubles: List<VintedLeftovers.Entry> = emptyList(),
    onOpenDouble: (String) -> Unit = {},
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
                if (doubles.isNotEmpty()) {
                    // Anciennes annonces restées en ligne après une republication : à supprimer, pas à importer.
                    Text(
                        "${doubles.size} ancienne(s) annonce(s) encore en ligne en double, à supprimer :",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    doubles.forEach { d ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(d.title.take(50), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            TextButton(onClick = { onOpenDouble(d.url) }) { Text("Ouvrir") }
                        }
                    }
                }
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

internal suspend fun readGrid(web: WebView): List<ImportedListing> =
    web.evalJs(VintedPageScripts.grid)?.let { runCatching { PageImport.parseGrid(it) }.getOrNull() }.orEmpty()

/**
 * Cherche dans le dressing affiché la nouvelle annonce de la fiche [title] ([ListingCheck.newListing]), en relisant
 * la grille toutes les 1,5 s, [tries] fois au plus (Vinted ajoute la nouvelle annonce au dressing avec un temps de
 * retard). Renvoie son lien (null si rien de sûr) et ce qui a été lu, sans titre, pour le journal.
 */
internal suspend fun findNewOnDressing(
    web: WebView,
    title: String,
    known: Set<Long>,
    tries: Int = 12,
    stillWanted: () -> Boolean = { true },
): Pair<String?, org.json.JSONObject> {
    var grid: List<ImportedListing> = emptyList()
    var reads = 0
    for (i in 0 until tries) {
        kotlinx.coroutines.delay(1_500)
        if (!stillWanted()) break
        grid = readGrid(web).filter { !it.soldBadge }
        reads++
        val id = fr.vintedassistant.mobile.domain.ListingCheck.newListing(grid.map { it.itemId to it.title }, known, title)
        if (id != null) {
            return grid.first { it.itemId == id }.url to org.json.JSONObject().put("reads", reads).put("found", true)
        }
    }
    val unknown = grid.filter { it.itemId !in known }
    return null to org.json.JSONObject()
        .put("reads", reads)
        .put("cards", grid.size)
        .put("unknown", unknown.size)
        .put("newer", unknown.count { it.itemId > (known.maxOrNull() ?: 0L) })
        .put("bestSimilarity", unknown.maxOfOrNull { fr.vintedassistant.mobile.domain.StockLedger.similarity(it.title, title) } ?: 0.0)
        .put("unreadTitles", unknown.count { it.title.startsWith(fr.vintedassistant.mobile.domain.ListingCheck.UNREAD_TITLE) })
}

internal suspend fun runImport(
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
        val result = repository.vintedImports.upsertImported(listing, sold = false)
        val photos = repository.vintedImports.attachRemotePhotos(result.articleId, listing.imageUrls)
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
    val fix = repository.vintedImports.reconcileImport(activeIds, soldIds, reliable = activeFilter && soldTabOk)

    // 4. Fiches de base. Une annonce vendue inconnue ne crée une vente que lors du tout premier import :
    // ensuite, la vente est déjà enregistrée (notification ou export Vinted) et serait comptée deux fois.
    val scan = activeIds + soldIds
    val taken = HashSet<Long>()
    val createSold = repository.sales.first().isEmpty()
    var created = 0
    var soldUnknown = 0
    // Anciennes annonces restées en double après une republication : jamais importées (elles écraseraient le lien
    // de la fiche par celui du doublon).
    val doubles = VintedLeftovers.ids(context)
    val hints = context.container().incidents.recentFills(fr.vintedassistant.mobile.domain.ImportReconcile.HINT_WINDOW_MS)
    all.forEach { (listing, isSold) ->
        if (listing.itemId in fix.skipItemIds || listing.itemId in doubles) return@forEach
        val res = repository.vintedImports.upsertImported(listing, isSold, scan, taken, createSold, soldIds, hints)
        if (res.created) created++
        if (res.articleId == 0L) soldUnknown++
    }

    // 4. Détail de chaque annonce (description, marque, taille, état, photos).
    var detailed = 0
    var photos = 0
    val toDetail = all.filter { it.first.itemId !in fix.skipItemIds && it.first.itemId !in doubles }.take(MAX_DETAILED)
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
            val result = repository.vintedImports.upsertImported(merged, isSold, scan, null, createSold)
            if (result.articleId != 0L) {
                photos += repository.vintedImports.attachRemotePhotos(result.articleId, merged.imageUrls.ifEmpty { listing.imageUrls })
                detailed++
            }
        } else {
            val res = repository.vintedImports.upsertImported(listing, isSold, scan, null, createSold)
            if (res.articleId != 0L) photos += repository.vintedImports.attachRemotePhotos(res.articleId, listing.imageUrls, max = 1)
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

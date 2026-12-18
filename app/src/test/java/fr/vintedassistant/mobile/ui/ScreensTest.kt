package fr.vintedassistant.mobile.ui

import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.background
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Info
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import fr.vintedassistant.mobile.data.ArticleRepository
import fr.vintedassistant.mobile.data.PurchaseRepository
import fr.vintedassistant.mobile.data.files.PhotoStore
import fr.vintedassistant.mobile.data.legacy.LegacyInventoryImporter
import fr.vintedassistant.mobile.data.local.VintedBoostDatabase
import fr.vintedassistant.mobile.domain.Article
import fr.vintedassistant.mobile.domain.PlatformListing
import fr.vintedassistant.mobile.domain.PurchaseOrder
import fr.vintedassistant.mobile.domain.Sale
import fr.vintedassistant.mobile.ui.screens.ArticleRow
import fr.vintedassistant.mobile.ui.screens.LocalLiveListings
import fr.vintedassistant.mobile.ui.screens.LocalLivePlatforms
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import java.io.File

/**
 * Captures d'écran sur la JVM, pour regarder un écran avant de le livrer : `./gradlew testDebugUnitTest
 * -Petal.screens=true -Petal.backup=<dossier d'une sauvegarde décompressée>`. Les images vont dans app/build/screens.
 * Sans sauvegarde, rien n'est capturé. Jamais lancé en CI (exclu des tests habituels).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi", application = android.app.Application::class)
class ScreensTest {
    @get:Rule val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    data class Data(
        val articles: List<Article>,
        val sales: List<Sale>,
        val listings: List<PlatformListing>,
        val orders: List<PurchaseOrder>,
        val photos: PhotoStore,
    )

    /** Données réelles d'une sauvegarde Étal décompressée (base + photos), jamais versionnées. */
    private fun load(): Data {
        // Bibliothèque graphique native chargée sur le fil du test d'abord : chargée depuis un fil d'arrière-plan
        // (décodage des vignettes), elle ne trouve pas les classes Java et arrête le processus.
        android.graphics.Bitmap.createBitmap(2, 2, android.graphics.Bitmap.Config.ARGB_8888).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, java.io.ByteArrayOutputStream())
        listOf(
            "java.nio.Buffer", "java.nio.ByteBuffer", "java.nio.CharBuffer", "java.nio.ShortBuffer", "java.nio.IntBuffer",
            "java.nio.LongBuffer", "java.nio.FloatBuffer", "java.nio.DoubleBuffer", "java.io.FileDescriptor", "java.lang.ref.Reference",
        ).forEach { Class.forName(it, true, ClassLoader.getSystemClassLoader()) }
        java.nio.FloatBuffer.allocate(1); java.nio.LongBuffer.allocate(1); java.nio.IntBuffer.allocate(1); java.nio.ShortBuffer.allocate(1)
        java.nio.DoubleBuffer.allocate(1); java.nio.CharBuffer.allocate(1); java.nio.ByteBuffer.allocateDirect(1)
        val dir = System.getProperty("etal.backup")?.let(::File)
        assumeTrue("Pas de sauvegarde (-Petal.backup)", dir != null && File(dir, "db/vinted_boost.db").exists())
        val db = context.getDatabasePath("screens.db")
        db.parentFile?.mkdirs()
        File(dir, "db/vinted_boost.db").copyTo(db, overwrite = true)
        File(dir!!, "files/photos").listFiles()?.forEach { it.copyTo(File(File(context.filesDir, "photos").apply { mkdirs() }, it.name), overwrite = true) }
        val database = VintedBoostDatabase.create(context, "screens.db")
        val repo = ArticleRepository(database, LegacyInventoryImporter(context.getSharedPreferences("screens", Context.MODE_PRIVATE), database.articleDao()))
        return runBlocking {
            Data(repo.articles.first(), repo.sales.first(), repo.platformListings.first(), PurchaseRepository(database, null).orders.first(), PhotoStore(context))
        }
    }

    private fun shot(name: String, dark: Boolean = false, data: Data, heightDp: Int = 915, content: @Composable () -> Unit) {
        org.robolectric.RuntimeEnvironment.setQualifiers("w412dp-h${heightDp}dp-xxhdpi")
        val live = data.listings.filter { it.live }
        compose.setContent {
            VintedTheme(themeMode = if (dark) 2 else 1) {
                CompositionLocalProvider(
                    LocalPhotoSource provides { n, s -> data.photos.thumbnail(n, s) },
                    LocalLivePlatforms provides live.groupBy({ it.articleId }, { it.platform }),
                    LocalLiveListings provides live,
                ) {
                    Surface(color = MaterialTheme.colorScheme.background) { content() }
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/screens/$name.png")
    }

    private fun stock(data: Data, dark: Boolean, name: String) {
        val overview = fr.vintedassistant.mobile.domain.StockLedger.build(data.orders, data.articles)
        shot(name, dark = dark, data = data, heightDp = 2600) {
            fr.vintedassistant.mobile.ui.screens.StockScreen(
                articles = data.articles,
                stock = overview,
                message = null,
                onDismissMessage = {},
                modifier = Modifier,
                actions = fr.vintedassistant.mobile.ui.screens.StockActions(
                    openArticle = {}, openPurchases = {}, openVinted = {}, relaunch = { _, _ -> }, draftFromPurchase = {},
                    link = { _, _ -> }, markReceived = {},
                ),
                sales = data.sales,
            )
        }
    }

    /** 6 décembre 2026, 13 h 10 à Paris : l'heure des captures envoyées ce jour-là. */
    private val now = java.time.ZonedDateTime.of(2026, 12, 6, 13, 10, 0, 0, java.time.ZoneId.of("Europe/Paris")).toInstant().toEpochMilli()

    private fun home(data: Data, dark: Boolean, name: String) {
        val overview = fr.vintedassistant.mobile.domain.StockLedger.build(data.orders, data.articles)
        val stats = fr.vintedassistant.mobile.domain.computeDashboard(
            data.articles, data.sales, fr.vintedassistant.mobile.domain.DashboardSettings(0, 21, 10), now, listings = data.listings,
        )
        val board = fr.vintedassistant.mobile.domain.StockBoard.build(overview, data.sales)
        val dues = data.sales.mapNotNull { fr.vintedassistant.mobile.domain.ShippingDeadline.due(it, now) }
        val removals = fr.vintedassistant.mobile.domain.EbayBulk.removals(
            data.articles, fr.vintedassistant.mobile.domain.MultiListing.withVinted(data.listings, data.articles), ebayAutomatic = true,
        ).size
        val stale = fr.vintedassistant.mobile.domain.StaleListings.find(data.articles, data.listings, now) { it.publishedAt }.size
        val findings = fr.vintedassistant.mobile.domain.DataAudit.findings(data.articles, data.sales, overview, data.listings)
            .filterNot { it.title.startsWith("Ventes sans date") }
        val todo = fr.vintedassistant.mobile.ui.screens.HomeTodo(
            toShip = data.sales.count { it.shippingStatus == fr.vintedassistant.mobile.domain.ShippingStatus.TO_SHIP },
            urgent = dues.count { it.urgent }, late = dues.count { it.late }, firstDue = dues.minOfOrNull { it.lastDay },
            toList = board.toList + board.drafts, removals = removals, stale = stale + stats.stagnant.size,
            checks = findings.sumOf { it.lines.size },
        )
        shot(name, dark = dark, data = data, heightDp = 2900) {
            fr.vintedassistant.mobile.ui.screens.DashboardScreen(
                stats = stats, contributionRateBp = 0, message = null, onDismissMessage = {}, modifier = Modifier, onOpenArticle = {},
                findings = findings, sales = data.sales, restock = fr.vintedassistant.mobile.domain.Restock.advise(overview, data.sales),
                monthlyGoalEuros = 100, board = board, stock = overview, articles = data.articles, todo = todo, now = now,
            )
        }
    }

    @Test fun homeLight() = home(load(), false, "accueil")

    @Test fun homeDark() = home(load(), true, "accueil-sombre")

    @Test
    fun compareEbay() {
        val data = load()
        val live = data.listings.filter { it.live }
        org.robolectric.RuntimeEnvironment.setQualifiers("w412dp-h915dp-xxhdpi")
        compose.setContent {
            VintedTheme(themeMode = 1) {
                CompositionLocalProvider(
                    LocalPhotoSource provides { n, sz -> data.photos.thumbnail(n, sz) },
                    LocalLivePlatforms provides live.groupBy({ it.articleId }, { it.platform }),
                    LocalLiveListings provides live,
                ) {
                    fr.vintedassistant.mobile.ui.screens.PlatformCompareDialog(
                        fr.vintedassistant.mobile.domain.SalePlatform.EBAY, data.articles,
                        fr.vintedassistant.mobile.ui.screens.StockActions(
                            openArticle = {}, openPurchases = {}, openVinted = {}, relaunch = { _, _ -> }, draftFromPurchase = {},
                            link = { _, _ -> }, markReceived = {}, checkEbay = { _ -> },
                        ),
                        onDismiss = {},
                    )
                }
            }
        }
        compose.waitForIdle()
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/screens/comparer-ebay.png")
    }

    /** Fiches en ligne sur plusieurs plateformes, avec les relevés Vinted (relevé du 6 décembre : pastille eBay en lettres verticales). */
    @Test
    fun stockRows() {
        val data = load()
        shot("fiches", data = data) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(7L, 4L, 2L, 57L, 56L).mapNotNull { id -> data.articles.firstOrNull { it.id == id } }.forEach { a -> ArticleRow(a) {} }
            }
        }
    }

    @Test
    fun opla() {
        val data = load()
        shot("opla", data = data) {
            fr.vintedassistant.mobile.ui.opla.OplaWebScreen(
                articles = data.articles, modifier = Modifier, introSeen = true, onIntroSeen = {}, onOpenArticle = {},
                onPublished = { _, _ -> }, onGone = {}, onClose = {}, betaAccepted = true, preview = true,
            )
        }
    }

    @Test
    fun depop() {
        val data = load()
        shot("depop", data = data) {
            fr.vintedassistant.mobile.ui.depop.DepopWebScreen(
                articles = data.articles, origins = emptyMap(), modifier = androidx.compose.ui.Modifier,
                onOpenArticle = {}, onPublished = { _, _ -> }, onClose = {}, preview = true,
            )
        }
    }

    /** Centre de commandement rempli comme sur le téléphone (valeurs d'exemple ; icônes voisines remplacées par un pictogramme). */
    @Test
    fun commandCenter() {
        val data = load()
        shot("centre-commandement", data = data, heightDp = 380) {
            androidx.compose.foundation.layout.Box(
                Modifier.fillMaxWidth().height(380.dp).background(androidx.compose.ui.graphics.Color(0xFF0A1424)).padding(16.dp),
            ) {
                androidx.compose.ui.viewinterop.AndroidView(
                    factory = { ctx -> commandCenterPreview(ctx) },
                    modifier = Modifier.fillMaxWidth().height(314.dp),
                )
            }
        }
    }

    @Test
    fun etalCompact() {
        val data = load()
        shot("etal-compact", data = data, heightDp = 130) {
            androidx.compose.foundation.layout.Box(
                Modifier.fillMaxWidth().height(130.dp).background(androidx.compose.ui.graphics.Color(0xFF0A1424)).padding(16.dp),
            ) {
                androidx.compose.ui.viewinterop.AndroidView(
                    factory = { ctx ->
                        android.view.LayoutInflater.from(ctx).inflate(fr.vintedassistant.mobile.R.layout.widget_etal_compact, null).also { v ->
                            val id = fr.vintedassistant.mobile.R.id::class.java
                            fun <T : android.view.View> f(name: String): T = v.findViewById(id.getField(name).getInt(null))
                            f<android.widget.ImageView>("ec_icon").setImageResource(fr.vintedassistant.mobile.R.drawable.ic_launcher_monochrome)
                            f<android.widget.TextView>("ec_main").text = "Net du mois : 112,09 €"
                            f<android.widget.TextView>("ec_status").text = fr.vintedassistant.mobile.widget.CommandCenterWidget.detail(
                                "Aucun colis à déposer · CA 145,65 €", fr.vintedassistant.mobile.domain.CommandCenter.Tone.GREEN)
                        }
                    },
                    modifier = Modifier.width(330.dp).height(96.dp),
                )
            }
        }
    }

    @Test
    fun etalSuivi() {
        val data = load()
        shot("etal-suivi", data = data, heightDp = 220) {
            androidx.compose.foundation.layout.Box(
                Modifier.fillMaxWidth().height(220.dp).background(androidx.compose.ui.graphics.Color(0xFF0A1424)).padding(16.dp),
            ) {
                androidx.compose.ui.viewinterop.AndroidView(
                    factory = { ctx ->
                        android.view.LayoutInflater.from(ctx).inflate(fr.vintedassistant.mobile.R.layout.widget_etal_suivi, null).also { v ->
                            val id = fr.vintedassistant.mobile.R.id::class.java
                            fun <T : android.view.View> f(name: String): T = v.findViewById(id.getField(name).getInt(null))
                            f<android.widget.ImageView>("es_icon").setImageResource(fr.vintedassistant.mobile.R.drawable.ic_launcher_monochrome)
                            val CCW = fr.vintedassistant.mobile.widget.EtalCompactWidget
                            listOf(
                                listOf("a", "0", "colis", "à déposer", "✓") to fr.vintedassistant.mobile.domain.CommandCenter.Tone.GREEN,
                                listOf("b", "5", "pièces", "à mettre en vente", "!") to fr.vintedassistant.mobile.domain.CommandCenter.Tone.ORANGE,
                            ).forEach { (t, tone) ->
                                f<android.widget.TextView>("es_${t[0]}_count").text = t[1]
                                f<android.widget.TextView>("es_${t[0]}_unit").text = t[2]
                                f<android.widget.TextView>("es_${t[0]}_label").text = t[3]
                                f<android.widget.TextView>("es_${t[0]}_dot").apply { text = t[4]; setBackgroundResource(CCW.dotFor(tone)) }
                            }
                            f<android.widget.TextView>("es_footer").text = "Dernière vente : 12,00 € · il y a 2 j"
                        }
                    },
                    modifier = Modifier.width(340.dp).height(180.dp),
                )
            }
        }
    }

    private fun commandCenterPreview(ctx: Context): android.view.View {
        val id = fr.vintedassistant.mobile.R.id::class.java
        val v = android.view.LayoutInflater.from(ctx).inflate(fr.vintedassistant.mobile.R.layout.widget_command_center, null)
        fun <T : android.view.View> f(name: String): T = v.findViewById(id.getField(name).getInt(null))
        val W = fr.vintedassistant.mobile.widget.CommandCenterWidget
        f<android.widget.TextView>("cc_date").text = "Ven. 18 déc. · 4 applis"
        f<android.widget.TextView>("cc_count").text = "4 applis"
        val lines = listOf(
            fr.vintedassistant.mobile.domain.CommandCenter.Line(fr.vintedassistant.mobile.domain.CommandCenter.App.MESHEURES, "Travail · 9h30 → 18h30", "Demain · Travail", fr.vintedassistant.mobile.domain.CommandCenter.Tone.NORMAL,
                listOf(fr.vintedassistant.mobile.domain.CommandCenter.Bar("Semaine", "23h00 / 48h00", 48, fr.vintedassistant.mobile.domain.CommandCenter.Tone.NORMAL), fr.vintedassistant.mobile.domain.CommandCenter.Bar("Quatorzaine", "58h00 / 70h00", 83, fr.vintedassistant.mobile.domain.CommandCenter.Tone.ORANGE))),
            fr.vintedassistant.mobile.domain.CommandCenter.Line(fr.vintedassistant.mobile.domain.CommandCenter.App.ETAL, "Ventes du mois : 112,40 € net", "Aucun colis à déposer · CA 145,65 €", fr.vintedassistant.mobile.domain.CommandCenter.Tone.GREEN),
            fr.vintedassistant.mobile.domain.CommandCenter.Line(fr.vintedassistant.mobile.domain.CommandCenter.App.MONEYPILOT, "18 €/j sûr · 295 € dispo", "Bénéfice net du mois 64,6 %", fr.vintedassistant.mobile.domain.CommandCenter.Tone.GREEN),
            fr.vintedassistant.mobile.domain.CommandCenter.Line(fr.vintedassistant.mobile.domain.CommandCenter.App.COFFRE, "Délai dans 4 jours", "J-4", fr.vintedassistant.mobile.domain.CommandCenter.Tone.ORANGE),
        )
        lines.forEachIndexed { k, line ->
            val n = k + 1
            // Présentation resserrée (5 × 3) : sans les noms des applis.
            f<android.widget.TextView>("cc_label$n").apply { text = line.app.label; setTextColor(W.appColor(line.app)); visibility = android.view.View.GONE }
            f<android.widget.ImageView>("cc_icon$n").apply {
                setImageResource(fr.vintedassistant.mobile.R.drawable.ic_launcher_monochrome)
                imageTintList = android.content.res.ColorStateList.valueOf(W.appColor(line.app))
                setBackgroundResource(listOf(fr.vintedassistant.mobile.R.drawable.widget_tile_mesheures, fr.vintedassistant.mobile.R.drawable.widget_tile_etal,
                    fr.vintedassistant.mobile.R.drawable.widget_tile_moneypilot, fr.vintedassistant.mobile.R.drawable.widget_tile_coffre)[line.app.ordinal])
            }
            f<android.widget.TextView>("cc_main$n").text = line.main
            val pill = W.pill(line)
            f<android.widget.TextView>("cc_pill$n").apply {
                visibility = if (pill) android.view.View.VISIBLE else android.view.View.GONE
                text = line.status; setTextColor(W.color(line.tone))
            }
            f<android.widget.TextView>("cc_status$n").apply {
                text = W.detail(if (pill) "" else line.status, line.tone)
                visibility = if (pill || line.status.isBlank()) android.view.View.GONE else android.view.View.VISIBLE
            }
            if (line.bars.isNotEmpty()) {
                f<android.view.View>("cc_bars$n").visibility = android.view.View.VISIBLE
                line.bars.forEachIndexed { b, bar ->
                    val c = if (b == 0) "a" else "b"
                    f<android.widget.TextView>("cc_bar$n${c}_text").text = fr.vintedassistant.mobile.domain.CommandCenter.barText(bar)
                    f<android.widget.ProgressBar>("cc_bar$n$c").apply {
                        progress = bar.percent
                        progressTintList = android.content.res.ColorStateList.valueOf(if (bar.tone == fr.vintedassistant.mobile.domain.CommandCenter.Tone.NORMAL) 0xFF7FB2FF.toInt() else W.color(bar.tone))
                        progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0x26FFFFFF)
                    }
                }
            }
        }
        return v
    }

    @Test
    fun settingsMenu() {
        val data = load()
        val I = androidx.compose.material.icons.Icons.Filled
        shot("reglages", data = data) {
            androidx.compose.foundation.layout.Column(Modifier.padding(16.dp), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp)) {
                fr.vintedassistant.mobile.ui.screens.SettingsMenu(listOf(
                    Triple(fr.vintedassistant.mobile.ui.screens.SettingsPage.ARGENT, "cotisations 10 % · alerte 50/60 % · DAC7 atteint : Vinted", null),
                    Triple(fr.vintedassistant.mobile.ui.screens.SettingsPage.PLATEFORMES, "Vinted, Leboncoin, eBay, Opla, Depop · lecture des notifications activée", I.Share),
                    Triple(fr.vintedassistant.mobile.ui.screens.SettingsPage.REPUBLICATION, "Dès 7 j, 10 par jour · rappel à 19 h · point du matin activé", I.Refresh),
                    Triple(fr.vintedassistant.mobile.ui.screens.SettingsPage.MUSE, "Import des modifications · accès direct activé", I.Person),
                    Triple(fr.vintedassistant.mobile.ui.screens.SettingsPage.SAUVEGARDE, "Sauvegarde, restauration, export de tes données", I.Lock),
                    Triple(fr.vintedassistant.mobile.ui.screens.SettingsPage.APPARENCE, "thème automatique · IA prête", I.Face),
                    Triple(fr.vintedassistant.mobile.ui.screens.SettingsPage.DIAGNOSTIC, "4 erreur(s) sur 7 jours · 4 incident(s) de Vinted intégré", I.Build),
                    Triple(fr.vintedassistant.mobile.ui.screens.SettingsPage.APROPOS, "Étal 1.67.0", I.Info),
                )) {}
            }
        }
    }

    @Test
    fun oplaList() {
        val data = load()
        val live = data.listings.filter { it.live }
        val plan = fr.vintedassistant.mobile.domain.OplaPlan.of(data.articles, live)
        shot("opla-liste", data = data, heightDp = 1800) {
            fr.vintedassistant.mobile.ui.opla.OplaBoard(
                plan, plan.toPublish.firstOrNull()?.lead?.id, Modifier.padding(16.dp),
                onPick = {}, onOpenListing = {}, onOpenArticle = {}, onGone = {},
            )
        }
    }

    @Test fun stockLight() = stock(load(), false, "stock")

    /** Carte d'un bijou en plusieurs pièces, dépliée. */
    @Test
    fun stockExpanded() {
        val data = load()
        stock(data, false, "stock-tmp")
        compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Voir les pièces"))[0].performClick()
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/screens/stock-deplie.png")
    }

    @Test fun stockDark() = stock(load(), true, "stock-sombre")
}

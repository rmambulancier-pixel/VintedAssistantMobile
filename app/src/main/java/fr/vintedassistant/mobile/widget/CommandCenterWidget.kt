package fr.vintedassistant.mobile.widget

import android.util.SizeF
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Build
import android.view.View
import android.widget.RemoteViews
import fr.vintedassistant.mobile.MainActivity
import fr.vintedassistant.mobile.R
import fr.vintedassistant.mobile.domain.CommandCenter
import fr.vintedassistant.mobile.domain.CommandCenter.App
import fr.vintedassistant.mobile.domain.CommandCenter.Source
import fr.vintedassistant.mobile.domain.CommandCenter.Tone
import fr.vintedassistant.mobile.domain.NetMargin
import fr.vintedassistant.mobile.exchange.CommandCenterSources
import fr.vintedassistant.mobile.VintedBoostApp
import kotlinx.coroutines.flow.first
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Centre de commandement (Coffre#26) : MesHeures, Étal, MoneyPilot et Coffre en quatre lignes au plus.
 * Chaque ligne voisine est lue en local chez son application (CommandCenterSources) ; rien n'est inventé ni envoyé
 * hors du téléphone. Mis à jour avec le widget Étal (à chaque changement de données) et par Android toutes les
 * 30 minutes au plus, sans réveil propre.
 */
class CommandCenterWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        scope.launch {
            try { render(context, manager, ids) } finally { pending.finish() }
        }
    }

    companion object {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        private val ROWS = intArrayOf(R.id.cc_row1, R.id.cc_row2, R.id.cc_row3, R.id.cc_row4)
        private val ICONS = intArrayOf(R.id.cc_icon1, R.id.cc_icon2, R.id.cc_icon3, R.id.cc_icon4)
        private val LABELS = intArrayOf(R.id.cc_label1, R.id.cc_label2, R.id.cc_label3, R.id.cc_label4)
        private val MAINS = intArrayOf(R.id.cc_main1, R.id.cc_main2, R.id.cc_main3, R.id.cc_main4)
        private val STATUSES = intArrayOf(R.id.cc_status1, R.id.cc_status2, R.id.cc_status3, R.id.cc_status4)
        private val PILLS = intArrayOf(R.id.cc_pill1, R.id.cc_pill2, R.id.cc_pill3, R.id.cc_pill4)
        /** Filet au-dessus des lignes 2 à 4. */
        private val DIVS = intArrayOf(0, R.id.cc_div2, R.id.cc_div3, R.id.cc_div4)
        private val BARS = intArrayOf(R.id.cc_bars1, R.id.cc_bars2, R.id.cc_bars3, R.id.cc_bars4)
        /** Par ligne : texte et barre de la première, puis de la seconde. */
        private val BAR_VIEWS = arrayOf(
            intArrayOf(R.id.cc_bar1a_text, R.id.cc_bar1a, R.id.cc_bar1b_text, R.id.cc_bar1b),
            intArrayOf(R.id.cc_bar2a_text, R.id.cc_bar2a, R.id.cc_bar2b_text, R.id.cc_bar2b),
            intArrayOf(R.id.cc_bar3a_text, R.id.cc_bar3a, R.id.cc_bar3b_text, R.id.cc_bar3b),
            intArrayOf(R.id.cc_bar4a_text, R.id.cc_bar4a, R.id.cc_bar4b_text, R.id.cc_bar4b),
        )
        private val DATE = java.time.format.DateTimeFormatter.ofPattern("EEE d MMM", java.util.Locale.FRANCE)

        /** Couleur propre à chaque application : nom et carré de l'icône. */
        internal fun appColor(app: App): Int = when (app) {
            App.MESHEURES -> 0xFF7FB2FF.toInt()
            App.ETAL -> 0xFF7DD69B.toInt()
            App.MONEYPILOT -> 0xFFB9A2FF.toInt()
            App.COFFRE -> 0xFFE8C9A0.toInt()
        }

        private fun tile(app: App): Int = when (app) {
            App.MESHEURES -> R.drawable.widget_tile_mesheures
            App.ETAL -> R.drawable.widget_tile_etal
            App.MONEYPILOT -> R.drawable.widget_tile_moneypilot
            App.COFFRE -> R.drawable.widget_tile_coffre
        }

        /** Une pastille plutôt qu'une ligne de détail : alerte courte, orange ou rouge, sans barres. */
        internal fun pill(line: CommandCenter.Line): Boolean =
            line.bars.isEmpty() && (line.tone == Tone.ORANGE || line.tone == Tone.RED) && line.status.isNotBlank() && line.status.length <= 14

        /** Détail : premier segment (avant « · ») à la couleur du statut, la suite en gris clair. */
        internal fun detail(status: String, tone: Tone): CharSequence {
            val cut = status.indexOf(" · ").takeIf { it > 0 } ?: status.length
            val out = android.text.SpannableString(status)
            if (tone != Tone.NORMAL) out.setSpan(android.text.style.ForegroundColorSpan(color(tone)), 0, cut, 0)
            return out
        }

        /** Icône de l'application, dessinée en image (une icône adaptative passe mal dans un widget). */
        internal fun appIcon(context: Context, app: App): android.graphics.Bitmap? = runCatching {
            val pkg = if (app == App.ETAL) context.packageName else app.pkg
            val d = context.packageManager.getApplicationIcon(pkg)
            val size = (36 * context.resources.displayMetrics.density).toInt().coerceAtLeast(48)
            android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888).also { b ->
                d.setBounds(0, 0, size, size); d.draw(android.graphics.Canvas(b))
            }
        }.getOrNull()

        /** Rafraîchit les centres de commandement posés (sans effet s'il n'y en a aucun). */
        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, CommandCenterWidget::class.java))
            if (ids.isEmpty()) return
            scope.launch { runCatching { render(context, manager, ids) } }
        }

        private fun installed(context: Context, app: App) = launchIntent(context, app) != null

        internal fun launchIntent(context: Context, app: App): Intent? =
            if (app == App.ETAL) Intent(context, MainActivity::class.java)
            else context.packageManager.getLaunchIntentForPackage(app.pkg)

        private fun source(context: Context, app: App): Source {
            val installed = installed(context, app)
            return Source(installed, if (installed) CommandCenterSources.read(context, app) else null)
        }

        /** Bénéfice net du mois en cours, mêmes paramètres que l'écran Ventes (Coffre#25). */
        private suspend fun monthProfit(context: Context): Pair<String, Tone>? {
            val c = (context.applicationContext as VintedBoostApp).container
            val params = c.settingsStore.current().netMargin
            val zone = ZoneId.systemDefault()
            val month = YearMonth.now(zone)
            val sales = c.articleRepository.sales.first().filter {
                it.dateKnown && YearMonth.from(Instant.ofEpochMilli(it.soldAt).atZone(zone)) == month
            }
            return CommandCenter.netProfit(NetMargin.ofPeriod(sales, params))
        }

        private suspend fun render(context: Context, manager: AppWidgetManager, ids: IntArray) {
            val etal = runCatching { CommandCenter.etal(SalesWidget.summary(context)) }.getOrNull()
            val profit = runCatching { monthProfit(context) }.getOrNull()
            val lines = CommandCenter.lines(
                etal,
                mesHeures = source(context, App.MESHEURES),
                moneyPilot = source(context, App.MONEYPILOT),
                coffre = source(context, App.COFFRE),
                profit = profit,
            )
            // Deux présentations : complète (nom de chaque appli en couleur) et resserrée sans les noms, l'icône suffisant
            // à reconnaître l'appli. Android prend la plus grande qui tient dans la taille réelle du widget.
            fun build(names: Boolean): RemoteViews {
                val rv = RemoteViews(context.packageName, R.layout.widget_command_center)
                val today = java.time.LocalDate.now()
                // En-tête sur une ligne : date et nombre d'applis, pour laisser la hauteur aux lignes.
                rv.setTextViewText(R.id.cc_date, DATE.format(today).replaceFirstChar { it.uppercase() } + " · ${lines.size} applis")
                launchIntent(context, App.ETAL)?.let { intent ->
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                    rv.setOnClickPendingIntent(R.id.cc_header, PendingIntent.getActivity(context, 7299, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
                }
                ROWS.indices.forEach { i ->
                    val line = lines.getOrNull(i)
                    rv.setViewVisibility(ROWS[i], if (line == null) View.GONE else View.VISIBLE)
                    if (i > 0) rv.setViewVisibility(DIVS[i], if (line == null) View.GONE else View.VISIBLE)
                    if (line == null) return@forEach
                    val tint = appColor(line.app)
                    rv.setTextViewText(LABELS[i], line.app.label)
                    rv.setTextColor(LABELS[i], tint)
                    appIcon(context, line.app)?.let { rv.setImageViewBitmap(ICONS[i], it) }
                    // Fonds fixes (setBackgroundResource est accepté par les widgets ; une teinte de fond ne l'est pas partout).
                    rv.setInt(ICONS[i], "setBackgroundResource", tile(line.app))
                    rv.setTextViewText(MAINS[i], line.main)
                    rv.setTextColor(MAINS[i], if (line.tone == Tone.DIM) 0x99FFFFFF.toInt() else 0xFFFFFFFF.toInt())
                    val asPill = pill(line)
                    rv.setViewVisibility(PILLS[i], if (asPill) View.VISIBLE else View.GONE)
                    if (asPill) {
                        rv.setTextViewText(PILLS[i], line.status)
                        rv.setTextColor(PILLS[i], color(line.tone))
                        rv.setInt(PILLS[i], "setBackgroundResource", if (line.tone == Tone.RED) R.drawable.widget_pill_red else R.drawable.widget_pill_orange)
                    }
                    val status = if (asPill) "" else line.status
                    rv.setTextViewText(STATUSES[i], detail(status, line.tone))
                    rv.setViewVisibility(STATUSES[i], if (status.isBlank()) View.GONE else View.VISIBLE)
                    bars(rv, i, line.bars)
                    launchIntent(context, line.app)?.let { intent ->
                        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                        rv.setOnClickPendingIntent(ROWS[i], PendingIntent.getActivity(
                            context, 7200 + line.app.ordinal, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                        ))
                    }
                }
                LABELS.forEach { rv.setViewVisibility(it, if (names) View.VISIBLE else View.GONE) }
                return rv
            }
            val full = build(names = true)
            val rv = if (Build.VERSION.SDK_INT >= 31) {
                RemoteViews(mapOf(SizeF(250f, 180f) to build(names = false), SizeF(250f, 330f) to full))
            } else full
            ids.forEach { manager.updateAppWidget(it, rv) }
        }

        private fun bars(rv: RemoteViews, row: Int, bars: List<CommandCenter.Bar>) {
            rv.setViewVisibility(BARS[row], if (bars.isEmpty()) View.GONE else View.VISIBLE)
            val v = BAR_VIEWS[row]
            listOf(0, 1).forEach { k ->
                val bar = bars.getOrNull(k)
                val text = v[2 * k]
                val progress = v[2 * k + 1]
                rv.setViewVisibility(text, if (bar == null) View.GONE else View.VISIBLE)
                rv.setViewVisibility(progress, if (bar == null) View.GONE else View.VISIBLE)
                if (bar == null) return@forEach
                rv.setTextViewText(text, CommandCenter.barText(bar))
                rv.setProgressBar(progress, 100, bar.percent, false)
                if (Build.VERSION.SDK_INT >= 31) {
                    rv.setColorStateList(progress, "setProgressTintList", ColorStateList.valueOf(if (bar.tone == Tone.NORMAL) 0xFF7FB2FF.toInt() else color(bar.tone)))
                    rv.setColorStateList(progress, "setProgressBackgroundTintList", ColorStateList.valueOf(0x26FFFFFF))
                }
            }
        }

        internal fun color(tone: Tone): Int = when (tone) {
            Tone.GREEN -> 0xFF7DD69B.toInt()
            Tone.ORANGE -> 0xFFF5B54A.toInt()
            Tone.RED -> 0xFFF2647A.toInt()
            Tone.DIM -> 0x99FFFFFF.toInt()
            Tone.NORMAL -> 0xFFFFFFFF.toInt()
        }
    }
}

package fr.vintedassistant.mobile.domain

import org.json.JSONObject

/**
 * Centre de commandement (Coffre#26) : un widget, quatre lignes au plus, une par application du téléphone.
 * Ordre fixe : MesHeures, Étal, MoneyPilot, Coffre. Toucher une ligne ouvre son application.
 *
 * Règle d'honnêteté : aucun chiffre n'est inventé. Chaque application voisine publie sa ligne en local
 * (docs/centre-commandement.md) ; Étal n'affiche que ce qu'elle publie. Application absente : pas de ligne.
 * Application présente mais illisible (ancienne version, refus, erreur) : « lecture indisponible », en gris.
 * Coffre ne montre qu'une alerte : sans alerte, ou illisible, sa ligne disparaît (page calme).
 * MoneyPilot : budget et disponible publiés par MoneyPilot ; bénéfice net du mois calculé par Étal (mêmes règles
 * que MoneyPilot, Coffre#25), couleurs selon le plancher et la cible réglés sur le téléphone.
 */
object CommandCenter {
    enum class App(val label: String, val pkg: String) {
        MESHEURES("MesHeures", "com.mesheures.app"),
        ETAL("Étal", "fr.vintedassistant.mobile"),
        MONEYPILOT("MoneyPilot", "app.moneypilot"),
        COFFRE("Coffre", "fr.coffre.app"),
    }

    enum class Tone { NORMAL, GREEN, ORANGE, RED, DIM }

    /** Barre fine : libellé court, valeur, remplissage de 0 à 100. */
    data class Bar(val label: String, val value: String, val percent: Int, val tone: Tone)

    /** Ce qu'une application a fourni : texte principal, statut court, couleur, barres éventuelles. */
    data class Reading(val main: String, val status: String = "", val tone: Tone = Tone.NORMAL, val bars: List<Bar> = emptyList())

    /** installed : l'application est sur le téléphone ; reading : sa ligne publiée, null si rien de lisible. */
    data class Source(val installed: Boolean, val reading: Reading? = null)

    data class Line(val app: App, val main: String, val status: String, val tone: Tone, val bars: List<Bar> = emptyList())

    const val UNREADABLE = "lecture indisponible"

    fun tone(s: String?): Tone = when (s) {
        "vert" -> Tone.GREEN
        "orange" -> Tone.ORANGE
        "rouge" -> Tone.RED
        "gris" -> Tone.DIM
        else -> Tone.NORMAL
    }

    /**
     * Ligne publiée par une application voisine (contrat version 1) : {principal, statut, ton, barres}. null si le
     * document est illisible ou d'une version inconnue. Un principal vide reste vide : pour Coffre, « rien à signaler ».
     */
    fun parse(json: String?): Reading? = runCatching {
        val o = JSONObject(json ?: return null)
        if (o.optInt("version", 0) != 1) return null
        val b = o.optJSONArray("barres")
        val bars = (0 until (b?.length() ?: 0)).mapNotNull { i ->
            b!!.optJSONObject(i)?.let { x ->
                val p = x.optInt("pourcent", -1)
                if (p < 0) null else Bar(x.optString("libelle"), x.optString("valeur"), p.coerceIn(0, 100), tone(x.optString("ton")))
            }
        }.take(2)
        Reading(o.optString("principal"), o.optString("statut"), tone(o.optString("ton")), bars)
    }.getOrNull()

    /**
     * Ligne Étal : « Ventes du mois : X net » ; dessous, les colis (rouge s'il y en a, sinon « Aucun colis à déposer »
     * en vert), puis le chiffre d'affaires. Le widget ne colore que le premier segment.
     */
    fun etal(s: WidgetSummary): Reading {
        val parts = s.monthDetail.split(" • ")
        val net = parts.getOrNull(1)?.removeSuffix(" net")
        val main = "Ventes du mois : " + (net?.let { "$it net" } ?: s.revenue)
        val detail = "CA ${s.revenue}"
        return if (s.parcelsCount > 0) Reading(main, "${s.parcelsCount} colis à déposer · $detail", Tone.RED)
        else Reading(main, "Aucun colis à déposer · $detail", Tone.GREEN)
    }

    /** Une case du widget « Étal · À suivre » : nombre, unité, libellé, pastille (✓ vert, ! orange ou rouge). */
    data class FollowTile(val count: String, val unit: String, val label: String, val tone: Tone, val glyph: String)

    /** « Étal · À suivre » : colis à déposer et pièces à mettre en vente ; rien d'inventé (pas de messages). */
    fun followUp(s: WidgetSummary): Pair<FollowTile, FollowTile> {
        val parcels = when {
            s.parcelsCount == 0 -> FollowTile("0", "colis", "à déposer", Tone.GREEN, "✓")
            s.parcelsUrgent -> FollowTile("${s.parcelsCount}", "colis", "à déposer, urgent", Tone.RED, "!")
            else -> FollowTile("${s.parcelsCount}", "colis", "à déposer", Tone.ORANGE, "!")
        }
        val unit = if (s.toListCount > 1) "pièces" else "pièce"
        val pieces = if (s.toListCount == 0) FollowTile("0", unit, "à mettre en vente", Tone.GREEN, "✓")
            else FollowTile("${s.toListCount}", unit, "à mettre en vente", Tone.ORANGE, "!")
        return parcels to pieces
    }

    /** Étal compact (4 × 1) : titre court « Net du mois : X » pour tenir sur une ligne ; même détail que le centre. */
    fun etalCompact(s: WidgetSummary): Reading {
        val r = etal(s)
        val net = s.monthDetail.split(" • ").getOrNull(1)?.removeSuffix(" net")
        return r.copy(main = net?.let { "Net du mois : $it" } ?: "Ventes du mois : ${s.revenue}")
    }

        /** Barre en clair et court : « Semaine 23h / 48h » (les « h00 » deviennent « h »). */
    fun barText(b: Bar): String = "${b.label} ${b.value.replace(Regex("(\\d)h00"), "$1h")}".trim()

    /** Bénéfice net du mois (Coffre#25), avec la couleur de ses seuils ; null sans vente ce mois-ci. */
    fun netProfit(b: NetMargin.Breakdown): Pair<String, Tone>? {
        val bp = b.percentBp ?: return null
        val tone = when (b.level) {
            NetMargin.Level.GREEN -> Tone.GREEN
            NetMargin.Level.ORANGE -> Tone.ORANGE
            NetMargin.Level.RED -> Tone.RED
            NetMargin.Level.NONE -> return null
        }
        return "Bénéfice net du mois ${NetMargin.formatPercent(bp)}" to tone
    }

    /**
     * Ligne MoneyPilot : budget sûr et disponible publiés par MoneyPilot (« budget pas encore publié » en gris sinon) ;
     * statut : bénéfice net du mois calculé par Étal, ou le statut de MoneyPilot s'il n'y a pas de vente.
     */
    fun moneyPilot(published: Reading?, profit: Pair<String, Tone>?): Reading {
        val main = published?.main?.takeIf { it.isNotBlank() }
        return Reading(
            main ?: "budget pas encore publié",
            profit?.first ?: published?.status.orEmpty(),
            profit?.second ?: if (main == null) Tone.DIM else published!!.tone,
            published?.bars.orEmpty(),
        ).let { if (main == null) it.copy(bars = emptyList()) else it }
    }

    fun lines(etal: Reading?, mesHeures: Source, moneyPilot: Source, coffre: Source, profit: Pair<String, Tone>? = null): List<Line> {
        fun other(app: App, s: Source): Line? = when {
            !s.installed -> null
            s.reading == null || s.reading.main.isBlank() -> Line(app, UNREADABLE, "", Tone.DIM)
            else -> Line(app, s.reading.main, s.reading.status, s.reading.tone, s.reading.bars)
        }
        val mp = if (!moneyPilot.installed) null else moneyPilot(moneyPilot.reading, profit).let { Line(App.MONEYPILOT, it.main, it.status, it.tone, it.bars) }
        return listOfNotNull(
            other(App.MESHEURES, mesHeures),
            etal?.let { Line(App.ETAL, it.main, it.status, it.tone) } ?: Line(App.ETAL, "données illisibles", "", Tone.DIM),
            mp,
            // Coffre : une seule alerte, sinon rien (page calme), même installé ; illisible : masqué aussi.
            coffre.reading?.takeIf { coffre.installed && it.main.isNotBlank() }?.let { Line(App.COFFRE, it.main, it.status, it.tone) },
        )
    }
}

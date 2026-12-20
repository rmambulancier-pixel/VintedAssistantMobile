package fr.vintedassistant.mobile.domain

import org.json.JSONArray
import org.json.JSONObject

/**
 * Ligne d'Étal : ce qu'Étal montre de lui-même dans ses widgets et publie pour l'application Centre (le centre de
 * commandement, sorti d'Étal en 1.74.0). Aucun chiffre inventé : ventes, net et colis viennent des données d'Étal ;
 * « réponses en attente » n'existe pas (Étal ne lit pas les messages des plateformes).
 * Contrat de publication : docs/publication-centre.md.
 */
object EtalLine {
    enum class Tone(val word: String) { NORMAL("normal"), GREEN("vert"), ORANGE("orange"), RED("rouge"), DIM("gris") }

    /** Texte principal, statut court, couleur. */
    data class Reading(val main: String, val status: String = "", val tone: Tone = Tone.NORMAL)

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
     * Document publié pour Centre (contrat version 1, champ « benefice » en plus) :
     * {version, genere, principal, statut, ton, benefice?: {texte, ton}}.
     */
    fun document(line: Reading, profit: Pair<String, Tone>?, generatedAt: String): JSONObject =
        JSONObject().put("version", 1).put("genere", generatedAt)
            .put("principal", line.main).put("statut", line.status).put("ton", line.tone.word)
            .put("barres", JSONArray())
            .apply { profit?.let { put("benefice", JSONObject().put("texte", it.first).put("ton", it.second.word)) } }
}

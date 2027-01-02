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
     * Ligne Étal pour Centre : « Ventes du mois : X » (chiffre d'affaires) ; dessous, les colis (rouge s'il y en a,
     * sinon « Aucun colis à déposer » en vert), puis le nombre de ventes. Le bénéfice a sa propre ligne ([netProfit]) :
     * un seul bénéfice publié, toutes charges déduites, jamais un « net » d'avant les cotisations à côté.
     */
    fun etal(s: WidgetSummary): Reading = reading(s, "Ventes du mois : ${s.revenue}",
        if (s.salesCount > 1) "${s.salesCount} ventes" else "${s.salesCount} vente")

    private fun reading(s: WidgetSummary, main: String, detail: String): Reading =
        if (s.parcelsCount > 0) Reading(main, "${s.parcelsCount} colis à déposer · $detail", Tone.RED)
        else Reading(main, "Aucun colis à déposer · $detail", Tone.GREEN)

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

    /** Étal compact (4 × 1) : bénéfice du mois, colis, chiffre d'affaires. */
    fun etalCompact(s: WidgetSummary): Reading =
        reading(s, if (s.profit.isBlank()) "Ventes du mois : ${s.revenue}" else "Bénéfice du mois : ${s.profit}", "CA ${s.revenue}")

    const val PROFIT_MAX = 40

    /**
     * Bénéfice du mois, en euros et en pourcentage du chiffre d'affaires, 40 caractères au plus : « Bénéfice après
     * charges 42,00 € · 40,0 % ». Charges : achat, frais, envoi, emballage, cotisations et impôt. Trop long : la
     * décimale du pourcentage part d'abord, puis les centimes. Couleur des seuils du téléphone, neutre s'ils ne sont
     * pas réglés ; null sans vente ce mois-ci.
     */
    fun netProfit(b: NetMargin.Breakdown): Pair<String, Tone>? {
        val tenths = b.percentText ?: return null
        val tone = when (b.level) {
            NetMargin.Level.GREEN -> Tone.GREEN
            NetMargin.Level.ORANGE -> Tone.ORANGE
            NetMargin.Level.RED -> Tone.RED
            NetMargin.Level.NONE -> Tone.NORMAL
        }
        val euros = Money.formatEuros(b.netCents)
        val whole = rounded(b.netCents * 100, b.revenueCents).toString() + " %"
        val short = Money.formatEuros(rounded(b.netCents, 100) * 100).replace(",00", "")
        val texts = listOf(euros to tenths, euros to whole, short to whole).map { (e, p) -> "Bénéfice après charges $e · $p" }
        return (texts.firstOrNull { it.length <= PROFIT_MAX } ?: "Bénéfice net $short · $whole".take(PROFIT_MAX)) to tone
    }

    private fun rounded(n: Long, d: Long): Long =
        java.math.BigDecimal.valueOf(n).divide(java.math.BigDecimal.valueOf(d), 0, java.math.RoundingMode.HALF_UP).toLong()

    /** Un détail pour Centre. */
    data class Detail(val label: String, val value: String, val tone: Tone = Tone.NORMAL)

    const val DETAILS_MAX = 10
    private val DAY = java.time.format.DateTimeFormatter.ofPattern("EEE d MMM", java.util.Locale.FRANCE)

    /**
     * Détails pour Centre, dix au plus. Une information inconnue est omise. [month] null : chiffres du mois incohérents,
     * rien n'est publié sur l'argent. Chiffre d'affaires moins les quatre lignes de charges donne le bénéfice publié.
     * [models], [pieces], [listings] : trois comptes distincts (bijoux différents, pièces physiquement en main, annonces).
     */
    fun details(
        month: List<Sale>?, params: NetMargin.Params, models: Int, pieces: Int, listings: Int, toShip: List<Sale>, now: Long,
    ): List<Detail> = buildList {
        if (month != null) {
            val counted = month.filter { it.counted }
            val b = NetMargin.ofPeriod(counted, params)
            add(Detail("CA du mois", Money.formatEuros(b.revenueCents)))
            add(Detail("Ventes du mois", "${counted.size}"))
            if (counted.isNotEmpty()) {
                // Coût à zéro : non renseigné. Le total serait faux, il est omis.
                if (counted.none { it.costCents <= 0L }) add(Detail("Coût d'achat", Money.formatEuros(b.costCents)))
                add(Detail("Frais plateforme et port", Money.formatEuros(b.feesCents + b.shippingCents)))
                add(Detail("Emballage", Money.formatEuros(b.packagingCents)))
                add(Detail("Cotisations et impôt", Money.formatEuros(b.contributionsCents + b.taxCents)))
            }
        }
        add(Detail("Modèles en stock", "$models"))
        add(Detail("Exemplaires en stock", "$pieces"))
        add(Detail("Annonces en ligne", "$listings"))
        add(parcels(toShip, now))
    }.take(DETAILS_MAX)

    /** Colis à déposer. La date limite (5 jours ouvrés) est une règle de Vinted : ailleurs, elle n'est pas donnée. */
    private fun parcels(toShip: List<Sale>, now: Long): Detail {
        if (toShip.isEmpty()) return Detail("Colis à déposer", "0", Tone.GREEN)
        val dues = toShip.filter { it.onVinted }.mapNotNull { ShippingDeadline.due(it, now) }
        val first = dues.minByOrNull { it.lastDay } ?: return Detail("Colis à déposer", "${toShip.size}", Tone.ORANGE)
        val what = if (toShip.size > 1) ", le premier avant le " else ", avant le "
        val text = "${toShip.size}$what${first.lastDay.format(DAY)} inclus" + if (first.late) " (dépassé)" else ""
        return Detail("Colis à déposer", text, if (first.urgent) Tone.RED else Tone.ORANGE)
    }

    /**
     * Document publié pour Centre (contrat version 1) : {version, genere, principal, statut, ton, benefice?: {texte, ton, estime?},
     * donneesDu?, details?: [{libelle, valeur, ton}]}. [dataAt] : dernier traitement réussi des ventes et des commandes,
     * jamais l'heure de la réponse ([generatedAt]) ; inconnu, il est omis. [estimated] : une charge du mois manque ou reste à
     * confirmer ([MarginFacts.gaps]) ; null, on ne le sait pas et le champ est omis. Centre ajoute « est. » lui-même.
     */
    fun document(line: Reading, profit: Pair<String, Tone>?, generatedAt: String, dataAt: String? = null, details: List<Detail> = emptyList(), estimated: Boolean? = null): JSONObject =
        JSONObject().put("version", 1).put("genere", generatedAt)
            .put("principal", line.main).put("statut", line.status).put("ton", line.tone.word)
            .put("barres", JSONArray())
            .apply {
                profit?.let { put("benefice", JSONObject().put("texte", it.first).put("ton", it.second.word).apply { estimated?.let { e -> put("estime", e) } }) }
                dataAt?.let { put("donneesDu", it) }
                if (details.isNotEmpty()) put("details", JSONArray().apply {
                    details.take(DETAILS_MAX).forEach { put(JSONObject().put("libelle", it.label).put("valeur", it.value).put("ton", it.tone.word)) }
                })
            }
}

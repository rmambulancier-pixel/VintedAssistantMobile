package fr.vintedassistant.mobile.domain

/**
 * Centre de commandement (Coffre#26) : un widget, quatre lignes au plus, une par application du téléphone.
 * Ordre fixe : MesHeures, Étal, MoneyPilot, Coffre. Toucher une ligne ouvre son application.
 *
 * Règle d'honnêteté : aucun chiffre n'est inventé. Une application absente du téléphone n'a pas de ligne ; une
 * application présente dont la lecture n'est pas encore reliée affiche « lecture pas encore reliée », en gris.
 * Coffre ne montre qu'une alerte : sans alerte lisible, sa ligne disparaît (page calme).
 */
object CommandCenter {
    enum class App(val label: String, val pkg: String) {
        MESHEURES("MesHeures", "com.mesheures.app"),
        ETAL("Étal", "fr.vintedassistant.mobile"),
        MONEYPILOT("MoneyPilot", "app.moneypilot"),
        COFFRE("Coffre", "fr.coffre.app"),
    }

    enum class Tone { NORMAL, GREEN, ORANGE, RED, DIM }

    /** Ce qu'une application voisine a fourni : texte principal, statut court et sa couleur. */
    data class Reading(val main: String, val status: String = "", val tone: Tone = Tone.NORMAL)

    /** installed : l'application est sur le téléphone ; reading : sa dernière lecture, null si rien de lisible. */
    data class Source(val installed: Boolean, val reading: Reading? = null)

    data class Line(val app: App, val main: String, val status: String, val tone: Tone)

    /** Ligne Étal : ventes et net du mois ; colis en rouge seulement s'il y en a, sinon « Aucun colis » en vert. */
    fun etal(s: WidgetSummary): Reading {
        val main = "${s.revenue} • ${s.monthDetail.substringAfter(" • ", s.monthDetail)}"
        return if (s.parcelsCount > 0) Reading(main, "${s.parcelsCount} colis à déposer", Tone.RED)
        else Reading(main, "Aucun colis à déposer", Tone.GREEN)
    }

    private const val NOT_LINKED = "lecture pas encore reliée"

    fun lines(etal: Reading?, mesHeures: Source, moneyPilot: Source, coffre: Source): List<Line> {
        fun other(app: App, s: Source): Line? = when {
            !s.installed -> null
            s.reading == null -> Line(app, NOT_LINKED, "", Tone.DIM)
            else -> Line(app, s.reading.main, s.reading.status, s.reading.tone)
        }
        return listOfNotNull(
            other(App.MESHEURES, mesHeures),
            etal?.let { Line(App.ETAL, it.main, it.status, it.tone) } ?: Line(App.ETAL, "données illisibles", "", Tone.DIM),
            other(App.MONEYPILOT, moneyPilot),
            // Coffre : une seule alerte, sinon rien (page calme), même installé.
            coffre.reading?.takeIf { coffre.installed }?.let { Line(App.COFFRE, it.main, it.status, it.tone) },
        )
    }
}

package fr.vintedassistant.mobile.domain

import org.json.JSONObject

/**
 * Suivi des erreurs de toute l'application : plantages, arrêts anormaux signalés par Android (gel, plantage natif),
 * actions qui échouent, tâches de fond en échec, erreurs eBay, relevés des pages intégrées et signalements de
 * l'utilisateur. Sert à transmettre en un fichier tout ce qu'il faut pour comprendre un problème.
 *
 * Rien de personnel n'y est écrit volontairement : pas de mot de passe, de jeton, de message d'acheteur ni d'adresse.
 * Les adresses de pages sont gardées sans leurs paramètres.
 */
object ErrorLog {
    enum class Source(val label: String) {
        CRASH("Plantage"),
        EXIT("Arrêt anormal (Android)"),
        ACTION("Action échouée"),
        WORKER("Tâche de fond"),
        EBAY("eBay"),
        WEB("Page intégrée"),
        REPORT("Relevé ou signalement"),
    }

    data class Entry(
        val at: Long,
        val source: Source,
        val version: String,
        /** Ce qui s'est passé, en une ligne. */
        val message: String,
        /** Pile d'appels, trace d'Android, relevé de page… */
        val detail: String = "",
        /** Où : écran, tâche, page. */
        val where: String = "",
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("at", at).put("source", source.name).put("version", version)
            .put("message", message).put("detail", detail).put("where", where)

        companion object {
            fun fromJson(o: JSONObject): Entry? {
                val source = runCatching { Source.valueOf(o.optString("source")) }.getOrNull() ?: return null
                return Entry(
                    at = o.optLong("at"), source = source, version = o.optString("version"),
                    message = o.optString("message"), detail = o.optString("detail"), where = o.optString("where"),
                )
            }
        }
    }

    /** Résumé d'une exception : type et message, puis les causes. */
    fun headline(t: Throwable): String {
        val parts = mutableListOf<String>()
        var c: Throwable? = t
        while (c != null && parts.size < 4) {
            parts += c.javaClass.simpleName + (c.message?.takeIf { it.isNotBlank() }?.let { " : " + it.take(200) } ?: "")
            c = c.cause?.takeIf { it !== c }
        }
        return parts.joinToString(" ← ")
    }

    /** Pile d'appels raccourcie : les lignes de l'appli d'abord comptées, 40 lignes au plus, causes comprises. */
    fun stack(t: Throwable, maxLines: Int = 40): String =
        t.stackTraceToString().lines().filter { it.isNotBlank() }.take(maxLines).joinToString("\n")

    private const val DAY = 24L * 3600 * 1000

    /** Texte lisible du rapport : comptes par source, erreurs les plus fréquentes, 25 dernières. */
    fun summary(entries: List<Entry>, now: Long, version: String, device: String): String = buildString {
        appendLine("Étal, suivi des erreurs ($version), ${IncidentLog.stamp(now)}")
        appendLine(device.trim())
        appendLine()
        val week = entries.filter { now - it.at < 7 * DAY }
        val month = entries.filter { now - it.at < 30 * DAY }
        appendLine("Sur 7 jours : ${week.size} ; sur 30 jours : ${month.size} ; en tout : ${entries.size}.")
        Source.entries.forEach { s ->
            val n7 = week.count { it.source == s }
            val n30 = month.count { it.source == s }
            if (n30 > 0) appendLine("- ${s.label} : $n7 sur 7 jours, $n30 sur 30 jours")
        }
        val frequent = month.filter { it.source != Source.REPORT }
            .groupingBy { it.source.label + " : " + it.message.take(120) }.eachCount()
            .entries.sortedByDescending { it.value }.take(10)
        if (frequent.isNotEmpty()) {
            appendLine()
            appendLine("Les plus fréquentes (30 jours) :")
            frequent.forEach { appendLine("- ${it.value} × ${it.key}") }
        }
        appendLine()
        appendLine("Dernières entrées :")
        entries.sortedByDescending { it.at }.take(25).forEach { e ->
            appendLine("- ${IncidentLog.stamp(e.at)} · ${e.source.label}" + (if (e.where.isNotBlank()) " · ${e.where}" else "") + " · ${e.message.take(160)}")
        }
    }
}

package fr.vintedassistant.mobile.domain

/**
 * Retrouve le pseudo de l'acheteur dans les notifications Vinted déjà reçues : « colis en cours
 * d'acheminement … pour <article> » porte le pseudo en titre. Rien n'est rempli au moindre doute.
 */
object BuyerNames {
    private const val DAY = 86_400_000L
    private const val WINDOW = 12 * DAY
    private const val MIN_TITLE = 20

    data class Sold(val id: Long, val title: String, val soldAt: Long, val buyer: String)
    data class Notice(val postedAt: Long, val title: String, val text: String)

    /** « Iced » et « lced » : deux annonces d'un même bijou ne diffèrent parfois que par un i pris pour un L. */
    private fun loose(s: String) = VintedNotificationClassifier.normalize(s).replace('l', 'i')

    fun assign(notices: List<Notice>, sales: List<Sold>): Map<Long, String> {
        val known = sales.associate { it.id to it.buyer.trim() }.toMutableMap()
        val found = mutableMapOf<Long, String>()
        for (n in notices.sortedBy { it.postedAt }) {
            val pseudo = n.title.trim()
            if (pseudo.isEmpty() || pseudo.any { it.isWhitespace() } || pseudo.equals("vinted", ignoreCase = true)) continue
            val text = loose(n.text)
            if (!text.contains("acheminement vers i'acheteur") && !text.contains("acheminement vers i’acheteur")) continue
            // Le titre suit la date de livraison estimée (« … au 23 déc. - 25 déc. pour <article> »).
            val wanted = text.substringAfter("estimee", "").substringAfter(" pour ", "").trimEnd('.', '…', '!', ' ')
            if (wanted.length < MIN_TITLE) continue
            val same = sales.filter {
                val t = loose(it.title)
                n.postedAt - it.soldAt in 0..WINDOW && (t.startsWith(wanted) || (t.length >= MIN_TITLE && wanted.startsWith(t)))
            }
            if (same.any { known[it.id].equals(pseudo, ignoreCase = true) }) continue
            val blank = same.filter { known[it.id].isNullOrEmpty() }
            if (blank.size != 1) continue
            known[blank[0].id] = pseudo
            found[blank[0].id] = pseudo
        }
        return found
    }
}

package fr.vintedassistant.mobile.domain

/** Action sur une annonce Vinted, notée quand l'utilisateur la confirme. */
data class ListingEvent(val articleId: Long, val kind: Kind, val at: Long) {
    enum class Kind { PUBLISHED, REPUBLISHED, UPDATED }

    val isCreation: Boolean get() = kind != Kind.UPDATED
}

/**
 * Hygiène des annonces Vinted (1.90.0) : mettre à jour sur place d'abord, republier ensuite, et compter ce qui a été
 * fait. Les repères sont internes à Étal : Vinted ne publie aucun seuil de fréquence.
 */
object ListingHygiene {
    /** Deux mises en ligne du même bijou dans cette durée sont signalées comme rapprochées. */
    const val CLOSE_DAYS = 30
    const val MIN_PHOTOS = 3
    const val MIN_TEXT = 80

    enum class Route { UPDATE, REPUBLISH, WAIT }

    /** Dernière mise en ligne du même bijou, et leur nombre sur [CLOSE_DAYS] jours. */
    data class Close(val articleId: Long, val at: Long, val count: Int)

    data class Advice(val article: Article, val route: Route, val reasons: List<String> = emptyList(), val close: Close? = null,
        /** Fin de l'attente après une mise à jour sur place ([Route.WAIT]). */
        val until: Long? = null)

    /** Clé commune aux exemplaires d'un bijou : référence d'achat ou modèle parent, sinon titre d'origine. */
    fun keys(articles: List<Article>, stock: StockOverview, renewals: List<Renewal>): Map<Long, String> {
        val title = ListingRenewal.identity(articles, renewals)
        return articles.associate { it.id to (ListingRenewal.refKey(it, stock) ?: ("titre:" + title(it))) }
    }

    fun close(key: String?, keys: Map<Long, String>, events: List<ListingEvent>, now: Long): Close? {
        if (key == null) return null
        val recent = events.filter { it.isCreation && it.at in (now - CLOSE_DAYS * DAY_MS)..now && keys[it.articleId] == key }
        return recent.maxByOrNull { it.at }?.let { Close(it.articleId, it.at, recent.size) }
    }

    /**
     * Ce qui convient à une annonce assez ancienne : la mettre à jour s'il reste quelque chose à améliorer et que rien
     * n'a été fait depuis sa mise en ligne ; attendre [waitDays] jours après une mise à jour ; sinon la republier.
     */
    fun advise(
        article: Article, keys: Map<Long, String>, events: List<ListingEvent>,
        waitDays: Int, stagnantDays: Int, dropPercent: Int, now: Long,
    ): Advice {
        val visible = article.lastVisibleAt
        val updated = events.filter { it.articleId == article.id && it.kind == ListingEvent.Kind.UPDATED && it.at >= (visible ?: 0L) }.maxOfOrNull { it.at }
        val close = close(keys[article.id], keys, events, now)
        if (updated != null) return Advice(article, if (updated > now - waitDays * DAY_MS) Route.WAIT else Route.REPUBLISH, close = close, until = updated + waitDays * DAY_MS)
        val reasons = buildList {
            if (visible != null && visible <= now - stagnantDays * DAY_MS) {
                PriceAdvisor.suggestDrop(article.priceCents, article.floorPriceCents, dropPercent)?.let { add("prix, ${Money.formatEuros(it)} conseillé") }
            }
            if (article.photos.size < MIN_PHOTOS) add("visuel, ${article.photos.size} photo(s) seulement")
            if (article.description.trim().length < MIN_TEXT) add("texte, description courte")
        }
        return Advice(article, if (reasons.isEmpty()) Route.REPUBLISH else Route.UPDATE, reasons, close)
    }

    // ---------- Cadence ----------

    data class Cadence(val days: Int, val created: Int, val republished: Int, val updated: Int) {
        val creations: Int get() = created + republished

        /** Part des mises à jour dans l'ensemble des actions, en pour cent ; null sans action. */
        val updatePercent: Int? get() = (creations + updated).takeIf { it > 0 }?.let { updated * 100 / it }
    }

    fun cadence(events: List<ListingEvent>, days: Int, now: Long): Cadence {
        val kinds = events.filter { it.at > now - days * DAY_MS && it.at <= now }.groupingBy { it.kind }.eachCount()
        return Cadence(days, kinds[ListingEvent.Kind.PUBLISHED] ?: 0, kinds[ListingEvent.Kind.REPUBLISHED] ?: 0, kinds[ListingEvent.Kind.UPDATED] ?: 0)
    }

    /** Semaine nettement au-dessus des trois précédentes (plus du double, et au moins cinq mises en ligne). */
    fun aboveHabit(week: Cadence, month: Cadence): Boolean {
        val before = (month.creations - week.creations).coerceAtLeast(0)
        return week.creations >= 5 && week.creations * (month.days - week.days) > 2 * before * week.days
    }

    /** Bijou le plus souvent mis en ligne sur [CLOSE_DAYS] jours, à partir de trois fois. */
    fun mostRepeated(keys: Map<Long, String>, events: List<ListingEvent>, now: Long): Close? =
        keys.values.toSet().mapNotNull { close(it, keys, events, now) }.filter { it.count >= 3 }.maxByOrNull { it.count }

    // ---------- Compte vendeur ----------

    enum class Account(val label: String) { UNKNOWN("Non précisé"), PRIVATE("Particulier"), PRO("Pro") }

    /** Règles du catalogue Vinted, lues le 27 décembre 2026 sur vinted.fr/catalog-rules. */
    const val RULES_URL = "https://www.vinted.fr/catalog-rules"

    /** [resale] : annonces Vinted en ligne dont la pièce vient d'un achat fournisseur. Null : rien à signaler. */
    fun accountNote(account: Account, resale: Int): String? = if (resale == 0) null else {
        val fact = "$resale annonce(s) Vinted portent sur des pièces achetées à un fournisseur. "
        fact + when (account) {
            Account.PRO -> "Même en compte Pro, les règles du catalogue excluent les articles achetés en gros et un grand nombre d'articles neufs."
            else -> "Les règles du catalogue interdisent la revente commerciale depuis un compte particulier. " +
                "Le compte Pro ne règle pas tout : il exclut aussi les articles achetés en gros."
        } + " Ni la cadence, ni les textes, ni les photos n'y changent quelque chose."
    }
}

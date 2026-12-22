package fr.vintedassistant.mobile.domain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * File de publication d'une remise en vente (Coffre#39). Elle ne publie rien : elle dit quand Mickael peut publier
 * l'annonce suivante. Rythme volontairement lent, arrêt de toute la file au premier signal d'une plateforme, reprise
 * seulement à la main : jamais de reprise automatique, même après un délai. Calcul pur.
 */
object RelistQueue {
    /** Réglages : délai minimal entre deux publications et plafond par jour, pour chaque plateforme. */
    data class Config(val minDelayMinutes: Int = 60, val dailyCap: Int = 5, val zone: ZoneId = ZoneId.of("Europe/Paris"))

    /** [photos] : fichiers dans l'ordre d'envoi ; en changer une redemande aussi la validation. */
    data class Draft(val title: String, val description: String, val priceCents: Long, val photos: List<String> = emptyList())

    /** [validated] : brouillon exact approuvé par Mickael ; la moindre retouche ensuite redemande une validation. */
    data class Item(
        val articleId: Long, val platform: SalePlatform, val draft: Draft, val validated: Draft? = null, val photosReady: Boolean = false,
        /** Pièce vendue qui a déclenché la remise en vente. */
        val soldArticleId: Long? = null,
    ) {
        val textValidated: Boolean get() = validated == draft
    }

    enum class Signal(val label: String) {
        RESTRICTION("restriction"), WARNING("avertissement"), VERIFICATION("demande de vérification"),
    }
    data class Halt(val platform: SalePlatform, val signal: Signal, val at: Long)
    data class Published(val articleId: Long, val platform: SalePlatform, val at: Long)

    enum class Step(val label: String) {
        SALE("Vente"), WITHDRAWAL("Retrait"), DRAFT("Brouillon"), VALIDATION("Validation"), PUBLICATION("Publication"),
        HALT("File arrêtée"), RESUME("File reprise"),
    }

    /** Ligne du journal : jamais de pseudo, de message ni d'adresse d'acheteur. */
    data class Entry(val at: Long, val step: Step, val articleId: Long?, val platform: SalePlatform?, val url: String = "", val detail: String = "")

    /** [journal] : du plus ancien au plus récent, ajout seulement. */
    data class State(
        val items: List<Item> = emptyList(), val published: List<Published> = emptyList(), val halt: Halt? = null,
        val journal: List<Entry> = emptyList(),
    ) {
        fun log(entry: Entry): State = copy(journal = journal + entry)
    }

    sealed interface Decision {
        data object Ready : Decision
        data class Wait(val until: Long, val reason: String) : Decision
        data class Blocked(val reason: String) : Decision
    }

    /** [liveListings] : annonces connues ; un exemplaire n'a jamais deux annonces sur une même plateforme. */
    fun decide(state: State, item: Item, config: Config, liveListings: List<PlatformListing>, now: Long): Decision {
        state.halt?.let { return Decision.Blocked("File arrêtée : ${it.signal.label} sur ${it.platform.label}. Reprise après ta confirmation.") }
        if (!item.photosReady) return Decision.Blocked("Photos du nouvel exemplaire à compléter.")
        if (!item.textValidated) return Decision.Blocked("Texte et prix exacts à valider.")
        if (liveListings.any { it.live && it.articleId == item.articleId && SalePlatform.of(it.platform) == item.platform })
            return Decision.Blocked("Cet exemplaire a déjà une annonce sur ${item.platform.label}.")
        val mine = state.published.filter { it.platform == item.platform }
        val today = dayOf(now, config.zone)
        if (mine.count { dayOf(it.at, config.zone) == today } >= config.dailyCap)
            return Decision.Wait(today.plusDays(1).atStartOfDay(config.zone).toInstant().toEpochMilli(), "plafond du jour atteint sur ${item.platform.label}")
        val next = (mine.maxOfOrNull { it.at } ?: return Decision.Ready) + config.minDelayMinutes * 60_000L
        return if (now >= next) Decision.Ready else Decision.Wait(next, "délai minimal entre deux publications sur ${item.platform.label}")
    }

    /**
     * État relu de la base : publications et arrêt sont déduits du journal, seule source. Un arrêt au motif inconnu
     * reste un arrêt.
     */
    fun restore(items: List<Item>, journal: List<Entry>): State {
        val published = journal.filter { it.step == Step.PUBLICATION && it.articleId != null && it.platform != null }
            .map { Published(it.articleId!!, it.platform!!, it.at) }
        // Premier arrêt depuis la dernière reprise, comme dans [halt].
        val stop = journal.drop(journal.indexOfLast { it.step == Step.RESUME } + 1).firstOrNull { it.step == Step.HALT }
        val halt = stop?.let { Halt(it.platform ?: SalePlatform.VINTED, Signal.entries.firstOrNull { s -> s.label == it.detail } ?: Signal.WARNING, it.at) }
        return State(items, published, halt, journal)
    }

    /** Brouillon ajouté, ou à la place du précédent pour le même exemplaire et la même plateforme : à valider de nouveau. */
    fun put(state: State, item: Item, now: Long): State {
        val old = state.items.firstOrNull { it.articleId == item.articleId && it.platform == item.platform }
        if (old?.draft == item.draft) return state
        val fresh = item.copy(validated = null)
        return state.copy(items = if (old == null) state.items + fresh else state.items.map { if (it == old) fresh else it })
            .log(Entry(now, Step.DRAFT, item.articleId, item.platform))
    }

    /** Brouillon approuvé tel qu'affiché ; un brouillon différent de [seen] n'est pas validé. */
    fun validate(state: State, articleId: Long, platform: SalePlatform, seen: Draft, now: Long): State {
        val item = state.items.firstOrNull { it.articleId == articleId && it.platform == platform && it.draft == seen } ?: return state
        return state.copy(items = state.items.map { if (it == item) it.copy(validated = seen) else it })
            .log(Entry(now, Step.VALIDATION, articleId, platform))
    }

    /** Publication faite par Mickael (ou l'API officielle), lien de l'annonce à l'appui : l'exemplaire quitte la file. */
    fun published(state: State, item: Item, url: String, now: Long): State {
        require(url.isNotBlank()) { "Lien de l'annonce manquant" }
        return state.copy(
            items = state.items.filterNot { it.articleId == item.articleId && it.platform == item.platform },
            published = state.published + Published(item.articleId, item.platform, now),
        ).log(Entry(now, Step.PUBLICATION, item.articleId, item.platform, url))
    }

    /** Premier signal d'une plateforme : toute la file s'arrête, y compris pour les autres plateformes. */
    fun halt(state: State, platform: SalePlatform, signal: Signal, now: Long): State =
        state.copy(halt = state.halt ?: Halt(platform, signal, now)).log(Entry(now, Step.HALT, null, platform, detail = signal.label))

    /** Seule façon de repartir : appelée par le bouton de reprise, après confirmation de Mickael. */
    fun resumeConfirmed(state: State, now: Long): State {
        val h = state.halt ?: return state
        return state.copy(halt = null).log(Entry(now, Step.RESUME, null, h.platform, detail = "confirmée à la main"))
    }

    private fun dayOf(at: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
}

package fr.vintedassistant.mobile.data

import androidx.room.withTransaction
import fr.vintedassistant.mobile.data.local.DiagnosticLogEntity
import fr.vintedassistant.mobile.data.local.FavoriteOfferEntity
import fr.vintedassistant.mobile.data.local.VintedBoostDatabase
import fr.vintedassistant.mobile.data.local.toDomain
import fr.vintedassistant.mobile.domain.Article
import fr.vintedassistant.mobile.domain.ArticleStatus
import fr.vintedassistant.mobile.domain.DAY_MS
import fr.vintedassistant.mobile.domain.FavoriteOffer
import fr.vintedassistant.mobile.domain.FavoriteOffer.Status
import fr.vintedassistant.mobile.domain.Favorites
import fr.vintedassistant.mobile.domain.HumanScheduler.Action
import fr.vintedassistant.mobile.domain.OfferTerms
import fr.vintedassistant.mobile.domain.SalePlatform
import fr.vintedassistant.mobile.domain.Supplies
import fr.vintedassistant.mobile.domain.VintedActivity
import fr.vintedassistant.mobile.domain.VintedEventKind
import fr.vintedassistant.mobile.domain.VintedNotice
import fr.vintedassistant.mobile.scheduler.Pacer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Offres sur favoris (1.91.0) : notification lue, doublon écarté, montant borné par la marge nette, place dans la file
 * cadencée. Rien ne part d'ici : l'utilisateur colle le message dans l'application de vente, puis confirme.
 * eBay est exclu : ses offres passent par l'API officielle et le pilote, avec leur propre garde-fou.
 */
class FavoriteOffers(
    private val db: VintedBoostDatabase,
    private val articles: ArticleRepository,
    private val supplies: SupplyRepository,
    private val settings: SettingsStore,
    private val pacer: Pacer,
    private val titles: VintedTitles,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val dao = db.favoriteOfferDao()
    private val lock = Mutex()

    private val unknownTitles = MutableStateFlow<Map<String, List<VintedActivity.Favorite>>>(emptyMap())

    /** Favoris lus dans Vinted dont le titre ne correspond à aucune fiche en ligne : titre → favoris en attente. */
    val unknown: StateFlow<Map<String, List<VintedActivity.Favorite>>> = unknownTitles

    /** Bilan d'une lecture de la page : favoris lus, offres préparées, titres à rattacher. */
    data class PageRead(val read: Int, val added: Int, val unknownTitles: Int, val already: Int = 0)

    val offers: Flow<List<FavoriteOffer>> = dao.observeAll().map { l -> l.map { it.toDomain() } }

    val journal: Flow<List<DiagnosticLogEntity>> = db.diagnosticLogDao().observeRecent(30)

    val terms: Flow<OfferTerms> = combine(settings.settings, supplies.items, articles.sales) { s, items, sales ->
        OfferTerms(s.netMargin, s.priceDropPercent, s.offerFeeBp, s.offerShippingCents,
            Supplies.forecastCents(items, sales, SalePlatform.VINTED.label, s.packagingDefaultCents), s.packedWeightGrams)
    }

    private suspend fun log(code: String, details: String) {
        db.diagnosticLogDao().insert(DiagnosticLogEntity(at = clock(), module = MODULE, eventCode = code, details = details))
        db.diagnosticLogDao().trim()
    }

    /** Favori sans offre : noté une seule fois, même si la file est relue souvent. */
    private suspend fun discard(notice: VintedNotice, why: String): Boolean {
        val details = "avis ${notice.id}, $why"
        if (db.diagnosticLogDao().count("DISCARDED", details) == 0) log("DISCARDED", details)
        return false
    }

    /** Favoris non traités des [RECENT_DAYS] derniers jours. Rejouable : un couple déjà connu est ignoré. */
    suspend fun ingest(): Int = lock.withLock {
        val since = clock() - RECENT_DAYS * DAY_MS
        dao.purge(clock() - KEEP_DAYS * DAY_MS)
        val added = articles.notices.first().filter { it.kind == VintedEventKind.FAVORITE && !it.handled && it.postedAt >= since }
            .sortedBy { it.postedAt }.count { n ->
                val all = articles.articles.first()
                val recorded = n.articleId?.let { id -> all.firstOrNull { it.id == id } }
                when (val online = Favorites.onlineArticle("${n.title} ${n.text}", recorded, all)) {
                    null -> discard(n, if (recorded == null) "aucun article reconnu" else "fiche ${recorded.id} ${recorded.status.label.lowercase()}, aucune autre en ligne")
                    else -> add(n, online.id)
                }
            }
        refreshLocked()
        added
    }

    /** Favoris lus dans le texte de la page de notifications Vinted ouverte par l'utilisateur. */
    suspend fun ingestPage(pageText: String): PageRead = lock.withLock {
        val now = clock()
        val all = articles.articles.first()
        val found = VintedActivity.parse(pageText, now)
        val recent = found.filter { it.at >= now - RECENT_DAYS * DAY_MS }.sortedBy { it.at }
        val missing = linkedMapOf<String, MutableList<VintedActivity.Favorite>>()
        var added = 0
        var already = 0
        recent.forEach { f ->
            val linked = titles.articleId(VintedActivity.titleKey(f.title))?.let { id -> all.firstOrNull { it.id == id && it.status == ArticleStatus.ONLINE } }
            val article = linked ?: Favorites.onlineArticle(f.title, null, all)
            if (article == null) missing.getOrPut(f.title) { mutableListOf() }.add(f)
            else if (add(f.buyer, SalePlatform.VINTED.label, f.at, article.id)) added++ else already++
        }
        unknownTitles.value = missing
        log("READ_PAGE", "${found.size} favoris lus, ${recent.size} récents, $added offres, $already déjà connus, ${missing.size} titres à rattacher")
        refreshLocked()
        PageRead(found.size, added, missing.size, already)
    }

    /** L'utilisateur dit quelle fiche porte ce titre sur Vinted : mémorisé, et les favoris en attente sont préparés. */
    suspend fun linkTitle(title: String, articleId: Long): Int = lock.withLock {
        titles.link(VintedActivity.titleKey(title), articleId)
        val added = unknownTitles.value[title].orEmpty().count { add(it.buyer, SalePlatform.VINTED.label, it.at, articleId) }
        unknownTitles.value = unknownTitles.value - title
        newestFirst()
        added
    }

    /** Favori dont l'utilisateur a choisi l'article lui-même. Faux : doublon, ou article qui n'est plus en ligne. */
    suspend fun enqueue(notice: VintedNotice, articleId: Long): Boolean = lock.withLock { add(notice, articleId).also { newestFirst() } }

    private suspend fun add(notice: VintedNotice, articleId: Long): Boolean {
        if (SalePlatform.of(notice.platform) == SalePlatform.EBAY) return discard(notice, "favori eBay, géré par son API")
        if (articles.getArticle(articleId)?.status != ArticleStatus.ONLINE) return discard(notice, "fiche $articleId pas en ligne")
        val added = add(Favorites.buyer(notice.title, notice.text), notice.platform, notice.postedAt, articleId)
        articles.markNoticeHandled(notice.id)
        return added
    }

    /** Ouvre l'offre d'un favori, d'où qu'il vienne. Faux : doublon, ou fiche pas en ligne. */
    private suspend fun add(buyer: String, platform: String, favoritedAt: Long, articleId: Long): Boolean {
        val article = articles.getArticle(articleId)?.takeIf { it.status == ArticleStatus.ONLINE } ?: return false
        // Une offre fermée d'office (article sorti de vente) ne compte pas : la personne n'a rien reçu.
        val known = dao.getAll().map { it.toDomain() }.filterNot { it.status == Status.SKIPPED && it.reason == OFFLINE }
        if (Favorites.isDuplicate(known, buyer, articleId, favoritedAt)) {
            val details = "fiche $articleId, favori du $favoritedAt déjà traité depuis moins de ${Favorites.DEDUP_DAYS} jours"
            if (db.diagnosticLogDao().count("DUPLICATE", details) == 0) log("DUPLICATE", details)
            return false
        }
        val draft = evaluate(
            FavoriteOfferEntity(
                articleId = articleId, buyer = buyer, platform = platform, favoritedAt = favoritedAt, status = Status.PENDING.name,
                listedCents = 0, amountCents = 0, floorCents = null, capped = false, reason = "",
            ), article, terms.first(),
        )
        val id = dao.insert(place(draft))
        log(if (draft.status == Status.PENDING.name) "QUEUED" else "BLOCKED_MARGIN", describe(id, draft))
        return true
    }

    private fun describe(id: Long, o: FavoriteOfferEntity) =
        "offre $id, fiche ${o.articleId}, affiché ${o.listedCents} c, offre ${o.amountCents} c, plancher ${o.floorCents ?: "aucun"} c" +
            (if (o.capped) ", ramenée au plancher" else "") + (if (o.reason.isNotEmpty()) ", ${o.reason}" else "")

    private suspend fun evaluate(o: FavoriteOfferEntity, a: Article, terms: OfferTerms): FavoriteOfferEntity {
        val listed = db.platformListingDao().get(a.id, o.platform)?.priceCents ?: a.priceCents
        val r = if (o.wantedCents != null) terms.evaluate(a, listed, o.wantedCents, o.platform) else terms.evaluate(a, listed, platform = o.platform)
        return o.copy(
            status = if (r.blocked == null) Status.PENDING.name else Status.BLOCKED_MARGIN.name,
            listedCents = listed, amountCents = r.amountCents, floorCents = r.floorCents, capped = r.capped, reason = r.blocked.orEmpty(),
            plannedAt = o.plannedAt.takeIf { r.blocked == null },
        )
    }

    /** Donne un moment à une offre en attente qui n'en a pas encore, après celles déjà placées. */
    private suspend fun place(o: FavoriteOfferEntity): FavoriteOfferEntity {
        if (o.status != Status.PENDING.name || o.plannedAt != null) return o
        val planned = dao.getAll().filter { it.status == Status.PENDING.name && it.id != o.id }.mapNotNull { it.plannedAt }
        return o.copy(plannedAt = pacer.nextSlot(Action.OFFER, planned, clock()))
    }

    /** Recalcule les offres ouvertes : prix, coût, réglages ou fiche ont pu changer depuis la mise en file. */
    suspend fun refresh() = lock.withLock { refreshLocked() }

    private suspend fun refreshLocked() {
        val terms = terms.first()
        dao.getAll().filter { it.status == Status.PENDING.name || it.status == Status.BLOCKED_MARGIN.name }.sortedBy { it.plannedAt ?: it.favoritedAt }.forEach { old ->
            val a = articles.getArticle(old.articleId)
            val next = if (a?.status != ArticleStatus.ONLINE) old.copy(status = Status.SKIPPED.name, reason = OFFLINE, plannedAt = null)
            else place(evaluate(old, a, terms))
            if (next != old) {
                dao.update(next)
                if (next.status != old.status || next.amountCents != old.amountCents) log("REVISED", next.status + ", " + describe(old.id, next))
            }
        }
        newestFirst()
    }

    /** Les favoris les plus récents prennent les premiers créneaux ; les créneaux eux-mêmes ne bougent pas. */
    private suspend fun newestFirst() {
        val queued = dao.getAll().filter { it.status == Status.PENDING.name && it.plannedAt != null && it.plannedAt != Long.MAX_VALUE }
        val slots = queued.mapNotNull { it.plannedAt }.sorted()
        queued.sortedByDescending { it.favoritedAt }.forEachIndexed { i, o -> if (o.plannedAt != slots[i]) dao.update(o.copy(plannedAt = slots[i])) }
    }

    /** Montant choisi à la main ; sous le plancher, il y est ramené. */
    suspend fun setAmount(id: Long, wantedCents: Long) = lock.withLock {
        val o = open(id) ?: return@withLock
        val a = articles.getArticle(o.articleId) ?: return@withLock
        val next = place(evaluate(o.copy(wantedCents = wantedCents), a, terms.first()))
        dao.update(next)
        log(if (next.capped) "CAPPED" else "AMOUNT", describe(id, next))
    }

    private suspend fun open(id: Long) = dao.get(id)?.takeIf { it.status == Status.PENDING.name || it.status == Status.BLOCKED_MARGIN.name }

    /** Attente imposée par le cadencement pour toutes les offres (plage horaire, plafond du jour), ou null. */
    suspend fun wait() = pacer.peek(Action.OFFER, clock())

    /**
     * Offre à copier maintenant, recalculée à l'instant. Null si elle est bloquée, close, ou si son tour n'est pas venu :
     * l'appelant ne copie alors rien.
     */
    suspend fun prepare(id: Long): FavoriteOffer? = lock.withLock {
        refreshLocked()
        val o = dao.get(id)?.toDomain()?.takeIf { it.status == Status.PENDING && (it.plannedAt ?: Long.MAX_VALUE) <= clock() } ?: return@withLock null
        if (pacer.peek(Action.OFFER, clock()) != null) return@withLock null
        log("COPIED", "offre $id, ${o.amountCents} c")
        o
    }

    /** Envoi confirmé par l'utilisateur : compté dans le plafond du jour, et la suite de la file est respacée. */
    suspend fun markSent(id: Long) = lock.withLock {
        val o = dao.get(id)?.takeIf { it.status == Status.PENDING.name } ?: return@withLock
        val now = clock()
        db.withTransaction {
            dao.update(o.copy(status = Status.SENT_MANUAL.name, sentAt = now, plannedAt = null))
            log("SENT_MANUAL", describe(id, o))
        }
        pacer.succeeded(Action.OFFER, now)
        val late = dao.getAll().filter { it.status == Status.PENDING.name && (it.plannedAt ?: 0) <= now }.sortedBy { it.plannedAt }
        late.forEach { dao.update(it.copy(plannedAt = Long.MAX_VALUE)) }
        late.forEach { dao.update(it.copy(plannedAt = nextAfterPlaced(now))) }
    }

    private suspend fun nextAfterPlaced(now: Long): Long =
        pacer.nextSlot(Action.OFFER, dao.getAll().filter { it.status == Status.PENDING.name }.mapNotNull { it.plannedAt }.filter { it != Long.MAX_VALUE }, now)

    suspend fun skip(id: Long) = lock.withLock {
        val o = open(id) ?: return@withLock
        dao.update(o.copy(status = Status.SKIPPED.name, reason = "écartée par l'utilisateur", plannedAt = null))
        log("SKIPPED", "offre $id, fiche ${o.articleId}")
    }

    companion object {
        const val MODULE = "OFFER"
        const val RECENT_DAYS = 7
        const val KEEP_DAYS = 60
        const val OFFLINE = "article plus en ligne"
    }
}

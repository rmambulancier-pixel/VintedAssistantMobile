package fr.vintedassistant.mobile.domain

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/**
 * Suivi des fonds des ventes et rapprochement avec les virements bancaires lus chez MoneyPilot (Coffre#33, partie 1 ;
 * corrigé par Coffre#36).
 *
 * Moteur pur, sans base ni écran : chaîne d'états datée de chaque vente, appariement des virements, exceptions à
 * valider, journal des décisions annulable et totaux. Principes :
 * - « Virement reçu » n'est posé que sur preuve bancaire validée par Mickael ou correction manuelle, jamais sur une
 *   notification, et jamais d'office : le rapprochement ne fait que proposer, rien n'entre au journal sans décision ;
 * - appariement « sûr » seulement sans ambiguïté (même plateforme, montant à quelques centimes près, fenêtre de
 *   dates, une seule possibilité, aucun autre virement concurrent) ; les appariements sûrs se valident en lot ;
 * - hors fenêtre, la recherche s'étend à tout l'historique des ventes en attente, ventes groupées comprises, mais
 *   n'aboutit qu'à une simple proposition, à valider une par une ;
 * - le journal ne fait qu'ajouter, sans doublon : annuler, c'est ajouter une décision qui en annule une autre. Prix,
 *   coût, bénéfice et historique de vente ne sont jamais touchés ; toute validation est précédée d'une sauvegarde.
 */
object FundsTracking {

    enum class Step(val label: String) {
        SOLD("Vendue"), SHIPPED("Expédiée"), DELIVERED("Livrée"), RELEASED("Fonds libérés"),
        TRANSFER_REQUESTED("Transfert demandé"), RECEIVED("Virement reçu"),
    }

    enum class Source(val label: String) { NOTIFICATION("notification"), MONEYPILOT("MoneyPilot"), MANUAL("correction manuelle") }

    /** Étape constatée ; [date] null : constatée sans date connue (ventes anciennes). */
    data class Dated(val date: LocalDate?, val source: Source)

    data class Chain(val dates: Map<Step, Dated> = emptyMap()) {
        /** Étape la plus avancée constatée : une notification en retard d'une étape antérieure ne fait pas reculer. */
        val step: Step get() = Step.entries.lastOrNull { it in dates } ?: Step.SOLD
        val received: Boolean get() = Step.RECEIVED in dates
        fun date(s: Step): LocalDate? = dates[s]?.date

        /**
         * Ajoute une étape. Une notification ne pose jamais « Virement reçu ». Une correction manuelle prime et
         * remplace ; une notification ne remplace pas une correction manuelle ; une notification en double garde
         * la date la plus ancienne.
         */
        fun with(s: Step, date: LocalDate?, source: Source): Chain {
            if (s == Step.RECEIVED && source == Source.NOTIFICATION) return this
            val old = dates[s]
            val keep = old != null && source != Source.MANUAL &&
                (old.source == Source.MANUAL || (old.date != null && (date == null || !date.isBefore(old.date))))
            return if (keep) this else Chain(dates + (s to Dated(date, source)))
        }

        fun without(s: Step): Chain = Chain(dates - s)
    }

    /** Vente vue par le suivi des fonds. [active] faux : annulée ou remboursée, hors suivi. */
    data class FundsSale(
        val id: Long,
        val platform: String,
        val netCents: Long,
        val grossCents: Long,
        val soldOn: LocalDate?,
        val chain: Chain = Chain(),
        val active: Boolean = true,
    )

    /** Mouvement bancaire lu chez MoneyPilot ; négatif : remboursement ou reprise par la plateforme. */
    data class Transfer(val id: String, val date: LocalDate, val amountCents: Long, val platform: String)

    /**
     * Le contrat MoneyPilot ne donne pas d'identifiant : date, plateforme, montant et rang parmi les mouvements
     * identiques. Relire deux fois la même liste donne les mêmes identifiants, donc aucun doublon.
     */
    fun transfers(list: List<MoneyPilotTransfer>): List<Transfer> {
        val seen = HashMap<String, Int>()
        return list.map { v ->
            val key = "${v.date}|${v.platform}|${v.amountCents}"
            val rank = seen.merge(key, 1, Int::plus)!!
            Transfer("$key|$rank", v.date, v.amountCents, v.platform)
        }
    }

    data class MoneyPilotTransfer(val date: LocalDate, val amountCents: Long, val platform: String)

    // ---------- Journal ----------

    /** Décisions de Mickael. Aucune n'est produite par le rapprochement lui-même. */
    enum class Kind { CONFIRMED, MANUAL, LEFT_PENDING, UNDONE }

    data class Decision(val seq: Long, val kind: Kind, val transferId: String, val saleIds: List<Long> = emptyList(), val at: Long, val undoes: Long? = null)

    /**
     * Ajoute une décision, sans doublon : un virement déjà laissé en attente ne l'est pas une deuxième fois, une
     * décision identique encore en vigueur n'est pas réinscrite, et un virement déjà apparié ne l'est pas une
     * deuxième fois (annuler d'abord).
     */
    fun record(journal: List<Decision>, kind: Kind, transferId: String, saleIds: List<Long>, at: Long): List<Decision> {
        require(kind != Kind.UNDONE) { "Annuler passe par undo()." }
        val current = live(journal).filter { it.transferId == transferId }
        val duplicate = when (kind) {
            Kind.LEFT_PENDING -> current.isNotEmpty()
            else -> current.any { it.kind != Kind.LEFT_PENDING }
        }
        if (duplicate) return journal
        return journal + Decision((journal.maxOfOrNull { it.seq } ?: 0) + 1, kind, transferId, saleIds, at)
    }

    fun undo(journal: List<Decision>, seq: Long, at: Long): List<Decision> {
        if (journal.any { it.undoes == seq }) return journal
        val target = journal.firstOrNull { it.seq == seq && it.kind != Kind.UNDONE } ?: return journal
        return journal + Decision((journal.maxOf { it.seq }) + 1, Kind.UNDONE, target.transferId, target.saleIds, at, undoes = seq)
    }

    private fun live(journal: List<Decision>): List<Decision> {
        val undone = journal.mapNotNull { it.undoes }.toSet()
        return journal.filter { it.kind != Kind.UNDONE && it.seq !in undone }
    }

    /** Appariements en vigueur : virement → ventes. */
    fun links(journal: List<Decision>): Map<String, List<Long>> =
        live(journal).filter { it.kind != Kind.LEFT_PENDING }.associate { it.transferId to it.saleIds }

    /** Journal lisible : une ligne par virement laissé en attente, même s'il a été inscrit plusieurs fois avant Coffre#36. */
    fun dedupedJournal(journal: List<Decision>): List<Decision> {
        val seen = HashSet<Pair<String, Kind>>()
        return live(journal).filter { d ->
            val key = d.transferId to (if (d.kind == Kind.LEFT_PENDING) Kind.LEFT_PENDING else Kind.CONFIRMED)
            seen.add(key)
        }
    }

    // ---------- Rapprochement ----------

    /** Écart toléré entre net attendu et virement pour une vente seule : arrondis et centimes de frais. */
    const val TOLERANCE_CENTS = 5L
    /** Écart de frais au-delà de la tolérance qu'on propose encore, sans jamais apparier d'office. */
    const val FEES_GAP_PERCENT = 15
    private const val MAX_GROUP = 5
    private const val MAX_GROUP_CANDIDATES = 40
    private const val MAX_GROUP_STEPS = 300_000

    /** Degré de confiance d'un rapprochement. Dans tous les cas, rien n'est marqué reçu sans décision de Mickael. */
    enum class Certainty(val label: String) {
        SURE("Appariement sûr"),
        PROPOSAL("Simple proposition"),
        NONE("Aucune proposition"),
    }

    enum class Issue(val label: String) {
        MATCH("Appariement sûr à valider"),
        SAME_AMOUNT("Plusieurs ventes ou virements du même montant"),
        GROUPED("Virement groupé à confirmer"),
        OUT_OF_WINDOW("Vente hors de la fenêtre de dates"),
        FEES_GAP("Écart de frais"),
        NEGATIVE("Remboursement ou reprise"),
        NO_MATCH("Aucune vente correspondante"),
        CANCELLED_AFTER_MATCH("Vente annulée après appariement"),
        PREVIOUSLY_UNDONE("Appariement déjà annulé"),
        LEFT_PENDING("Laissé en attente"),
    }

    /** Exception à valider : confirmer [proposal], choisir parmi [alternatives] ou une autre vente, ou laisser en attente. */
    data class Review(val transferId: String, val issue: Issue, val proposal: List<Long>, val alternatives: List<List<Long>>,
                      val reasons: List<String>, val certainty: Certainty = Certainty.PROPOSAL)

    /**
     * [links] : appariements en vigueur, tous décidés par Mickael. [reviews] : un seul élément par virement non
     * apparié. [batch] : appariements sûrs validables ensemble, d'un seul geste.
     */
    data class Result(val links: Map<String, List<Long>>, val reviews: List<Review>) {
        val batch: List<Review> get() = batchable(reviews)
    }

    /**
     * Fenêtre où un virement peut sûrement couvrir une vente : de la veille de la vente (décalage de fuseau, virement
     * arrivé avant la notification) jusqu'à 10 jours après la demande de transfert, 15 après la libération, 45 après
     * la vente. Hors de cette fenêtre, une vente reste proposable, jamais sûre.
     */
    fun inWindow(s: FundsSale, day: LocalDate): Boolean {
        if (notBefore(s, day)) return false
        val upper = s.chain.date(Step.TRANSFER_REQUESTED)?.plusDays(10)
            ?: s.chain.date(Step.RELEASED)?.plusDays(15)
            ?: s.soldOn?.plusDays(45)
            ?: return true
        return !day.isAfter(upper)
    }

    /** Un virement ne paie pas une vente faite plus d'un jour après lui. */
    private fun notBefore(s: FundsSale, day: LocalDate) = s.soldOn != null && day.isBefore(s.soldOn.minusDays(1))

    fun reconcile(sales: List<FundsSale>, transfers: List<Transfer>, journal: List<Decision>,
                  tolerance: Long = TOLERANCE_CENTS): Result {
        val live = live(journal)
        val links = links(journal)
        val parked = live.filter { it.kind == Kind.LEFT_PENDING }.map { it.transferId }.toSet()
        val blocked = journal.filter { it.kind == Kind.UNDONE }.map { it.transferId to it.saleIds.toSet() }.toSet()
        val byId = sales.associateBy { it.id }
        val used = links.values.flatten().toSet()
        val reviews = mutableListOf<Review>()
        val all = transfers.distinctBy { it.id }.sortedWith(compareBy({ it.date }, { it.id }))

        links.forEach { (t, ids) ->
            if (ids.any { byId[it]?.active == false }) reviews += Review(t, Issue.CANCELLED_AFTER_MATCH, ids, emptyList(),
                listOf("Une vente appariée a été annulée ou remboursée depuis : vérifier, et annuler l'appariement si besoin."),
                Certainty.NONE)
        }

        fun close(a: Long, b: Long) = kotlin.math.abs(a - b) <= tolerance
        fun pendingOf(t: Transfer) = sales.filter {
            it.active && it.id !in used && !it.chain.received && SalePlatform.of(it.platform) == SalePlatform.of(t.platform) &&
                !notBefore(it, t.date)
        }.sortedWith(compareBy({ it.soldOn }, { it.id }))

        /** Ventes seules à quelques centimes près, sinon combinaisons exactes de 2 à 5 ventes. */
        fun search(cands: List<FundsSale>, amount: Long): Pair<List<List<Long>>, Boolean> {
            val singles = cands.filter { close(it.netCents, amount) }
            if (singles.isNotEmpty()) return singles.map { listOf(it.id) } to false
            return groups(cands, amount)
        }

        for (t in all) {
            if (t.id in links) continue
            val base = "${t.platform}, ${Money.formatEuros(t.amountCents)} le ${t.date}"
            if (t.amountCents <= 0) {
                val refunded = sales.filter { !it.active && SalePlatform.of(it.platform) == SalePlatform.of(t.platform) && close(it.netCents, -t.amountCents) }
                reviews += Review(t.id, Issue.NEGATIVE, refunded.take(1).map { it.id }, refunded.drop(1).map { listOf(it.id) },
                    listOf("Mouvement négatif de ${Money.formatEuros(-t.amountCents)} : jamais apparié d'office.") +
                        (if (refunded.isEmpty()) emptyList() else listOf("Vente annulée ou remboursée du même montant.")),
                    if (refunded.isEmpty()) Certainty.NONE else Certainty.PROPOSAL)
                continue
            }
            val pending = pendingOf(t)
            val window = pending.filter { inWindow(it, t.date) }
            var (options, truncated) = search(window, t.amountCents)
            val inside = options.isNotEmpty()
            // Fenêtre trop étroite : tout l'historique des ventes en attente, en simple proposition.
            if (!inside) search(pending, t.amountCents).let { options = it.first; truncated = it.second }
            val grouped = options.isNotEmpty() && options[0].size > 1
            val limit = if (truncated) listOf("Trop de combinaisons possibles : recherche limitée aux plus anciennes ventes.") else emptyList()
            if (options.isEmpty()) {
                val fees = pending.filter { it.netCents > t.amountCents && it.grossCents > 0 &&
                    (it.netCents - t.amountCents) * 100 <= it.grossCents * FEES_GAP_PERCENT }
                    .sortedBy { it.netCents - t.amountCents }
                reviews += if (fees.isEmpty()) Review(t.id, if (t.id in parked) Issue.LEFT_PENDING else Issue.NO_MATCH, emptyList(), emptyList(),
                    listOf("$base : aucune vente en attente de ce montant, seule ou additionnée à d'autres, dans tout l'historique.") + limit,
                    Certainty.NONE)
                else Review(t.id, if (t.id in parked) Issue.LEFT_PENDING else Issue.FEES_GAP, listOf(fees.first().id), fees.drop(1).map { listOf(it.id) },
                    listOf("$base : net attendu ${Money.formatEuros(fees.first().netCents)}, écart de " +
                        "${Money.formatEuros(fees.first().netCents - t.amountCents)}, sans doute des frais différents de l'estimation."))
                continue
            }
            val rivals = all.filter { o -> o.id != t.id && o.id !in links && o.amountCents > 0 &&
                SalePlatform.of(o.platform) == SalePlatform.of(t.platform) && close(o.amountCents, t.amountCents) &&
                options.flatten().any { inWindow(byId.getValue(it), o.date) } }
            val issue = when {
                t.id in parked -> Issue.LEFT_PENDING
                options.size == 1 && (t.id to options[0].toSet()) in blocked -> Issue.PREVIOUSLY_UNDONE
                !inside -> Issue.OUT_OF_WINDOW
                options.size > 1 || rivals.isNotEmpty() -> if (grouped) Issue.GROUPED else Issue.SAME_AMOUNT
                else -> Issue.MATCH
            }
            val why = buildList {
                add(if (inside) "$base : même plateforme, ${if (grouped) "somme exacte" else "montant à $tolerance centimes près"}, dans la fenêtre de dates."
                    else "$base : rien dans la fenêtre de dates ; ${if (grouped) "somme exacte de ventes" else "vente du même montant"} trouvée plus loin dans l'historique.")
                if (grouped) add("Le virement couvre sans doute plusieurs ventes (${options[0].size}).")
                if (options.size > 1) add("${options.size} possibilités ; proposition : la plus ancienne.")
                if (rivals.isNotEmpty()) add("${rivals.size} autre(s) virement(s) du même montant pourrai(en)t couvrir la même vente.")
                if (issue == Issue.PREVIOUSLY_UNDONE) add("Cet appariement a déjà été annulé : pas de reprise automatique.")
                addAll(limit)
            }
            reviews += Review(t.id, issue, options[0], options.drop(1), why,
                if (issue == Issue.MATCH) Certainty.SURE else Certainty.PROPOSAL)
        }
        return Result(links, reviews)
    }

    /**
     * Appariements sûrs validables en lot : un seul choix possible, et aucune de leurs ventes n'est proposée pour un
     * autre virement. Les autres exceptions se tranchent une par une.
     */
    fun batchable(reviews: List<Review>): List<Review> {
        val count = HashMap<Long, Int>()
        reviews.forEach { r -> (r.proposal + r.alternatives.flatten()).distinct().forEach { count.merge(it, 1, Int::plus) } }
        return reviews.filter { r -> r.certainty == Certainty.SURE && r.alternatives.isEmpty() && r.proposal.all { count[it] == 1 } }
    }

    /** Issue d'une validation : journal mis à jour, ou inchangé avec la raison. */
    data class Applied(val journal: List<Decision>, val count: Int, val error: String? = null)

    /**
     * Valide des appariements choisis par Mickael (un seul, ou le lot des appariements sûrs). La sauvegarde passe
     * avant tout : si [backup] échoue, rien n'est appliqué. Un virement déjà apparié n'est pas réapparié.
     */
    fun apply(journal: List<Decision>, choices: List<Pair<String, List<Long>>>, kind: Kind, at: Long, backup: () -> Boolean): Applied {
        require(kind == Kind.CONFIRMED || kind == Kind.MANUAL) { "Seuls une confirmation ou un choix manuel apparient." }
        if (choices.isEmpty()) return Applied(journal, 0)
        if (!runCatching(backup).getOrDefault(false)) return Applied(journal, 0, "Sauvegarde impossible : rien n'est appliqué.")
        var j = journal
        choices.forEach { (t, ids) -> if (ids.isNotEmpty()) j = record(j, kind, t, ids, at) }
        return Applied(j, j.size - journal.size)
    }

    /** Validation en lot des appariements sûrs, d'un seul geste. */
    fun confirmBatch(journal: List<Decision>, result: Result, at: Long, backup: () -> Boolean): Applied =
        apply(journal, result.batch.map { it.transferId to it.proposal }, Kind.CONFIRMED, at, backup)

    /** Ensembles de 2 à 5 ventes dont la somme vaut exactement le montant, plus anciennes d'abord ; au plus 10. */
    private fun groups(all: List<FundsSale>, amount: Long): Pair<List<List<Long>>, Boolean> {
        val cands = all.filter { it.netCents in 1 until amount }
        val found = mutableListOf<List<Long>>()
        var steps = 0
        var cut = cands.size > MAX_GROUP_CANDIDATES
        val pool = cands.take(MAX_GROUP_CANDIDATES)
        fun walk(from: Int, picked: List<FundsSale>, sum: Long) {
            if (found.size >= 10) return
            if (++steps > MAX_GROUP_STEPS) { cut = true; return }
            if (picked.size >= 2 && sum == amount) { found += picked.map { it.id }; return }
            if (picked.size == MAX_GROUP) return
            for (i in from until pool.size) {
                val s = pool[i]
                if (sum + s.netCents > amount) continue
                walk(i + 1, picked + s, sum + s.netCents)
                if (steps > MAX_GROUP_STEPS) return
            }
        }
        walk(0, emptyList(), 0)
        return found to cut
    }

    /**
     * Applique la preuve bancaire : les ventes appariées passent « Virement reçu » (source MoneyPilot, date du
     * virement) ; une vente dont l'appariement a été annulé perd son « Virement reçu » MoneyPilot. Les corrections
     * manuelles restent.
     */
    fun withBankProof(sales: List<FundsSale>, transfers: List<Transfer>, links: Map<String, List<Long>>): List<FundsSale> {
        val dateOf = transfers.associate { it.id to it.date }
        val proof = links.flatMap { (t, ids) -> ids.map { it to dateOf[t] } }.toMap()
        return sales.map { s ->
            val old = s.chain.dates[Step.RECEIVED]
            when {
                old?.source == Source.MANUAL -> s
                s.id in proof -> s.copy(chain = s.chain.without(Step.RECEIVED).with(Step.RECEIVED, proof[s.id], Source.MONEYPILOT))
                old?.source == Source.MONEYPILOT -> s.copy(chain = s.chain.without(Step.RECEIVED))
                else -> s
            }
        }
    }

    // ---------- Totaux et statut principal ----------

    data class Bucket(val cents: Long = 0, val saleIds: List<Long> = emptyList()) {
        operator fun plus(s: FundsSale) = Bucket(cents + s.netCents, saleIds + s.id)
        operator fun plus(o: Bucket) = Bucket(cents + o.cents, saleIds + o.saleIds)
    }

    /** Totaux d'une plateforme ([platform] null : toutes). Chaque total garde les ventes qui le composent. */
    data class Totals(val platform: String?, val receivedThisMonth: Bucket, val releasedNotReceived: Bucket,
                      val transferRequested: Bucket, val beforeRelease: Bucket) {
        val totalPending: Bucket get() = beforeRelease + releasedNotReceived + transferRequested
    }

    fun totals(sales: List<FundsSale>, month: YearMonth): List<Totals> {
        fun of(platform: String?, list: List<FundsSale>): Totals {
            var rec = Bucket(); var rel = Bucket(); var req = Bucket(); var before = Bucket()
            list.filter { it.active }.forEach { s ->
                when {
                    s.chain.received -> if (s.chain.date(Step.RECEIVED)?.let { YearMonth.from(it) } == month) rec += s
                    s.chain.step == Step.TRANSFER_REQUESTED -> req += s
                    s.chain.step == Step.RELEASED -> rel += s
                    else -> before += s
                }
            }
            return Totals(platform, rec, rel, req, before)
        }
        val byPlatform = sales.groupBy { SalePlatform.of(it.platform).label }.toSortedMap().map { (p, l) -> of(p, l) }
        return byPlatform + of(null, sales)
    }

    enum class MainStatus(val label: String) {
        TO_SHIP("À expédier"), ON_THE_WAY("En route"), FUNDS_PENDING("Fonds en attente"), RECEIVED("Reçue"),
        REVIEW("À valider"), CANCELLED("Annulée"),
    }

    fun mainStatus(s: FundsSale, inReview: Boolean): MainStatus = when {
        !s.active -> MainStatus.CANCELLED
        inReview -> MainStatus.REVIEW
        s.chain.received -> MainStatus.RECEIVED
        s.chain.step >= Step.DELIVERED -> MainStatus.FUNDS_PENDING
        s.chain.step == Step.SHIPPED -> MainStatus.ON_THE_WAY
        else -> MainStatus.TO_SHIP
    }

    /** Vente enregistrée vue par le suivi. Dates d'avant la 1.72 : expédition lue en notification, le reste saisi à la main. */
    fun fromSale(sale: Sale, zone: ZoneId = ZoneId.systemDefault()): FundsSale {
        fun day(ms: Long?) = ms?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
        var c = Chain()
        val shipped = sale.shippingStatus != ShippingStatus.TO_SHIP
        if (shipped || sale.shippedAt != null) c = c.with(Step.SHIPPED, day(sale.shippedAt), Source.NOTIFICATION)
        if (sale.shippingStatus == ShippingStatus.DELIVERED || sale.deliveredAt != null) c = c.with(Step.DELIVERED, day(sale.deliveredAt), Source.MANUAL)
        sale.fundsReleasedAt?.let { c = c.with(Step.RELEASED, day(it), Source.MANUAL) }
        sale.payoutReceivedAt?.let { c = c.with(Step.RECEIVED, day(it), Source.MANUAL) }
        return FundsSale(sale.id, sale.platform, Payouts.netExpectedCents(sale), sale.salePriceCents,
            day(sale.soldAt).takeIf { sale.dateKnown }, c, active = sale.counted && sale.refundedAt == null)
    }
}

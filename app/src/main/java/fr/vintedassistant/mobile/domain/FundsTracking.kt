package fr.vintedassistant.mobile.domain

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/**
 * Suivi des fonds des ventes et rapprochement avec les virements bancaires lus chez MoneyPilot (Coffre#33, partie 1).
 *
 * Moteur pur, sans base ni écran : chaîne d'états datée de chaque vente, appariement des virements, exceptions à
 * valider, journal des décisions annulable et totaux. Principes :
 * - « Virement reçu » n'est posé que sur preuve bancaire (MoneyPilot) ou correction manuelle, jamais sur une notification ;
 * - lot (plusieurs ventes) ou doublon (même montant) récent : file manuelle, avec une proposition ;
 * - appariement automatique seulement sans ambiguïté (même plateforme, montant à quelques centimes près, fenêtre de
 *   dates, aucun autre candidat ni autre virement concurrent) ; sinon une exception avec proposition et raisons ;
 * - le journal ne fait qu'ajouter : annuler, c'est ajouter une décision qui en annule une autre. Prix, coût, bénéfice
 *   et historique de vente ne sont jamais touchés.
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
        /** Date « reçu » saisie à la main, mise de côté quand la date du virement l'a remplacée (1.76.1). */
        val manualReceived: LocalDate? = null,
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

    /** HISTORY : ancien virement validé en lot par Mickael, reçu avant le suivi, sans vente rattachée. */
    /** CHRONO : même montant, attribué dans l'ordre chronologique ; NOT_SALE : virement de moins de 1 € (vérification bancaire). */
    enum class Kind { AUTO, CONFIRMED, MANUAL, LEFT_PENDING, UNDONE, HISTORY, CHRONO, NOT_SALE, BALANCE }

    data class Decision(val seq: Long, val kind: Kind, val transferId: String, val saleIds: List<Long> = emptyList(), val at: Long, val undoes: Long? = null)

    fun record(journal: List<Decision>, kind: Kind, transferId: String, saleIds: List<Long>, at: Long): List<Decision> =
        journal + Decision((journal.maxOfOrNull { it.seq } ?: 0) + 1, kind, transferId, saleIds, at)

    fun undo(journal: List<Decision>, seq: Long, at: Long): List<Decision> {
        val target = journal.firstOrNull { it.seq == seq && it.kind != Kind.UNDONE } ?: return journal
        return journal + Decision((journal.maxOf { it.seq }) + 1, Kind.UNDONE, target.transferId, target.saleIds, at, undoes = seq)
    }

    /** Décisions à montrer : la dernière remise en attente seulement, et la dernière répartition du solde eBay. */
    fun shown(journal: List<Decision>): List<Decision> {
        val list = live(journal)
        val lastPark = list.filter { it.kind == Kind.LEFT_PENDING }.associate { it.transferId to it.seq }
        val balanced = list.filter { it.kind == Kind.BALANCE }.map { it.transferId }.toSet()
        val last = list.filter { it.kind != Kind.LEFT_PENDING }.associate { it.transferId to it.seq }
        return list.filter {
            if (it.kind == Kind.LEFT_PENDING) lastPark[it.transferId] == it.seq
            else it.transferId !in balanced || last[it.transferId] == it.seq
        }
    }

    fun isParked(journal: List<Decision>, transferId: String): Boolean = live(journal).any { it.kind == Kind.LEFT_PENDING && it.transferId == transferId }

    private fun live(journal: List<Decision>): List<Decision> {
        val undone = journal.mapNotNull { it.undoes }.toSet()
        return journal.filter { it.kind != Kind.UNDONE && it.seq !in undone }
    }

    /** Appariements en vigueur : virement → ventes. */
    fun links(journal: List<Decision>): Map<String, List<Long>> =
        live(journal).filter { it.kind != Kind.LEFT_PENDING }.associate { it.transferId to it.saleIds }

    // ---------- Rapprochement ----------

    /** Écart toléré entre net attendu et virement : arrondis et centimes de frais. */
    const val TOLERANCE_CENTS = 5L
    /** Écart de frais au-delà de la tolérance qu'on propose encore, sans jamais apparier d'office. */
    const val FEES_GAP_PERCENT = 15
    private const val MAX_GROUP = 5
    private const val MAX_GROUP_CANDIDATES = 16

    enum class Issue(val label: String) {
        SAME_AMOUNT("Plusieurs ventes ou virements du même montant"),
        GROUPED("Virement groupé à confirmer"),
        FEES_GAP("Écart de frais"),
        NEGATIVE("Remboursement ou reprise"),
        NO_MATCH("Aucune vente correspondante"),
        CANCELLED_AFTER_MATCH("Vente annulée après appariement"),
        PREVIOUSLY_UNDONE("Appariement déjà annulé"),
        LEFT_PENDING("Laissé en attente"),
        HISTORY("Ancien virement, avant le suivi"),
    }

    /** Exception à valider : confirmer [proposal], choisir parmi [alternatives] ou une autre vente, ou laisser en attente. */
    data class Review(val transferId: String, val issue: Issue, val proposal: List<Long>, val alternatives: List<List<Long>>, val reasons: List<String>)

    data class Result(val newDecisions: List<Decision>, val links: Map<String, List<Long>>, val reviews: List<Review>)

    /**
     * Fenêtre où un virement peut couvrir une vente : de la veille de la vente (décalage de fuseau, virement arrivé
     * avant la notification) jusqu'à 10 jours après la demande de transfert, 15 après la libération, 45 après la vente.
     */
    fun inWindow(s: FundsSale, day: LocalDate): Boolean {
        if (s.soldOn != null && day.isBefore(s.soldOn.minusDays(1))) return false
        val upper = s.chain.date(Step.TRANSFER_REQUESTED)?.plusDays(10)
            ?: s.chain.date(Step.RELEASED)?.plusDays(15)
            ?: s.soldOn?.plusDays(45)
            ?: return true
        return !day.isAfter(upper)
    }

    /** Fenêtre large pour les ventes déjà marquées reçues à la main : virement au plus tard 60 jours après la vente. */
    const val MARKED_WINDOW_DAYS = 60L
    /** Au-delà, un regroupement n'est jamais apparié d'office (coïncidence possible avec de petits montants). */
    const val MAX_AUTO_GROUP = 3
    /** Virement plus petit : hors vente (dépôt de vérification du compte bancaire). */
    const val NOT_SALE_BELOW_CENTS = 100L

    /**
     * [historyBefore] : virements plus anciens = historique. Ce qui n'y trouve pas de vente sûre devient une
     * exception HISTORY, présentée en un seul lot à valider, jamais une par une.
     */
    fun reconcile(sales: List<FundsSale>, transfers: List<Transfer>, journal: List<Decision>, at: Long,
                  tolerance: Long = TOLERANCE_CENTS, historyBefore: LocalDate? = null): Result {
        val live = live(journal)
        val links = links(journal).toMutableMap()
        val parked = live.filter { it.kind == Kind.LEFT_PENDING }.map { it.transferId }.toSet()
        val blocked = journal.filter { it.kind == Kind.UNDONE }.map { it.transferId to it.saleIds.toSet() }.toSet()
        val byId = sales.associateBy { it.id }
        val reviews = mutableListOf<Review>()
        val decisions = mutableListOf<Decision>()
        var seq = journal.maxOfOrNull { it.seq } ?: 0
        val all = transfers.distinctBy { it.id }.sortedWith(compareBy({ it.date }, { it.id }))

        // eBay ne paie pas vente par vente : ses virements sont des retraits du solde, répartis sur les ventes.
        val undone = journal.mapNotNull { it.undoes }.toSet()
        val kept = live.filter { it.kind == Kind.MANUAL || it.kind == Kind.HISTORY }.map { it.transferId }.toSet() +
            journal.filter { it.kind == Kind.BALANCE && it.seq in undone }.map { it.transferId }
        val withdrawals = all.filter { isBalancePlatform(it.platform) && it.amountCents >= NOT_SALE_BELOW_CENTS && it.id !in kept }
        val handled = withdrawals.map { it.id }.toSet()
        val taken = kept.flatMap { links[it].orEmpty() }.toSet()
        allocateBalance(sales.filter { it.id !in taken }, withdrawals, tolerance).forEach { share ->
            val t = share.transfer
            if (links[t.id]?.toSet() != share.settled.toSet()) {
                decisions += Decision(++seq, Kind.BALANCE, t.id, share.settled, at)
                links[t.id] = share.settled
            }
            if (share.surplusCents > tolerance && t.id !in parked) {
                val old = historyBefore != null && t.date.isBefore(historyBefore)
                reviews += Review(t.id, if (old) Issue.HISTORY else Issue.NO_MATCH, emptyList(), emptyList(), listOf(
                    "${Money.formatEuros(share.surplusCents)} de ce retrait ${t.platform} ne correspondent à aucune vente notée dans Étal."))
            }
        }
        val used = links.values.flatten().toMutableSet()

        links.forEach { (t, ids) ->
            if (ids.any { byId[it]?.active == false }) reviews += Review(t, Issue.CANCELLED_AFTER_MATCH, ids, emptyList(),
                listOf("Une vente appariée a été annulée ou remboursée depuis : vérifier, et annuler l'appariement si besoin."))
        }

        fun close(a: Long, b: Long) = kotlin.math.abs(a - b) <= tolerance
        fun candidates(t: Transfer) = sales.filter {
            it.active && it.id !in used && !it.chain.received && SalePlatform.of(it.platform) == SalePlatform.of(t.platform) && inWindow(it, t.date)
        }.sortedWith(compareBy({ it.chain.date(Step.DELIVERED) ?: it.soldOn }, { it.soldOn }, { it.id }))

        // Ventes déjà marquées reçues à la main (souvent à la date du marquage, pas du virement) : appariables par
        // plateforme, net et ordre chronologique, la plus ancienne d'abord, la date saisie restant celle de la vente.
        fun marked(t: Transfer) = sales.filter { s ->
            s.active && s.id !in used && SalePlatform.of(s.platform) == SalePlatform.of(t.platform) &&
                s.chain.dates[Step.RECEIVED]?.source == Source.MANUAL && s.soldOn != null &&
                !s.soldOn.isAfter(t.date.plusDays(1)) && !t.date.isAfter(s.soldOn.plusDays(MARKED_WINDOW_DAYS))
        }.sortedWith(compareBy({ it.soldOn }, { it.id }))

        for (t in all) {
            if (t.id in links || t.id in handled) continue
            val historic = historyBefore != null && t.date.isBefore(historyBefore) && t.id !in parked
            fun link(ids: List<Long>, kind: Kind = Kind.AUTO) {
                decisions += Decision(++seq, kind, t.id, ids, at)
                links[t.id] = ids
                used += ids
            }
            if (t.amountCents in 1 until NOT_SALE_BELOW_CENTS && t.id !in parked) { link(emptyList(), Kind.NOT_SALE); continue }
            if (historic && t.amountCents <= 0) {
                reviews += Review(t.id, Issue.HISTORY, emptyList(), emptyList(), listOf("Mouvement négatif ancien."))
                continue
            }
            if (t.amountCents <= 0) {
                val refunded = sales.filter { !it.active && SalePlatform.of(it.platform) == SalePlatform.of(t.platform) && close(it.netCents, -t.amountCents) }
                reviews += Review(t.id, Issue.NEGATIVE, refunded.take(1).map { it.id }, refunded.drop(1).map { listOf(it.id) },
                    listOf("Mouvement négatif de ${Money.formatEuros(-t.amountCents)} : jamais apparié d'office.") +
                        (if (refunded.isEmpty()) emptyList() else listOf("Vente annulée ou remboursée du même montant.")))
                continue
            }
            val cands = candidates(t)
            val singles = cands.filter { close(it.netCents, t.amountCents) }
            val groups = if (singles.isEmpty()) groups(cands.take(MAX_GROUP_CANDIDATES), t.amountCents, tolerance) else emptyList()
            val options = if (singles.isNotEmpty()) singles.map { listOf(it.id) } else groups
            val base = "${t.platform}, ${Money.formatEuros(t.amountCents)} le ${t.date}"
            if (options.isEmpty()) {
                // Vente déjà marquée reçue à la main : plateforme, net et ordre chronologique concordent.
                val m = marked(t)
                val mSingles = m.filter { close(it.netCents, t.amountCents) }
                if (mSingles.isNotEmpty() && t.id !in parked && (historic || mSingles.size == 1)) { link(listOf(mSingles.first().id)); continue }
                if (historic) {
                    // Historique : un seul regroupement possible parmi les ventes en attente ou marquées → apparié.
                    val pool = (sales.filter { it.active && it.id !in used && !it.chain.received && it.soldOn != null &&
                        SalePlatform.of(it.platform) == SalePlatform.of(t.platform) && !it.soldOn.isAfter(t.date.plusDays(1)) &&
                        !t.date.isAfter(it.soldOn.plusDays(MARKED_WINDOW_DAYS)) } + m).distinctBy { it.id }
                        .sortedWith(compareBy({ it.soldOn }, { it.id }))
                    val g = groups(pool.take(MAX_GROUP_CANDIDATES), t.amountCents, tolerance)
                    if (g.size == 1 && g.single().size <= MAX_AUTO_GROUP) { link(g.single()); continue }
                    reviews += Review(t.id, Issue.HISTORY, emptyList(), emptyList(),
                        listOf("$base : ancien virement sans vente sûre, sans doute reçu avant le suivi des fonds."))
                    continue
                }
                // Doublon ou lot parmi les ventes en attente et celles marquées reçues à la main : file manuelle.
                val manual = mSingles.map { listOf(it.id) }.ifEmpty {
                    groups((cands + m).distinctBy { it.id }.sortedWith(compareBy({ it.soldOn }, { it.id })).take(MAX_GROUP_CANDIDATES), t.amountCents, tolerance)
                        .filter { it.size <= MAX_AUTO_GROUP }
                }
                if (manual.isNotEmpty()) {
                    reviews += Review(t.id, if (t.id in parked) Issue.LEFT_PENDING else if (mSingles.isNotEmpty()) Issue.SAME_AMOUNT else Issue.GROUPED,
                        manual.first(), manual.drop(1),
                        listOf("$base : ${manual.size} possibilité(s), avec des ventes déjà marquées reçues à la main. Rien n'est rattaché sans toi."))
                    continue
                }
                if (t.id in parked) {
                    reviews += Review(t.id, Issue.LEFT_PENDING, emptyList(), emptyList(), listOf("$base : aucune vente ni combinaison de ce montant."))
                    continue
                }
                val fees = cands.filter { it.netCents > t.amountCents && it.grossCents > 0 &&
                    (it.netCents - t.amountCents) * 100 <= it.grossCents * FEES_GAP_PERCENT }
                    .sortedBy { it.netCents - t.amountCents }
                reviews += if (fees.isEmpty()) Review(t.id, Issue.NO_MATCH, emptyList(), emptyList(),
                    listOf("$base : aucune vente en attente de ce montant dans la fenêtre de dates."))
                else Review(t.id, Issue.FEES_GAP, listOf(fees.first().id), fees.drop(1).map { listOf(it.id) },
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
                options.size > 1 || rivals.isNotEmpty() -> if (singles.isEmpty()) Issue.GROUPED else Issue.SAME_AMOUNT
                // Lot : jamais apparié d'office, même avec une seule combinaison (coïncidence possible sur de petits montants).
                options[0].size > 1 && (!historic || options[0].size > MAX_AUTO_GROUP) -> Issue.GROUPED
                else -> null
            }
            if (issue == null) {
                link(options[0])
            } else if (singles.isNotEmpty() && issue == Issue.SAME_AMOUNT && historic) {
                // Ancien virement, même montant : ventes interchangeables, attribuées dans l'ordre chronologique.
                // Récent : file manuelle, la plus ancienne vente proposée.
                link(options[0], Kind.CHRONO)
            } else if (historic) {
                reviews += Review(t.id, Issue.HISTORY, options[0], options.drop(1),
                    listOf("$base : ancien virement, plusieurs regroupements possibles ; validé en lot sans vente rattachée."))
            } else {
                val why = buildList {
                    add("$base : même plateforme, montant à ${tolerance} centimes près, dans la fenêtre de dates.")
                    if (options.size > 1) add("${options.size} possibilités ; proposition : la plus ancienne.")
                    if (rivals.isNotEmpty()) add("${rivals.size} autre(s) virement(s) du même montant pourrai(en)t couvrir la même vente.")
                    if (issue == Issue.PREVIOUSLY_UNDONE) add("Cet appariement a déjà été annulé : pas de reprise automatique.")
                    if (issue == Issue.GROUPED) add("Le virement couvre sans doute plusieurs ventes.")
                }
                reviews += Review(t.id, issue, options[0], options.drop(1), why)
            }
        }
        return Result(decisions, links, reviews)
    }

    /** Plateformes dont les virements sont des retraits d'un solde, et non le paiement d'une vente. */
    fun isBalancePlatform(platform: String): Boolean = SalePlatform.of(platform) == SalePlatform.EBAY

    data class Share(val transfer: Transfer, val settled: List<Long>, val surplusCents: Long)

    /**
     * Répartit les retraits sur les ventes, la plus ancienne d'abord. Un retrait ne paie que des ventes déjà conclues
     * (de 60 jours au plus) ; une vente est soldée par le retrait qui complète son net. Ce qui reste d'un retrait
     * n'est jamais reporté sur une vente future. Une vente marquée reçue avant le premier retrait lu n'entre pas.
     */
    fun allocateBalance(sales: List<FundsSale>, withdrawals: List<Transfer>, tolerance: Long = TOLERANCE_CENTS): List<Share> {
        val ordered = withdrawals.sortedWith(compareBy({ it.date }, { it.id }))
        val first = ordered.firstOrNull()?.date ?: return emptyList()
        val pool = sales.filter { s ->
            val received = s.chain.dates[Step.RECEIVED]
            s.active && s.soldOn != null && s.netCents > 0 && isBalancePlatform(s.platform) &&
                !(received?.source == Source.MANUAL && received.date != null && received.date.isBefore(first))
        }.sortedWith(compareBy({ it.soldOn }, { it.id }))
        val due = pool.associate { it.id to it.netCents }.toMutableMap()
        return ordered.map { t ->
            var credit = t.amountCents
            val settled = mutableListOf<Long>()
            for (s in pool) {
                if (credit <= 0) break
                val sold = s.soldOn ?: continue
                val left = due.getValue(s.id)
                if (left <= 0 || sold.isAfter(t.date.plusDays(1)) || t.date.isAfter(sold.plusDays(MARKED_WINDOW_DAYS))) continue
                val part = minOf(left, credit)
                credit -= part
                if (left - part <= tolerance) { due[s.id] = 0; settled += s.id } else due[s.id] = left - part
            }
            Share(t, settled, credit)
        }
    }

    /** Ensembles de 2 à 5 ventes dont la somme vaut le montant, plus anciennes d'abord ; au plus 10. */
    private fun groups(cands: List<FundsSale>, amount: Long, tolerance: Long): List<List<Long>> {
        val found = mutableListOf<List<Long>>()
        fun walk(from: Int, picked: List<FundsSale>, sum: Long) {
            if (found.size >= 10) return
            if (picked.size >= 2 && kotlin.math.abs(sum - amount) <= tolerance) { found += picked.map { it.id }; return }
            if (picked.size == MAX_GROUP) return
            for (i in from until cands.size) {
                val s = cands[i]
                if (s.netCents <= 0 || sum + s.netCents > amount + tolerance) continue
                walk(i + 1, picked + s, sum + s.netCents)
            }
        }
        walk(0, emptyList(), 0)
        return found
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
            val bank = proof[s.id]
            when {
                // Saisie manuelle postérieure au virement : c'est la date du marquage, pas de l'arrivée de l'argent.
                // La date du virement la remplace ; la saisie est gardée de côté pour le cas où l'appariement est annulé.
                old?.source == Source.MANUAL && bank != null && old.date != null && old.date.isAfter(bank) ->
                    s.copy(chain = s.chain.without(Step.RECEIVED).with(Step.RECEIVED, bank, Source.MONEYPILOT), manualReceived = old.date)
                old?.source == Source.MANUAL -> s
                s.id in proof -> s.copy(chain = s.chain.without(Step.RECEIVED).with(Step.RECEIVED, bank, Source.MONEYPILOT))
                old?.source == Source.MONEYPILOT && s.manualReceived != null ->
                    s.copy(chain = s.chain.without(Step.RECEIVED).with(Step.RECEIVED, s.manualReceived, Source.MANUAL), manualReceived = null)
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

    /** Parmi les ventes [ids], celles conclues avant [month] ou sans date connue : leur argent n'est pas du chiffre du mois. */
    fun soldBefore(sales: List<FundsSale>, ids: List<Long>, month: YearMonth): Int =
        ids.toSet().let { set -> sales.count { it.id in set && (it.soldOn == null || YearMonth.from(it.soldOn) < month) } }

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

    // ---------- Sources des dates (v21) ----------

    /** « RELEASED=NOTIFICATION;RECEIVED=MONEYPILOT » : stocké avec la vente, lisible et sans dépendance. */
    fun encodeSources(sources: Map<Step, Source>, manualReceived: LocalDate? = null): String =
        (Step.entries.mapNotNull { st -> sources[st]?.let { "${st.name}=${it.name}" } } +
            listOfNotNull(manualReceived?.let { "$MANUAL_KEY=$it" })).joinToString(";")

    private const val MANUAL_KEY = "RECEIVED_MANUAL"

    /** Date manuelle mise de côté (clé ignorée par [decodeSources]). */
    fun decodeManualReceived(text: String): LocalDate? = text.split(';').firstOrNull { it.startsWith("$MANUAL_KEY=") }
        ?.substringAfter('=')?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    fun decodeSources(text: String): Map<Step, Source> = text.split(';').mapNotNull { part ->
        val (k, v) = part.split('=').takeIf { it.size == 2 } ?: return@mapNotNull null
        val st = Step.entries.firstOrNull { it.name == k } ?: return@mapNotNull null
        val so = Source.entries.firstOrNull { it.name == v } ?: return@mapNotNull null
        st to so
    }.toMap()

    /**
     * Vente enregistrée vue par le suivi. Source connue (v21) : celle enregistrée ; sinon, comme avant la 1.75 :
     * expédition lue en notification, le reste saisi à la main.
     */
    fun fromSale(sale: Sale, zone: ZoneId = ZoneId.systemDefault()): FundsSale {
        fun day(ms: Long?) = ms?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
        val known = decodeSources(sale.fundsSources)
        fun src(st: Step, default: Source) = known[st] ?: default
        var c = Chain()
        val shipped = sale.shippingStatus != ShippingStatus.TO_SHIP
        if (shipped || sale.shippedAt != null) c = c.with(Step.SHIPPED, day(sale.shippedAt), src(Step.SHIPPED, Source.NOTIFICATION))
        if (sale.shippingStatus == ShippingStatus.DELIVERED || sale.deliveredAt != null) c = c.with(Step.DELIVERED, day(sale.deliveredAt), src(Step.DELIVERED, Source.MANUAL))
        sale.fundsReleasedAt?.let { c = c.with(Step.RELEASED, day(it), src(Step.RELEASED, Source.MANUAL)) }
        sale.transferRequestedAt?.let { c = c.with(Step.TRANSFER_REQUESTED, day(it), src(Step.TRANSFER_REQUESTED, Source.MANUAL)) }
        // Passé par with() une notification serait ignorée : « Virement reçu » ne vient que de la banque ou de Mickaël.
        sale.payoutReceivedAt?.let { c = c.with(Step.RECEIVED, day(it), src(Step.RECEIVED, Source.MANUAL)) }
        return FundsSale(sale.id, sale.platform, Payouts.netExpectedCents(sale), sale.salePriceCents,
            day(sale.soldAt).takeIf { sale.dateKnown }, c, active = sale.counted && sale.refundedAt == null,
            manualReceived = decodeManualReceived(sale.fundsSources))
    }

    // ---------- Notifications des plateformes ----------

    /**
     * Étape annoncée par une notification de plateforme, ou null. Les textes exacts des plateformes ne sont pas
     * documentés : mots-clés larges, à confirmer sur de vraies notifications. Jamais « Virement reçu ».
     */
    fun stepFromNotice(title: String, text: String): Step? {
        val t = "$title $text".lowercase()
        val transfer = Regex("virement (est )?(en cours|demandé|effectué|envoyé|initié)|transf[eé]r[eé]?\\w* (vers|sur) ton compte|vers ton compte bancaire|versement (a été )?(envoyé|initié|effectué|en cours)|payout (has been )?(sent|initiated)")
        val released = Regex("porte-monnaie|fonds (sont |ont été )?(disponibles|libérés|débloqués)|argent (est )?disponible|paiement (a été )?(libéré|débloqué)|funds (are )?(now )?available")
        return when {
            transfer.containsMatchIn(t) -> Step.TRANSFER_REQUESTED
            released.containsMatchIn(t) -> Step.RELEASED
            else -> null
        }
    }

    /**
     * Ventes concernées par une notification de fonds, sans deviner :
     * - pièce reconnue dans le texte : sa vente en attente sur la plateforme ;
     * - sinon, montant lu : la seule vente (fonds libérés) ou l'ensemble des ventes libérées (transfert du porte-monnaie)
     *   dont le net attendu correspond, à quelques centimes près ;
     * - sinon : aucune (la notification reste dans le journal des notifications).
     */
    fun noticeTargets(step: Step, platform: String, amountCents: Long?, articleSaleId: Long?, sales: List<FundsSale>,
                      tolerance: Long = TOLERANCE_CENTS): List<Long> {
        val open = sales.filter { it.active && !it.chain.received && SalePlatform.of(it.platform) == SalePlatform.of(platform) }
        if (articleSaleId != null) return open.filter { it.id == articleSaleId && it.chain.step < step }.map { it.id }
        if (amountCents == null || amountCents <= 0) return emptyList()
        fun close(a: Long) = kotlin.math.abs(a - amountCents) <= tolerance
        return when (step) {
            Step.RELEASED -> open.filter { it.chain.step < Step.RELEASED && close(it.netCents) }.takeIf { it.size == 1 }?.map { it.id }.orEmpty()
            Step.TRANSFER_REQUESTED -> {
                val released = open.filter { it.chain.step == Step.RELEASED }
                when {
                    released.isNotEmpty() && close(released.sumOf { it.netCents }) -> released.map { it.id }
                    else -> released.filter { close(it.netCents) }.takeIf { it.size == 1 }?.map { it.id }.orEmpty()
                }
            }
            else -> emptyList()
        }
    }
}

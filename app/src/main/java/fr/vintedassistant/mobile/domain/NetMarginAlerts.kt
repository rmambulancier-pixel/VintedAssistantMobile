package fr.vintedassistant.mobile.domain

/**
 * Alertes de bénéfice net (Coffre#25) : quelles ventes et quelles fiches surveiller, et quelles notifications envoyer.
 * Calcul pur : la notification Android et la mémoire anti-doublon (préférences) s'appuient dessus.
 *
 * Un passage compare le niveau de chaque vente et de chaque fiche en vente au dernier niveau notifié. Il a lieu à
 * chaque changement des ventes, des fiches ou des réglages : création ou modification d'un prix, d'une offre acceptée,
 * d'une vente, et recalcul (ACRE, impôt). Une première alerte n'est jamais supprimée ; au-delà de
 * [GROUP_ABOVE] alertes dans un même passage (premier lancement, changement de réglage), elles sont réunies en une seule
 * notification qui les cite, pour ne pas inonder le téléphone.
 */
object NetMarginAlerts {
    const val GROUP_ABOVE = 3

    /** Vente ou fiche surveillée. [articleId] : fiche à ouvrir au tap, null pour une vente sans fiche. */
    data class Subject(val key: String, val label: String, val breakdown: NetMargin.Breakdown, val articleId: Long?, val isSale: Boolean, val estimated: Boolean = !isSale)

    data class Planned(val subject: Subject, val alert: NetMargin.Alert)

    data class Plan(
        /** Alertes à envoyer une par une. */
        val single: List<Planned>,
        /** Alertes réunies en une notification, vide si [single] suffit. */
        val grouped: List<Planned>,
        /** Mémoire à enregistrer : clé vers niveau notifié (orange ou rouge). */
        val memory: Map<String, NetMargin.Level>,
    ) {
        val all: List<Planned> get() = single + grouped
    }

    fun saleKey(id: Long) = "vente:$id"
    fun articleKey(id: Long) = "fiche:$id"

    /**
     * Estimation d'une fiche à son prix affiché : coût d'achat, sans frais vendeur (Vinted, eBay particulier et
     * Leboncoin n'en prennent pas au vendeur), avec l'emballage prévu. Toujours présentée comme une estimation.
     */
    fun ofArticle(a: Article, params: NetMargin.Params, costCents: Long = a.costCents, packagingCents: Long = 0): NetMargin.Breakdown =
        NetMargin.compute(a.priceCents, costCents, 0, packagingCents, params = params)

    /** Ventes comptées et fiches en stock avec un prix : ce qu'on surveille. */
    /** [weighted] : coût moyen pondéré du stock restant par fiche (1.77.0), à la place du coût de son lot. */
    fun subjects(sales: List<Sale>, articles: List<Article>, params: NetMargin.Params, weighted: Map<Long, Long> = emptyMap(), packagingCents: Long = 0): List<Subject> {
        val paidFrom = MarginFacts.paidPackagingFrom(sales)
        return sales.filter { it.counted && it.salePriceCents > 0 }.map {
            Subject(saleKey(it.id), it.title, NetMargin.ofSale(it, params), it.articleId, isSale = true, estimated = MarginFacts.ofSale(it, paidFrom).isNotEmpty())
        } + articles.filter { it.status.inStock && it.priceCents > 0 }.map {
            Subject(articleKey(it.id), it.title, ofArticle(it, params, weighted[it.id] ?: it.costCents, packagingCents), it.id, isSale = false)
        }
    }

    /**
     * Compare [subjects] à [memory] (dernier niveau notifié par clé). Les clés disparues (fiche vendue ou retirée,
     * vente annulée) sont oubliées. Les rouges passent avant les orange.
     */
    fun plan(subjects: List<Subject>, memory: Map<String, NetMargin.Level>): Plan {
        val next = mutableMapOf<String, NetMargin.Level>()
        val alerts = mutableListOf<Planned>()
        for (s in subjects) {
            val prefix = if (s.isSale) "Vente" else "Fiche"
            val (alert, keep) = NetMargin.decide(s.key, "$prefix « ${s.label.take(50)} »", s.breakdown, memory[s.key], s.estimated)
            keep?.let { next[s.key] = it }
            alert?.let { alerts += Planned(s, it) }
        }
        val sorted = alerts.sortedBy { if (it.alert.level == NetMargin.Level.RED) 0 else 1 }
        return if (sorted.size > GROUP_ABOVE) Plan(emptyList(), sorted, next) else Plan(sorted, emptyList(), next)
    }

    /** Titre et texte de la notification qui réunit [grouped]. */
    fun groupedText(grouped: List<Planned>): Pair<String, String> {
        val red = grouped.count { it.alert.level == NetMargin.Level.RED }
        val orange = grouped.size - red
        val title = "Bénéfice net : ${grouped.size} alertes" +
            listOfNotNull(red.takeIf { it > 0 }?.let { "$it sous le plancher" }, orange.takeIf { it > 0 }?.let { "$it sous la cible" })
                .joinToString(", ", " (", ")")
        val names = grouped.take(5).joinToString(" ; ") { p ->
            "${p.subject.label.take(40)} ${p.subject.breakdown.percentText ?: "?"}" + if (p.subject.estimated) " estimé" else ""
        }
        val more = if (grouped.size > 5) " ; et ${grouped.size - 5} autre(s)" else ""
        return title to "$names$more. Détail dans Ventes et sur chaque fiche."
    }

    /** Mémoire stockée sous forme de texte « clé=NIVEAU » par ligne. */
    fun encode(memory: Map<String, NetMargin.Level>): String = memory.entries.sortedBy { it.key }.joinToString("\n") { "${it.key}=${it.value.name}" }

    fun decode(text: String?): Map<String, NetMargin.Level> = text.orEmpty().lineSequence().mapNotNull { line ->
        val i = line.indexOf('=')
        if (i <= 0) null else runCatching { line.substring(0, i) to NetMargin.Level.valueOf(line.substring(i + 1).trim()) }.getOrNull()
    }.toMap()
}

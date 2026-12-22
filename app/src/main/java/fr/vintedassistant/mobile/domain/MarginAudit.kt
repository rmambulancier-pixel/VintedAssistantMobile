package fr.vintedassistant.mobile.domain

/**
 * Audit de marge par exemplaire physique, par référence (modèle) et au global, à partir de ce qu'Étal enregistre.
 * Ce qui n'est pas enregistré est écrit « non connu », jamais estimé. Aucun nom ni pseudo d'acheteur.
 * Lecture seule : l'audit signale, il ne corrige ni une vente, ni une fiche, ni un seuil eBay.
 */
object MarginAudit {
    private const val UNKNOWN = "non connu"
    private const val NO_SHEET = "sans fiche"

    /** Une vente est citée quand son coût d'achat s'écarte au moins d'autant de celui de son lot. */
    private const val COST_GAP_CENTS = 20L

    /** Réglages eBay du téléphone, lus seulement. [shippingCents] : envoi payé par le vendeur (livraison offerte). */
    data class EbayRules(val shippingCents: Long = 0, val offersOn: Boolean = false, val acceptPct: Int = 90)

    /** Une annonce en ligne et sa marge prévue, envoi et emballage déduits. */
    data class Offer(val channel: String, val priceCents: Long, val result: NetMargin.Breakdown)

    /** Une pièce : vendue (montants réels) ou en stock (projection au prix de son annonce, ou de sa référence sans fiche). */
    data class Piece(
        val reference: String, val referenceTitle: String, val id: String, val state: String, val channels: String, val basis: String,
        val priceCents: Long?, val costCents: Long,
        /** Coût de la pièce d'après son lot d'achat ; null sans achat rattaché. */
        val lotCostCents: Long?,
        val feesCents: Long?, val shippingCents: Long?, val packagingCents: Long?,
        val declineCents: Long?, val acceptCents: Long?,
        val result: NetMargin.Breakdown?, val sold: Boolean, val offers: List<Offer> = emptyList(),
    ) {
        /** Coût déduit de la vente en trop (positif) ou en moins par rapport à son lot. */
        val costGapCents: Long get() = if (sold && lotCostCents != null) costCents - lotCostCents else 0
    }

    data class Reference(
        val code: String, val title: String, val bought: Int, val sold: Int, val inStock: Int, val inTransit: Int,
        val listedOn: String, val purchaseCents: Long, val unitCostCents: Long, val result: NetMargin.Breakdown,
        val costGapCents: Long,
        /** Prix qui atteint la cible : au coût déduit des ventes, puis au coût du lot avec l'emballage d'aujourd'hui. */
        val targetPriceCents: Long?, val targetAtLotCents: Long?,
    )

    /** Rapprochement du registre des achats (commandes et fournitures) et des références (bijoux reçus). */
    data class Gap(
        val registerUnits: Int, val registerCents: Long, val referenceUnits: Int, val referenceCents: Long, val suppliesCents: Long,
        val missingPaid: Int, val missingPaidCents: Long, val missingFree: Int,
        val withoutPurchaseUnits: Int, val withoutPurchaseCents: Long,
    ) {
        /** Ce qui reste une fois chaque cause retirée : le coût de chaque pièce est arrondi au centime. */
        val roundingCents: Long get() = registerCents - referenceCents - suppliesCents - missingPaidCents + withoutPurchaseCents
    }

    data class Global(
        val receiptsCents: Long, val goodsCents: Long, val supplierShippingCents: Long, val suppliesCents: Long,
        val consumed: NetMargin.Breakdown, val soldCount: Int,
        /** Ventes à 0,00 € d'emballage : pochettes offertes, puis sans explication. */
        val freePackaging: Int, val missingPackaging: Int,
        val costGapCents: Long,
    ) {
        /** Trésorerie : tout ce qui a été payé, stock restant compris, retiré des ventes. */
        val cashCents: Long get() = receiptsCents - goodsCents - supplierShippingCents - suppliesCents -
            consumed.feesCents - consumed.shippingCents - consumed.contributionsCents - consumed.taxCents

        /** Marge sur stock consommé si chaque vente portait le coût de son lot. */
        val atLotCost: NetMargin.Breakdown get() = consumed.copy(costCents = consumed.costCents - costGapCents)
    }

    data class Report(val pieces: List<Piece>, val references: List<Reference>, val gap: Gap, val global: Global)

    /** Cotisations prudentes (12,4 %), aucun impôt, seuils du téléphone. */
    fun prudent(settings: NetMargin.Params) = settings.copy(acre = false, contributionRateBp = null, taxRateBp = 0)

    /** Plus petit prix qui atteint la cible pour [chargesCents] de coût, envoi, frais et emballage ; null sans cible. */
    fun targetPrice(chargesCents: Long, params: NetMargin.Params): Long? {
        val left = 10_000L - params.effectiveContributionBp - params.effectiveTaxBp - params.targetBp
        if (params.targetBp <= 0 || left <= 0 || chargesCents <= 0) return null
        var price = (chargesCents * 10_000 + left - 1) / left
        // Cotisations arrondies au centime : un ou deux centimes de plus peuvent manquer.
        while (NetMargin.compute(price, chargesCents, 0, params = params).let { it.netCents * 10_000 < params.targetBp.toLong() * it.revenueCents }) price++
        return price
    }

    private fun sum(list: List<NetMargin.Breakdown>, params: NetMargin.Params) = NetMargin.Breakdown(
        list.sumOf { it.revenueCents }, list.sumOf { it.costCents }, list.sumOf { it.feesCents }, list.sumOf { it.shippingCents },
        list.sumOf { it.packagingCents }, list.sumOf { it.contributionsCents }, list.sumOf { it.taxCents }, params.floorBp, params.targetBp,
    )

    private fun onEbay(platform: String) = SalePlatform.of(platform) == SalePlatform.EBAY

    fun build(
        articles: List<Article>, sales: List<Sale>, listings: List<PlatformListing>, orders: List<PurchaseOrder>,
        supplies: List<Supply>, params: NetMargin.Params, now: Long, ebay: EbayRules = EbayRules(),
    ): Report {
        val stock = StockLedger.build(orders, articles)
        val all = MultiListing.withVinted(listings, articles)
        val models = ModelStock.build(stock, all, sales, now)
        val live = all.filter { it.live }.groupBy { it.articleId }
        val counted = sales.filter { it.counted }
        val byArticle = counted.groupBy { it.articleId }
        val byId = articles.associateBy { it.id }
        val products = stock.products.associateBy { it.key }
        val lotOf = stock.products.flatMap { it.lots }.associateBy { it.itemId }
        // Avant le premier emballage payé, les pochettes étaient offertes : 0,00 € est le coût réel de ces ventes.
        val paidFrom = counted.filter { it.packagingCents > 0 }.minOfOrNull { it.soldAt }
        fun freePackaging(s: Sale) = s.packagingCents == 0L && paidFrom != null && s.soldAt < paidFrom
        val nextPackaging = Supplies.stocks(supplies, sales).sumOf { it.unitCents }
        val pieces = mutableListOf<Piece>()
        val references = mutableListOf<Reference>()
        val done = mutableSetOf<Long>()
        var orphanUnits = 0
        var orphanCents = 0L

        fun soldPiece(code: String, title: String, s: Sale): Piece {
            // Étal note en « frais » d'une vente eBay l'envoi payé par le vendeur (livraison offerte), pas une commission.
            val shipping = when (SalePlatform.of(s.platform)) {
                SalePlatform.EBAY -> s.feesCents.takeIf { it > 0 }
                SalePlatform.VINTED, SalePlatform.LEBONCOIN, SalePlatform.DIRECT -> 0L
                else -> null
            }
            val fees = if (onEbay(s.platform)) 0L else s.feesCents
            return Piece(
                code, title, "V${s.id}", "vendu", s.platform, "réel", s.salePriceCents, s.costCents,
                byId[s.articleId]?.purchaseItemId?.let { lotOf[it]?.landedUnitCents }, fees, shipping,
                s.packagingCents.takeIf { it > 0 || freePackaging(s) }, byId[s.articleId]?.floorPriceCents, null,
                NetMargin.compute(s.salePriceCents, s.costCents, fees, s.packagingCents, shipping ?: 0, params), true,
            )
        }

        fun stockPiece(code: String, title: String, a: Article): Piece {
            val on = live[a.id].orEmpty().distinctBy { SalePlatform.of(it.platform) }
            val offers = on.mapNotNull { l ->
                val price = (l.priceCents ?: a.priceCents).takeIf { it > 0 } ?: return@mapNotNull null
                val ship = if (onEbay(l.platform)) ebay.shippingCents else 0
                Offer(l.platform, price, NetMargin.compute(price, a.costCents, 0, nextPackaging, ship, params))
            }
            // Une pièce part une seule fois : son annonce hors eBay la moins chère, eBay si elle n'est que là.
            val main = offers.filter { !onEbay(it.channel) }.minByOrNull { it.priceCents } ?: offers.firstOrNull()
            val sheet = a.priceCents.takeIf { it > 0 && a.status.inStock }
            val result = main?.result ?: sheet?.let { NetMargin.compute(it, a.costCents, 0, nextPackaging, params = params) }
            val terms = offers.firstOrNull { onEbay(it.channel) }?.takeIf { ebay.offersOn }
                ?.let { EbayBoost.bestOffer(it.priceCents, listOf(a.copy(costCents = a.costCents + ebay.shippingCents)), ebay.acceptPct) }
            return Piece(
                code, title, "F${a.id}", ModelStock.stateOf(a, null).label, offers.joinToString(" + ") { "${it.channel} ${num(it.priceCents)}" },
                if (main != null) "projection ${main.channel}" else if (sheet != null) "projection au prix de la fiche" else "sans prix",
                main?.priceCents ?: sheet, a.costCents, lotOf[a.purchaseItemId]?.landedUnitCents, result?.feesCents, result?.shippingCents,
                result?.packagingCents, terms?.declineCents ?: a.floorPriceCents, terms?.acceptCents, result, false, offers,
            )
        }

        fun reference(code: String, title: String, own: List<Piece>, bought: Int, purchaseCents: Long, inTransit: Int, listedOn: String) {
            val sold = own.filter { it.sold }
            val total = sum(sold.mapNotNull { it.result }, params)
            val n = sold.size
            fun average(cents: Long) = if (n > 0) (cents + n / 2) / n else 0
            val gap = sold.sumOf { it.costGapCents }
            references += Reference(
                code, title, bought, n, own.count { !it.sold && it.state != PieceState.WITHDRAWN.label }, inTransit, listedOn,
                purchaseCents, if (bought > 0) (purchaseCents + bought / 2) / bought else 0, total, gap,
                targetPrice(average(total.costCents + total.feesCents + total.shippingCents + total.packagingCents), params),
                targetPrice(average(total.costCents - gap + total.feesCents + total.shippingCents) + nextPackaging, params).takeIf { n > 0 },
            )
        }

        models.forEachIndexed { index, m ->
            val code = "R%03d".format(index + 1)
            val own = mutableListOf<Piece>()
            m.pieces.forEach { a ->
                byArticle[a.id].orEmpty().forEach { s -> own += soldPiece(code, m.title, s); done += s.id }
                if (a.status.inStock || a.status == ArticleStatus.WITHDRAWN) own += stockPiece(code, m.title, a)
            }
            // Pièces reçues sans fiche : rattachées à leur référence et à leur lot, au prix de la fiche du même bijou.
            val lots = products[m.key]?.lots.orEmpty()
            val priced = m.pieces.filter { it.priceCents > 0 }
            val price = (priced.filter { it.status.inStock }.ifEmpty { priced }).maxByOrNull { it.createdAt }?.priceCents
            lots.filter { it.received }.forEach { lot ->
                repeat(lot.remaining) { n ->
                    val result = price?.let { NetMargin.compute(it, lot.landedUnitCents, 0, nextPackaging, params = params) }
                    own += Piece(
                        code, m.title, "L${lot.itemId}-${n + 1}", if (n < lot.toCheck) "$NO_SHEET, à vérifier" else NO_SHEET, "",
                        if (price != null) "projection au prix de la référence" else "sans prix", price, lot.landedUnitCents, lot.landedUnitCents,
                        result?.feesCents, null, result?.packagingCents, null, null, result, false,
                    )
                }
            }
            pieces += own
            // Pièces sans achat enregistré : on compte ce qui existe.
            val bought = if (lots.isEmpty()) own.size else lots.sumOf { it.quantity }
            val cost = if (lots.isEmpty()) own.sumOf { it.costCents } else lots.sumOf { it.quantity * it.landedUnitCents }
            if (lots.isEmpty()) { orphanUnits += bought; orphanCents += cost }
            reference(code, m.title, own, bought, cost, m.inTransit, m.listedOn.joinToString(", ") { "${it.first} ${it.second}" })
        }
        // Ventes dont la fiche n'existe plus : elles comptent quand même.
        counted.filter { it.id !in done }.groupBy { it.title }.entries.forEachIndexed { index, (title, list) ->
            val code = "H%03d".format(index + 1)
            val own = list.map { soldPiece(code, title, it) }
            pieces += own
            orphanUnits += own.size
            orphanCents += own.sumOf { it.costCents }
            reference(code, title, own, own.size, own.sumOf { it.costCents }, 0, "")
        }

        val items = orders.flatMap { it.items }
        val paid = Supplies.paidCents(supplies)
        val gap = Gap(
            registerUnits = items.sumOf { it.quantity }, registerCents = orders.sumOf { it.totalCents } + paid,
            referenceUnits = references.sumOf { it.bought }, referenceCents = references.sumOf { it.purchaseCents }, suppliesCents = paid,
            missingPaid = items.filter { it.unitPriceCents > 0 }.sumOf { it.missing }, missingPaidCents = items.sumOf { it.missing * it.unitPriceCents },
            missingFree = items.filter { it.unitPriceCents <= 0 }.sumOf { it.missing },
            withoutPurchaseUnits = orphanUnits, withoutPurchaseCents = orphanCents,
        )
        val consumed = sum(pieces.filter { it.sold }.mapNotNull { it.result }, params)
        val global = Global(
            receiptsCents = consumed.revenueCents,
            goodsCents = orders.sumOf { it.itemsTotalCents },
            supplierShippingCents = orders.sumOf { it.shippingCents + it.feesCents },
            suppliesCents = paid, consumed = consumed, soldCount = counted.size,
            freePackaging = counted.count(::freePackaging),
            missingPackaging = counted.count { it.packagingCents <= 0 && !freePackaging(it) },
            costGapCents = pieces.sumOf { it.costGapCents },
        )
        return Report(pieces, references, gap, global)
    }

    private fun num(cents: Long): String {
        val a = kotlin.math.abs(cents)
        return (if (cents < 0) "-" else "") + "${a / 100},${(a % 100).toString().padStart(2, '0')}"
    }

    private fun opt(cents: Long?) = cents?.let(::num) ?: UNKNOWN
    private fun pct(b: NetMargin.Breakdown?) = b?.percentText.orEmpty()
    private fun color(b: NetMargin.Breakdown?) = b?.level?.takeIf { it != NetMargin.Level.NONE }?.label.orEmpty()

    /** Cellule de texte : jamais lue comme une formule. */
    private fun cell(text: String): String {
        val t = text.replace('\n', ' ').replace('\r', ' ')
        val safe = if (t.firstOrNull() in listOf('=', '+', '-', '@', '\t')) "'$t" else t
        return "\"${safe.replace("\"", "\"\"")}\""
    }

    private fun csv(header: String, rows: List<String>) = "\uFEFF" + (listOf(header) + rows).joinToString("\r\n") + "\r\n"

    fun piecesCsv(r: Report): String = csv(
        "Référence;Bijou;Exemplaire;État;Canal;Calcul;Prix vendeur;Prix affiché acheteur;Protection acheteurs;Port facturé acheteur;" +
            "Coût d'envoi vendeur;Bordereau vendeur;Frais plateforme;Coût d'achat port compris;Coût du lot;Poids emballé;Emballage;Cotisations;" +
            "Bénéfice net;Marge;Couleur;Offre minimum;Acceptation automatique",
        r.pieces.map { p ->
            listOf(
                p.reference, cell(p.referenceTitle), p.id, p.state, cell(p.channels), p.basis,
                opt(p.priceCents), UNKNOWN, UNKNOWN, UNKNOWN, opt(p.shippingCents), UNKNOWN, opt(p.feesCents), num(p.costCents), opt(p.lotCostCents),
                UNKNOWN, opt(p.packagingCents), p.result?.let { num(it.contributionsCents) }.orEmpty(), p.result?.let { num(it.netCents) }.orEmpty(),
                pct(p.result), color(p.result), opt(p.declineCents), opt(p.acceptCents),
            ).joinToString(";")
        },
    )

    fun referencesCsv(r: Report): String = csv(
        "Référence;Bijou;Achetés;Vendus;En stock;En livraison;Annonces par canal;Coût d'achat total;Coût moyen;Recettes brutes;" +
            "Frais plateforme;Envoi vendeur;Emballage;Cotisations;Bénéfice net total;Bénéfice net moyen;Marge;Couleur;" +
            "Coût déduit en trop;Marge au coût du lot;Prix pour la cible;Prix pour la cible au coût du lot",
        r.references.map { x ->
            val real = x.result.copy(costCents = x.result.costCents - x.costGapCents)
            listOf(
                x.code, cell(x.title), x.bought, x.sold, x.inStock, x.inTransit, cell(x.listedOn), num(x.purchaseCents), num(x.unitCostCents),
                num(x.result.revenueCents), num(x.result.feesCents), num(x.result.shippingCents), num(x.result.packagingCents),
                num(x.result.contributionsCents), num(x.result.netCents), if (x.sold > 0) num(x.result.netCents / x.sold) else "",
                pct(x.result), color(x.result), num(x.costGapCents), pct(real), x.targetPriceCents?.let(::num).orEmpty(), x.targetAtLotCents?.let(::num).orEmpty(),
            ).joinToString(";")
        },
    )

    fun summary(r: Report, params: NetMargin.Params, ebay: EbayRules = EbayRules()): String = buildString {
        val g = r.global
        val gap = r.gap
        fun euros(c: Long) = Money.formatEuros(c)
        fun title(text: String) { appendLine(); appendLine("## $text"); appendLine() }
        val target = NetMargin.formatPercent(params.targetBp)
        appendLine("# Étal, audit de marge")
        appendLine()
        appendLine("Cotisations prudentes ${Finance.formatRate(params.effectiveContributionBp)}, impôt ${Finance.formatRate(params.effectiveTaxBp)}.")
        if (params.floorBp > 0 || params.targetBp > 0) appendLine("Rouge sous ${NetMargin.formatPercent(params.floorBp)}, vert au-dessus de $target, orange entre les deux.")
        else appendLine("Seuils non réglés sur le téléphone : pas de couleur.")

        title("Vue globale")
        appendLine("Ventes comptées (encaissées ou non, annulations exclues) : ${g.soldCount}")
        appendLine("Recettes : ${euros(g.receiptsCents)}")
        appendLine("Achats de marchandises : ${euros(g.goodsCents)}")
        appendLine("Port et frais fournisseur : ${euros(g.supplierShippingCents)}")
        appendLine("Fournitures payées : ${euros(g.suppliesCents)}")
        appendLine("Frais de plateforme : ${euros(g.consumed.feesCents)}")
        appendLine("Envoi payé par le vendeur : ${euros(g.consumed.shippingCents)}")
        appendLine("Cotisations estimées : ${euros(g.consumed.contributionsCents)}")
        appendLine()
        appendLine("Marge sur stock consommé : ${euros(g.consumed.netCents)}, soit ${pct(g.consumed)} des recettes. ${color(g.consumed)}")
        appendLine("Elle ne retire que le coût et l'emballage des pièces vendues.")
        appendLine()
        val cash = NetMargin.Breakdown(g.receiptsCents, g.receiptsCents - g.cashCents, 0, 0, 0, 0, 0, 0, 0)
        appendLine("Marge en flux de trésorerie : ${euros(g.cashCents)}, soit ${pct(cash)} des recettes.")
        appendLine("Elle retire tous les achats, stock restant compris. Elle mesure l'argent, pas la rentabilité d'un bijou.")

        title("Marge par canal")
        r.pieces.filter { it.sold && it.result != null }.groupBy { it.channels }.forEach { (channel, list) ->
            val b = sum(list.mapNotNull { it.result }, params)
            appendLine("$channel : ${list.size} vente(s), ${euros(b.revenueCents)}, bénéfice net ${euros(b.netCents)} (${pct(b)}) ${color(b)}")
        }

        title("Écart entre le registre des achats et les références")
        appendLine("Registre : ${gap.registerUnits} pièces, ${euros(gap.registerCents)}")
        appendLine("Références : ${gap.referenceUnits} pièces, ${euros(gap.referenceCents)}")
        appendLine("Écart : ${gap.registerUnits - gap.referenceUnits} pièces, ${euros(gap.registerCents - gap.referenceCents)}, ventilé ainsi.")
        appendLine()
        appendLine("Fournitures d'emballage, comptées au registre mais pas comme bijoux : ${euros(gap.suppliesCents)}")
        appendLine("Pièces payées jamais reçues : ${gap.missingPaid}, pour ${euros(gap.missingPaidCents)}")
        appendLine("Pièces offertes jamais reçues : ${gap.missingFree}, sans valeur")
        if (gap.withoutPurchaseUnits > 0) appendLine("Pièces sans achat enregistré : ${gap.withoutPurchaseUnits}, pour ${euros(gap.withoutPurchaseCents)}")
        appendLine("Arrondi au centime du coût de chaque pièce : ${euros(gap.roundingCents)}")

        title("Emballage et envoi")
        appendLine("${g.freePackaging} vente(s) à 0,00 € d'emballage : pochettes offertes, avant le premier emballage payé. Aucune imputation.")
        if (g.missingPackaging > 0) appendLine("${g.missingPackaging} autre(s) vente(s) sans emballage saisi, à vérifier.")
        val shipped = r.pieces.filter { it.sold && onEbay(it.channels) }
        appendLine("eBay : ${euros(shipped.sumOf { it.shippingCents ?: 0 })} d'envoi sur ${shipped.size} vente(s), montant noté par Étal, à comparer aux bordereaux.")
        appendLine("Vinted et Leboncoin : port payé par l'acheteur.")
        appendLine("Non enregistrés par Étal : prix affiché à l'acheteur, protection acheteurs, port facturé, bordereau, poids.")

        title("Coût d'achat des ventes à vérifier")
        val gaps = r.pieces.filter { kotlin.math.abs(it.costGapCents) >= COST_GAP_CENTS }.sortedByDescending { it.costGapCents }
        if (gaps.isEmpty()) appendLine("Chaque vente porte le coût de son lot.")
        else {
            appendLine("${gaps.size} vente(s) ne portent pas le coût de leur lot d'achat.")
            gaps.forEach { appendLine("${it.id} (${it.reference}) : ${euros(it.costCents)} déduits, ${euros(it.lotCostCents ?: 0)} payés") }
            appendLine("Toutes ventes comprises, ${euros(g.costGapCents)} déduits en trop. Marge au coût des lots : ${euros(g.atLotCost.netCents)}, soit ${pct(g.atLotCost)}.")
            appendLine("Rien n'est corrigé sans ton accord.")
        }

        title("Stock restant et projection")
        val rest = r.pieces.filter { !it.sold && it.state != PieceState.WITHDRAWN.label }
        val bare = rest.filter { it.state.startsWith(NO_SHEET) }
        fun line(label: String, list: List<Piece>) {
            val b = sum(list.mapNotNull { it.result }, params)
            append("$label : ${list.size} pièce(s), coût ${euros(list.sumOf { it.costCents })}")
            if (b.revenueCents > 0) append(", prix ${euros(b.revenueCents)}, bénéfice net prévu ${euros(b.netCents)} (${pct(b)})")
            appendLine()
        }
        line("Stock restant", rest)
        line("En annonce", rest.filter { it.state == PieceState.LISTED.label })
        line("Sans fiche, rattachées à leur référence", bare)
        line("Autres (brouillon, réservé)", rest.filter { it.state != PieceState.LISTED.label && it !in bare })
        bare.groupBy { it.reference }.forEach { (code, list) -> appendLine("Sans fiche en $code : ${list.size}") }
        appendLine()
        appendLine("Annonces par canal. Une pièce peut être sur plusieurs canaux : ces lignes ne s'additionnent pas.")
        rest.flatMap { it.offers }.groupBy { it.channel }.forEach { (channel, list) ->
            val b = sum(list.map { it.result }, params)
            appendLine("$channel : ${list.size} pièce(s), prix moyen ${euros(b.revenueCents / list.size)}, bénéfice net prévu ${pct(b)} ${color(b)}")
        }
        appendLine(
            if (ebay.offersOn) "Seuils eBay en lecture seule : offre acceptée d'office à ${ebay.acceptPct} % du prix, détail par pièce dans exemplaires.csv."
            else "Seuils eBay en lecture seule : offres automatiques désactivées dans Étal.",
        )

        title("Références sous le plancher")
        val low = r.references.filter { it.sold > 0 && it.result.level == NetMargin.Level.RED }
        if (low.isEmpty()) appendLine("Aucune.")
        low.forEach { x ->
            val real = x.result.copy(costCents = x.result.costCents - x.costGapCents)
            append("${x.code} ${x.title} : ${pct(x.result)}, vendu ${euros(x.result.revenueCents / x.sold)} en moyenne, stock ${x.inStock}.")
            x.targetPriceCents?.let { append(" Prix pour $target : ${euros(it)}.") }
            if (kotlin.math.abs(x.costGapCents) >= COST_GAP_CENTS) append(" Au coût du lot, marge ${pct(real)}, prix pour $target : ${x.targetAtLotCents?.let(::euros)}.")
            appendLine()
        }

        title("Par référence")
        r.references.forEach { x ->
            append("${x.code} ${x.title} : achetés ${x.bought}, vendus ${x.sold}, en stock ${x.inStock}")
            if (x.sold > 0) append(", bénéfice net ${euros(x.result.netCents)} (${pct(x.result)}) ${color(x.result)}")
            appendLine()
        }
    }
}

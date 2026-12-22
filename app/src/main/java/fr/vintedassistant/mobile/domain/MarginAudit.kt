package fr.vintedassistant.mobile.domain

/**
 * Audit de marge par exemplaire physique, par référence (modèle) et au global, à partir de ce qu'Étal enregistre.
 * Ce qui n'est pas enregistré est écrit « non connu », jamais estimé. Aucun nom ni pseudo d'acheteur.
 */
object MarginAudit {
    private const val UNKNOWN = "non connu"

    /** Une pièce : vendue (montants réels) ou en stock (projection au prix affiché, si elle en a un). */
    data class Piece(
        val reference: String, val referenceTitle: String, val id: String, val state: String, val channels: String,
        val priceCents: Long?, val costCents: Long, val feesCents: Long, val packagingCents: Long?,
        val floorCents: Long?, val result: NetMargin.Breakdown?, val sold: Boolean,
    )

    data class Reference(
        val code: String, val title: String, val bought: Int, val sold: Int, val inStock: Int, val inTransit: Int,
        val listedOn: String, val purchaseCents: Long, val unitCostCents: Long, val result: NetMargin.Breakdown,
        val withoutPackaging: Int,
    )

    data class Global(
        val receiptsCents: Long, val goodsCents: Long, val supplierShippingCents: Long, val suppliesCents: Long,
        val feesCents: Long, val contributionsCents: Long, val consumed: NetMargin.Breakdown,
        val soldCount: Int, val withoutPackaging: Int,
    ) {
        /** Trésorerie : tout ce qui a été payé, stock restant compris, retiré des ventes. */
        val cashCents: Long get() = receiptsCents - goodsCents - supplierShippingCents - suppliesCents - feesCents - contributionsCents
        val cashBp: Int? get() = if (receiptsCents <= 0) null else Math.round(cashCents * 10_000.0 / receiptsCents).toInt()
    }

    data class Report(val pieces: List<Piece>, val references: List<Reference>, val global: Global)

    /** Cotisations prudentes (12,4 %), aucun impôt, seuils du téléphone. */
    fun prudent(settings: NetMargin.Params) = settings.copy(acre = false, contributionRateBp = null, taxRateBp = 0)

    fun build(
        articles: List<Article>, sales: List<Sale>, listings: List<PlatformListing>, orders: List<PurchaseOrder>,
        supplies: List<Supply>, params: NetMargin.Params, now: Long,
    ): Report {
        val stock = StockLedger.build(orders, articles)
        val all = MultiListing.withVinted(listings, articles)
        val models = ModelStock.build(stock, all, sales, now)
        val live = all.filter { it.live }.groupBy { it.articleId }
        val counted = sales.filter { it.counted }
        val byArticle = counted.groupBy { it.articleId }
        val products = stock.products.associateBy { it.key }
        val pieces = mutableListOf<Piece>()
        val references = mutableListOf<Reference>()
        val done = mutableSetOf<Long>()

        fun soldPiece(code: String, title: String, s: Sale) = Piece(
            code, title, "V${s.id}", "vendu", s.platform, s.salePriceCents, s.costCents, s.feesCents,
            s.packagingCents.takeIf { it > 0 }, articles.firstOrNull { it.id == s.articleId }?.floorPriceCents,
            NetMargin.ofSale(s, params), true,
        )

        fun reference(code: String, title: String, own: List<Piece>, bought: Int, purchaseCents: Long, inTransit: Int, listedOn: String) {
            val sold = own.filter { it.sold }
            val results = sold.mapNotNull { it.result }
            val sum = NetMargin.Breakdown(
                results.sumOf { it.revenueCents }, results.sumOf { it.costCents }, results.sumOf { it.feesCents }, results.sumOf { it.shippingCents },
                results.sumOf { it.packagingCents }, results.sumOf { it.contributionsCents }, results.sumOf { it.taxCents }, params.floorBp, params.targetBp,
            )
            references += Reference(
                code, title, bought, sold.size, own.count { !it.sold && it.state != PieceState.WITHDRAWN.label }, inTransit, listedOn,
                purchaseCents, if (bought > 0) (purchaseCents + bought / 2) / bought else 0, sum, sold.count { it.packagingCents == null },
            )
        }

        models.forEachIndexed { index, m ->
            val code = "R%03d".format(index + 1)
            val own = mutableListOf<Piece>()
            m.pieces.forEach { a ->
                byArticle[a.id].orEmpty().forEach { s -> own += soldPiece(code, m.title, s); done += s.id }
                if (!a.status.inStock && a.status != ArticleStatus.WITHDRAWN) return@forEach
                val on = live[a.id].orEmpty().map { it.platform }.distinct()
                val price = a.priceCents.takeIf { it > 0 && a.status.inStock }
                own += Piece(
                    code, m.title, "F${a.id}", ModelStock.stateOf(a, null).label, on.joinToString(" + "), price, a.costCents, 0, null,
                    a.floorPriceCents, price?.let { NetMargin.compute(it, a.costCents, 0, params = params) }, false,
                )
            }
            val lots = products[m.key]?.lots.orEmpty()
            lots.filter { it.received }.forEach { lot ->
                repeat(lot.remaining) { n ->
                    val state = if (n < lot.toCheck) "sans fiche, à vérifier" else "sans fiche"
                    own += Piece(code, m.title, "L${lot.itemId}-${n + 1}", state, "", null, lot.landedUnitCents, 0, null, null, null, false)
                }
            }
            pieces += own
            // Pièces sans achat enregistré : on compte ce qui existe.
            val bought = if (lots.isEmpty()) own.size else lots.sumOf { it.quantity }
            val cost = if (lots.isEmpty()) own.sumOf { it.costCents } else lots.sumOf { it.quantity * it.landedUnitCents }
            reference(code, m.title, own, bought, cost, m.inTransit, m.listedOn.joinToString(", ") { "${it.first} ${it.second}" })
        }
        // Ventes dont la fiche n'existe plus : elles comptent quand même.
        counted.filter { it.id !in done }.groupBy { it.title }.entries.forEachIndexed { index, (title, list) ->
            val code = "H%03d".format(index + 1)
            val own = list.map { soldPiece(code, title, it) }
            pieces += own
            reference(code, title, own, own.size, own.sumOf { it.costCents }, 0, "")
        }

        val consumed = NetMargin.ofPeriod(counted, params)
        val global = Global(
            receiptsCents = consumed.revenueCents,
            goodsCents = orders.sumOf { it.itemsTotalCents },
            supplierShippingCents = orders.sumOf { it.shippingCents + it.feesCents },
            suppliesCents = Supplies.paidCents(supplies),
            feesCents = consumed.feesCents,
            contributionsCents = consumed.contributionsCents,
            consumed = consumed,
            soldCount = counted.size,
            withoutPackaging = counted.count { it.packagingCents <= 0 },
        )
        return Report(pieces, references, global)
    }

    private fun num(cents: Long): String {
        val a = kotlin.math.abs(cents)
        return (if (cents < 0) "-" else "") + "${a / 100},${(a % 100).toString().padStart(2, '0')}"
    }

    private fun opt(cents: Long?) = cents?.let(::num) ?: UNKNOWN
    private fun pct(bp: Int?) = bp?.let { NetMargin.formatPercent(it) } ?: ""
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
            "Coût d'envoi vendeur;Bordereau vendeur;Frais plateforme;Coût d'achat port compris;Poids emballé;Emballage;Cotisations;" +
            "Bénéfice net;Marge;Couleur;Offre minimum;Acceptation automatique",
        r.pieces.map { p ->
            listOf(
                p.reference, cell(p.referenceTitle), p.id, p.state, cell(p.channels),
                if (p.sold) "réel" else if (p.result != null) "projection au prix affiché" else "sans prix",
                opt(p.priceCents), UNKNOWN, UNKNOWN, UNKNOWN, UNKNOWN, UNKNOWN,
                if (p.sold) num(p.feesCents) else UNKNOWN, num(p.costCents), UNKNOWN, opt(p.packagingCents),
                p.result?.let { num(it.contributionsCents) }.orEmpty(), p.result?.let { num(it.netCents) }.orEmpty(),
                pct(p.result?.percentBp), color(p.result), opt(p.floorCents), UNKNOWN,
            ).joinToString(";")
        },
    )

    fun referencesCsv(r: Report): String = csv(
        "Référence;Bijou;Achetés;Vendus;En stock;En livraison;Annonces par canal;Coût d'achat total;Coût moyen;Recettes brutes;" +
            "Frais plateforme;Emballage;Cotisations;Bénéfice net total;Bénéfice net moyen;Marge;Couleur;Ventes sans emballage saisi",
        r.references.map { x ->
            listOf(
                x.code, cell(x.title), x.bought, x.sold, x.inStock, x.inTransit, cell(x.listedOn), num(x.purchaseCents), num(x.unitCostCents),
                num(x.result.revenueCents), num(x.result.feesCents), num(x.result.packagingCents), num(x.result.contributionsCents),
                num(x.result.netCents), if (x.sold > 0) num(x.result.netCents / x.sold) else "", pct(x.result.percentBp), color(x.result), x.withoutPackaging,
            ).joinToString(";")
        },
    )

    fun summary(r: Report, params: NetMargin.Params): String = buildString {
        val g = r.global
        fun euros(c: Long) = Money.formatEuros(c)
        appendLine("# Étal, audit de marge")
        appendLine()
        appendLine("Cotisations prudentes ${Finance.formatRate(params.effectiveContributionBp)}, impôt ${Finance.formatRate(params.effectiveTaxBp)}.")
        if (params.floorBp > 0 || params.targetBp > 0) appendLine("Rouge sous ${pct(params.floorBp)}, vert au-dessus de ${pct(params.targetBp)}, orange entre les deux.")
        else appendLine("Seuils non réglés sur le téléphone : pas de couleur.")
        appendLine()
        appendLine("## Vue globale")
        appendLine()
        appendLine("Ventes comptées (encaissées ou non, annulations exclues) : ${g.soldCount}")
        appendLine("Recettes : ${euros(g.receiptsCents)}")
        appendLine("Achats de marchandises : ${euros(g.goodsCents)}")
        appendLine("Port et frais fournisseur : ${euros(g.supplierShippingCents)}")
        appendLine("Fournitures payées : ${euros(g.suppliesCents)}")
        appendLine("Frais de plateforme : ${euros(g.feesCents)}")
        appendLine("Frais d'envoi vendeur : $UNKNOWN")
        appendLine("Cotisations estimées : ${euros(g.contributionsCents)}")
        appendLine()
        appendLine("Marge sur stock consommé : ${euros(g.consumed.netCents)}, soit ${pct(g.consumed.percentBp)} des recettes. ${color(g.consumed)}")
        appendLine("Elle ne retire que le coût et l'emballage des pièces vendues.")
        appendLine()
        appendLine("Marge en flux de trésorerie : ${euros(g.cashCents)}, soit ${pct(g.cashBp)} des recettes.")
        appendLine("Elle retire tous les achats, stock restant compris. Elle mesure l'argent, pas la rentabilité d'un bijou.")
        appendLine()
        appendLine("## Limites")
        appendLine()
        appendLine("${g.withoutPackaging} vente(s) sur ${g.soldCount} sans coût d'emballage saisi : leur marge est surévaluée.")
        appendLine("Non enregistrés par Étal : prix affiché à l'acheteur, protection acheteurs, port facturé, coût d'envoi et bordereau vendeur, poids, acceptation automatique.")
        appendLine("Les pièces en stock avec un prix sont des projections, sans emballage.")
        appendLine()
        appendLine("## Par référence")
        appendLine()
        r.references.forEach { x ->
            append("${x.code} ${x.title} : achetés ${x.bought}, vendus ${x.sold}, en stock ${x.inStock}")
            if (x.sold > 0) append(", bénéfice net ${euros(x.result.netCents)} (${pct(x.result.percentBp)}) ${color(x.result)}")
            appendLine()
        }
    }
}

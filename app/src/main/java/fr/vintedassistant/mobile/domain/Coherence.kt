package fr.vintedassistant.mobile.domain

/**
 * Contrôle de cohérence des données, refait à chaque changement. Il repère les trois erreurs rencontrées en
 * novembre, avant qu'elles ne faussent le stock ou les ventes :
 * - **pièce en double** : une fiche sans achat ressemble à un brouillon sans annonce qui tient la pièce
 *   (bracelet rose rubis argenté, 25 novembre) ;
 * - **vente en double** : deux ventes du même bijou à quelques jours d'écart, dont une créée par l'import
 *   (bracelet ange argenté, 19 novembre) ;
 * - **coloris contradictoire** : le titre de la fiche annonce un métal ou une couleur que la ligne d'achat n'a
 *   pas (« rose poudré et or » sur une ligne « Argent + Rose »).
 * Et, depuis le 6 décembre :
 * - **même vente enregistrée deux fois** : même plateforme, même acheteur, même jour (bracelet ange doré, mushu42) ;
 * - **lot mélangé** : dans un même lot d'achat, des fiches disent « doré » et d'autres « argenté » (lots ange
 *   XLJ459 et XLY459, fiches au mauvais lot) : le stock de chaque lot est faux.
 */
object Coherence {
    enum class Kind { DUPLICATE_PIECE, DUPLICATE_SALE, VARIANT_MISMATCH, MIXED_LOT, WORDING }

    data class Issue(
        val kind: Kind,
        val text: String,
        /** Fiche à ouvrir ou à corriger. */
        val articleId: Long?,
        /** DUPLICATE_PIECE : brouillon qui tient la pièce ; DUPLICATE_SALE : vente à supprimer. */
        val otherId: Long?,
        /** DUPLICATE_PIECE : ligne d'achat à récupérer ; MIXED_LOT : lot où la fiche irait. */
        val itemId: Long? = null,
        /** DUPLICATE_SALE : l'autre vente de la paire (l'utilisateur choisit celle à supprimer). */
        val pairId: Long? = null,
        /** WORDING : la validation suit le texte de l'annonce, pas la fiche. */
        val textKey: String? = null,
    ) {
        /** Clé stable, pour qu'un point jugé correct par l'utilisateur ne revienne plus. */
        val key: String get() = textKey ?: "${kind.name}:$articleId:${otherId ?: itemId ?: 0}"
    }

    /** Ligne d'achat : identifiant, nom du fournisseur (avec le coloris entre parenthèses), pièces reçues sans fiche. */
    data class Line(val itemId: Long, val name: String, val remaining: Int = 0)

    private val METALS = listOf("dore" to "or", "or" to "or", "argente" to "argent", "argent" to "argent")
    private val COLORS = listOf("rose", "vert", "bleu", "noir", "blanc", "rouge", "violet")

    private fun words(text: String) = StockLedger.normalize(text).split(' ').filter { it.isNotBlank() }.toSet()

    /** Métaux et couleurs cités. « or » seul est ambigu en français (« trésor ») : seulement en mot entier. */
    private fun tones(text: String): Pair<Set<String>, Set<String>> {
        val w = words(text)
        val metals = METALS.filter { it.first in w }.map { it.second }.toSet()
        val colors = COLORS.filter { c -> w.any { it == c || it == c + "s" || it == c + "e" || it == c + "es" } }.toSet()
        return metals to colors
    }

    /**
     * Finition comparable d'un texte (titre de fiche ou coloris de ligne) : métaux puis couleurs, triés
     * (« Argent + Rose » et « bracelet rose argenté » donnent tous deux « argent rose »), vide si rien n'est dit.
     */
    fun finishOf(text: String): String = tones(text).let { (m, c) -> (m.sorted() + c.sorted()).joinToString(" ") }

    /** Le métal que dit un titre : « or » (doré, plaqué or) ou « argent », null s'il n'en dit aucun ou les deux. */
    fun metalOf(text: String): String? = tones(text).first.singleOrNull()

    /** Coloris d'une ligne fournisseur : le texte entre les dernières parenthèses (« Argent + Rose »). */
    fun variantOf(lineName: String): String = Regex("""\(([^()]*)\)\s*$""").find(lineName)?.groupValues?.get(1).orEmpty()

    /**
     * Vrai si le titre contredit le coloris de la ligne : un métal du titre absent de la ligne alors que la ligne
     * en nomme un autre, ou une couleur du titre absente d'une ligne qui nomme d'autres couleurs.
     */
    fun contradicts(title: String, lineName: String): Boolean {
        val variant = variantOf(lineName)
        if (variant.isBlank()) return false
        val (tm, tc) = tones(title)
        val (vm, vc) = tones(variant)
        val metal = tm.isNotEmpty() && vm.isNotEmpty() && (tm - vm).isNotEmpty() && (vm - tm).isNotEmpty()
        val color = tc.isNotEmpty() && vc.isNotEmpty() && tc.intersect(vc).isEmpty()
        return metal || color
    }

    fun check(articles: List<Article>, sales: List<Sale>, lines: List<Line>, now: Long): List<Issue> {
        val out = mutableListOf<Issue>()
        val lineOf = lines.associateBy { it.itemId }
        val withSale = sales.mapNotNull { it.articleId }.toSet()

        // 1. Pièce en double : fiche en stock sans achat ↔ brouillon sans annonce ni vente, titre proche.
        val loose = articles.filter { it.status.inStock && it.purchaseItemId == null }
        val holders = articles.filter {
            it.status == ArticleStatus.DRAFT && it.purchaseItemId != null && it.vintedUrl.isBlank() && it.id !in withSale
        }
        val usedHolders = HashSet<Long>()
        for (a in loose) {
            // Le brouillon doit tenir une ligne compatible avec la fiche (pas un autre coloris).
            val h = holders.filter { it.id !in usedHolders && lineOf[it.purchaseItemId]?.let { l -> !contradicts(a.title, l.name) } != false }
                .map { it to StockLedger.similarity(a.title, it.title) }
                .filter { it.second >= 0.55 }
                .maxByOrNull { it.second }?.first ?: continue
            usedHolders += h.id
            out += Issue(
                Kind.DUPLICATE_PIECE,
                "« ${a.title.take(50)} » n'a pas d'achat, et le brouillon « ${h.title.take(50)} » tient sans doute sa pièce.",
                a.id, h.id, h.purchaseItemId,
            )
        }

        // 2. Vente en double : même titre, 10 jours d'écart au plus, l'une créée à l'import du dressing.
        val counted = sales.filter { it.counted }
        val seen = HashSet<Long>()
        for (s in counted.filter { it.notes.startsWith("Vue vendue à l'import") }) {
            val key = StockLedger.normalize(s.title)
            val twin = counted.firstOrNull {
                it.id != s.id && it.id !in seen && StockLedger.normalize(it.title) == key &&
                    kotlin.math.abs(it.soldAt - s.soldAt) <= 10L * DAY_MS && !it.notes.startsWith("Vue vendue à l'import")
            } ?: continue
            seen += s.id; seen += twin.id
            out += Issue(
                Kind.DUPLICATE_SALE,
                "« ${s.title.take(50)} » : vente créée à l'import, en plus de la vente du même bijou quelques jours avant.",
                s.articleId, s.id,
            )
        }

        // 2 bis. Même vente enregistrée deux fois (6 décembre, mushu42 : deux bracelets ange pour une seule vente).
        val byBuyer = counted.filter { it.buyer.isNotBlank() }.groupBy { SalePlatform.of(it.platform) to it.buyer.trim().lowercase() }
        for ((_, list) in byBuyer) {
            val sorted = list.sortedBy { it.id }
            for (i in sorted.indices) for (j in i + 1 until sorted.size) {
                val a = sorted[i]; val b = sorted[j]
                if (a.id in seen || b.id in seen || !SaleRules.lookDuplicate(a, b)) continue
                seen += a.id; seen += b.id
                out += Issue(
                    Kind.DUPLICATE_SALE,
                    "Deux ventes à ${b.buyer.trim()} sur ${SalePlatform.of(b.platform).label} à moins de deux jours d'écart : « ${a.title.take(45)} » " +
                        "(${Money.formatEuros(a.salePriceCents)}) et « ${b.title.take(45)} » (${Money.formatEuros(b.salePriceCents)}). " +
                        "Une seule vente reçue : supprime celle qui est en trop, sa pièce revient en stock. Un lot de deux pièces : garde les deux.",
                    b.articleId, b.id, pairId = a.id,
                )
            }
        }

        // 2 ter. Vente eBay notée à la main, puis lue dans la commande (6 décembre : « joseph laranjeira » à la main,
        // « josephangelo.laranje » dans la commande) : acheteurs différents, une seule porte le repère de commande.
        val ebay = counted.filter { SalePlatform.of(it.platform) == SalePlatform.EBAY }
        val marked = ebay.filter { it.notes.contains(EbayCheck.ORDER_MARK) }
        for (hand in ebay.filter { !it.notes.contains(EbayCheck.ORDER_MARK) }.sortedBy { it.id }) {
            if (hand.id in seen) continue
            val order = marked.filter { it.id !in seen && SaleRules.lookDuplicate(hand, it) }.minByOrNull { kotlin.math.abs(it.soldAt - hand.soldAt) } ?: continue
            seen += hand.id; seen += order.id
            out += Issue(
                Kind.DUPLICATE_SALE,
                "« ${hand.title.take(50)} » : vente eBay notée à la main (${Money.formatEuros(hand.salePriceCents)}) et la même lue dans la commande eBay " +
                    "(${Money.formatEuros(order.salePriceCents)}). Si c'est la même vente, supprime celle notée à la main : sa pièce revient en stock.",
                hand.articleId, hand.id, pairId = order.id,
            )
        }

        // 3. Coloris contradictoire entre le titre et la ligne d'achat (fiches encore en stock).
        for (a in articles.filter { it.status.inStock && it.purchaseItemId != null }) {
            val line = lineOf[a.purchaseItemId] ?: continue
            if (contradicts(a.title, line.name)) {
                out += Issue(
                    Kind.VARIANT_MISMATCH,
                    "« ${a.title.take(60)} » : le titre et la commande ne disent pas le même coloris " +
                        "(commande : « ${variantOf(line.name)} »). Regarde le bijou, puis touche « Corriger ».",
                    a.id, null, a.purchaseItemId,
                )
            }
        }
        // 4. Lot mélangé : des fiches « dorées » et « argentées » dans le même lot d'achat.
        val byLot = articles.filter { it.purchaseItemId != null && it.status != ArticleStatus.WITHDRAWN }.groupBy { it.purchaseItemId!! }
        val metalCount = byLot.mapValues { (_, l) -> l.mapNotNull { metalOf(it.title) }.groupingBy { it }.eachCount() }
        val pairs = HashSet<Set<Long>>()
        for ((itemId, list) in byLot) {
            val counts = metalCount[itemId].orEmpty()
            if (counts.size < 2) continue
            val line = lineOf[itemId]
            val lineMetal = line?.let { metalOf(variantOf(it.name)) }
            val top = counts.values.maxOrNull() ?: 0
            val main = lineMetal ?: counts.entries.singleOrNull { it.value == top }?.key
            val siblings = lines.filter { it.itemId != itemId && line != null && StockLedger.similarity(it.name, line.name) >= 0.8 }
            if (main == null) {
                // Autant de l'un que de l'autre : impossible de dire laquelle est au mauvais lot.
                out += Issue(
                    Kind.MIXED_LOT,
                    "Lot mélangé : ${list.joinToString { "« ${it.title.take(35)} »" }} sont dans le même lot d'achat, mais disent doré et argenté. " +
                        "Regarde le code NH… sur le sachet de chaque pièce, puis corrige le titre ou le lot.",
                    list.first().id, null, null,
                )
                continue
            }
            for (a in list) {
                val m = metalOf(a.title) ?: continue
                if (m == main) continue
                // Lot voisin du même bijou (nom fournisseur proche, fiches au titre proche) où ce métal domine,
                // sinon qui a des pièces sans fiche. Les noms fournisseur génériques (« Bracelet en acier… ») ne suffisent pas.
                val sameJewel = { x: Article -> StockLedger.similarity(x.title, a.title) >= 0.6 }
                val home = siblings.firstOrNull { s ->
                    val c = metalCount[s.itemId].orEmpty()
                    (c[m] ?: 0) > 0 && (c[m] ?: 0) >= (c.values.maxOrNull() ?: 0) && byLot[s.itemId].orEmpty().any(sameJewel)
                } ?: siblings.firstOrNull { it.remaining > 0 && byLot[it.itemId].orEmpty().any(sameJewel) }
                val partner = home?.let { h -> byLot[h.itemId].orEmpty().firstOrNull { metalOf(it.title) == main && sameJewel(it) } }
                if (partner != null && !pairs.add(setOf(a.id, partner.id))) continue
                val word = { x: String -> if (x == "or") "doré" else "argenté" }
                out += Issue(
                    Kind.MIXED_LOT,
                    "Lot mélangé : « ${a.title.take(45)} » dit ${word(m)}, alors que les autres pièces de son lot disent ${word(main)}." +
                        (if (partner != null) " « ${partner.title.take(45)} » est dans le cas inverse : leurs lots sont sans doute inversés."
                        else if (home != null) " Le lot voisin du même bijou (${home.remaining} pièce(s) sans fiche) est sans doute le sien."
                        else "") + " Vérifie le code NH… sur le sachet.",
                    a.id, partner?.id, home?.itemId,
                )
            }
        }
        // 5. Mentions à vérifier (matière, pierre, promesse) : une fois par texte, toutes pièces confondues.
        articles.filter { it.status.inStock }.groupBy { WordingCheck.key(it) }.forEach { (key, same) ->
            val a = same.first()
            val hits = WordingCheck.hits(a)
            if (hits.isNotEmpty()) out += Issue(
                Kind.WORDING, "« ${a.title.take(60)} » (${same.size} fiche(s)), mention à vérifier.\n${WordingCheck.line(hits)}", a.id, null, textKey = key,
            )
        }
        return out
    }
}

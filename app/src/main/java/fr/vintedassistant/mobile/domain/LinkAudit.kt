package fr.vintedassistant.mobile.domain

/**
 * Rattachements d'achat douteux entre lignes « sœurs » : même commande, même nom chez le fournisseur, seule la
 * variante change (12 décembre : quatre bracelets « Bracelet en acier inoxydable 304… (2), (4), (6), (7) » de la
 * commande du 13 octobre, la fiche du bracelet grain de café rattachée à la variante 6 au lieu de la 2).
 *
 * Ici, seulement la logique : quelles fiches examiner, et quand un score de ressemblance (photo de la fiche contre
 * photo du fournisseur, donné par l'IA ou par une photo identique) justifie de changer le rattachement.
 */
object LinkAudit {
    /** Nom sans la variante finale entre parenthèses. */
    fun baseName(name: String): String = name.replace(Regex("\\s*\\([^()]*\\)\\s*$"), "").trim().lowercase()

    /** Variante lue à la fin du nom, « 2 » pour « … (2) », vide sinon. */
    fun variant(name: String): String = Regex("\\(([^()]*)\\)\\s*$").find(name)?.groupValues?.get(1)?.trim().orEmpty()

    fun label(item: PurchaseItem): String = listOfNotNull(
        variant(item.name).takeIf { it.isNotEmpty() }?.let { "variante $it" },
        item.sku.takeIf { it.isNotBlank() },
    ).joinToString(", ").ifEmpty { item.name.take(40) }

    /** Une fiche à examiner : sa ligne actuelle et les lignes sœurs (actuelle comprise). */
    data class Case(val articleId: Long, val current: Long, val candidates: List<Long>, val freeElsewhere: Boolean = false)

    /**
     * Fiches rattachées à une ligne qui a des sœurs, quand une sœur a une pièce libre (rattachement possible ailleurs)
     * ou quand deux fiches de sœurs différentes pourraient être inversées. Fiches retirées ignorées.
     */
    fun cases(articles: List<Article>, items: List<PurchaseItem>): List<Case> {
        val byId = items.associateBy { it.id }
        val groups = items.groupBy { it.orderId to baseName(it.name) }.values.filter { it.size > 1 }
        val siblingsOf = groups.flatMap { g -> g.map { it.id to g.map { s -> s.id } } }.toMap()
        return articles.filter { it.status != ArticleStatus.WITHDRAWN }.mapNotNull { a ->
            val current = a.purchaseItemId ?: return@mapNotNull null
            val sib = siblingsOf[current] ?: return@mapNotNull null
            val others = sib.filter { it != current }
            val freeElsewhere = others.any { (byId[it]?.remaining ?: 0) > 0 }
            val linkedElsewhere = others.any { (byId[it]?.linkedCount ?: 0) > 0 }
            if (freeElsewhere || linkedElsewhere) Case(a.id, current, sib, freeElsewhere) else null
        }.sortedByDescending { it.freeElsewhere }
    }

    sealed interface Fix {
        val articleId: Long
        /** Rattacher la fiche à une ligne sœur qui a une pièce libre. */
        data class Move(override val articleId: Long, val from: Long, val to: Long, val scoreFrom: Int, val scoreTo: Int) : Fix
        /** Deux fiches rattachées chacune à la ligne de l'autre. */
        data class Swap(override val articleId: Long, val other: Long, val itemA: Long, val itemB: Long) : Fix
    }

    const val SURE = 75
    const val GAP = 35

    /** Ligne nettement meilleure que l'actuelle d'après les scores (0 à 100), sinon null. */
    fun best(case: Case, scores: Map<Long, Int>): Long? {
        val cur = scores[case.current] ?: return null
        val (to, s) = case.candidates.filter { it != case.current }.mapNotNull { id -> scores[id]?.let { id to it } }.maxByOrNull { it.second } ?: return null
        return to.takeIf { s >= SURE && s - cur >= GAP }
    }

    /**
     * Corrections sûres : une fiche dont la meilleure ligne a une pièce libre change de ligne ; deux fiches qui
     * préfèrent chacune la ligne de l'autre sont inversées. [scores] : par fiche, score de chaque ligne candidate.
     */
    fun fixes(cases: List<Case>, scores: Map<Long, Map<Long, Int>>, items: List<PurchaseItem>): List<Fix> {
        val free = items.associate { it.id to it.remaining }.toMutableMap()
        val wants = cases.mapNotNull { c -> scores[c.articleId]?.let { s -> best(c, s)?.let { c to it } } }
        val out = mutableListOf<Fix>()
        val done = HashSet<Long>()
        // Inversions d'abord : elles ne demandent aucune pièce libre.
        for ((a, toA) in wants) {
            if (a.articleId in done) continue
            val b = wants.firstOrNull { (b, toB) -> b.articleId !in done && b.articleId != a.articleId && b.current == toA && toB == a.current }?.first ?: continue
            out += Fix.Swap(a.articleId, b.articleId, a.current, b.current)
            done += a.articleId; done += b.articleId
        }
        for ((c, to) in wants) {
            if (c.articleId in done || (free[to] ?: 0) <= 0) continue
            val s = scores.getValue(c.articleId)
            out += Fix.Move(c.articleId, c.current, to, s[c.current] ?: 0, s[to] ?: 0)
            free[to] = (free[to] ?: 0) - 1
            free[c.current] = (free[c.current] ?: 0) + 1
            done += c.articleId
        }
        return out
    }

    /** Premier rattachement : plus exigeant qu'une correction, un mauvais coût ne se voit pas ensuite. */
    const val NEW_SURE = 85
    const val NEW_GAP = 20

    private val ENGLISH_TYPES = listOf(
        "Colliers" to Regex("\\b(necklaces?|chokers?|pendants?)\\b"),
        "Bracelets" to Regex("\\b(bracelets?|bangles?)\\b"),
        "Bagues" to Regex("\\brings?\\b"),
        "Boucles d'oreilles" to Regex("\\b(earrings?|ear ?(studs?|clips?|cuffs?))\\b"),
        "Bijoux de cheville" to Regex("\\banklets?\\b"),
    )

    /** Type de bijou d'un titre français ou d'un nom anglais du fournisseur ; pendentifs et colliers confondus. */
    private fun family(name: String): String? = (JewelryCategory.guess(name)
        ?: StockLedger.normalize(name).let { n -> ENGLISH_TYPES.firstOrNull { it.second.containsMatchIn(n) }?.first })
        ?.let { if (it == "Pendentifs") "Colliers" else it }

    fun needsCost(a: Article): Boolean =
        a.purchaseItemId == null && a.costCents == 0L && a.status != ArticleStatus.WITHDRAWN && a.photos.isNotEmpty()

    /**
     * Produits achetés possibles pour une fiche sans coût : une pièce libre et un type compatible. Un seul lot par
     * produit (même code et même variante), le premier de [items] : deux achats du même bijou ne se départagent pas.
     */
    fun candidates(article: Article, items: List<PurchaseItem>): List<PurchaseItem> {
        val type = family(article.title)
        return items.filter { i ->
            val other = family(i.name)
            i.remaining > 0 && i.imageFile != null && (type == null || other == null || type == other)
        }.distinctBy { if (it.sku.isNotBlank()) "${it.sku}|${variant(it.name)}" else it.imageUrl.ifBlank { "${it.id}" } }
    }

    private fun words(name: String): Set<String> =
        StockLedger.normalize(name).split(Regex("[^a-z0-9]+")).filter { it.length >= 4 }.toSet()

    /**
     * Fiches avec un coût mais sans achat rattaché : rattachées quand un seul produit a exactement ce coût rendu, une
     * pièce libre et tous les mots du titre dans son nom. Fiche → ligne d'achat.
     */
    fun costLinks(articles: List<Article>, items: List<PurchaseItem>): Map<Long, Long> {
        val free = items.associate { it.id to it.remaining }.toMutableMap()
        val out = linkedMapOf<Long, Long>()
        // Les ventes d'abord : leur pièce est partie, c'est son coût qui compte.
        articles.filter { it.purchaseItemId == null && it.costCents > 0 && it.status != ArticleStatus.WITHDRAWN }
            .sortedWith(compareBy({ it.status != ArticleStatus.SOLD }, { it.id }))
            .forEach { a ->
                val title = words(a.title)
                if (title.size < 2) return@forEach
                val match = items.filter { it.landedUnitCents == a.costCents && words(it.name).containsAll(title) }.singleOrNull()
                    ?: return@forEach
                if ((free[match.id] ?: 0) <= 0) return@forEach
                free[match.id] = free.getValue(match.id) - 1
                out[a.id] = match.id
            }
        return out
    }

    /** Produit à rattacher, seulement s'il est nettement le meilleur et que tous les candidats ont été notés. */
    fun newLink(candidates: List<Long>, scores: Map<Long, Int>): Long? {
        if (candidates.isEmpty() || candidates.any { it !in scores }) return null
        val ranked = candidates.sortedByDescending { scores.getValue(it) }
        val first = scores.getValue(ranked[0])
        val second = ranked.getOrNull(1)?.let { scores.getValue(it) } ?: 0
        return ranked[0].takeIf { first >= NEW_SURE && first - second >= NEW_GAP }
    }

    /** Premier nombre de 0 à 100 dans la réponse de l'IA. */
    fun parseScore(text: String): Int? = Regex("\\b(100|[1-9]?\\d)\\b").find(text)?.value?.toIntOrNull()
}

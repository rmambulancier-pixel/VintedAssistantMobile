package fr.vintedassistant.mobile.domain

/**
 * Inventaire guidé (Coffre#21, étape 3) : Mickaël parcourt le stock modèle par modèle et, pour chaque finition,
 * compte les pièces qu'il a en main. Étal compare au registre et liste les écarts. Ce calcul ne modifie rien : les
 * corrections passent par la fiche stock, le parcours « Pièce sans fiche » ou la fiche, chacune confirmée à part.
 *
 * Modèle : le modèle validé (n° 13) de la majorité des fiches, sinon le nom fournisseur sans la variante. Finition :
 * métaux et couleurs de la variante achetée ([Coherence.finishOf]), pour que « Argent + Rose » d'une commande et
 * « rose argenté » d'une fiche sans achat tombent ensemble (cas B).
 */
object GuidedInventory {

    /** Une finition d'un modèle : ce qui doit être en main, et de quoi expliquer un écart. */
    data class Row(
        val key: String,
        val label: String,
        val sheets: List<StockRegister.Sheet>,
        /** Fiches sans achat du modèle, de cette finition. */
        val unlinked: List<Pair<Article, StockRegister.State>>,
    ) {
        private val pieces get() = sheets.flatMap { it.pieces }.map { it.article to it.state } + unlinked.map { it.first to it.second }

        /** Pièces sans fiche peut-être déjà vendues (jumelles, n° 15) : ni attendues, ni exclues, à vérifier. */
        val toCheck: Int get() = sheets.sumOf { s -> s.product.lots.filter { it.received }.sumOf { it.toCheck } }

        /** Attendu en main : sans annonce (hors jumelles), brouillons, en vente, réservées, colis à préparer. */
        val expected: Int get() = pieces.count { it.second.group == StockRegister.Group.IN_HAND } - toCheck

        /** Fiches en main (pas vendues), les plus probablement en trop d'abord : brouillons, puis en vente. */
        val listings: List<Article> get() = pieces.filter { it.second in UNSOLD }.mapNotNull { it.first }
            .distinctBy { it.id }.sortedBy { if (it.status == ArticleStatus.DRAFT) 0 else 1 }

        val missing: Int get() = sheets.sumOf { s -> s.product.lots.sumOf { it.missing } }
        val gone: List<Article> get() = pieces.filter { it.second.group == StockRegister.Group.GONE }.mapNotNull { it.first }
        val withdrawn: List<Article> get() = pieces.filter { it.second == StockRegister.State.WITHDRAWN }.mapNotNull { it.first }
        val image: String? get() = unlinked.firstNotNullOfOrNull { it.first.photos.firstOrNull() } ?: sheets.firstNotNullOfOrNull { it.image }
    }

    data class Model(val key: String, val title: String, val rows: List<Row>)

    private val UNSOLD = setOf(StockRegister.State.DRAFT, StockRegister.State.ONLINE, StockRegister.State.RESERVED)

    fun models(sheets: List<StockRegister.Sheet>, unlinked: List<Article>, sales: List<Sale>, parents: List<ParentModel>): List<Model> {
        val saleOf = ModelStock.lastSales(sales)
        fun modelKey(s: StockRegister.Sheet): String =
            ParentModels.parentOf(s.product.articles, parents)?.let { "m:${it.id}" } ?: ("n:" + ExpressListing.modelName(s.product.name))
        val bySheet = sheets.groupBy(::modelKey)
        // Fiche sans achat : son modèle validé, sinon le bijou du registre au titre le plus proche, sinon son titre.
        val loose = unlinked.groupBy { a ->
            a.modelId?.takeIf { id -> parents.any { it.id == id } }?.let { "m:$it" }
                ?: sheets.map { it to maxOf(StockLedger.similarity(a.title, it.title), StockLedger.similarity(a.title, it.product.name)) }
                    .filter { it.second >= 0.6 }.maxByOrNull { it.second }?.first?.let(::modelKey)
                ?: ("t:" + StockLedger.normalize(a.title))
        }
        return (bySheet.keys + loose.keys).map { key ->
            val own = bySheet[key].orEmpty()
            val items: List<Pair<StockRegister.Sheet?, Article?>> = own.map { it to null } + loose[key].orEmpty().map { null to it }
            val rows = items.groupBy { (s, a) ->
                if (s != null) Coherence.finishOf(s.variant).ifBlank { StockLedger.normalize(s.variant) } else Coherence.finishOf(a!!.title)
            }.map { (finish, items) ->
                val ss = items.mapNotNull { it.first }
                Row(
                    key = "$key|$finish",
                    label = ss.firstOrNull()?.variant?.takeIf { it.isNotBlank() } ?: finish.ifBlank { "finition non précisée" },
                    sheets = ss,
                    unlinked = items.mapNotNull { it.second }.map { it to StockRegister.stateOf(it, saleOf[it.id]) },
                )
            }.sortedBy { it.label.lowercase() }
            val title = key.takeIf { it.startsWith("m:") }?.let { k -> parents.firstOrNull { "m:${it.id}" == k }?.title }
                ?: own.firstOrNull()?.title ?: loose[key]!!.first().title
            Model(key, title, rows)
        }.filter { m -> m.rows.any { it.expected > 0 || it.toCheck > 0 || it.missing > 0 || it.gone.isNotEmpty() || it.listings.isNotEmpty() } }
            .sortedBy { StockLedger.normalize(it.title) }
    }

    /** Un écart, avec ce qu'il faut vérifier avant toute correction. */
    sealed class Gap {
        abstract val model: Model
        abstract val text: String

        /** Cas B : pièces dans une finition, fiches dans une autre du même modèle. */
        data class Finish(override val model: Model, val listed: Row, val inHand: Row, val count: Int) : Gap() {
            override val text get() = "$count pièce(s) en « ${inHand.label} » alors que les fiches sont en « ${listed.label} » : " +
                "corrige la finition de la fiche ou rattache-la à la bonne ligne d'achat."
        }

        /** Moins de pièces que de fiches ; [duplicate] : cas A, deux fiches pour une même pièce. */
        data class NoPiece(override val model: Model, val row: Row, val count: Int, val duplicate: Boolean) : Gap() {
            override val text get() = buildString {
                append("$count fiche(s) sans pièce en « ${row.label} »")
                if (duplicate) append(" : deux fiches pour une même pièce ? Garde celle en ligne ; le brouillon est sans doute en trop, ne le publie pas")
                else if (row.listings.isEmpty()) append(" : pièce(s) reçue(s) sans fiche introuvable(s), à déclarer manquante(s)")
                append(".")
            }
        }

        /** Plus de pièces en main que prévu : on cherche d'où elles viennent avant toute création (cas 1, cas C). */
        data class NoListing(override val model: Model, val row: Row, val count: Int, val hints: List<String>) : Gap() {
            override val text get() = "$count pièce(s) sans fiche en « ${row.label} » : " + hints.joinToString(" ; ") + "."
        }

        /** Jumelles à vérifier (n° 15), signalées même sans écart. */
        data class Twin(override val model: Model, val row: Row) : Gap() {
            override val text get() = "${row.toCheck} pièce(s) « ${row.label} » peut-être déjà vendue(s) sous une ligne jumelle : vérifie le sachet."
        }
    }

    /** Écarts des finitions comptées ([counted] : clé de ligne vers pièces en main) ; les autres sont ignorées. */
    fun gaps(models: List<Model>, counted: Map<String, Int>): List<Gap> = models.flatMap { m ->
        val diff = m.rows.filter { it.key in counted }.associateWith { counted.getValue(it.key) - it.expected }.toMutableMap()
        val out = mutableListOf<Gap>()
        // Cas B d'abord : un manque dans une finition et un surplus dans une autre se compensent.
        for (short in m.rows.filter { (diff[it] ?: 0) < 0 }) for (extra in m.rows.filter { (diff[it] ?: 0) > 0 }) {
            val n = minOf(-diff.getValue(short), diff.getValue(extra))
            if (n <= 0) continue
            out += Gap.Finish(m, short, extra, n)
            diff[short] = diff.getValue(short) + n
            diff[extra] = diff.getValue(extra) - n
        }
        m.rows.forEach { r ->
            val d = diff[r] ?: 0
            if (d < 0) out += Gap.NoPiece(m, r, -d, duplicate = r.listings.size >= 2 && counted.getValue(r.key) >= 1)
            if (d > 0) out += Gap.NoListing(m, r, d, hints(r))
            if (r.key in counted && r.toCheck > 0) out += Gap.Twin(m, r)
        }
        out
    }

    /** Pistes pour une pièce en plus, dans l'ordre où les vérifier : rien n'est créé avant. */
    fun hints(r: Row): List<String> = buildList {
        if (r.toCheck > 0) add("peut-être une pièce jumelle à vérifier")
        if (r.missing > 0) add("${r.missing} pièce(s) marquée(s) manquante(s) : « Finalement reçue » depuis la fiche stock")
        if (r.gone.isNotEmpty()) add("${r.gone.size} vendue(s) et partie(s) : si la pièce est revenue, c'est un retour")
        if (r.withdrawn.isNotEmpty()) add("${r.withdrawn.size} fiche(s) retirée(s) à remettre en stock")
        add("sinon, pièce jamais fichée : « Pièce sans fiche » dans le Registre")
    }

    /** Avancement gardé dans les préférences : une ligne « clé, tabulation, nombre » par finition comptée. */
    fun encode(counted: Map<String, Int>): String = counted.entries.joinToString("\n") { "${it.key}\t${it.value}" }

    fun decode(text: String?): Map<String, Int> = text.orEmpty().lineSequence().mapNotNull { line ->
        val k = line.substringBeforeLast('\t', "")
        val n = line.substringAfterLast('\t').toIntOrNull()
        if (k.isBlank() || n == null || n < 0) null else k to n
    }.toMap()
}

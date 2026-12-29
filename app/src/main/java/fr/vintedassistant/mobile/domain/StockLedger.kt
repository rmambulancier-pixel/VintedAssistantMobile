package fr.vintedassistant.mobile.domain

import java.text.Normalizer

/**
 * Lot d'un même bijou dans une commande : les pièces achetées ensemble, au même coût de revient.
 * Un bijou racheté dans une autre commande forme un second lot, avec son propre prix.
 */
data class StockLot(
    val itemId: Long,
    val orderId: Long,
    val orderRef: String,
    val supplier: String,
    val orderedAt: Long,
    val unitPriceCents: Long,
    val landedUnitCents: Long,
    val quantity: Int,
    val linkedCount: Int,
    /** Faux tant que la commande est en cours de livraison. */
    val received: Boolean = true,
    val deliveryEta: String = "",
    /** Pièces commandées jamais reçues (exclues de [quantity]). */
    val missing: Int = 0,
    /** Code produit du fournisseur (« NH53003570 »), imprimé sur l'étiquette du sachet. */
    val sku: String = "",
    /** Page du produit chez le fournisseur. */
    val productUrl: String = "",
    val imageUrl: String = "",
    /**
     * Ligne jumelle déjà vendue : même commande, même bijou (nom sans la variante), même prix, toutes ses pièces
     * ont une fiche et l'une est vendue, alors que ce lot n'a aucune fiche. Ses pièces libres sont peut-être la
     * pièce vendue lue deux fois (code étiquette différent) : à vérifier avant toute mise en vente.
     */
    val soldTwinId: Long? = null,
    /** Variante ou code étiquette de la ligne jumelle, pour la reconnaître. */
    val soldTwinLabel: String = "",
) {
    /** Pièces de ce lot qui n'ont encore aucune fiche. */
    val remaining: Int get() = (quantity - linkedCount).coerceAtLeast(0)
    /** Pièces sans fiche à vérifier (voir [soldTwinId]) : ni proposées à la vente, ni comptées « sans fiche ». */
    val toCheck: Int get() = if (soldTwinId != null) remaining else 0
    /** Pièces sans fiche sûres : prêtes à recevoir une fiche. */
    val free: Int get() = remaining - toCheck
}

/**
 * Un bijou (même nom, même variante, même photo fournisseur), toutes commandes confondues.
 * Les pièces se répartissent ainsi : sans fiche (pas encore en vente), brouillon, en vente, vendue, retirée.
 */
data class StockProduct(
    val key: String,
    val name: String,
    val imageFile: String?,
    /** Du plus ancien au plus récent : la prochaine fiche prend le plus ancien lot qui a des pièces libres. */
    val lots: List<StockLot>,
    /** Fiches rattachées à ce bijou, la plus récente d'abord. */
    val articles: List<Article>,
) {
    val bought: Int get() = lots.sumOf { it.quantity }
    /** Pièces reçues, sans fiche : prêtes à être mises en vente. */
    val notListed: Int get() = lots.filter { it.received }.sumOf { it.free }
    /** Pièces reçues sans fiche, peut-être déjà vendues sous une ligne jumelle : à vérifier. */
    val toCheck: Int get() = lots.filter { it.received }.sumOf { it.toCheck }
    /** Pièces commandées, pas encore reçues. */
    val inTransit: Int get() = lots.filter { !it.received }.sumOf { it.remaining }
    val drafts: Int get() = articles.count { it.status == ArticleStatus.DRAFT }
    val forSale: Int get() = articles.count { it.status == ArticleStatus.ONLINE || it.status == ArticleStatus.RESERVED }
    val sold: Int get() = articles.count { it.status == ArticleStatus.SOLD }
    val withdrawn: Int get() = articles.count { it.status == ArticleStatus.WITHDRAWN }

    /** Plus de fiches que de pièces achetées : un rattachement est probablement erroné. */
    val overLinked: Boolean get() = articles.size > bought

    /** Lot utilisé pour la prochaine fiche (le plus ancien qui a encore des pièces libres). */
    val nextLot: StockLot? get() = lots.firstOrNull { it.received && it.free > 0 }

    /** Vrai si le même bijou a été payé à des prix différents selon la commande. */
    val costVaries: Boolean get() = lots.map { it.landedUnitCents }.distinct().size > 1

    /**
     * Coût moyen pondéré du stock restant (1.77.0) : pièces reçues sans fiche au coût de leur lot, plus fiches en stock
     * à leur coût, divisé par leur nombre. Sert au plancher de bénéfice des fiches ; null sans stock. Le FIFO (coût du
     * lot de chaque pièce) reste celui des ventes et de l'export compta.
     */
    val weightedCostCents: Long? get() {
        val inStock = articles.filter { it.status.inStock }
        val freeLots = lots.filter { it.received && it.free > 0 }
        val n = inStock.size + freeLots.sumOf { it.free }
        if (n == 0) return null
        val total = inStock.sumOf { it.costCents } + freeLots.sumOf { it.free * it.landedUnitCents }
        return (total + n / 2) / n
    }

    /** Fiche à reprendre pour une remise en vente : la plus récente qui a un texte ou des photos. */
    val template: Article? get() = articles.firstOrNull { it.status != ArticleStatus.DRAFT && it.photos.isNotEmpty() }
        ?: articles.firstOrNull { it.description.isNotBlank() || it.photos.isNotEmpty() } ?: articles.firstOrNull()

    /** Photo à montrer : la tienne (fiche vendue ou en ligne d'abord), celle du fournisseur seulement à défaut. */
    val cover: String? get() = articles.sortedBy { it.status == ArticleStatus.DRAFT }.firstNotNullOfOrNull { it.photos.firstOrNull() } ?: imageFile
}

/** Vue d'ensemble du stock, pièce par pièce. */
data class StockOverview(
    val products: List<StockProduct>,
    /** Fiches qui ne viennent d'aucun achat enregistré (coût saisi à la main ou inconnu). */
    val unlinked: List<Article>,
) {
    val bought: Int get() = products.sumOf { it.bought }
    val notListed: Int get() = products.sumOf { it.notListed }
    val toCheck: Int get() = products.sumOf { it.toCheck }
    val drafts: Int get() = products.sumOf { it.drafts }
    val forSale: Int get() = products.sumOf { it.forSale }
    val sold: Int get() = products.sumOf { it.sold }
    val withdrawn: Int get() = products.sumOf { it.withdrawn }
    val inTransit: Int get() = products.sumOf { it.inTransit }

    /** Valeur d'achat des pièces reçues pas encore en vente. */
    val notListedValueCents: Long get() = products.sumOf { p -> p.lots.filter { it.received }.sumOf { it.free * it.landedUnitCents } }

    /** Valeur d'achat des pièces en cours de livraison. */
    val inTransitValueCents: Long get() = products.sumOf { p -> p.lots.filter { !it.received }.sumOf { it.remaining * it.landedUnitCents } }

    fun productOf(article: Article): StockProduct? =
        article.purchaseItemId?.let { id -> products.firstOrNull { p -> p.lots.any { it.itemId == id } } }
}

object StockLedger {

    /**
     * Clé d'un bijou. Avec le code produit du fournisseur : code + variante (couleur, taille), sans les
     * codes internes qui peuvent changer d'une commande à l'autre. Sans code : nom (variante comprise)
     * sans accents ni casse, plus le fichier de la photo fournisseur.
     */
    fun productKey(name: String, imageUrl: String, sku: String = ""): String {
        if (sku.isNotBlank()) return "sku:" + sku.uppercase() + "|" + variantKey(name)
        return legacyKey(name, imageUrl)
    }

    /** Variante lue entre parenthèses en fin de nom, sans les codes du type « B26081706A-P ». */
    fun variantKey(name: String): String {
        val variant = VARIANT.find(name)?.groupValues?.get(1).orEmpty()
        return normalize(variant).split(' ')
            .filter { it.isNotEmpty() && !(it.length >= 6 && it.any(Char::isDigit) && it.any(Char::isLetter)) }
            .joinToString(" ")
    }

    private val VARIANT = Regex("\\(([^()]*)\\)\\s*$")

    private fun legacyKey(name: String, imageUrl: String): String {
        val image = imageUrl.substringBefore('?').substringBefore('#').substringAfterLast('/').lowercase()
        return normalize(name) + "|" + image
    }

    // Compilées une fois : normalize est appelée des milliers de fois (comparaisons de titres).
    private val MARKS = Regex("\\p{M}+")
    private val NON_ALNUM = Regex("[^a-z0-9]+")

    fun normalize(text: String): String =
        Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
            .replace(MARKS, "")
            .replace(NON_ALNUM, " ")
            .trim()

    fun build(orders: List<PurchaseOrder>, articles: List<Article>): StockOverview {
        val byItem = articles.filter { it.purchaseItemId != null }.groupBy { it.purchaseItemId!! }
        val knownItems = HashSet<Long>()
        val groups = LinkedHashMap<String, MutableList<Pair<PurchaseOrder, PurchaseItem>>>()
        orders.sortedWith(compareBy<PurchaseOrder> { it.orderedAt }.thenBy { it.id }).forEach { order ->
            order.items.sortedBy { it.id }.forEach { item ->
                knownItems += item.id
                groups.getOrPut(productKey(item.name, item.imageUrl, item.sku)) { mutableListOf() } += order to item
            }
        }
        val twins = soldTwins(orders, byItem)
        val products = groups.map { (key, entries) ->
            val lots = entries.map { (o, i) ->
                StockLot(
                    itemId = i.id, orderId = o.id, orderRef = o.orderRef, supplier = o.supplier, orderedAt = o.orderedAt,
                    unitPriceCents = i.unitPriceCents, landedUnitCents = i.landedUnitCents,
                    quantity = i.delivered, linkedCount = byItem[i.id]?.size ?: 0,
                    received = o.received, deliveryEta = o.deliveryEta, missing = i.missing, sku = i.sku,
                    productUrl = i.productUrl, imageUrl = i.imageUrl,
                    soldTwinId = twins[i.id]?.id, soldTwinLabel = twins[i.id]?.let(::twinLabel).orEmpty(),
                )
            }
            val linked = entries.flatMap { (_, i) -> byItem[i.id].orEmpty() }
                .sortedWith(compareByDescending<Article> { it.createdAt }.thenByDescending { it.id })
            val newest = entries.last().second
            StockProduct(
                key = key,
                name = newest.name,
                imageFile = entries.asReversed().firstNotNullOfOrNull { it.second.imageFile },
                lots = lots,
                articles = linked,
            )
        }
        val unlinked = articles.filter { it.purchaseItemId == null || it.purchaseItemId !in knownItems }
        return StockOverview(products, unlinked)
    }

    /** Nom sans la variante finale entre parenthèses, normalisé. */
    fun baseName(name: String): String = normalize(name.replace(VARIANT, ""))

    private fun twinLabel(i: PurchaseItem): String = listOfNotNull(
        VARIANT.find(i.name)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }?.let { "variante $it" },
        i.sku.takeIf { it.isNotBlank() }?.let { "étiquette $it" },
    ).joinToString(", ")

    /**
     * Lignes sans aucune fiche d'une commande reçue dont une ligne jumelle (même bijou sans la variante, même prix
     * payé) a toutes ses pièces rattachées, dont au moins une vendue. Sur la version 1.54.0, une pièce vendue s'est
     * ainsi retrouvée comptée une seconde fois « reçue sans fiche », sous un autre code étiquette. Clé : ligne à
     * vérifier ; valeur : ligne jumelle vendue.
     */
    fun soldTwins(orders: List<PurchaseOrder>, byItem: Map<Long, List<Article>>): Map<Long, PurchaseItem> {
        val out = HashMap<Long, PurchaseItem>()
        orders.filter { it.received }.forEach { o ->
            o.items.groupBy { baseName(it.name) to it.unitPriceCents }.values.filter { it.size > 1 }.forEach { g ->
                val sold = g.sortedBy { it.id }.firstOrNull { i ->
                    val linked = byItem[i.id].orEmpty()
                    i.delivered > 0 && linked.size >= i.delivered && linked.any { it.status == ArticleStatus.SOLD }
                } ?: return@forEach
                g.filter { it.id != sold.id && it.delivered > 0 && byItem[it.id].isNullOrEmpty() }.forEach { out[it.id] = sold }
            }
        }
        return out
    }

    /**
     * Ressemblance entre un titre de fiche et un nom de produit fournisseur (0 à 1),
     * pour proposer d'abord les achats les plus probables lors d'un rattachement.
     */
    fun similarity(a: String, b: String): Double {
        val wa = words(a)
        val wb = words(b)
        if (wa.isEmpty() || wb.isEmpty()) return 0.0
        val common = wa.count { it in wb }
        return common.toDouble() / minOf(wa.size, wb.size)
    }

    private val STOP = setOf("avec", "pour", "dans", "style", "femme", "homme", "unisexe", "plaque", "acier", "inoxydable")

    private fun words(s: String): Set<String> =
        normalize(s).split(' ').filter { it.length >= 4 && it !in STOP }.map { it.removeSuffix("s") }.toSet()
}

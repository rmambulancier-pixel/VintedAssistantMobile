package fr.vintedassistant.mobile.domain

/**
 * État d'un exemplaire physique, déduit de sa fiche et de sa vente : aucune colonne en base (issue #5, étape 2).
 * « En réserve » : en main, sans annonce (brouillon ou pièce reçue sans fiche).
 */
enum class PieceState(val label: String) {
    RESERVE("En réserve"),
    LISTED("En annonce"),
    HELD("Réservé acheteur"),
    SOLD("Vendu"),
    SHIPPED("Expédié"),
    WITHDRAWN("Retiré"),
}

/**
 * Vue du stock par modèle, sans migration (issue #5, étape 1). Un modèle regroupe les exemplaires d'un même bijou :
 * d'abord par produit acheté (code fournisseur, voir [StockLedger.productKey]), puis par titre normalisé pour les
 * fiches sans achat lié. Une fiche sans achat dont le titre est celui d'un produit rejoint ce produit.
 */
object ModelStock {
    const val WINDOW_DAYS = 30

    data class Model(
        val key: String,
        val title: String,
        val imageFile: String?,
        /** Fiches du modèle. */
        val pieces: List<Article>,
        /** Pièces reçues sans fiche (en réserve, pas encore décrites). */
        val unlisted: Int,
        /** Pièces commandées, pas encore reçues. */
        val inTransit: Int,
        val reserve: Int,
        val listed: Int,
        /** Exemplaires en annonce par plateforme, dans l'ordre de [MultiListing.PLATFORMS]. */
        val listedOn: List<Pair<String, Int>>,
        val held: Int,
        val sold: Int,
        val shipped: Int,
        /** Ventes des [WINDOW_DAYS] derniers jours (annulées exclues). */
        val recentSales: Int,
        /** Points de prix à vérifier : annonce sans prix, prix différents sur une même plateforme. */
        val priceIssues: List<String>,
    ) {
        /** Exemplaires encore vendables : en réserve ou en annonce. */
        val available: Int get() = reserve + listed

        /** Jours de stock au rythme des [WINDOW_DAYS] derniers jours ; null sans vente récente. */
        val coverageDays: Int? get() = if (recentSales == 0) null else available * WINDOW_DAYS / recentSales
    }

    fun stateOf(a: Article, sale: Sale?): PieceState = when (a.status) {
        ArticleStatus.DRAFT -> PieceState.RESERVE
        ArticleStatus.ONLINE -> PieceState.LISTED
        ArticleStatus.RESERVED -> PieceState.HELD
        ArticleStatus.WITHDRAWN -> PieceState.WITHDRAWN
        // Vente importée sans suivi : terminée, donc partie.
        ArticleStatus.SOLD -> if (sale?.shippingStatus == ShippingStatus.TO_SHIP) PieceState.SOLD else PieceState.SHIPPED
    }

    /** Dernière vente non annulée de chaque fiche. */
    fun lastSales(sales: List<Sale>): Map<Long, Sale> =
        sales.filter { it.articleId != null && it.counted }.groupBy { it.articleId!! }.mapValues { (_, l) -> l.maxBy { it.soldAt } }

    private fun titleKey(title: String) = "titre:" + StockLedger.normalize(title)

    /** [listings] : annonces, Vinted d'avant le suivi comprises ([MultiListing.withVinted]) ; seules les vivantes comptent. */
    fun build(stock: StockOverview, listings: List<PlatformListing>, sales: List<Sale>, now: Long): List<Model> {
        val byTitle = HashMap<String, String>()
        stock.products.forEach { p -> p.articles.forEach { byTitle.putIfAbsent(titleKey(it.title), p.key) } }
        val extra = stock.unlinked.groupBy { byTitle[titleKey(it.title)] ?: titleKey(it.title) }
        val live = listings.filter { it.live }.groupBy { it.articleId }
        val last = lastSales(sales)
        val since = now - WINDOW_DAYS * DAY_MS
        val recent = sales.filter { it.counted && it.dateKnown && it.articleId != null && it.soldAt >= since }.groupBy { it.articleId!! }

        fun model(key: String, title: String, image: String?, pieces: List<Article>, unlisted: Int, inTransit: Int): Model {
            val states = pieces.groupBy { stateOf(it, last[it.id]) }
            fun n(s: PieceState) = states[s].orEmpty().size
            val onSale = states[PieceState.LISTED].orEmpty()
            val listedOn = MultiListing.PLATFORMS.map { p ->
                p.label to onSale.count { a -> live[a.id].orEmpty().any { SalePlatform.of(it.platform) == p } }
            }.filter { it.second > 0 }
            return Model(
                key, title, image, pieces, unlisted, inTransit,
                reserve = unlisted + n(PieceState.RESERVE), listed = onSale.size, listedOn = listedOn,
                held = n(PieceState.HELD), sold = n(PieceState.SOLD), shipped = n(PieceState.SHIPPED),
                recentSales = pieces.sumOf { recent[it.id].orEmpty().size },
                priceIssues = priceIssues(pieces.filter { it.status.inStock }, live),
            )
        }

        val linked = stock.products.map { p ->
            val pieces = p.articles + extra[p.key].orEmpty()
            val t = p.template?.title?.takeIf { it.isNotBlank() } ?: p.name
            model(p.key, t, p.template?.photos?.firstOrNull() ?: p.imageFile, pieces, p.notListed, p.inTransit)
        }
        val loose = extra.filterKeys { k -> stock.products.none { it.key == k } }.map { (k, pieces) ->
            val first = pieces.minBy { it.id }
            model(k, first.title, pieces.firstNotNullOfOrNull { it.photos.firstOrNull() }, pieces, 0, 0)
        }
        return (linked + loose)
            .filter { it.pieces.isNotEmpty() || it.unlisted > 0 || it.inTransit > 0 }
            .sortedWith(compareByDescending<Model> { it.recentSales }.thenBy { StockLedger.normalize(it.title) })
    }

    /** Prix effectif d'une annonce : le sien, sinon celui de la fiche. */
    private fun priceOf(l: PlatformListing, a: Article): Long = l.priceCents ?: a.priceCents

    fun priceIssues(inStock: List<Article>, live: Map<Long, List<PlatformListing>>): List<String> {
        val rows = inStock.flatMap { a -> live[a.id].orEmpty().map { it to a } }
        val out = mutableListOf<String>()
        val noPrice = rows.filter { (l, a) -> priceOf(l, a) <= 0 }
        if (noPrice.isNotEmpty()) {
            out += "${noPrice.size} annonce(s) sans prix (" + noPrice.map { it.first.platform }.distinct().joinToString(", ") + ")"
        }
        rows.filter { (l, a) -> priceOf(l, a) > 0 }.groupBy { SalePlatform.of(it.first.platform) }.forEach { (p, list) ->
            val prices = list.map { (l, a) -> priceOf(l, a) }.distinct().sorted()
            if (prices.size > 1) out += "Prix différents sur ${p.label} : " + prices.joinToString(", ") { Money.formatEuros(it) }
        }
        return out
    }

    /**
     * Alerte après une vente (issue #5, étape 4), calculée une fois la vente enregistrée (les autres annonces
     * de la pièce sont à retirer, voir [ListingHandover]). Sur la plateforme de la vente, l'annonce est partie avec la pièce :
     * s'il reste des exemplaires en réserve et qu'aucun autre n'y est en annonce, il faut en remettre un en ligne.
     * Une seule annonce par modèle et par plateforme : Vinted et Opla sanctionnent les doublons. Null hors modèle connu.
     */
    fun afterSale(models: List<Model>, listings: List<PlatformListing>, articleId: Long, platform: String): String? {
        val m = models.firstOrNull { md -> md.pieces.any { it.id == articleId } } ?: return null
        val p = SalePlatform.of(platform)
        val ids = m.pieces.filter { it.id != articleId && it.status.inStock }.map { it.id }.toSet()
        val stillListed = listings.any { it.live && it.articleId in ids && SalePlatform.of(it.platform) == p }
        val name = "« ${m.title.take(50)} »"
        return when {
            stillListed -> null
            m.reserve > 0 -> "Modèle $name : ${m.reserve} en réserve. Remets une annonce en ligne sur ${p.label} (une seule par modèle)."
            m.inTransit > 0 -> "Modèle $name : plus rien en réserve, ${m.inTransit} en réassort. Annonce sur ${p.label} à remettre à réception."
            m.listed == 0 && m.held == 0 -> "Modèle $name : plus aucun exemplaire en stock."
            else -> null
        }
    }

    /** Raccourci pour les appelants : modèles calculés puis alerte. */
    fun afterSale(stock: StockOverview, listings: List<PlatformListing>, sales: List<Sale>, articleId: Long, platform: String, now: Long): String? =
        afterSale(build(stock, listings, sales, now), listings, articleId, platform)
}

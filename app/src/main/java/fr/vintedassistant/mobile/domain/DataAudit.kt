package fr.vintedassistant.mobile.domain

import java.time.Instant
import java.time.ZoneId

/**
 * Contrôle de cohérence des données, lisible par l'utilisateur et transmissible pour un diagnostic.
 * Rien n'est corrigé ici : le rapport dit seulement ce qui mérite d'être vérifié.
 */
object DataAudit {

    data class Finding(val title: String, val lines: List<String>)

    /** Fiches en ligne dont on ne sait pas où est l'annonce (aucun lien, aucune plateforme enregistrée). */
    const val SHARED_VINTED = "Vrais doublons : plusieurs fiches pour la même annonce Vinted"
    const val PLACEHOLDER = "Fiches créées par l'import pour une annonce au titre illisible"
    const val ONLINE_UNKNOWN = "Fiches « En ligne » sans annonce reliée : où sont-elles en vente ?"

    fun findings(articles: List<Article>, sales: List<Sale>, stock: StockOverview?, listings: List<PlatformListing> = emptyList()): List<Finding> {
        val out = mutableListOf<Finding>()
        val byItem = articles.filter { VintedLinks.itemId(it.vintedUrl) != null }.groupBy { VintedLinks.itemId(it.vintedUrl)!! }
        byItem.filter { it.value.size > 1 }.takeIf { it.isNotEmpty() }?.let { dup ->
            out += Finding(
                SHARED_VINTED,
                dup.map { (id, list) -> "annonce $id : fiches ${list.joinToString { "#${it.id} « ${it.title.take(50)} » (${it.status.label})" }}" },
            )
        }
        // Une vente annulée ne tient plus la pièce : une fiche « Vendu » sans vente comptée est une erreur.
        val soldWithoutSale = articles.filter { it.status == ArticleStatus.SOLD && sales.none { s -> s.articleId == it.id && s.counted } }
        if (soldWithoutSale.isNotEmpty()) {
            out += Finding("Fiches « Vendu » sans vente enregistrée", soldWithoutSale.map { "#${it.id} « ${it.title.take(60)} »" })
        }
        // Une vente annulée puis une nouvelle vente du même bijou est normale (27 novembre, collier tennis) : seules
        // les ventes non annulées comptent.
        val multiSales = sales.filter { it.articleId != null && it.counted }.groupBy { it.articleId!! }.filter { it.value.size > 1 }
        if (multiSales.isNotEmpty()) {
            out += Finding("Fiches avec plusieurs ventes", multiSales.map { (id, list) -> "fiche #$id : ${list.size} ventes" })
        }
        val undated = sales.filter { !it.dateKnown }
        if (undated.isNotEmpty()) {
            out += Finding("Ventes sans date (comptées depuis le début, pas dans le mois)", undated.map { "« ${it.title.take(60)} » ${Money.formatEuros(it.salePriceCents)}" })
        }
        // En ligne sans annonce connue : ni lien Vinted, ni annonce enregistrée sur une autre plateforme (Leboncoin…).
        val elsewhere = listings.filter { it.live && SalePlatform.of(it.platform) != SalePlatform.VINTED }.map { it.articleId }.toSet()
        val onlineNoLink = articles.filter {
            (it.status == ArticleStatus.ONLINE || it.status == ArticleStatus.RESERVED) && it.vintedUrl.isBlank() && it.id !in elsewhere
        }
        if (onlineNoLink.isNotEmpty()) {
            out += Finding(ONLINE_UNKNOWN, onlineNoLink.map { "#${it.id} « ${it.title.take(60)} »" })
        }
        val zeroCostSales = sales.filter { it.counted && it.costCents == 0L && it.articleId != null }
        if (zeroCostSales.isNotEmpty()) {
            out += Finding("Ventes sans coût d'achat (bénéfice surestimé)", zeroCostSales.map { "fiche #${it.articleId} « ${it.title.take(60)} » ${Money.formatEuros(it.salePriceCents)}" })
        }
        val placeholders = articles.filter { ImportReconcile.unread(it.title) && it.costCents == 0L && it.purchaseItemId == null && it.status.inStock }
        if (placeholders.isNotEmpty()) {
            out += Finding(PLACEHOLDER, placeholders.map { "#${it.id} « ${it.title.take(60)} » ${Money.formatEuros(it.priceCents)} (${it.status.label})" })
        }
        val noCost = articles.filter { it.costCents == 0L && it.status != ArticleStatus.WITHDRAWN && it !in placeholders }
        if (noCost.isNotEmpty()) {
            out += Finding("Fiches sans coût d'achat (marges surestimées)", noCost.map { "#${it.id} « ${it.title.take(60)} » (${it.status.label})" })
        }
        if (stock != null && stock.bought > 0) {
            val byId = articles.associateBy { it.id }
            val noFiche = sales.filter { it.counted && it.articleId == null }
            if (noFiche.isNotEmpty()) {
                out += Finding("Ventes sans fiche (achat et coût inconnus)", noFiche.map { "« ${it.title.take(60)} » ${Money.formatEuros(it.salePriceCents)}" })
            }
            val orphan = sales.filter { it.counted && it.articleId != null && byId[it.articleId]?.purchaseItemId == null }
            if (orphan.isNotEmpty()) {
                out += Finding("Ventes sans achat rattaché (coût d'achat à vérifier)", orphan.map { "fiche #${it.articleId} « ${it.title.take(60)} » ${Money.formatEuros(it.salePriceCents)}" })
            }
        }
        stock?.products?.filter { it.overLinked }?.takeIf { it.isNotEmpty() }?.let { list ->
            out += Finding("Achats avec plus de fiches que de pièces", list.map { "« ${it.name.take(60)} » : ${it.articles.size} fiches pour ${it.bought} pièce(s)" })
        }
        return out
    }

    fun report(
        appVersion: String,
        now: Long,
        articles: List<Article>,
        sales: List<Sale>,
        stock: StockOverview?,
        zone: ZoneId = ZoneId.of("Europe/Paris"),
        /** Annonces par plateforme (Vinted compris) : sans elles, une fiche en vente ailleurs passerait pour perdue. */
        listings: List<PlatformListing> = emptyList(),
    ): String = buildString {
        val date = Instant.ofEpochMilli(now).atZone(zone)
        appendLine("Étal $appVersion : rapport du ${date.toLocalDate()} à ${date.toLocalTime().withNano(0)}")
        appendLine("Aucun pseudo d'acheteur, aucun message, aucune adresse dans ce fichier.")
        appendLine()
        appendLine("FICHES (${articles.size})")
        ArticleStatus.entries.forEach { s -> articles.count { it.status == s }.takeIf { it > 0 }?.let { appendLine("- ${s.label} : $it") } }
        appendLine()
        val dated = sales.filter { it.dateKnown }
        appendLine("VENTES (${sales.size}) : ${Money.formatEuros(sales.sumOf { it.salePriceCents })}")
        ShippingStatus.entries.forEach { st -> sales.count { it.shippingStatus == st }.takeIf { it > 0 }?.let { appendLine("- ${st.label.lowercase()} : $it") } }
        appendLine("- datées : ${dated.size}, sans date : ${sales.size - dated.size}")
        dated.groupBy { Instant.ofEpochMilli(it.soldAt).atZone(zone).toLocalDate().withDayOfMonth(1) }.toSortedMap().forEach { (month, list) ->
            appendLine("- ${month.year}-${month.monthValue.toString().padStart(2, '0')} : ${list.size} vente(s), ${Money.formatEuros(list.sumOf { it.salePriceCents })}")
        }
        val counted = sales.filter { it.counted }
        if (counted.isNotEmpty()) {
            appendLine()
            appendLine("VENTES PAR PLATEFORME (hors annulées)")
            counted.groupBy { SalePlatform.of(it.platform).label }.toSortedMap().forEach { (p, list) ->
                appendLine("- $p : ${list.size} vente(s), ${Money.formatEuros(list.sumOf { it.salePriceCents })}")
            }
            val packaging = counted.sumOf { it.packagingCents }
            if (packaging > 0) appendLine("- emballages comptés dans les ventes : ${Money.formatEuros(packaging)}")
        }
        val live = listings.filter { it.live }
        if (live.isNotEmpty()) {
            appendLine()
            appendLine("ANNONCES EN LIGNE PAR PLATEFORME")
            live.groupBy { SalePlatform.of(it.platform).label }.toSortedMap().forEach { (p, list) ->
                appendLine("- $p : ${list.size} pièce(s)" + (if (SalePlatform.of(p) == SalePlatform.EBAY) " dans ${list.map { it.sku.ifBlank { "#" + it.articleId } }.distinct().size} annonce(s)" else ""))
            }
            val multi = live.groupBy { it.articleId }.count { it.value.size > 1 }
            if (multi > 0) appendLine("- pièces en ligne sur plusieurs plateformes : $multi")
        }
        if (stock != null && stock.bought > 0) {
            appendLine()
            appendLine("STOCK (pièces achetées : ${stock.bought})")
            appendLine("- en réassort (commandées, pas encore arrivées) : ${stock.inTransit}")
            appendLine("- reçues, pas encore en vente : ${stock.notListed}")
            appendLine("- en brouillon : ${stock.drafts}")
            appendLine("- en ligne ou réservées : ${stock.forSale}")
            appendLine("- vendues : ${stock.sold}")
            appendLine("- fiches sans achat rattaché : ${stock.unlinked.size}")
        }
        val findings = findings(articles, sales, stock, listings)
        appendLine()
        appendLine(if (findings.isEmpty()) "POINTS À VÉRIFIER : aucun" else "POINTS À VÉRIFIER (${findings.size})")
        findings.forEach { f ->
            appendLine()
            appendLine("${f.title} (${f.lines.size})")
            f.lines.forEach { appendLine("  - $it") }
        }
    }
}

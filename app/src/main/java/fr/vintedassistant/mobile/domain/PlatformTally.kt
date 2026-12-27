package fr.vintedassistant.mobile.domain

/**
 * Annonces en ligne par plateforme, comptées comme chaque plateforme les compte : une annonce eBay à plusieurs
 * pièces compte une fois, deux fiches reliées à la même annonce Vinted aussi. Le bilan du stock montre ces nombres
 * (ceux que l'appli de la plateforme affiche) ; la comparaison liste chaque annonce, pour la retrouver dans l'appli
 * de la plateforme ou constater qu'elle n'y est plus.
 */
object PlatformTally {
    /** Une annonce telle qu'Étal la croit en ligne, avec ses fiches (plusieurs pour une annonce eBay groupée). */
    data class Entry(
        val platform: SalePlatform,
        val key: String,
        val articleIds: List<Long>,
        val title: String,
        val photo: String?,
        val url: String,
        val priceCents: Long?,
        /** Mise en ligne de l'annonce (la plus ancienne de ses lignes). */
        val since: Long,
        /** Offre eBay (vide ailleurs). */
        val offerId: String,
        val sku: String,
        /** Fiches de l'annonce déjà vendues : l'annonce est à retirer (ou sa quantité à baisser). */
        val soldIds: List<Long>,
    ) {
        /** Pièces encore à vendre sur cette annonce. */
        val pieces: Int get() = articleIds.size - soldIds.size
    }

    data class Tally(val platform: SalePlatform, val entries: List<Entry>) {
        val listings: Int get() = entries.size
        val pieces: Int get() = entries.sumOf { it.pieces }
        val toRemove: Int get() = entries.count { it.soldIds.isNotEmpty() }
    }

    /**
     * Une entrée par plateforme où au moins une annonce est en ligne (et pour chacune de [always], même à zéro, pour
     * que toutes les plateformes aient leur encadré), dans l'ordre Vinted, Leboncoin, eBay, Opla, Depop ; les
     * annonces de chacune de la plus récente à la plus ancienne. Les fiches retirées de la vente ne comptent pas.
     */
    fun of(articles: List<Article>, listings: List<PlatformListing>, always: List<SalePlatform> = emptyList()): List<Tally> {
        val byId = articles.associateBy { it.id }
        // Lignes enregistrées seulement (comme le bilan et le rapport) : une ligne Vinted « déduite » de la fiche
        // compterait une annonce retirée dont la fiche garde son lien.
        val rows = listings.filter { it.live && byId[it.articleId]?.status?.let { s -> s != ArticleStatus.WITHDRAWN } == true }
        val platforms = (MultiListing.PLATFORMS + rows.map { SalePlatform.of(it.platform) }).distinct()
        return platforms.mapNotNull { p ->
            val mine = rows.filter { SalePlatform.of(it.platform) == p }
            if (mine.isEmpty()) return@mapNotNull if (p in always) Tally(p, emptyList()) else null
            val entries = mine.groupBy { keyOf(it, byId.getValue(it.articleId)) }.map { (key, group) ->
                val pieces = group.map { byId.getValue(it.articleId) }.distinctBy { it.id }
                val lead = pieces.firstOrNull { it.status != ArticleStatus.SOLD } ?: pieces.first()
                val first = group.minBy { it.publishedAt }
                Entry(
                    platform = p,
                    key = key,
                    articleIds = pieces.map { it.id },
                    title = lead.title,
                    photo = pieces.firstNotNullOfOrNull { it.photos.firstOrNull() },
                    url = urlOf(group.first(), lead),
                    priceCents = group.firstNotNullOfOrNull { it.priceCents } ?: lead.priceCents,
                    since = first.publishedAt,
                    offerId = group.firstOrNull { it.externalId.isNotBlank() }?.externalId.orEmpty(),
                    sku = group.firstOrNull { it.sku.isNotBlank() }?.sku.orEmpty(),
                    soldIds = pieces.filter { it.status == ArticleStatus.SOLD }.map { it.id },
                )
            }.sortedWith(compareByDescending<Entry> { it.soldIds.isNotEmpty() }.thenByDescending { it.since })
            Tally(p, entries)
        }
    }

    /** Pourquoi la somme des plateformes dépasse le nombre de pièces, ou null si aucune pièce n'est annoncée deux fois. */
    fun overlap(tallies: List<Tally>): String? {
        val places = tallies.flatMap { t -> t.entries.flatMap { e -> (e.articleIds - e.soldIds.toSet()).map { it to t.platform } } }.distinct()
        val multi = places.groupingBy { it.first }.eachCount().count { it.value > 1 }
        return if (multi == 0) null else (if (multi == 1) "1 pièce est" else "$multi pièces sont") + " sur plusieurs plateformes : ne pas additionner les cases."
    }

    /**
     * Que faire d'une annonce dont la pièce est vendue, selon la plateforme. Leboncoin : la mettre en pause (on la
     * réactive au réassort) plutôt que la supprimer. Opla : la repasser en brouillon, même déjà publiée. Ailleurs :
     * la retirer. Dans Étal, les trois sortent l'annonce des annonces en ligne ; la fiche reste.
     */
    data class Withdraw(val tile: String, val line: String, val button: String, val confirm: String, val ok: String)

    fun withdraw(platform: SalePlatform, restockPlanned: Boolean = false): Withdraw = when (platform) {
        SalePlatform.LEBONCOIN -> Withdraw(
            tile = "à mettre en pause",
            line = if (restockPlanned) "Vendue : à mettre en pause sur Leboncoin (réassort prévu)" else "Vendue : à mettre en pause sur Leboncoin (ou supprimer, sans réassort)",
            button = "En pause",
            confirm = "Annonce mise en pause sur Leboncoin ? Elle sort des annonces en ligne d'Étal ; la fiche reste. Au réassort, réactive-la et partage son lien vers Étal.",
            ok = "Oui, en pause",
        )
        SalePlatform.OPLA -> Withdraw(
            tile = "à passer en brouillon",
            line = "Vendue : à repasser en brouillon sur Opla",
            button = "En brouillon",
            confirm = "Annonce repassée en brouillon sur Opla ? Elle sort des annonces en ligne d'Étal ; la fiche reste.",
            ok = "Oui, en brouillon",
        )
        else -> Withdraw(
            tile = "à retirer",
            line = "Vendue : à retirer de ${platform.label}",
            button = "N'y est plus",
            confirm = "Sortir cette annonce d'Étal ? La fiche reste en stock, en vente ailleurs ou en brouillon.",
            ok = "Oui, elle n'y est plus",
        )
    }

    /** « Retire-la de eBay et mets-la en pause sur Leboncoin. » : ce qu'il reste à faire après une vente. */
    fun reminder(platforms: List<String>): String? {
        val parts = platforms.map { SalePlatform.of(it).let { p -> p to it } }.distinctBy { it.first }.map { (p, label) ->
            when (p) {
                SalePlatform.LEBONCOIN -> "mets-la en pause sur Leboncoin"
                SalePlatform.OPLA -> "repasse-la en brouillon sur Opla"
                else -> "retire-la de $label"
            }
        }
        if (parts.isEmpty()) return null
        val text = if (parts.size == 1) parts[0] else parts.dropLast(1).joinToString(", ") + " et " + parts.last()
        return text.replaceFirstChar { it.uppercase() } + "."
    }

    /** Bouton « c'est fait » d'une annonce encore en ligne après une vente. */
    fun done(platform: SalePlatform): String = when (platform) {
        SalePlatform.LEBONCOIN -> "En pause"
        SalePlatform.OPLA -> "En brouillon"
        else -> "C'est retiré"
    }

    /** « Vinted 7 · Leboncoin 9 · eBay 11 » : annonces par plateforme. */
    fun label(tallies: List<Tally>): String = tallies.joinToString(" · ") { "${it.platform.label} ${it.listings}" }

    private fun keyOf(row: PlatformListing, a: Article): String = when (SalePlatform.of(row.platform)) {
        SalePlatform.EBAY -> row.externalId.ifBlank { row.sku }.ifBlank { row.url }.ifBlank { "fiche-${a.id}" }
        // Le lien de la fiche est celui que Vinted intégré met à jour à chaque republication : il prime.
        SalePlatform.VINTED -> VintedLinks.itemId(a.vintedUrl.ifBlank { row.url })?.let { "vinted-$it" } ?: "fiche-${a.id}"
        else -> row.url.ifBlank { "fiche-${a.id}" }
    }

    private fun urlOf(row: PlatformListing, a: Article): String = when (SalePlatform.of(row.platform)) {
        SalePlatform.VINTED -> a.vintedUrl.ifBlank { row.url }
        else -> row.url
    }
}

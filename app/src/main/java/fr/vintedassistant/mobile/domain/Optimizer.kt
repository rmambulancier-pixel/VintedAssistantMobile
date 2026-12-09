package fr.vintedassistant.mobile.domain

/**
 * Optimiseur d'annonce, sans service extérieur : trois titres à partir des mots-clés de l'utilisateur, fourchette de
 * prix tirée de ses ventes, variantes de description par plateforme, conseils de cohérence des photos.
 * Tout est une proposition : l'utilisateur choisit et applique.
 */
object Optimizer {
    // ---------- Prix ----------

    data class PriceRange(val lowCents: Long, val medianCents: Long, val highCents: Long, val count: Int, val basis: String)

    private fun round50(c: Long) = (c + 25) / 50 * 50

    private fun quantile(sorted: List<Long>, p: Double): Long {
        val pos = (sorted.size - 1) * p
        val i = pos.toInt()
        val frac = pos - i
        return if (i + 1 < sorted.size) (sorted[i] + (sorted[i + 1] - sorted[i]) * frac).toLong() else sorted[i]
    }

    /**
     * Fourchette (quartiles) des ventes de modèles proches (même type de bijou, titres ressemblants) ; à moins de 3
     * ventes proches, celles du même type de bijou. Null sans historique utile.
     */
    fun priceRange(article: Article, sales: List<Sale>): PriceRange? {
        val type = JewelryCategory.of(article.category, article.title)
        val sameType = sales.filter { it.counted && it.salePriceCents > 0 && JewelryCategory.of(it.category, it.title) == type }
        val close = sameType.filter { StockLedger.similarity(it.title, article.title) >= 0.5 }
        val (pool, basis) = when {
            close.size >= 3 -> close to "${close.size} ventes de modèles proches"
            sameType.size >= 3 -> sameType to "${sameType.size} ventes de ${type.lowercase()}"
            close.isNotEmpty() -> close to "${close.size} vente${if (close.size > 1) "s" else ""} de modèles proches (peu de recul)"
            else -> return null
        }
        val p = pool.map { it.salePriceCents }.sorted()
        return PriceRange(round50(quantile(p, 0.25)), round50(quantile(p, 0.5)), round50(quantile(p, 0.75)), p.size, basis)
    }

    // ---------- Titres ----------

    /** Mots-clés de l'utilisateur (un par ligne ou séparés par des virgules), sans doublons. */
    fun parseKeywords(text: String): List<String> =
        text.split('\n', ',', ';').map { it.trim() }.filter { it.length >= 2 }.distinctBy { StockLedger.normalize(it) }

    private fun cap(s: String) = s.trim().replaceFirstChar { it.uppercase() }

    private fun clip(s: String, max: Int): String {
        val t = s.replace(Regex("\\s+"), " ").trim()
        if (t.length <= max) return t
        val cut = t.take(max + 1).substringBeforeLast(' ')
        return cut.trimEnd(' ', '-', ',', '·')
    }

    /** Mots-clés qui conviennent à la fiche : présents dans sa catégorie, son titre, sa description ou ses mots-clés. */
    fun relevant(article: Article, keywords: List<String>): List<String> {
        val hay = StockLedger.normalize(listOf(article.title, article.category, article.description, article.keywords, article.color).joinToString(" "))
        return keywords.filter { k ->
            val words = StockLedger.normalize(k).split(' ').filter { it.length >= 3 }
            words.isNotEmpty() && words.all { hay.contains(it) }
        }
    }

    /**
     * Trois titres différents : titre de la fiche enrichi d'un mot-clé absent, mots-clés en tête, et au moins une
     * version de 50 caractères au plus pour Vinted.
     */
    fun titles(article: Article, keywords: List<String>): List<String> {
        val base = article.title.trim()
        val baseNorm = StockLedger.normalize(base)
        val kw = relevant(article, keywords)
        val missing = kw.filter { !baseNorm.contains(StockLedger.normalize(it)) }
        val details = listOf(article.color, article.brand.takeIf { it.isNotBlank() && !it.equals("sans marque", true) })
            .mapNotNull { it?.trim()?.takeIf { s -> s.isNotEmpty() && !baseNorm.contains(StockLedger.normalize(s)) } }
        val t1 = clip(listOf(base, missing.firstOrNull()).filterNotNull().joinToString(" · "), Article.TITLE_MAX_LENGTH)
        val lead = kw.take(2).joinToString(" ").ifBlank { JewelryCategory.of(article.category, base).removeSuffix("s") }
        val rest = base.split(' ').filter { w -> !StockLedger.normalize(lead).split(' ').contains(StockLedger.normalize(w)) }.joinToString(" ")
        val t2 = clip(cap("$lead ${(details + rest).joinToString(" ")}"), Article.TITLE_MAX_LENGTH)
        val t3 = clip(cap(base), 50)
        // Candidats de secours, dans l'ordre, pour toujours avoir trois titres différents.
        val spare = listOf(
            clip(cap("$base ${details.joinToString(" ")}"), 50),
            clip(cap("$lead $base"), 50),
            clip(cap(listOf(base, article.condition.takeIf { it.isNotBlank() }).filterNotNull().joinToString(" · ")), Article.TITLE_MAX_LENGTH),
            clip(cap("$base · ${JewelryCategory.of(article.category, base).lowercase()}"), Article.TITLE_MAX_LENGTH),
        )
        val list = (listOf(t1, t2, t3) + spare).map { cap(it) }.filter { it.isNotBlank() }
            .distinctBy { StockLedger.normalize(it) }.take(3)
        // Au moins un titre de 50 caractères au plus (Vinted coupe au-delà dans les résultats).
        return if (list.any { it.length <= 50 }) list else list.dropLast(1) + t3
    }

    // ---------- Descriptions par plateforme ----------

    private val HASHTAG_LINE = Regex("^\\s*(#\\S+\\s*)+$")

    private fun lines(article: Article): List<String> =
        article.description.lines().map { it.trim() }.filter { it.isNotEmpty() && !HASHTAG_LINE.matches(it) }

    private fun specs(article: Article): List<String> = listOfNotNull(
        article.condition.takeIf { it.isNotBlank() }?.let { "État : $it" },
        article.color.takeIf { it.isNotBlank() }?.let { "Couleur : $it" },
        article.size.takeIf { it.isNotBlank() }?.let { "Taille : $it" },
        article.brand.takeIf { it.isNotBlank() }?.let { "Marque : $it" },
    )

    /**
     * Description adaptée : Vinted structurée (deux puces au plus et hashtags gardés), Opla sans hashtags ni puces,
     * eBay en caractéristiques puis texte, Leboncoin courte. Le fond ne change pas : seule la mise en forme varie.
     */
    fun description(article: Article, platform: SalePlatform): String {
        val body = lines(article)
        val tags = article.description.lines().filter { HASHTAG_LINE.matches(it) }.joinToString(" ") { it.trim() }
        val s = specs(article)
        return when (platform) {
            SalePlatform.VINTED -> buildString {
                appendLine("✨ ${article.title}"); appendLine()
                body.forEach { appendLine(it) }
                if (s.isNotEmpty()) { appendLine(); s.forEach { appendLine("• $it") } }
                appendLine(); append("📦 Envoi soigné et rapide.")
                if (tags.isNotBlank()) { appendLine(); appendLine(); append(tags) }
            }
            SalePlatform.EBAY -> buildString {
                s.forEach { appendLine(it) }
                if (s.isNotEmpty()) appendLine()
                body.forEach { appendLine(it) }
                appendLine(); append("Envoi soigné et rapide.")
            }
            SalePlatform.LEBONCOIN -> clip((body + s).joinToString(". ").replace("..", "."), 900)
            else -> buildString {
                body.forEach { appendLine(it) }
                if (s.isNotEmpty()) { appendLine(); append(s.joinToString(" · ")) }
            }
        }.trim()
    }

    // ---------- Photos ----------

    /** Teinte d'une photo : luminosité moyenne (0 à 255) et chaleur (rouge moins bleu, de −255 à 255). */
    data class Tone(val brightness: Double, val warmth: Double)

    /**
     * Conseils pour garder une boutique cohérente : la photo comparée à la médiane de toutes les photos de la boutique.
     * Écart de luminosité au-delà de 25, de chaleur au-delà de 20 : signalé, avec le sens de la correction.
     */
    fun toneAdvice(photo: Tone, shop: List<Tone>): List<String> {
        if (shop.size < 5) return emptyList()
        fun median(v: List<Double>) = v.sorted().let { it[it.size / 2] }
        val b = median(shop.map { it.brightness })
        val w = median(shop.map { it.warmth })
        return buildList {
            if (photo.brightness < b - 25) add("Plus sombre que tes autres photos : éclaircis-la (luminosité ${photo.brightness.toInt()}, boutique ${b.toInt()}).")
            if (photo.brightness > b + 25) add("Plus claire que tes autres photos : baisse un peu l'exposition (luminosité ${photo.brightness.toInt()}, boutique ${b.toInt()}).")
            if (photo.warmth > w + 20) add("Plus chaude (jaune) que le reste de la boutique : refroidis la balance des blancs.")
            if (photo.warmth < w - 20) add("Plus froide (bleue) que le reste de la boutique : réchauffe la balance des blancs.")
        }
    }
}

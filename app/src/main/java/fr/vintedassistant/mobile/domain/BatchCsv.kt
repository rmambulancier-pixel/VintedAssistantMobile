package fr.vintedassistant.mobile.domain

/**
 * Préparation en lot : export et import CSV des fiches, modifications groupées.
 *
 * CSV au format des tableurs français : séparateur « ; », guillemets doubles, retours à la ligne permis dans un champ
 * entre guillemets, prix « 9,90 ». À l'import, « , » est aussi accepté comme séparateur s'il est celui de l'en-tête.
 * La colonne `id` relie une ligne à une fiche ; une ligne sans `id` crée un brouillon. Les colonnes absentes ne
 * changent rien. Les photos ne s'importent pas (noms de fichiers d'Étal, en lecture seule).
 */
object BatchCsv {
    val COLUMNS = listOf(
        "id", "titre", "description", "prix", "prix_plancher", "cout", "categorie", "etat", "marque", "taille",
        "couleur", "mots_cles", "statut", "photos",
    )

    // ---------- Écriture ----------

    private fun quote(s: String): String =
        if (s.any { it == ';' || it == '"' || it == '\n' || it == '\r' || it == ',' }) "\"" + s.replace("\"", "\"\"") + "\"" else s

    fun money(cents: Long?): String = cents?.let { "${it / 100}," + (it % 100).toString().padStart(2, '0') } ?: ""

    fun export(articles: List<Article>): String = buildString {
        append('﻿') // les tableurs reconnaissent l'UTF-8
        appendLine(COLUMNS.joinToString(";"))
        articles.forEach { a ->
            appendLine(listOf(
                a.id.toString(), a.title, a.description, money(a.priceCents), money(a.floorPriceCents), money(a.costCents),
                a.category, a.condition, a.brand, a.size, a.color, a.keywords, a.status.name, a.photos.joinToString("|"),
            ).joinToString(";") { quote(it) })
        }
    }

    // ---------- Lecture ----------

    /** Lignes du CSV (champs entre guillemets, guillemets doublés, retours à la ligne dans un champ). */
    fun parse(text: String): List<List<String>> {
        val src = text.removePrefix("﻿")
        val firstLine = src.lineSequence().firstOrNull().orEmpty()
        val sep = if (firstLine.count { it == ';' } >= firstLine.count { it == ',' }) ';' else ','
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        while (i < src.length) {
            val c = src[i]
            when {
                quoted && c == '"' && i + 1 < src.length && src[i + 1] == '"' -> { cell.append('"'); i++ }
                c == '"' && (quoted || cell.isEmpty()) -> quoted = !quoted
                !quoted && c == sep -> { row += cell.toString(); cell.clear() }
                !quoted && (c == '\n' || c == '\r') -> {
                    if (c == '\r' && i + 1 < src.length && src[i + 1] == '\n') i++
                    row += cell.toString(); cell.clear()
                    if (row.any { it.isNotBlank() }) rows += row
                    row = mutableListOf()
                }
                else -> cell.append(c)
            }
            i++
        }
        row += cell.toString()
        if (row.any { it.isNotBlank() }) rows += row
        return rows
    }

    /** « 9,90 », « 9.90 », « 9,90 € », « 12 » → centimes ; null si illisible. */
    fun parseMoney(s: String): Long? {
        val t = s.replace("€", "").replace(' ', ' ').replace(' ', ' ').replace(" ", "").replace(',', '.').trim()
        if (t.isEmpty()) return null
        val v = t.toBigDecimalOrNull() ?: return null
        if (v.signum() < 0) return null
        return v.movePointRight(2).setScale(0, java.math.RoundingMode.HALF_UP).toLong()
    }

    // ---------- Plan d'import ----------

    data class Change(val articleId: Long, val fields: ArticleFields, val columns: List<String>, val line: Int = 0)
    data class Creation(val line: Int, val fields: ArticleFields)
    data class Problem(val line: Int, val message: String)
    data class Plan(val changes: List<Change>, val creations: List<Creation>, val problems: List<Problem>, val unchanged: Int) {
        val isEmpty get() = changes.isEmpty() && creations.isEmpty()
    }

    fun fieldsOf(a: Article) = ArticleFields(
        title = a.title, costCents = a.costCents, priceCents = a.priceCents, floorPriceCents = a.floorPriceCents,
        brand = a.brand, size = a.size, category = a.category, condition = a.condition, color = a.color,
        description = a.description, keywords = a.keywords, vintedUrl = a.vintedUrl,
    )

    fun plan(text: String, articles: List<Article>): Plan {
        val rows = parse(text)
        if (rows.isEmpty()) return Plan(emptyList(), emptyList(), listOf(Problem(0, "Fichier vide.")), 0)
        val header = rows.first().map { it.trim().lowercase() }
        if ("titre" !in header && "id" !in header) return Plan(emptyList(), emptyList(), listOf(Problem(1, "En-tête sans colonne « id » ni « titre ».")), 0)
        val byId = articles.associateBy { it.id }
        val changes = mutableListOf<Change>()
        val creations = mutableListOf<Creation>()
        val problems = mutableListOf<Problem>()
        var unchanged = 0
        rows.drop(1).forEachIndexed { i, r ->
            val line = i + 2
            fun col(name: String): String? = header.indexOf(name).takeIf { it >= 0 }?.let { r.getOrNull(it) }
            fun money(name: String, current: Long?, nullable: Boolean): Pair<Long?, Boolean> {
                val raw = col(name) ?: return current to true
                if (raw.isBlank()) return (if (nullable) null else current) to true
                val v = parseMoney(raw) ?: run { problems += Problem(line, "« $name » illisible : $raw"); return current to false }
                return v to true
            }
            val id = col("id")?.trim()?.takeIf { it.isNotEmpty() }
            val base = if (id != null) {
                val n = id.toLongOrNull()
                byId[n] ?: run { problems += Problem(line, "Fiche n° $id introuvable."); return@forEachIndexed }
            } else null
            val start = base?.let { fieldsOf(it) } ?: ArticleFields("", 0, 0, null, "", "", "", "", "", "", "")
            val (price, ok1) = money("prix", start.priceCents, false)
            val (floor, ok2) = money("prix_plancher", start.floorPriceCents, true)
            val (cost, ok3) = money("cout", start.costCents, false)
            if (!ok1 || !ok2 || !ok3) return@forEachIndexed
            val f = start.copy(
                title = (col("titre") ?: start.title).trim().take(Article.TITLE_MAX_LENGTH),
                description = (col("description") ?: start.description).trim().take(Article.TEXT_MAX_LENGTH),
                priceCents = price ?: start.priceCents, floorPriceCents = floor, costCents = cost ?: start.costCents,
                category = (col("categorie") ?: start.category).trim(), condition = (col("etat") ?: start.condition).trim(),
                brand = (col("marque") ?: start.brand).trim(), size = (col("taille") ?: start.size).trim(),
                color = (col("couleur") ?: start.color).trim(), keywords = (col("mots_cles") ?: start.keywords).trim(),
            )
            if (f.title.isBlank()) { problems += Problem(line, "Titre vide."); return@forEachIndexed }
            if (f.priceCents <= 0) { problems += Problem(line, "Prix manquant."); return@forEachIndexed }
            if (f.floorPriceCents != null && f.floorPriceCents > f.priceCents) { problems += Problem(line, "Prix plancher au-dessus du prix."); return@forEachIndexed }
            if (base == null) { creations += Creation(line, f); return@forEachIndexed }
            val diff = diff(fieldsOf(base), f)
            if (diff.isEmpty()) unchanged++ else changes += Change(base.id, f, diff, line)
        }
        return Plan(changes, creations, problems, unchanged)
    }

    /** Noms des colonnes qui diffèrent. */
    fun diff(a: ArticleFields, b: ArticleFields): List<String> = buildList {
        if (a.title != b.title) add("titre")
        if (a.description != b.description) add("description")
        if (a.priceCents != b.priceCents) add("prix")
        if (a.floorPriceCents != b.floorPriceCents) add("prix_plancher")
        if (a.costCents != b.costCents) add("cout")
        if (a.category != b.category) add("categorie")
        if (a.condition != b.condition) add("etat")
        if (a.brand != b.brand) add("marque")
        if (a.size != b.size) add("taille")
        if (a.color != b.color) add("couleur")
        if (a.keywords != b.keywords) add("mots_cles")
    }

    // ---------- Modifications groupées ----------

    sealed class Bulk {
        /** Prix × (1 + percent/100), arrondi aux 10 centimes ; plancher gardé s'il reste en dessous. */
        data class PricePercent(val percent: Int) : Bulk()
        data class PriceSet(val cents: Long) : Bulk()
        data class Text(val column: String, val value: String) : Bulk()
    }

    fun apply(f: ArticleFields, op: Bulk): ArticleFields = when (op) {
        is Bulk.PricePercent -> {
            val p = (Math.round(f.priceCents * (100 + op.percent) / 1000.0) * 10).coerceAtLeast(10)
            f.copy(priceCents = p, floorPriceCents = f.floorPriceCents?.takeIf { it <= p })
        }
        is Bulk.PriceSet -> f.copy(priceCents = op.cents, floorPriceCents = f.floorPriceCents?.takeIf { it <= op.cents })
        is Bulk.Text -> when (op.column) {
            "titre" -> f.copy(title = op.value.take(Article.TITLE_MAX_LENGTH))
            "description" -> f.copy(description = op.value.take(Article.TEXT_MAX_LENGTH))
            "categorie" -> f.copy(category = op.value)
            "etat" -> f.copy(condition = op.value)
            "marque" -> f.copy(brand = op.value)
            "taille" -> f.copy(size = op.value)
            "couleur" -> f.copy(color = op.value)
            "mots_cles" -> f.copy(keywords = op.value)
            else -> f
        }
    }
}

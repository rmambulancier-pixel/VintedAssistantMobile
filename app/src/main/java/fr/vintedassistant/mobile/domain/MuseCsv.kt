package fr.vintedassistant.mobile.domain

import org.json.JSONArray
import org.json.JSONObject

/**
 * Modifications proposées par Muse dans `modifications-muse.csv` : même format que la préparation en lot
 * ([BatchCsv]), avec des règles plus strictes.
 *
 * - Tout ou rien : une seule ligne fautive et rien n'est appliqué.
 * - Modifications seulement : une ligne sans `id` est refusée (pas de création), la colonne `statut` est ignorée,
 *   rien n'est jamais supprimé (ni fiche, ni vente, ni annonce).
 * - Le prix et le prix plancher d'un article vendu ne changent pas.
 * - Chaque import est noté avec l'état d'avant, pour pouvoir annuler fiche par fiche.
 */
object MuseCsv {
    const val FILE_NAME = "modifications-muse.csv"

    data class Line(val line: Int, val articleId: Long, val title: String, val before: ArticleFields, val after: ArticleFields, val columns: List<String>)
    data class Plan(val lines: List<Line>, val problems: List<BatchCsv.Problem>, val unchanged: Int) {
        /** Applicable : au moins une modification et aucune ligne fautive. */
        val accepted: Boolean get() = problems.isEmpty() && lines.isNotEmpty()
    }

    private val PRICE_COLUMNS = setOf("prix", "prix_plancher")

    fun plan(text: String, articles: List<Article>): Plan {
        val base = BatchCsv.plan(text, articles)
        val problems = base.problems.toMutableList()
        val rows = BatchCsv.parse(text)
        if (rows.isNotEmpty()) {
            val width = rows.first().size
            rows.drop(1).forEachIndexed { i, r ->
                if (r.size > width) problems += BatchCsv.Problem(i + 2, "${r.size} colonnes pour ${width} dans l'en-tête (guillemet ou « ; » en trop ?).")
            }
        }
        base.creations.forEach { problems += BatchCsv.Problem(it.line, "Ligne sans « id » : l'import de Muse modifie des fiches, il n'en crée pas.") }
        val byId = articles.associateBy { it.id }
        val seen = HashMap<Long, Int>()
        val lines = mutableListOf<Line>()
        base.changes.forEach { c ->
            val a = byId.getValue(c.articleId)
            seen[c.articleId]?.let { first ->
                problems += BatchCsv.Problem(c.line, "Fiche n° ${c.articleId} déjà modifiée ligne $first.")
                return@forEach
            }
            seen[c.articleId] = c.line
            if (a.status == ArticleStatus.SOLD && c.columns.any { it in PRICE_COLUMNS }) {
                problems += BatchCsv.Problem(c.line, "« ${a.title} » est vendu : son prix ne change plus.")
                return@forEach
            }
            lines += Line(c.line, a.id, a.title, BatchCsv.fieldsOf(a), c.fields, c.columns)
        }
        return Plan(lines.sortedBy { it.line }, problems.sortedBy { it.line }, base.unchanged)
    }

    // ---------- Journal et annulation ----------

    data class Entry(val articleId: Long, val title: String, val before: ArticleFields, val after: ArticleFields, val undoneAt: Long? = null)
    data class Import(val id: Long, val at: Long, val source: String, val backup: String, val entries: List<Entry>)

    /**
     * Fiche après annulation : les colonnes changées par Muse reprennent leur valeur d'avant, les autres restent.
     * Null si l'une de ces colonnes a été modifiée depuis (l'annulation écraserait une correction plus récente).
     */
    fun undo(current: ArticleFields, e: Entry): ArticleFields? {
        val cols = BatchCsv.diff(e.before, e.after)
        if (cols.any { value(current, it) != value(e.after, it) }) return null
        var f = current
        cols.forEach { f = set(f, it, e.before) }
        return f
    }

    /** Valeur affichée d'une colonne (aperçu avant confirmation). */
    fun display(f: ArticleFields, col: String): String = when (val v = value(f, col)) {
        null -> "vide"
        is Long -> BatchCsv.money(v) + " €"
        else -> v.toString().ifBlank { "vide" }.let { if (it.length > 80) it.take(79) + "…" else it }
    }

    private fun value(f: ArticleFields, col: String): Any? = when (col) {
        "titre" -> f.title; "description" -> f.description; "prix" -> f.priceCents; "prix_plancher" -> f.floorPriceCents
        "cout" -> f.costCents; "categorie" -> f.category; "etat" -> f.condition; "marque" -> f.brand; "taille" -> f.size
        "couleur" -> f.color; "mots_cles" -> f.keywords; else -> null
    }

    private fun set(f: ArticleFields, col: String, from: ArticleFields): ArticleFields = when (col) {
        "titre" -> f.copy(title = from.title); "description" -> f.copy(description = from.description)
        "prix" -> f.copy(priceCents = from.priceCents); "prix_plancher" -> f.copy(floorPriceCents = from.floorPriceCents)
        "cout" -> f.copy(costCents = from.costCents); "categorie" -> f.copy(category = from.category)
        "etat" -> f.copy(condition = from.condition); "marque" -> f.copy(brand = from.brand); "taille" -> f.copy(size = from.size)
        "couleur" -> f.copy(color = from.color); "mots_cles" -> f.copy(keywords = from.keywords); else -> f
    }

    fun fieldsJson(f: ArticleFields): JSONObject = JSONObject()
        .put("title", f.title).put("costCents", f.costCents).put("priceCents", f.priceCents)
        .put("floorPriceCents", f.floorPriceCents ?: JSONObject.NULL).put("brand", f.brand).put("size", f.size)
        .put("category", f.category).put("condition", f.condition).put("color", f.color)
        .put("description", f.description).put("keywords", f.keywords).put("vintedUrl", f.vintedUrl)

    fun fieldsFrom(o: JSONObject) = ArticleFields(
        title = o.getString("title"), costCents = o.getLong("costCents"), priceCents = o.getLong("priceCents"),
        floorPriceCents = if (o.isNull("floorPriceCents")) null else o.getLong("floorPriceCents"),
        brand = o.optString("brand"), size = o.optString("size"), category = o.optString("category"),
        condition = o.optString("condition"), color = o.optString("color"), description = o.optString("description"),
        keywords = o.optString("keywords"), vintedUrl = o.optString("vintedUrl"),
    )

    fun toJson(list: List<Import>): String = JSONArray().apply {
        list.forEach { imp ->
            put(JSONObject().put("id", imp.id).put("at", imp.at).put("source", imp.source).put("backup", imp.backup)
                .put("entries", JSONArray().apply {
                    imp.entries.forEach { e ->
                        put(JSONObject().put("articleId", e.articleId).put("title", e.title)
                            .put("before", fieldsJson(e.before)).put("after", fieldsJson(e.after))
                            .put("undoneAt", e.undoneAt ?: JSONObject.NULL))
                    }
                }))
        }
    }.toString()

    fun fromJson(text: String): List<Import> = runCatching {
        val arr = JSONArray(text)
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val es = o.getJSONArray("entries")
            Import(o.getLong("id"), o.getLong("at"), o.optString("source"), o.optString("backup"),
                (0 until es.length()).map { j ->
                    val e = es.getJSONObject(j)
                    Entry(e.getLong("articleId"), e.optString("title"), fieldsFrom(e.getJSONObject("before")), fieldsFrom(e.getJSONObject("after")),
                        if (e.isNull("undoneAt")) null else e.getLong("undoneAt"))
                })
        }
    }.getOrDefault(emptyList())
}

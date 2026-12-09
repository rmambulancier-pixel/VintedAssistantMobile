package fr.vintedassistant.mobile.domain

import org.json.JSONArray
import org.json.JSONObject

/**
 * Événements de la synchronisation vers Drive (`evenements.json`), déduits en comparant l'état des données à celui
 * de la synchronisation précédente : vente, achat fournisseur, ajout de fiche, prix, statut, quantité commandée,
 * annonce mise en ligne ou retirée. La synchronisation est déclenchée par ces changements, ce n'est pas un flux continu.
 */
object SyncEvents {
    data class ArticleState(val title: String, val status: String, val priceCents: Long)
    data class Snapshot(
        val articles: Map<Long, ArticleState>,
        val sales: Map<Long, Long>,
        /** Commande → (ligne → quantité). */
        val orders: Map<Long, Map<Long, Int>>,
        /** Annonce → en ligne. */
        val listings: Map<Long, Boolean>,
    )

    data class Event(val at: Long, val type: String, val articleId: Long?, val label: String, val quantity: Int?, val amountCents: Long?)

    fun snapshot(articles: List<Article>, sales: List<Sale>, orders: List<PurchaseOrder>, listings: List<PlatformListing>) = Snapshot(
        articles = articles.associate { it.id to ArticleState(it.title, it.status.name, it.priceCents) },
        sales = sales.associate { it.id to it.salePriceCents },
        orders = orders.associate { o -> o.id to o.items.associate { it.id to it.quantity } },
        listings = listings.associate { it.id to it.live },
    )

    /** Changements de [old] à [new] ; aucun au premier passage (pas d'état de référence). */
    fun diff(old: Snapshot?, new: Snapshot, now: Long, sales: List<Sale>, orders: List<PurchaseOrder>, listings: List<PlatformListing>): List<Event> {
        if (old == null) return emptyList()
        val out = mutableListOf<Event>()
        sales.filter { it.id !in old.sales }.forEach { out += Event(now, "vente", it.articleId, it.title, 1, it.salePriceCents) }
        orders.filter { it.id !in old.orders }.forEach { o ->
            out += Event(now, "achat", null, o.supplier.ifBlank { o.orderRef }, o.items.sumOf { it.quantity }, o.totalCents)
        }
        orders.filter { it.id in old.orders }.forEach { o ->
            val before = old.orders.getValue(o.id)
            o.items.forEach { i ->
                val q = before[i.id]
                if (q != null && q != i.quantity) out += Event(now, "quantite", null, i.name, i.quantity, null)
            }
        }
        new.articles.forEach { (id, a) ->
            val b = old.articles[id]
            when {
                b == null -> out += Event(now, "ajout", id, a.title, 1, a.priceCents)
                else -> {
                    if (b.priceCents != a.priceCents) out += Event(now, "prix", id, a.title, null, a.priceCents)
                    if (b.status != a.status) out += Event(now, "statut", id, "${a.title} : ${label(b.status)} → ${label(a.status)}", null, null)
                }
            }
        }
        listings.forEach { l ->
            val was = old.listings[l.id]
            if (was != l.live) {
                val title = new.articles[l.articleId]?.title.orEmpty()
                out += Event(now, "annonce", l.articleId, "$title : ${l.platform} ${if (l.live) "en ligne" else "retirée"}", null, l.priceCents)
            }
        }
        return out
    }

    private fun label(status: String) = runCatching { ArticleStatus.valueOf(status).label }.getOrDefault(status)

    /** Garde les [keep] événements les plus récents. */
    fun merge(existing: List<Event>, added: List<Event>, keep: Int = 2000): List<Event> = (existing + added).takeLast(keep)

    fun eventsJson(list: List<Event>, appVersion: String, now: Long): String = JSONObject()
        .put("format", "etal-evenements").put("version", 1).put("app", appVersion).put("generatedAt", now)
        .put("events", JSONArray().apply {
            list.forEach { e ->
                put(JSONObject().put("at", e.at).put("type", e.type).put("articleId", e.articleId ?: JSONObject.NULL)
                    .put("label", e.label).put("quantity", e.quantity ?: JSONObject.NULL).put("amountCents", e.amountCents ?: JSONObject.NULL))
            }
        }).toString(2)

    fun eventsFrom(text: String): List<Event> = runCatching {
        val arr = JSONObject(text).getJSONArray("events")
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Event(o.getLong("at"), o.getString("type"), if (o.isNull("articleId")) null else o.getLong("articleId"), o.optString("label"),
                if (o.isNull("quantity")) null else o.getInt("quantity"), if (o.isNull("amountCents")) null else o.getLong("amountCents"))
        }
    }.getOrDefault(emptyList())

    fun snapshotJson(s: Snapshot): String = JSONObject()
        .put("articles", JSONObject().apply { s.articles.forEach { (id, a) -> put(id.toString(), JSONArray().put(a.title).put(a.status).put(a.priceCents)) } })
        .put("sales", JSONObject().apply { s.sales.forEach { (id, p) -> put(id.toString(), p) } })
        .put("orders", JSONObject().apply { s.orders.forEach { (id, m) -> put(id.toString(), JSONObject().apply { m.forEach { (k, q) -> put(k.toString(), q) } }) } })
        .put("listings", JSONObject().apply { s.listings.forEach { (id, live) -> put(id.toString(), live) } })
        .toString()

    fun snapshotFrom(text: String): Snapshot? = runCatching {
        val o = JSONObject(text)
        fun <T> map(obj: JSONObject, f: (String) -> T): Map<Long, T> = obj.keys().asSequence().associate { it.toLong() to f(it) }
        val a = o.getJSONObject("articles"); val s = o.getJSONObject("sales"); val r = o.getJSONObject("orders"); val l = o.getJSONObject("listings")
        Snapshot(
            map(a) { k -> a.getJSONArray(k).let { ArticleState(it.getString(0), it.getString(1), it.getLong(2)) } },
            map(s) { s.getLong(it) },
            map(r) { k -> r.getJSONObject(k).let { m -> map(m) { m.getInt(it) } } },
            map(l) { l.getBoolean(it) },
        )
    }.getOrNull()
}

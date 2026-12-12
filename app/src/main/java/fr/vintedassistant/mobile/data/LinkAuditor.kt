package fr.vintedassistant.mobile.data

import android.content.Context
import android.graphics.BitmapFactory
import fr.vintedassistant.mobile.ai.AiAvailability
import fr.vintedassistant.mobile.ai.LinkMatcher
import fr.vintedassistant.mobile.ai.ListingAssistant
import fr.vintedassistant.mobile.data.files.PhotoStore
import fr.vintedassistant.mobile.domain.LinkAudit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Vérification des rattachements d'achat entre lignes sœurs (voir [LinkAudit]), et correction sans intervention
 * quand c'est sûr : photo de la fiche identique à celle d'une ligne du fournisseur, ou verdict net de l'IA sur le
 * téléphone. Chaque correction est notée et peut être annulée.
 */
class LinkAuditor(
    context: Context,
    private val articles: ArticleRepository,
    private val purchases: PurchaseRepository,
    private val photos: PhotoStore,
    private val assistant: ListingAssistant,
) {
    private val prefs = context.getSharedPreferences("rattachements", Context.MODE_PRIVATE)
    private val file = File(context.filesDir, "rattachements.json")
    private val matcher = LinkMatcher()
    private val lock = Mutex()

    data class Change(
        val at: Long, val articleId: Long, val title: String,
        val from: Long, val to: Long, val fromLabel: String, val toLabel: String,
        val how: String, val undoneAt: Long? = null, val seen: Boolean = false,
    )

    private val _changes = MutableStateFlow(read())
    val changes: StateFlow<List<Change>> = _changes

    data class Report(val examined: Int, val fixed: Int, val usedAi: Boolean, val note: String)

    /** Au plus une fois par jour en automatique ; [force] pour le bouton. */
    suspend fun runIfDue(now: Long = System.currentTimeMillis()): Report? {
        if (now - prefs.getLong("last", 0) < DAY) return null
        return run(now)
    }

    suspend fun run(now: Long = System.currentTimeMillis()): Report = lock.withLock {
        prefs.edit().putLong("last", now).apply()
        val all = articles.articles.first()
        val items = purchases.orders.first().flatMap { it.items }
        val cases = LinkAudit.cases(all, items)
        if (cases.isEmpty()) return Report(0, 0, false, "Aucun rattachement ambigu.")
        val aiReady = assistant.availability() == AiAvailability.READY
        val byItem = items.associateBy { it.id }
        val scores = HashMap<Long, Map<Long, Int>>()
        var aiChecks = 0
        val verified = prefs.getStringSet("verifies", emptySet()).orEmpty().toMutableSet()
        fun key(id: Long, item: Long, photo: String) = "$id:$item:$photo"
        for (c in cases) {
            val a = all.firstOrNull { it.id == c.articleId } ?: continue
            val photo = a.photos.firstOrNull() ?: continue
            // Déjà vérifiée avec la même photo et le même rattachement : on ne repose pas la question à l'IA.
            if (key(a.id, c.current, photo) in verified) continue
            val s = HashMap<Long, Int>()
            val ficheHash = hash(photo)
            // Photo de la fiche identique à celle d'une ligne (fiche créée depuis l'achat) : c'est elle, sans doute possible.
            val exact = c.candidates.firstOrNull { id -> byItem[id]?.imageFile?.let { hash(it) } == ficheHash && ficheHash != null }
            if (exact != null) {
                c.candidates.forEach { s[it] = if (it == exact) 100 else 0 }
            } else if (aiReady && aiChecks < MAX_AI_CASES) {
                aiChecks++
                val fb = bitmap(photo) ?: continue
                for (id in c.candidates) {
                    val sb = byItem[id]?.imageFile?.let { bitmap(it) } ?: continue
                    matcher.score(fb, sb)?.let { s[id] = it }
                    sb.recycle()
                }
                fb.recycle()
            }
            if (s.isNotEmpty()) scores[c.articleId] = s
        }
        val fixes = LinkAudit.fixes(cases, scores, items)
        // Fiches examinées sans correction : notées comme vérifiées pour cette photo et ce rattachement.
        val fixed = fixes.flatMap { if (it is LinkAudit.Fix.Swap) listOf(it.articleId, it.other) else listOf(it.articleId) }.toSet()
        cases.filter { it.articleId in scores && it.articleId !in fixed }.forEach { c ->
            all.firstOrNull { it.id == c.articleId }?.photos?.firstOrNull()?.let { verified += key(c.articleId, c.current, it) }
        }
        prefs.edit().putStringSet("verifies", verified.toSet()).apply()
        val made = mutableListOf<Change>()
        val titles = all.associate { it.id to it.title }
        for (f in fixes) when (f) {
            is LinkAudit.Fix.Move -> {
                purchases.link(f.articleId, f.to)
                val how = if (scores[f.articleId]?.values?.contains(100) == true && f.scoreTo == 100) "photo identique" else "IA : ${f.scoreTo} contre ${f.scoreFrom}"
                made += Change(now, f.articleId, titles[f.articleId].orEmpty(), f.from, f.to,
                    byItem[f.from]?.let(LinkAudit::label).orEmpty(), byItem[f.to]?.let(LinkAudit::label).orEmpty(), how)
            }
            is LinkAudit.Fix.Swap -> {
                purchases.swapLinks(f.articleId, f.other)
                made += Change(now, f.articleId, titles[f.articleId].orEmpty(), f.itemA, f.itemB,
                    byItem[f.itemA]?.let(LinkAudit::label).orEmpty(), byItem[f.itemB]?.let(LinkAudit::label).orEmpty(), "inversion avec la fiche n° ${f.other}")
                made += Change(now, f.other, titles[f.other].orEmpty(), f.itemB, f.itemA,
                    byItem[f.itemB]?.let(LinkAudit::label).orEmpty(), byItem[f.itemA]?.let(LinkAudit::label).orEmpty(), "inversion avec la fiche n° ${f.articleId}")
            }
        }
        if (made.isNotEmpty()) save(made + _changes.value)
        val note = when {
            made.isNotEmpty() -> "${made.size} rattachement(s) corrigé(s)."
            !aiReady && scores.isEmpty() -> "IA pas prête : ${cases.size} rattachement(s) ambigu(s) non vérifié(s)."
            else -> "${cases.size} rattachement(s) vérifié(s), aucun à changer."
        }
        Report(cases.size, made.size, aiReady, note)
    }

    /** Remet la fiche sur sa ligne d'avant, si elle est toujours sur celle choisie par la correction. */
    suspend fun undo(change: Change): Boolean = lock.withLock {
        val a = articles.getArticle(change.articleId) ?: return false
        if (a.purchaseItemId != change.to || change.undoneAt != null) return false
        purchases.link(change.articleId, change.from)
        save(_changes.value.map { if (it == change) it.copy(undoneAt = System.currentTimeMillis()) else it })
        true
    }

    fun markSeen() = save(_changes.value.map { it.copy(seen = true) })

    private fun hash(name: String): String? = runCatching {
        val f = photos.file(name)
        if (!f.exists()) null else MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }
    }.getOrNull()

    private suspend fun bitmap(name: String) = withContext(Dispatchers.IO) {
        val f = photos.file(name)
        if (!f.exists()) return@withContext null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 512) sample *= 2
        BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun save(list: List<Change>) {
        val kept = list.take(200)
        runCatching {
            file.writeText(JSONArray(kept.map {
                JSONObject().put("at", it.at).put("articleId", it.articleId).put("title", it.title).put("from", it.from).put("to", it.to)
                    .put("fromLabel", it.fromLabel).put("toLabel", it.toLabel).put("how", it.how)
                    .put("undoneAt", it.undoneAt ?: JSONObject.NULL).put("seen", it.seen)
            }).toString())
        }
        _changes.value = kept
    }

    private fun read(): List<Change> = runCatching {
        val arr = JSONArray(file.readText())
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Change(o.getLong("at"), o.getLong("articleId"), o.optString("title"), o.getLong("from"), o.getLong("to"),
                o.optString("fromLabel"), o.optString("toLabel"), o.optString("how"),
                if (o.isNull("undoneAt")) null else o.getLong("undoneAt"), o.optBoolean("seen"))
        }
    }.getOrDefault(emptyList())

    companion object {
        private const val DAY = 24L * 3600 * 1000
        /** Fiches comparées par l'IA à chaque passage (quelques secondes chacune). */
        private const val MAX_AI_CASES = 12
    }
}

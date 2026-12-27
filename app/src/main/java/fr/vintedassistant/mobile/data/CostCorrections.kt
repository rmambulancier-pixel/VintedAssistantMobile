package fr.vintedassistant.mobile.data

import android.content.SharedPreferences
import androidx.room.withTransaction
import fr.vintedassistant.mobile.data.local.VintedBoostDatabase
import org.json.JSONArray
import org.json.JSONObject

/**
 * Applique et annule les corrections de coût validées ligne par ligne. Seul le coût de la vente change. Le journal est
 * gardé avec les réglages (donc dans la sauvegarde) ; une annulation reste inscrite, avec sa date.
 */
class CostCorrections(private val db: VintedBoostDatabase, private val prefs: SharedPreferences, private val clock: () -> Long = System::currentTimeMillis) {
    data class Change(val saleId: Long, val oldCents: Long, val newCents: Long, val title: String)
    data class Batch(val at: Long, val changes: List<Change>, val undoneAt: Long? = null) {
        val gainCents: Long get() = changes.sumOf { it.oldCents - it.newCents }
    }

    fun journal(): List<Batch> = runCatching {
        val a = JSONArray(prefs.getString(KEY, "[]"))
        (0 until a.length()).map { i ->
            val b = a.getJSONObject(i)
            val c = b.getJSONArray("lignes")
            Batch(
                b.getLong("le"),
                (0 until c.length()).map { j -> c.getJSONObject(j).let { Change(it.getLong("vente"), it.getLong("ancien"), it.getLong("nouveau"), it.getString("titre")) } },
                if (b.has("annuleLe")) b.getLong("annuleLe") else null,
            )
        }
    }.getOrElse { throw IllegalStateException("Journal des corrections illisible, rien n'est modifié.") }

    private fun write(list: List<Batch>) {
        val a = JSONArray()
        list.forEach { b ->
            val o = JSONObject().put("le", b.at).put("lignes", JSONArray().apply {
                b.changes.forEach { put(JSONObject().put("vente", it.saleId).put("ancien", it.oldCents).put("nouveau", it.newCents).put("titre", it.title)) }
            })
            b.undoneAt?.let { o.put("annuleLe", it) }
            a.put(o)
        }
        check(prefs.edit().putString(KEY, a.toString()).commit()) { "Journal impossible à écrire, rien n'est modifié." }
    }

    /** Tout ou rien : si une vente a changé depuis l'audit, aucune n'est corrigée. */
    suspend fun apply(changes: List<Change>): Batch {
        require(changes.isNotEmpty()) { "Aucune ligne cochée." }
        require(changes.map { it.saleId }.distinct().size == changes.size) { "Ligne en double." }
        val before = journal()
        val batch = Batch(clock(), changes)
        try {
            db.withTransaction {
                val dao = db.saleDao()
                changes.forEach { c ->
                    val sale = dao.getById(c.saleId)
                    check(sale != null && sale.costCents == c.oldCents) { "« ${c.title} » a changé depuis l'audit : rien n'est corrigé, relance-le." }
                    dao.update(sale.copy(costCents = c.newCents))
                }
                // Écrit avant la validation de la base : une correction sans trace est impossible.
                write(before + batch)
            }
        } catch (e: Exception) {
            write(before)
            throw e
        }
        return batch
    }

    /** Remet les anciens coûts du lot de corrections ; refuse tout si une vente a été modifiée depuis. */
    suspend fun undo(at: Long) {
        val all = journal()
        val batch = all.firstOrNull { it.at == at && it.undoneAt == null } ?: throw IllegalStateException("Correction déjà annulée.")
        db.withTransaction {
            val dao = db.saleDao()
            val changed = batch.changes.filter { dao.getById(it.saleId)?.costCents != it.newCents }
            check(changed.isEmpty()) { "Rien n'est annulé, modifié depuis : " + changed.joinToString(", ") { it.title } }
            batch.changes.forEach { c -> dao.update(dao.getById(c.saleId)!!.copy(costCents = c.oldCents)) }
            write(all.map { if (it === batch) it.copy(undoneAt = clock()) else it })
        }
    }

    private companion object {
        const val KEY = "journal_couts"
    }
}

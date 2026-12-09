package fr.vintedassistant.mobile.data.muse

import android.content.Context
import fr.vintedassistant.mobile.data.ArticleRepository
import fr.vintedassistant.mobile.domain.MuseCsv
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Application des modifications de Muse, toujours après confirmation sur le téléphone : sauvegarde complète
 * avant, journal de chaque import, annulation fiche par fiche. Les propositions reçues par le serveur Tailscale
 * attendent ici que l'utilisateur les ouvre et les confirme.
 */
class MuseImporter(
    context: Context,
    private val articles: ArticleRepository,
    /** Sauvegarde complète ; renvoie où elle est. Une exception ici et rien n'est appliqué. */
    private val saveBackup: suspend (appVersion: String) -> String,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val dir = MuseLink.dir(context)
    private val journalFile = File(dir, "imports.json")
    private val proposalsDir = File(dir, "propositions").apply { mkdirs() }
    private val lock = Mutex()

    private val _journal = MutableStateFlow(MuseCsv.fromJson(journalFile.takeIf { it.exists() }?.readText().orEmpty()))
    val journal: StateFlow<List<MuseCsv.Import>> = _journal

    data class Proposal(val id: String, val receivedAt: Long, val from: String, val file: File)
    private val _proposals = MutableStateFlow(readProposals())
    val proposals: StateFlow<List<Proposal>> = _proposals

    suspend fun plan(text: String): MuseCsv.Plan = MuseCsv.plan(text, articles.articles.first())

    /**
     * Sauvegarde, puis applique un plan accepté ; le plan est recalculé sur les données du moment pour qu'une
     * fiche vendue entre-temps ne voie pas son prix changer. Renvoie l'import noté au journal.
     */
    suspend fun apply(text: String, source: String, appVersion: String): MuseCsv.Import = lock.withLock {
        val plan = plan(text)
        require(plan.accepted) { plan.problems.firstOrNull()?.message ?: "Aucune modification." }
        val saved = saveBackup(appVersion)
        plan.lines.forEach { articles.update(it.articleId, it.after) }
        val imp = MuseCsv.Import(clock(), clock(), source, saved, plan.lines.map { MuseCsv.Entry(it.articleId, it.title, it.before, it.after) })
        save(listOf(imp) + _journal.value)
        imp
    }

    /** Annule la modification d'une fiche ; faux si la fiche a changé depuis (rien n'est alors touché). */
    suspend fun undo(importId: Long, articleId: Long): Boolean = lock.withLock {
        val imp = _journal.value.firstOrNull { it.id == importId } ?: return false
        val e = imp.entries.firstOrNull { it.articleId == articleId && it.undoneAt == null } ?: return false
        val current = articles.articles.first().firstOrNull { it.id == articleId } ?: return false
        val restored = MuseCsv.undo(fr.vintedassistant.mobile.domain.BatchCsv.fieldsOf(current), e) ?: return false
        articles.update(articleId, restored)
        save(_journal.value.map { i ->
            if (i.id != importId) i else i.copy(entries = i.entries.map { if (it === e) it.copy(undoneAt = clock()) else it })
        })
        true
    }

    private suspend fun save(list: List<MuseCsv.Import>) = withContext(Dispatchers.IO) {
        val kept = list.take(100)
        val tmp = File(dir, "imports.json.tmp")
        tmp.writeText(MuseCsv.toJson(kept))
        tmp.renameTo(journalFile)
        _journal.value = kept
    }

    // ---------- Propositions reçues par le serveur ----------

    fun propose(text: String, from: String): Proposal {
        val now = clock()
        val id = "$now"
        val file = File(proposalsDir, "$id.csv")
        file.writeText(text)
        File(proposalsDir, "$id.from").writeText(from)
        _proposals.value = readProposals()
        return _proposals.value.first { it.id == id }
    }

    fun discard(p: Proposal) {
        p.file.delete(); File(proposalsDir, "${p.id}.from").delete()
        _proposals.value = readProposals()
    }

    private fun readProposals(): List<Proposal> =
        proposalsDir.listFiles { f -> f.name.endsWith(".csv") }.orEmpty().mapNotNull { f ->
            val id = f.name.removeSuffix(".csv")
            Proposal(id, id.toLongOrNull() ?: return@mapNotNull null, File(proposalsDir, "$id.from").takeIf { it.exists() }?.readText().orEmpty(), f)
        }.sortedByDescending { it.receivedAt }
}

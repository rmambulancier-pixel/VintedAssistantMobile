package fr.vintedassistant.mobile.data

import android.net.Uri
import androidx.room.withTransaction
import fr.vintedassistant.mobile.data.files.PhotoStore
import fr.vintedassistant.mobile.data.local.ListingTemplateEntity
import fr.vintedassistant.mobile.data.local.PhotoEntity
import fr.vintedassistant.mobile.data.local.PhotoLotEntity
import fr.vintedassistant.mobile.data.local.PhotoLotItemEntity
import fr.vintedassistant.mobile.data.local.VintedBoostDatabase
import fr.vintedassistant.mobile.data.local.toDomain
import fr.vintedassistant.mobile.domain.ListingRenewal
import fr.vintedassistant.mobile.domain.ListingTemplate
import fr.vintedassistant.mobile.domain.PhotoLot
import fr.vintedassistant.mobile.domain.PhotoPrint
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import java.io.IOException

/** Bibliothèque locale d'un bijou : textes d'annonce et lots de photos, écrits par l'utilisateur. Aucun réseau. */
class ListingLibrary(
    private val db: VintedBoostDatabase,
    private val photoStore: PhotoStore,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val dao = db.renewalDao()
    private val photoDao = db.photoDao()

    val templates: Flow<List<ListingTemplate>> = dao.observeTemplates().map { l -> l.map { it.toDomain() } }

    val lots: Flow<List<PhotoLot>> = combine(dao.observeLots(), dao.observeLotItems()) { lots, items ->
        val byLot = items.groupBy({ it.lotId }, { it.fileName })
        lots.map { PhotoLot(it.id, it.refKey, it.position, byLot[it.id].orEmpty(), it.articleId) }
    }

    suspend fun templatesOf(refKey: String): List<ListingTemplate> = dao.templates(refKey).map { it.toDomain() }

    suspend fun lotsOf(refKey: String): List<PhotoLot> =
        dao.lots(refKey).map { l -> PhotoLot(l.id, l.refKey, l.position, dao.lotItems(l.id).map { it.fileName }, l.articleId) }

    // ---------- Textes ----------

    /** Ajoute un texte en fin de liste, ou modifie [id]. */
    suspend fun saveTemplate(refKey: String, id: Long?, title: String, description: String): Long = db.withTransaction {
        ListingRenewal.problem(title, description)?.let { throw IllegalArgumentException(it) }
        val now = clock()
        val old = id?.let { dao.template(it) }
        if (old != null) {
            dao.updateTemplate(old.copy(title = title.trim(), description = description.trim(), updatedAt = now))
            old.id
        } else {
            val position = (dao.templates(refKey).maxOfOrNull { it.position } ?: -1) + 1
            dao.insertTemplate(ListingTemplateEntity(0, refKey, title.trim(), description.trim(), position, now, now))
        }
    }

    suspend fun deleteTemplate(id: Long) { dao.deleteTemplate(id) }

    /** Remonte un texte d'un rang dans l'ordre de rotation. */
    suspend fun moveTemplateUp(id: Long) = db.withTransaction {
        val refKey = dao.template(id)?.refKey ?: return@withTransaction
        val list = dao.templates(refKey).toMutableList()
        val i = list.indexOfFirst { it.id == id }
        if (i > 0) list.add(i - 1, list.removeAt(i))
        list.forEachIndexed { n, t -> if (t.position != n) dao.updateTemplate(t.copy(position = n)) }
    }

    /** Texte choisi à la main pour une fiche préparée : la rotation en tient compte. */
    suspend fun noteTemplate(articleId: Long, templateId: Long) = db.withTransaction {
        dao.renewal(articleId)?.let { dao.saveRenewal(it.copy(templateId = templateId, createdAt = clock())) }
    }

    /** La fiche ne sera pas publiée sur [platform] : elle sort de « À publier » pour cette plateforme. */
    suspend fun skipPlatform(articleId: Long, platform: String) = db.withTransaction {
        dao.renewal(articleId)?.let { r ->
            dao.saveRenewal(r.copy(platforms = r.platforms.split(';').filter { it != platform }.joinToString(";")))
        }
    }

    // ---------- Photos ----------

    /** Nouveau lot. Les photos sont réencodées à l'import, donc sans EXIF. Renvoie le nombre d'échecs. */
    suspend fun addLot(refKey: String, uris: List<Uri>): Int {
        val names = uris.mapNotNull { importOrNull(it) }
        if (names.isNotEmpty()) insert(names) {
            val position = (dao.lots(refKey).maxOfOrNull { it.position } ?: -1) + 1
            dao.insertLot(PhotoLotEntity(refKey = refKey, position = position, createdAt = clock()))
        }
        return uris.size - names.size
    }

    /** Photos ajoutées à la fin d'un lot existant. Renvoie le nombre d'échecs. */
    suspend fun addToLot(lotId: Long, uris: List<Uri>): Int {
        val names = uris.mapNotNull { importOrNull(it) }
        insert(names) { lotId }
        return uris.size - names.size
    }

    private suspend fun importOrNull(uri: Uri): String? =
        try { photoStore.import(uri) } catch (e: IOException) { null } catch (e: SecurityException) { null }

    private suspend fun insert(names: List<String>, lot: suspend () -> Long) {
        try {
            db.withTransaction {
                val lotId = lot()
                val from = (dao.lotItems(lotId).maxOfOrNull { it.position } ?: -1) + 1
                names.forEachIndexed { i, name -> dao.insertLotItem(PhotoLotItemEntity(lotId = lotId, fileName = name, position = from + i)) }
            }
        } catch (e: Exception) {
            names.forEach(photoStore::delete)
            throw e
        }
    }

    /** Empreintes de photos, celle de l'original pour une photo retouchée. Une photo illisible est absente. */
    suspend fun prints(names: Collection<String>): Map<String, PhotoPrint> {
        val origins = (dao.originPrints() + photoDao.originPrints()).associate { it.fileName to it.originPrint }
        return names.distinct().mapNotNull { n -> (origins[n]?.let(PhotoPrint::parse) ?: photoStore.print(n))?.let { n to it } }.toMap()
    }

    /** Un lot déjà donné à une fiche ne change plus : ce sont les photos de la fiche qui sont partagées. */
    private suspend fun freeItems(lotId: Long): MutableList<PhotoLotItemEntity> {
        check(dao.lot(lotId)?.articleId == null) { "Ce lot est utilisé : modifie les photos dans l'aperçu de la fiche." }
        return dao.lotItems(lotId).toMutableList()
    }

    suspend fun movePhoto(lotId: Long, fileName: String, by: Int) = db.withTransaction {
        val items = freeItems(lotId)
        val from = items.indexOfFirst { it.fileName == fileName }
        if (from < 0) return@withTransaction
        items.add((from + by).coerceIn(0, items.lastIndex), items.removeAt(from))
        items.forEachIndexed { i, item -> if (item.position != i) dao.updateLotItem(item.copy(position = i)) }
    }

    suspend fun removePhoto(lotId: Long, fileName: String) {
        val item = freeItems(lotId).firstOrNull { it.fileName == fileName } ?: return
        dao.deleteLotItem(item.id)
        photoStore.delete(fileName)
    }

    /** Photo retouchée à la place de l'ancienne, au même rang ; réencodée, donc sans EXIF. */
    suspend fun replacePhoto(lotId: Long, fileName: String, bytes: ByteArray) {
        val item = freeItems(lotId).firstOrNull { it.fileName == fileName } ?: return
        val print = item.originPrint.ifEmpty { photoStore.print(fileName)?.hex.orEmpty() }
        val name = photoStore.importBytes(bytes)
        if (dao.updateLotItem(item.copy(fileName = name, originPrint = print)) == 1) photoStore.delete(fileName) else photoStore.delete(name)
    }

    /** Supprime un lot et ses fichiers ; les photos déjà copiées sur une fiche restent. */
    suspend fun deleteLot(id: Long) {
        val files = dao.lotItems(id).map { it.fileName }
        dao.deleteLot(id)
        files.forEach(photoStore::delete)
    }

    /**
     * Donne le lot à la fiche : ses photos remplacent celles de la fiche, l'ancien lot de la fiche redevient libre.
     * Refusé si le lot appartient déjà à une autre fiche : un lot décrit un seul exemplaire.
     */
    suspend fun assignLot(articleId: Long, lotId: Long) {
        if (dao.lot(lotId)?.articleId == articleId) return
        val copies = mutableListOf<Pair<String, String>>()
        val old = photoDao.forArticle(articleId).map { it.fileName }
        try {
            dao.lotItems(lotId).forEach { copies += photoStore.duplicate(it.fileName) to it.originPrint }
            check(copies.isNotEmpty()) { "Ce lot ne contient aucune photo." }
            db.withTransaction {
                dao.releaseLots(articleId)
                check(dao.takeLot(lotId, articleId) == 1) { "Ce lot sert déjà à un autre exemplaire." }
                photoDao.deleteForArticle(articleId)
                copies.forEachIndexed { i, (name, print) ->
                    photoDao.insert(PhotoEntity(articleId = articleId, fileName = name, position = i, createdAt = clock(), originPrint = print))
                }
            }
        } catch (e: Exception) {
            copies.forEach { photoStore.delete(it.first) }
            throw e
        }
        old.forEach(photoStore::delete)
    }
}

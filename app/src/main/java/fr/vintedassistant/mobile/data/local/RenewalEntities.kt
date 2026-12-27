package fr.vintedassistant.mobile.data.local

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import fr.vintedassistant.mobile.domain.ListingTemplate
import fr.vintedassistant.mobile.domain.Renewal
import kotlinx.coroutines.flow.Flow

/*
 * Renouvellement des fiches (v22) : textes et lots de photos préparés par bijou, et fiches créées après une vente.
 * `ref_key` : référence du bijou ([fr.vintedassistant.mobile.domain.ListingRenewal.refKey]).
 */

@Entity(tableName = "listing_templates", indices = [Index("ref_key")])
data class ListingTemplateEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "ref_key") val refKey: String,
    val title: String,
    val description: String,
    val position: Int,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/** Lot de photos d'un exemplaire ; il redevient libre si sa fiche est supprimée. */
@Entity(
    tableName = "photo_lots",
    foreignKeys = [
        ForeignKey(entity = ArticleEntity::class, parentColumns = ["id"], childColumns = ["article_id"], onDelete = ForeignKey.SET_NULL),
    ],
    indices = [Index("ref_key"), Index("article_id")],
)
data class PhotoLotEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "ref_key") val refKey: String,
    val position: Int,
    @ColumnInfo(name = "article_id") val articleId: Long? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

@Entity(
    tableName = "photo_lot_items",
    foreignKeys = [
        ForeignKey(entity = PhotoLotEntity::class, parentColumns = ["id"], childColumns = ["lot_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("lot_id")],
)
data class PhotoLotItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "lot_id") val lotId: Long,
    /** Fichier du dossier privé « photos », propre au lot : la fiche reçoit une copie. */
    @ColumnInfo(name = "file_name") val fileName: String,
    val position: Int,
    // --- v24 ---
    /** Empreinte de la photo d'origine, gardée à la retouche ; vide : celle du fichier. */
    @ColumnInfo(name = "origin_print", defaultValue = "") val originPrint: String = "",
)

@Entity(
    tableName = "listing_renewals",
    foreignKeys = [
        ForeignKey(entity = ArticleEntity::class, parentColumns = ["id"], childColumns = ["article_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = ListingTemplateEntity::class, parentColumns = ["id"], childColumns = ["template_id"], onDelete = ForeignKey.SET_NULL),
    ],
    indices = [Index("template_id")],
)
data class RenewalEntity(
    @PrimaryKey @ColumnInfo(name = "article_id") val articleId: Long,
    @ColumnInfo(name = "sold_article_id") val soldArticleId: Long,
    @ColumnInfo(name = "ref_key") val refKey: String,
    @ColumnInfo(name = "template_id") val templateId: Long?,
    /** Plateformes où publier la fiche, séparées par « ; ». */
    val platforms: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

fun ListingTemplateEntity.toDomain() = ListingTemplate(id, refKey, title, description, position)

fun RenewalEntity.toDomain() =
    Renewal(articleId, soldArticleId, refKey, templateId, platforms.split(';').filter { it.isNotBlank() }, createdAt)

@Dao
interface RenewalDao {
    @Query("SELECT * FROM listing_templates ORDER BY ref_key, position, id")
    fun observeTemplates(): Flow<List<ListingTemplateEntity>>

    @Query("SELECT * FROM listing_templates WHERE ref_key = :refKey ORDER BY position, id")
    suspend fun templates(refKey: String): List<ListingTemplateEntity>

    @Query("SELECT * FROM listing_templates WHERE id = :id")
    suspend fun template(id: Long): ListingTemplateEntity?

    @Insert
    suspend fun insertTemplate(template: ListingTemplateEntity): Long

    @Update
    suspend fun updateTemplate(template: ListingTemplateEntity): Int

    @Query("DELETE FROM listing_templates WHERE id = :id")
    suspend fun deleteTemplate(id: Long): Int

    @Query("SELECT * FROM photo_lots ORDER BY ref_key, position, id")
    fun observeLots(): Flow<List<PhotoLotEntity>>

    @Query("SELECT * FROM photo_lot_items ORDER BY lot_id, position, id")
    fun observeLotItems(): Flow<List<PhotoLotItemEntity>>

    @Query("SELECT * FROM photo_lots WHERE ref_key = :refKey ORDER BY position, id")
    suspend fun lots(refKey: String): List<PhotoLotEntity>

    @Query("SELECT * FROM photo_lots WHERE id = :id")
    suspend fun lot(id: Long): PhotoLotEntity?

    @Query("SELECT * FROM photo_lot_items WHERE lot_id = :lotId ORDER BY position, id")
    suspend fun lotItems(lotId: Long): List<PhotoLotItemEntity>

    @Query("SELECT file_name, origin_print FROM photo_lot_items WHERE origin_print != ''")
    suspend fun originPrints(): List<OriginPrint>

    @Insert
    suspend fun insertLot(lot: PhotoLotEntity): Long

    @Insert
    suspend fun insertLotItem(item: PhotoLotItemEntity): Long

    @Update
    suspend fun updateLotItem(item: PhotoLotItemEntity): Int

    @Query("DELETE FROM photo_lot_items WHERE id = :id")
    suspend fun deleteLotItem(id: Long): Int

    @Query("UPDATE photo_lots SET article_id = NULL WHERE article_id = :articleId")
    suspend fun releaseLots(articleId: Long): Int

    /** Zéro ligne modifiée : le lot est déjà pris par une autre fiche. */
    @Query("UPDATE photo_lots SET article_id = :articleId WHERE id = :lotId AND article_id IS NULL")
    suspend fun takeLot(lotId: Long, articleId: Long): Int

    @Query("DELETE FROM photo_lots WHERE id = :id")
    suspend fun deleteLot(id: Long): Int

    @Query("SELECT * FROM listing_renewals ORDER BY created_at DESC, article_id DESC")
    fun observeRenewals(): Flow<List<RenewalEntity>>

    @Query("SELECT * FROM listing_renewals")
    suspend fun renewals(): List<RenewalEntity>

    @Query("SELECT * FROM listing_renewals WHERE article_id = :articleId")
    suspend fun renewal(articleId: Long): RenewalEntity?

    @Upsert
    suspend fun saveRenewal(renewal: RenewalEntity)
}

package fr.vintedassistant.mobile.data.local

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** Remise en vente en attente (v22, Coffre#39) : un brouillon par exemplaire et par plateforme. */
@Entity(
    tableName = "relist_items",
    foreignKeys = [ForeignKey(entity = ArticleEntity::class, parentColumns = ["id"], childColumns = ["article_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["article_id", "platform"], unique = true)],
)
data class RelistItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "article_id") val articleId: Long,
    /** Pièce vendue qui a déclenché la remise en vente. */
    @ColumnInfo(name = "sold_article_id") val soldArticleId: Long?,
    val platform: String,
    val title: String,
    val description: String,
    @ColumnInfo(name = "price_cents") val priceCents: Long,
    /** Noms des fichiers photo, dans l'ordre, un par ligne. */
    val photos: String,
    /** Ce brouillon exact a été validé ; remis à faux à la moindre retouche. */
    val validated: Boolean,
)

/** Journal des remises en vente (v22) : on n'y fait qu'ajouter. Il survit à la suppression d'une fiche. */
@Entity(tableName = "relist_events")
data class RelistEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val at: Long,
    val step: String,
    @ColumnInfo(name = "article_id") val articleId: Long?,
    val platform: String?,
    val url: String = "",
    val detail: String = "",
)

@Dao
interface RelistDao {
    @Query("SELECT * FROM relist_items ORDER BY id")
    fun observeItems(): Flow<List<RelistItemEntity>>

    @Query("SELECT * FROM relist_items ORDER BY id")
    suspend fun items(): List<RelistItemEntity>

    @Query("SELECT * FROM relist_events ORDER BY id")
    fun observeEvents(): Flow<List<RelistEventEntity>>

    @Query("SELECT * FROM relist_events ORDER BY id")
    suspend fun events(): List<RelistEventEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertItem(item: RelistItemEntity): Long

    @Query("DELETE FROM relist_items WHERE article_id = :articleId AND platform = :platform")
    suspend fun deleteItem(articleId: Long, platform: String): Int

    @Insert
    suspend fun addEvent(event: RelistEventEntity): Long
}

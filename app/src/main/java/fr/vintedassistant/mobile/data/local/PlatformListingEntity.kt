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

/** Mise en vente d'une fiche sur une plateforme, une ligne par plateforme et par fiche (v13). */
@Entity(
    tableName = "platform_listings",
    foreignKeys = [ForeignKey(entity = ArticleEntity::class, parentColumns = ["id"], childColumns = ["article_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["article_id", "platform"], unique = true)],
)
data class PlatformListingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "article_id") val articleId: Long,
    val platform: String,
    val url: String = "",
    @ColumnInfo(name = "price_cents") val priceCents: Long? = null,
    @ColumnInfo(name = "published_at") val publishedAt: Long,
    @ColumnInfo(name = "removed_at") val removedAt: Long? = null,
)

@Dao
interface PlatformListingDao {
    @Query("SELECT * FROM platform_listings ORDER BY published_at DESC")
    fun observeAll(): Flow<List<PlatformListingEntity>>

    @Query("SELECT * FROM platform_listings WHERE article_id = :articleId")
    suspend fun forArticle(articleId: Long): List<PlatformListingEntity>

    @Query("SELECT * FROM platform_listings WHERE article_id = :articleId AND platform = :platform")
    suspend fun get(articleId: Long, platform: String): PlatformListingEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: PlatformListingEntity): Long

    @Query("UPDATE platform_listings SET removed_at = :at WHERE article_id = :articleId AND platform = :platform AND removed_at IS NULL")
    suspend fun markRemoved(articleId: Long, platform: String, at: Long)

    @Query("UPDATE platform_listings SET removed_at = :at WHERE article_id = :articleId AND removed_at IS NULL")
    suspend fun markAllRemoved(articleId: Long, at: Long)
}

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
import fr.vintedassistant.mobile.domain.FavoriteOffer
import kotlinx.coroutines.flow.Flow

/** Offre sur favori (v25). Effacée avec sa fiche ; les offres closes sont gardées 60 jours, comme les notifications. */
@Entity(
    tableName = "favorite_offers",
    foreignKeys = [ForeignKey(entity = ArticleEntity::class, parentColumns = ["id"], childColumns = ["article_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("article_id"), Index("status")],
)
data class FavoriteOfferEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "article_id") val articleId: Long,
    val buyer: String,
    val platform: String,
    @ColumnInfo(name = "favorited_at") val favoritedAt: Long,
    val status: String,
    @ColumnInfo(name = "listed_cents") val listedCents: Long,
    @ColumnInfo(name = "amount_cents") val amountCents: Long,
    @ColumnInfo(name = "floor_cents") val floorCents: Long?,
    val capped: Boolean,
    val reason: String,
    /** Montant saisi par l'utilisateur ; null : la remise réglée. */
    @ColumnInfo(name = "wanted_cents") val wantedCents: Long? = null,
    @ColumnInfo(name = "planned_at") val plannedAt: Long? = null,
    @ColumnInfo(name = "sent_at") val sentAt: Long? = null,
)

/** Journal local des décisions (v25) : ce qui s'est passé, sans pseudo ni texte de message. 500 lignes au plus. */
@Entity(tableName = "diagnostic_logs")
data class DiagnosticLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val at: Long,
    val module: String,
    @ColumnInfo(name = "event_code") val eventCode: String,
    val details: String,
)

fun FavoriteOfferEntity.toDomain() = FavoriteOffer(
    id, articleId, buyer, platform, favoritedAt, FavoriteOffer.Status.entries.firstOrNull { it.name == status } ?: FavoriteOffer.Status.SKIPPED,
    listedCents, amountCents, floorCents, capped, reason, plannedAt, sentAt,
)

@Dao
interface FavoriteOfferDao {
    @Query("SELECT * FROM favorite_offers ORDER BY favorited_at DESC, id DESC")
    fun observeAll(): Flow<List<FavoriteOfferEntity>>

    @Query("SELECT * FROM favorite_offers")
    suspend fun getAll(): List<FavoriteOfferEntity>

    @Query("SELECT * FROM favorite_offers WHERE id = :id")
    suspend fun get(id: Long): FavoriteOfferEntity?

    @Insert
    suspend fun insert(offer: FavoriteOfferEntity): Long

    @Update
    suspend fun update(offer: FavoriteOfferEntity): Int

    @Query("DELETE FROM favorite_offers WHERE status IN ('SENT_MANUAL', 'SKIPPED') AND favorited_at < :before")
    suspend fun purge(before: Long): Int
}

@Dao
interface DiagnosticLogDao {
    @Query("SELECT * FROM diagnostic_logs ORDER BY id DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<DiagnosticLogEntity>>

    @Query("SELECT COUNT(*) FROM diagnostic_logs WHERE event_code = :code AND details = :details")
    suspend fun count(code: String, details: String): Int

    @Insert
    suspend fun insert(entry: DiagnosticLogEntity): Long

    @Query("DELETE FROM diagnostic_logs WHERE id <= (SELECT MAX(id) FROM diagnostic_logs) - 500")
    suspend fun trim(): Int
}

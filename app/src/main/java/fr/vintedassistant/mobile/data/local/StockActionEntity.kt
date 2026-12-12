package fr.vintedassistant.mobile.data.local

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import fr.vintedassistant.mobile.domain.StockJournal
import kotlinx.coroutines.flow.Flow

/** Journal des corrections de stock (v18, Coffre#21) : avant et après de chaque action, pour l'annuler. */
@Entity(tableName = "stock_actions", indices = [Index("at")])
data class StockActionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: String,
    val text: String,
    val at: Long,
    @ColumnInfo(name = "item_id") val itemId: Long? = null,
    @ColumnInfo(name = "article_id") val articleId: Long? = null,
    @ColumnInfo(name = "missing_before") val missingBefore: Int? = null,
    @ColumnInfo(name = "missing_after") val missingAfter: Int? = null,
    @ColumnInfo(name = "status_before") val statusBefore: String? = null,
    @ColumnInfo(name = "status_after") val statusAfter: String? = null,
    @ColumnInfo(name = "link_changed", defaultValue = "0") val linkChanged: Boolean = false,
    @ColumnInfo(name = "link_before") val linkBefore: Long? = null,
    @ColumnInfo(name = "link_after") val linkAfter: Long? = null,
    @ColumnInfo(name = "cost_before") val costBefore: Long? = null,
    @ColumnInfo(name = "undone_at") val undoneAt: Long? = null,
)

fun StockActionEntity.toDomain() = StockJournal.Action(
    id, StockJournal.Kind.of(kind), text, at, itemId, articleId, missingBefore, missingAfter,
    statusBefore, statusAfter, linkChanged, linkBefore, linkAfter, costBefore, undoneAt,
)

fun StockJournal.Action.toEntity() = StockActionEntity(
    id, kind.name, text, at, itemId, articleId, missingBefore, missingAfter,
    statusBefore, statusAfter, linkChanged, linkBefore, linkAfter, costBefore, undoneAt,
)

@Dao
interface StockActionDao {
    @Query("SELECT * FROM stock_actions ORDER BY at DESC, id DESC LIMIT :limit")
    fun observeRecent(limit: Int = 200): Flow<List<StockActionEntity>>

    @Query("SELECT * FROM stock_actions WHERE id = :id")
    suspend fun getById(id: Long): StockActionEntity?

    @Insert
    suspend fun insert(action: StockActionEntity): Long

    @Query("UPDATE stock_actions SET undone_at = :at WHERE id = :id")
    suspend fun markUndone(id: Long, at: Long): Int
}

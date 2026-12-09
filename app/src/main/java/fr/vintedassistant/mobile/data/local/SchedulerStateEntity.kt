package fr.vintedassistant.mobile.data.local

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/** État du cadencement par type d'action (dossier 1.3, `SchedulerStateEntity`) : une ligne par type. */
@Entity(tableName = "scheduler_state")
data class SchedulerStateEntity(
    @PrimaryKey @ColumnInfo(name = "action_type") val actionType: String,
    @ColumnInfo(name = "day_key") val dayKey: String,
    @ColumnInfo(name = "executed_count") val executedCount: Int = 0,
    @ColumnInfo(name = "consecutive_failures") val consecutiveFailures: Int = 0,
    @ColumnInfo(name = "backoff_until") val backoffUntilEpochMs: Long = 0,
    @ColumnInfo(name = "last_execution") val lastExecutionEpochMs: Long = 0,
)

@Dao
interface SchedulerStateDao {
    @Query("SELECT * FROM scheduler_state")
    suspend fun all(): List<SchedulerStateEntity>

    @Query("SELECT * FROM scheduler_state WHERE action_type = :type")
    suspend fun get(type: String): SchedulerStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(state: SchedulerStateEntity)
}

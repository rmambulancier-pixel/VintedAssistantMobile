package fr.vintedassistant.mobile.data.local

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import fr.vintedassistant.mobile.domain.ParentModel
import kotlinx.coroutines.flow.Flow

/**
 * Modèle parent (v17, issue #5 étape 3) : ce qui est commun aux exemplaires d'un même bijou. Le coût, l'achat
 * d'origine, l'historique et les ventes restent sur chaque exemplaire (`articles.model_id`).
 */
@Entity(tableName = "models", indices = [Index("group_key")])
data class ModelEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    @ColumnInfo(defaultValue = "") val description: String = "",
    @ColumnInfo(defaultValue = "") val category: String = "",
    /** Prix de référence ; le prix d'annonce de chaque plateforme en découle (majoration des réglages). */
    @ColumnInfo(name = "reference_price_cents") val referencePriceCents: Long? = null,
    /** Clé du regroupement proposé ([fr.vintedassistant.mobile.domain.ModelStock.Model.key]) au moment de la validation. */
    @ColumnInfo(name = "group_key", defaultValue = "") val groupKey: String = "",
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

fun ModelEntity.toDomain() = ParentModel(id, title, description, category, referencePriceCents, groupKey)

@Dao
interface ModelDao {
    @Query("SELECT * FROM models ORDER BY title")
    fun observeAll(): Flow<List<ModelEntity>>

    @Query("SELECT * FROM models WHERE id = :id")
    suspend fun getById(id: Long): ModelEntity?

    @Insert
    suspend fun insert(model: ModelEntity): Long

    @Update
    suspend fun update(model: ModelEntity): Int

    /** Rattache des exemplaires ; seule la colonne `model_id` change, rien d'autre de la fiche. */
    @Query("UPDATE articles SET model_id = :modelId WHERE id IN (:articleIds)")
    suspend fun attach(modelId: Long, articleIds: List<Long>): Int
}

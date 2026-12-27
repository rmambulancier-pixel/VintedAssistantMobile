package fr.vintedassistant.mobile.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import fr.vintedassistant.mobile.domain.Article
import fr.vintedassistant.mobile.domain.ArticleStatus
import fr.vintedassistant.mobile.domain.Sale
import fr.vintedassistant.mobile.domain.ShippingStatus

/*
 * Schéma v2. Les colonnes ajoutées depuis la v1 ont une valeur par défaut :
 * la migration automatique 1 → 2 conserve toutes les lignes existantes.
 */

@Entity(tableName = "articles", indices = [Index("model_id")])
data class ArticleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    @ColumnInfo(name = "cost_cents") val costCents: Long,
    @ColumnInfo(name = "price_cents") val priceCents: Long,
    val status: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    // --- v2 ---
    @ColumnInfo(name = "floor_price_cents") val floorPriceCents: Long? = null,
    @ColumnInfo(defaultValue = "") val brand: String = "",
    @ColumnInfo(defaultValue = "") val size: String = "",
    @ColumnInfo(defaultValue = "") val category: String = "",
    @ColumnInfo(name = "item_condition", defaultValue = "") val condition: String = "",
    @ColumnInfo(defaultValue = "") val color: String = "",
    @ColumnInfo(defaultValue = "") val description: String = "",
    @ColumnInfo(defaultValue = "") val keywords: String = "",
    @ColumnInfo(name = "first_published_at") val firstPublishedAt: Long? = null,
    @ColumnInfo(name = "last_published_at") val lastPublishedAt: Long? = null,
    // --- v3 ---
    @ColumnInfo(name = "vinted_url", defaultValue = "") val vintedUrl: String = "",
    // --- v4 ---
    @ColumnInfo(name = "favorites_count") val favoritesCount: Int? = null,
    @ColumnInfo(name = "views_count") val viewsCount: Int? = null,
    // --- v6 ---
    /** Produit acheté (module Achats) dont vient cet article ; fixe son coût d'achat. */
    @ColumnInfo(name = "purchase_item_id") val purchaseItemId: Long? = null,
    // --- v17 ---
    /** Modèle parent validé par l'utilisateur ([ModelEntity]) ; null tant que rien n'est rattaché. */
    @ColumnInfo(name = "model_id") val modelId: Long? = null,
    // --- v23 ---
    @ColumnInfo(defaultValue = "") val material: String = "",
    // --- v25 ---
    /** Bénéfice net minimum propre à la fiche, en points de base ; null : réglage général. */
    @ColumnInfo(name = "min_net_bp") val minNetBp: Int? = null,
)

@Entity(
    tableName = "article_photos",
    foreignKeys = [
        ForeignKey(
            entity = ArticleEntity::class,
            parentColumns = ["id"],
            childColumns = ["article_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("article_id")],
)
data class PhotoEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "article_id") val articleId: Long,
    /** Nom du fichier dans le dossier privé « photos » de l'application. */
    @ColumnInfo(name = "file_name") val fileName: String,
    val position: Int,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    // --- v24 ---
    /** Empreinte de la photo d'origine, gardée à la retouche et à la copie ; vide : celle du fichier. */
    @ColumnInfo(name = "origin_print", defaultValue = "") val originPrint: String = "",
)

/** Empreinte d'origine d'un fichier photo. */
data class OriginPrint(
    @ColumnInfo(name = "file_name") val fileName: String,
    @ColumnInfo(name = "origin_print") val originPrint: String,
)

@Entity(
    tableName = "sales",
    foreignKeys = [
        ForeignKey(
            entity = ArticleEntity::class,
            parentColumns = ["id"],
            childColumns = ["article_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [Index("article_id"), Index("sold_at")],
)
data class SaleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "article_id") val articleId: Long?,
    val title: String,
    val category: String,
    @ColumnInfo(name = "sale_price_cents") val salePriceCents: Long,
    @ColumnInfo(name = "cost_cents") val costCents: Long,
    @ColumnInfo(name = "fees_cents") val feesCents: Long,
    @ColumnInfo(name = "sold_at") val soldAt: Long,
    @ColumnInfo(name = "listed_at") val listedAt: Long?,
    val buyer: String,
    @ColumnInfo(name = "shipping_status") val shippingStatus: String,
    @ColumnInfo(name = "shipped_at") val shippedAt: Long?,
    /** Nom du fichier du bordereau dans le dossier privé « labels ». */
    @ColumnInfo(name = "label_file") val labelFile: String?,
    val notes: String,
    // --- v5 ---
    @ColumnInfo(name = "date_known", defaultValue = "1") val dateKnown: Boolean = true,
    // --- v11 ---
    @ColumnInfo(defaultValue = "Vinted") val platform: String = "Vinted",
    @ColumnInfo(defaultValue = "") val payment: String = "",
    // --- v14 ---
    @ColumnInfo(name = "packaging_cents", defaultValue = "0") val packagingCents: Long = 0,
    // --- v19 : retours (cliente mécontente, colis non récupéré) ---
    @ColumnInfo(name = "return_kind", defaultValue = "") val returnKind: String = "",
    @ColumnInfo(name = "return_reason", defaultValue = "") val returnReason: String = "",
    @ColumnInfo(name = "return_reported_at") val returnReportedAt: Long? = null,
    @ColumnInfo(name = "return_received_at") val returnReceivedAt: Long? = null,
    @ColumnInfo(name = "return_condition", defaultValue = "") val returnCondition: String = "",
    @ColumnInfo(name = "refunded_at") val refundedAt: Long? = null,
    // --- v20 : suivi des virements (dates constatées, nullables) ---
    @ColumnInfo(name = "delivered_at") val deliveredAt: Long? = null,
    @ColumnInfo(name = "funds_released_at") val fundsReleasedAt: Long? = null,
    @ColumnInfo(name = "payout_received_at") val payoutReceivedAt: Long? = null,
    // --- v21 : suivi des fonds (Coffre#33) : demande de transfert, source de chaque date ---
    @ColumnInfo(name = "transfer_requested_at") val transferRequestedAt: Long? = null,
    /** Source de chaque date du suivi des fonds, « ETAPE=SOURCE;… » (FundsTracking.encodeSources), vide pour les ventes d'avant. */
    @ColumnInfo(name = "funds_sources", defaultValue = "") val fundsSources: String = "",
)

/** Journal des décisions de rapprochement (v21, Coffre#33) : on n'y fait qu'ajouter. */
@Entity(tableName = "funds_decisions")
data class FundsDecisionEntity(
    @PrimaryKey val seq: Long,
    val kind: String,
    @ColumnInfo(name = "transfer_id") val transferId: String,
    /** Identifiants des ventes, séparés par des virgules. */
    @ColumnInfo(name = "sale_ids") val saleIds: String,
    val at: Long,
    val undoes: Long?,
)

/**
 * Notification reçue de l'application Vinted sur ce téléphone (v3).
 * Seules les notifications de Vinted sont enregistrées ; elles sont effacées après 60 jours.
 */
@Entity(tableName = "vinted_notifications", indices = [Index(value = ["notification_key"], unique = true), Index("posted_at")])
data class VintedNotificationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** Clé unique Android + date : évite d'enregistrer deux fois la même notification. */
    @ColumnInfo(name = "notification_key") val notificationKey: String,
    @ColumnInfo(name = "posted_at") val postedAt: Long,
    val title: String,
    val text: String,
    val kind: String,
    @ColumnInfo(name = "article_id") val articleId: Long?,
    @ColumnInfo(name = "amount_cents") val amountCents: Long?,
    val handled: Boolean,
    // --- v12 ---
    /** Plateforme de l'application qui a affiché la notification. */
    @ColumnInfo(defaultValue = "Vinted") val platform: String = "Vinted",
)

/** Commande passée chez un fournisseur (v6). */
@Entity(tableName = "purchase_orders", indices = [Index(value = ["supplier", "order_ref"], unique = true)])
data class PurchaseOrderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val supplier: String,
    @ColumnInfo(name = "order_ref") val orderRef: String,
    @ColumnInfo(name = "ordered_at") val orderedAt: Long,
    @ColumnInfo(name = "items_total_cents") val itemsTotalCents: Long,
    @ColumnInfo(name = "shipping_cents") val shippingCents: Long,
    @ColumnInfo(name = "fees_cents") val feesCents: Long,
    val url: String,
    @ColumnInfo(name = "imported_at") val importedAt: Long,
    // --- v7 ---
    /** Commande reçue : ses pièces peuvent être mises en vente. Les commandes antérieures à la v7 le sont. */
    @ColumnInfo(defaultValue = "1") val received: Boolean = true,
    @ColumnInfo(name = "delivery_eta", defaultValue = "") val deliveryEta: String = "",
)

/** Produit d'une commande fournisseur, avec son coût de revient unitaire (v6). */
@Entity(
    tableName = "purchase_items",
    foreignKeys = [ForeignKey(entity = PurchaseOrderEntity::class, parentColumns = ["id"], childColumns = ["order_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("order_id")],
)
data class PurchaseItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "order_id") val orderId: Long,
    val name: String,
    @ColumnInfo(name = "image_file") val imageFile: String?,
    @ColumnInfo(name = "image_url") val imageUrl: String,
    @ColumnInfo(name = "product_url") val productUrl: String,
    @ColumnInfo(name = "unit_price_cents") val unitPriceCents: Long,
    val quantity: Int,
    @ColumnInfo(name = "landed_unit_cents") val landedUnitCents: Long,
    // --- v7 ---
    @ColumnInfo(defaultValue = "") val sku: String = "",
    // --- v8 ---
    /** Pièces commandées mais jamais reçues (rupture chez le fournisseur, colis incomplet). */
    @ColumnInfo(defaultValue = "0") val missing: Int = 0,
)

/** Journal des publications, republications et changements de prix. */
@Entity(
    tableName = "listing_events",
    foreignKeys = [
        ForeignKey(
            entity = ArticleEntity::class,
            parentColumns = ["id"],
            childColumns = ["article_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("article_id"), Index("type", "at")],
)
data class ListingEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "article_id") val articleId: Long,
    val type: String,
    val at: Long,
    @ColumnInfo(name = "price_cents") val priceCents: Long?,
) {
    companion object {
        const val PUBLISHED = "PUBLISHED"
        const val REPUBLISHED = "REPUBLISHED"
        const val PRICE_CHANGED = "PRICE_CHANGED"
        /** Annonce modifiée sur place, confirmée par l'utilisateur (1.90.0). */
        const val UPDATED = "UPDATED"
    }
}

fun ArticleEntity.toDomain(photos: List<String> = emptyList()) = Article(
    id = id,
    title = title,
    costCents = costCents,
    priceCents = priceCents,
    status = ArticleStatus.fromLabel(status),
    createdAt = createdAt,
    floorPriceCents = floorPriceCents,
    brand = brand,
    size = size,
    category = category,
    condition = condition,
    color = color,
    description = description,
    keywords = keywords,
    firstPublishedAt = firstPublishedAt,
    lastPublishedAt = lastPublishedAt,
    photos = photos,
    vintedUrl = vintedUrl,
    favoritesCount = favoritesCount,
    viewsCount = viewsCount,
    purchaseItemId = purchaseItemId,
    modelId = modelId,
    material = material,
    minNetBp = minNetBp,
)

fun SaleEntity.toDomain() = Sale(
    id = id,
    articleId = articleId,
    title = title,
    category = category,
    salePriceCents = salePriceCents,
    costCents = costCents,
    feesCents = feesCents,
    soldAt = soldAt,
    listedAt = listedAt,
    buyer = buyer,
    shippingStatus = ShippingStatus.fromLabel(shippingStatus),
    labelPath = labelFile,
    notes = notes,
    dateKnown = dateKnown,
    platform = platform,
    payment = payment,
    packagingCents = packagingCents,
    shippedAt = shippedAt,
    returnKind = returnKind,
    returnReason = returnReason,
    returnReportedAt = returnReportedAt,
    returnReceivedAt = returnReceivedAt,
    returnCondition = returnCondition,
    refundedAt = refundedAt,
    deliveredAt = deliveredAt,
    fundsReleasedAt = fundsReleasedAt,
    payoutReceivedAt = payoutReceivedAt,
    transferRequestedAt = transferRequestedAt,
    fundsSources = fundsSources,
)

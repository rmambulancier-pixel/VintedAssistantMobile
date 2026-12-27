package fr.vintedassistant.mobile.data.local

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * Base locale de l'application.
 *
 * Règle : jamais de fallbackToDestructiveMigration. Chaque changement de schéma
 * passe par une migration écrite (ou automatique) et testée, pour ne jamais effacer les données.
 *
 * Historique :
 * - v1 (0.2.0) : articles (titre, coût, prix, statut).
 * - v2 (0.3.0) : fiche complète, photos, ventes, journal des publications.
 * - v3 (0.4.0) : lien de l'annonce Vinted, notifications Vinted reçues.
 * - v4 (0.5.0) : favoris et vues relevés sur Vinted.
 * - v5 (0.6.0) : ventes importées sans date connue.
 * - v6 (0.7.0) : achats fournisseur et coût de revient.
 * - v7 (0.9.0) : code produit fournisseur, commande reçue ou en cours de livraison.
 * - v8 (0.19.0) : pièces commandées jamais reçues.
 * - v9 (1.11.0) : pépites gardées pour plus tard.
 * - v10 (1.12.0) : fournitures (pochettes, matériel), hors stock à vendre.
 * - v11 (1.15.0) : plateforme et mode d'encaissement de chaque vente.
 * - v12 (1.16.0) : notifications de Leboncoin et de Facebook Marketplace (plateforme de chaque notification).
 * - v13 (1.17.0) : mises en vente par plateforme (une fiche peut être en ligne sur plusieurs plateformes).
 * - v14 (1.20.0) : emballage de chaque vente (pochette au prix de revient).
 * - v15 (1.22.0) : eBay (identifiant d'offre et SKU des annonces).
 * - v16 (1.49.0) : état du cadencement des actions (HumanScheduler).
 * - v17 (1.55.0) : modèles parents (table models, articles.model_id), copie de la base avant migration.
 * - v18 (1.57.0) : journal annulable des corrections de stock (table stock_actions).
 * - v19 (1.60.0) : retours de ventes (litige cliente, colis non récupéré, réception, remboursement).
 * - v20 (1.61.0) : suivi des virements (livraison, libération des fonds, virement reçu, dates constatées).
 * - v21 (1.75.0) : suivi des fonds (demande de transfert, sources des dates, journal des décisions).
 * - v22 (1.88.0) : renouvellement des fiches (textes d'annonce, lots de photos, fiches préparées après une vente).
 * - v23 (1.89.0) : matière de chaque fiche.
 * - v24 (1.90.0) : empreinte d'origine des photos des fiches et des lots.
 * - v25 (1.91.0) : offres sur favoris, journal des décisions, bénéfice net minimum par fiche.
 */
@Database(
    entities = [
        ArticleEntity::class, PhotoEntity::class, SaleEntity::class, ListingEventEntity::class,
        VintedNotificationEntity::class, PurchaseOrderEntity::class, PurchaseItemEntity::class,
        WishEntity::class, SupplyEntity::class, PlatformListingEntity::class, SchedulerStateEntity::class,
        ModelEntity::class, StockActionEntity::class, FundsDecisionEntity::class,
        ListingTemplateEntity::class, PhotoLotEntity::class, PhotoLotItemEntity::class, RenewalEntity::class,
        FavoriteOfferEntity::class, DiagnosticLogEntity::class,
    ],
    version = VintedBoostDatabase.VERSION,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3),
        AutoMigration(from = 3, to = 4),
        AutoMigration(from = 4, to = 5),
        AutoMigration(from = 5, to = 6),
        AutoMigration(from = 6, to = 7),
        AutoMigration(from = 7, to = 8),
        // 9 : liste des pépites gardées pour un achat plus tard.
        AutoMigration(from = 8, to = 9),
        // 10 : fournitures.
        AutoMigration(from = 9, to = 10),
        // 11 : plateforme de vente.
        AutoMigration(from = 10, to = 11),
        // 12 : plateforme des notifications.
        AutoMigration(from = 11, to = 12),
        // 13 : mises en vente par plateforme.
        AutoMigration(from = 12, to = 13),
        // 14 : emballage par vente.
        AutoMigration(from = 13, to = 14),
        // 15 : eBay.
        AutoMigration(from = 14, to = 15),
        // 16 : cadencement.
        AutoMigration(from = 15, to = 16),
        // 17 : modèles parents (ajouts seulement : nouvelle table, colonne nullable, index).
        AutoMigration(from = 16, to = 17),
        // 18 : journal du stock (ajout d'une table seulement).
        AutoMigration(from = 17, to = 18),
        // 19 : colonnes retour sur les ventes (ajouts avec valeurs par défaut seulement).
        AutoMigration(from = 18, to = 19),
        // 20 : colonnes suivi des virements sur les ventes (ajouts nullables seulement).
        AutoMigration(from = 19, to = 20),
        // 21 : suivi des fonds (Coffre#33) : demande de transfert, sources des dates, journal des décisions
        // (ajouts seulement : colonne nullable, colonne avec défaut, nouvelle table). Copie de la base avant migration.
        AutoMigration(from = 20, to = 21),
        // 22 : renouvellement des fiches (quatre nouvelles tables, aucune table existante modifiée).
        AutoMigration(from = 21, to = 22),
        // 23 : matière (une colonne avec valeur par défaut).
        AutoMigration(from = 22, to = 23),
        // 24 : empreinte d'origine des photos (deux colonnes avec valeur par défaut).
        AutoMigration(from = 23, to = 24),
        // 25 : offres sur favoris (deux tables, une colonne facultative).
        AutoMigration(from = 24, to = 25),
    ],
)
abstract class VintedBoostDatabase : RoomDatabase() {
    abstract fun articleDao(): ArticleDao
    abstract fun photoDao(): PhotoDao
    abstract fun saleDao(): SaleDao
    abstract fun listingEventDao(): ListingEventDao
    abstract fun vintedNotificationDao(): VintedNotificationDao
    abstract fun purchaseDao(): PurchaseDao
    abstract fun wishDao(): WishDao
    abstract fun supplyDao(): SupplyDao
    abstract fun platformListingDao(): PlatformListingDao
    abstract fun schedulerStateDao(): SchedulerStateDao
    abstract fun modelDao(): ModelDao
    abstract fun stockActionDao(): StockActionDao
    abstract fun fundsDecisionDao(): FundsDecisionDao
    abstract fun renewalDao(): RenewalDao
    abstract fun favoriteOfferDao(): FavoriteOfferDao
    abstract fun diagnosticLogDao(): DiagnosticLogDao

    companion object {
        const val FILE_NAME = "vinted_boost.db"
        const val VERSION = 25

        fun create(context: Context, name: String? = FILE_NAME): VintedBoostDatabase {
            val builder = if (name == null) {
                Room.inMemoryDatabaseBuilder(context.applicationContext, VintedBoostDatabase::class.java)
            } else {
                // Base plus ancienne que ce code : copie intacte avant que Room ne la migre.
                PreMigrationBackup.copyIfOlder(context.getDatabasePath(name), VERSION, java.io.File(context.filesDir, PreMigrationBackup.DIR))
                Room.databaseBuilder(context.applicationContext, VintedBoostDatabase::class.java, name)
            }
            return builder.build()
        }
    }
}

package com.medstock.pro.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.medstock.pro.data.local.dao.*
import com.medstock.pro.data.local.entity.*

@Database(
    entities = [
        ProductEntity::class,
        BatchEntity::class,
        PartyEntity::class,
        PurchaseInvoiceEntity::class,
        PurchaseItemEntity::class,
        SaleInvoiceEntity::class,
        SaleItemEntity::class,
        PartyTransactionEntity::class,
        ExpiryActionEntity::class,
        CatalogueImportEntity::class,
        CatalogueProductEntity::class
    ],
    version = 2,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun productDao(): ProductDao
    abstract fun batchDao(): BatchDao
    abstract fun partyDao(): PartyDao
    abstract fun partyTransactionDao(): PartyTransactionDao
    abstract fun purchaseDao(): PurchaseDao
    abstract fun saleDao(): SaleDao
    abstract fun expiryActionDao(): ExpiryActionDao
    abstract fun catalogueDao(): CatalogueDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        /**
         * Safe non-destructive migration v1 -> v2:
         * - Preserves ALL existing inventory, batches, parties, sales, purchases & ledger records.
         * - Creates completely separate `catalogue_imports` and `catalogue_products` tables.
         * - Adds read-accelerating composite indexes for View Bill, search & expiry queries.
         */
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `catalogue_imports` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `fileName` TEXT NOT NULL,
                        `fileType` TEXT NOT NULL,
                        `importedAtMillis` INTEGER NOT NULL,
                        `totalDetected` INTEGER NOT NULL,
                        `recognizedCount` INTEGER NOT NULL,
                        `duplicateCount` INTEGER NOT NULL,
                        `incompleteCount` INTEGER NOT NULL,
                        `skippedCount` INTEGER NOT NULL,
                        `status` TEXT NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_catalogue_imports_importedAtMillis` ON `catalogue_imports` (`importedAtMillis`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_catalogue_imports_fileName` ON `catalogue_imports` (`fileName`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `catalogue_products` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `sourceImportId` INTEGER NOT NULL,
                        `sourceFileName` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `brandName` TEXT NOT NULL,
                        `genericName` TEXT NOT NULL,
                        `strength` TEXT NOT NULL,
                        `dosageForm` TEXT NOT NULL,
                        `packSize` TEXT NOT NULL,
                        `manufacturer` TEXT NOT NULL,
                        `category` TEXT NOT NULL,
                        `hsnCode` TEXT NOT NULL,
                        `gstPercent` REAL NOT NULL,
                        `mrp` REAL NOT NULL,
                        `barcode` TEXT,
                        `extraInfo` TEXT NOT NULL,
                        `isIncomplete` INTEGER NOT NULL,
                        `is_deleted` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        FOREIGN KEY(`sourceImportId`) REFERENCES `catalogue_imports`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_catalogue_products_sourceImportId` ON `catalogue_products` (`sourceImportId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_catalogue_products_name` ON `catalogue_products` (`name`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_catalogue_products_brandName` ON `catalogue_products` (`brandName`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_catalogue_products_genericName` ON `catalogue_products` (`genericName`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_catalogue_products_manufacturer` ON `catalogue_products` (`manufacturer`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_catalogue_products_category` ON `catalogue_products` (`category`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_catalogue_products_barcode` ON `catalogue_products` (`barcode`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_catalogue_products_is_deleted` ON `catalogue_products` (`is_deleted`)")

                // Defensive cleanup: never leave undeclared indexes on existing v1 tables
                // because Room 2.6.1 TableInfo.equals checks exact Set equality on indices.
                db.execSQL("DROP INDEX IF EXISTS `idx_products_del_name`")
                db.execSQL("DROP INDEX IF EXISTS `idx_batches_prod_del_exp`")
                db.execSQL("DROP INDEX IF EXISTS `idx_sale_invoices_del_date`")
                db.execSQL("DROP INDEX IF EXISTS `idx_sale_invoices_invno`")
                db.execSQL("DROP INDEX IF EXISTS `idx_purchase_invoices_del_date`")
            }
        }

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "medstock_pro.db"
                )
                    .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}

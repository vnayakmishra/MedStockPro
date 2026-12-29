package com.medstock.pro.data.local.dao

import androidx.room.*
import com.medstock.pro.data.local.entity.PurchaseInvoiceEntity
import com.medstock.pro.data.local.entity.PurchaseItemEntity
import com.medstock.pro.data.local.entity.SaleInvoiceEntity
import com.medstock.pro.data.local.entity.SaleItemEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface PurchaseDao {
    @Query("SELECT * FROM purchase_invoices WHERE is_deleted = 0 ORDER BY invoiceDateMillis DESC")
    fun observeAllPurchases(): Flow<List<PurchaseInvoiceEntity>>

    @Query("SELECT * FROM purchase_invoices WHERE is_deleted = 0 ORDER BY invoiceDateMillis DESC")
    suspend fun getAllPurchasesOnce(): List<PurchaseInvoiceEntity>

    @Query("SELECT * FROM purchase_items")
    suspend fun getAllPurchaseItemsOnce(): List<PurchaseItemEntity>

    @Query("SELECT * FROM purchase_items WHERE purchaseInvoiceId = :invoiceId")
    suspend fun getItemsForPurchase(invoiceId: Long): List<PurchaseItemEntity>

    @Query(
        """
        SELECT * FROM purchase_items
        WHERE (productId = :productId OR LOWER(TRIM(productName)) = LOWER(TRIM(:productName)))
          AND (ptrPerPack > 0 OR mrpPerPack > 0)
        ORDER BY id DESC
        LIMIT 1
        """
    )
    suspend fun findLatestItemForProduct(productId: Long, productName: String): PurchaseItemEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertInvoice(invoice: PurchaseInvoiceEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertItems(items: List<PurchaseItemEntity>)

    @Query("DELETE FROM purchase_items")
    suspend fun deleteAllItems()

    @Query("DELETE FROM purchase_invoices")
    suspend fun deleteAllInvoices()
}

@Dao
interface SaleDao {
    @Query("SELECT * FROM sale_invoices WHERE is_deleted = 0 ORDER BY invoiceDateMillis DESC")
    fun observeAllSales(): Flow<List<SaleInvoiceEntity>>

    @Query("SELECT * FROM sale_invoices WHERE is_deleted = 0 ORDER BY invoiceDateMillis DESC")
    suspend fun getAllSalesOnce(): List<SaleInvoiceEntity>

    @Query("SELECT * FROM sale_invoices WHERE id = :id LIMIT 1")
    suspend fun getSaleById(id: Long): SaleInvoiceEntity?

    @Query("SELECT * FROM sale_items")
    fun observeAllSaleItems(): Flow<List<SaleItemEntity>>

    @Query("SELECT * FROM sale_items")
    suspend fun getAllSaleItemsOnce(): List<SaleItemEntity>

    @Query("SELECT * FROM sale_items WHERE saleInvoiceId = :invoiceId")
    suspend fun getItemsForSale(invoiceId: Long): List<SaleItemEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertInvoice(invoice: SaleInvoiceEntity): Long

    @Update
    suspend fun updateInvoice(invoice: SaleInvoiceEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertItems(items: List<SaleItemEntity>)

    @Query("DELETE FROM sale_items")
    suspend fun deleteAllItems()

    @Query("DELETE FROM sale_invoices")
    suspend fun deleteAllInvoices()
}

package com.medstock.pro.data.local.dao

import androidx.room.*
import com.medstock.pro.data.local.entity.BatchEntity
import com.medstock.pro.data.local.entity.ProductEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ProductDao {
    @Query("SELECT * FROM products WHERE is_deleted = 0 ORDER BY name ASC")
    fun observeAllProducts(): Flow<List<ProductEntity>>

    @Query("SELECT * FROM products WHERE is_deleted = 0 ORDER BY name ASC")
    suspend fun getAllProductsOnce(): List<ProductEntity>

    @Query("SELECT * FROM products WHERE id = :id LIMIT 1")
    suspend fun getProductById(id: Long): ProductEntity?

    @Query("SELECT * FROM products WHERE barcode = :barcode AND is_deleted = 0 LIMIT 1")
    suspend fun getProductByBarcode(barcode: String): ProductEntity?

    @Query("SELECT * FROM products WHERE LOWER(name) = LOWER(:name) AND is_deleted = 0 LIMIT 1")
    suspend fun getProductByName(name: String): ProductEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertProduct(product: ProductEntity): Long

    @Update
    suspend fun updateProduct(product: ProductEntity)

    @Query("UPDATE products SET is_deleted = 1, updated_at = :now, sync_status = 'PENDING' WHERE id = :id")
    suspend fun softDeleteProduct(id: Long, now: Long = System.currentTimeMillis())

    @Query("SELECT COUNT(*) FROM products WHERE is_deleted = 0")
    suspend fun countProducts(): Int

    @Query("DELETE FROM products")
    suspend fun deleteAll()
}

@Dao
interface BatchDao {
    @Query("SELECT * FROM batches WHERE is_deleted = 0 ORDER BY expiryDateMillis ASC")
    fun observeAllBatches(): Flow<List<BatchEntity>>

    @Query("SELECT * FROM batches WHERE is_deleted = 0 ORDER BY expiryDateMillis ASC")
    suspend fun getAllBatchesOnce(): List<BatchEntity>

    @Query("SELECT * FROM batches WHERE productId = :productId AND is_deleted = 0 ORDER BY expiryDateMillis ASC")
    fun observeBatchesForProduct(productId: Long): Flow<List<BatchEntity>>

    @Query("SELECT * FROM batches WHERE productId = :productId AND is_deleted = 0 ORDER BY expiryDateMillis ASC")
    suspend fun getBatchesForProductOnce(productId: Long): List<BatchEntity>

    @Query("SELECT * FROM batches WHERE productId = :productId AND LOWER(batchNumber) = LOWER(:batchNo) AND is_deleted = 0 LIMIT 1")
    suspend fun findBatch(productId: Long, batchNo: String): BatchEntity?

    @Query("SELECT * FROM batches WHERE id = :id LIMIT 1")
    suspend fun getBatchById(id: Long): BatchEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBatch(batch: BatchEntity): Long

    @Update
    suspend fun updateBatch(batch: BatchEntity)

    @Query("UPDATE batches SET quantityUnits = quantityUnits + :deltaUnits, updated_at = :now, sync_status = 'PENDING' WHERE id = :batchId")
    suspend fun adjustQuantity(batchId: Long, deltaUnits: Int, now: Long = System.currentTimeMillis())

    @Query("UPDATE batches SET is_deleted = 1, updated_at = :now, sync_status = 'PENDING' WHERE id = :batchId")
    suspend fun softDeleteBatch(batchId: Long, now: Long = System.currentTimeMillis())

    @Query("DELETE FROM batches")
    suspend fun deleteAll()
}

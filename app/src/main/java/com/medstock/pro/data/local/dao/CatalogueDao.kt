package com.medstock.pro.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.medstock.pro.data.local.entity.CatalogueImportEntity
import com.medstock.pro.data.local.entity.CatalogueProductEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface CatalogueDao {
    // ---- Import File History ----
    @Query("SELECT * FROM catalogue_imports ORDER BY importedAtMillis DESC")
    fun observeImports(): Flow<List<CatalogueImportEntity>>

    @Query("SELECT * FROM catalogue_imports ORDER BY importedAtMillis DESC")
    suspend fun getAllImportsOnce(): List<CatalogueImportEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertImport(entity: CatalogueImportEntity): Long

    @Update
    suspend fun updateImport(entity: CatalogueImportEntity)

    @Query("DELETE FROM catalogue_imports WHERE id = :importId")
    suspend fun deleteImportById(importId: Long)

    // ---- Catalogue Products (Master Reference Library) ----
    @Query("SELECT COUNT(*) FROM catalogue_products WHERE is_deleted = 0")
    fun observeCatalogueCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM catalogue_products WHERE is_deleted = 0")
    suspend fun countCatalogue(): Int

    @Query("SELECT DISTINCT manufacturer FROM catalogue_products WHERE is_deleted = 0 AND manufacturer != '' ORDER BY manufacturer ASC")
    fun observeManufacturers(): Flow<List<String>>

    @Query("SELECT DISTINCT category FROM catalogue_products WHERE is_deleted = 0 AND category != '' ORDER BY category ASC")
    fun observeCategories(): Flow<List<String>>

    @Query(
        """
        SELECT * FROM catalogue_products
        WHERE is_deleted = 0
          AND (:category = '' OR category = :category)
          AND (:manufacturer = '' OR manufacturer = :manufacturer)
          AND (
              :query = ''
              OR name LIKE '%' || :query || '%'
              OR brandName LIKE '%' || :query || '%'
              OR genericName LIKE '%' || :query || '%'
              OR manufacturer LIKE '%' || :query || '%'
              OR barcode LIKE '%' || :query || '%'
          )
        ORDER BY name ASC
        LIMIT :limit
        """
    )
    suspend fun searchPaged(
        query: String,
        category: String,
        manufacturer: String,
        limit: Int
    ): List<CatalogueProductEntity>

    @Query(
        """
        SELECT COUNT(*) FROM catalogue_products
        WHERE is_deleted = 0
          AND (:category = '' OR category = :category)
          AND (:manufacturer = '' OR manufacturer = :manufacturer)
          AND (
              :query = ''
              OR name LIKE '%' || :query || '%'
              OR brandName LIKE '%' || :query || '%'
              OR genericName LIKE '%' || :query || '%'
              OR manufacturer LIKE '%' || :query || '%'
              OR barcode LIKE '%' || :query || '%'
          )
        """
    )
    suspend fun countFiltered(
        query: String,
        category: String,
        manufacturer: String
    ): Int

    @Query("SELECT * FROM catalogue_products WHERE is_deleted = 0 ORDER BY name ASC")
    suspend fun getAllCatalogueOnce(): List<CatalogueProductEntity>

    @Query("SELECT * FROM catalogue_products WHERE id IN (:ids) AND is_deleted = 0 ORDER BY name ASC")
    suspend fun getByIds(ids: List<Long>): List<CatalogueProductEntity>

    @Query("SELECT id FROM catalogue_products WHERE is_deleted = 0 AND (:category = '' OR category = :category) AND (:manufacturer = '' OR manufacturer = :manufacturer) AND (:query = '' OR name LIKE '%' || :query || '%' OR brandName LIKE '%' || :query || '%' OR genericName LIKE '%' || :query || '%' OR manufacturer LIKE '%' || :query || '%' OR barcode LIKE '%' || :query || '%')")
    suspend fun getMatchingIds(query: String, category: String, manufacturer: String): List<Long>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<CatalogueProductEntity>)

    @Update
    suspend fun updateProduct(item: CatalogueProductEntity)

    @Update
    suspend fun updateAll(items: List<CatalogueProductEntity>)

    @Query("DELETE FROM catalogue_products WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("DELETE FROM catalogue_products WHERE sourceImportId = :importId")
    suspend fun deleteByImportId(importId: Long)

    @Query("DELETE FROM catalogue_products")
    suspend fun deleteAllProducts()

    @Query("DELETE FROM catalogue_imports")
    suspend fun deleteAllImports()
}

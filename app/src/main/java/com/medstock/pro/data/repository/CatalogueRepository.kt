package com.medstock.pro.data.repository

import android.content.Context
import androidx.room.withTransaction
import com.medstock.pro.data.local.AppDatabase
import com.medstock.pro.data.local.entity.CatalogueImportEntity
import com.medstock.pro.data.local.entity.CatalogueProductEntity
import com.medstock.pro.data.local.entity.ProductEntity
import com.medstock.pro.domain.intelligence.ProductKnowledgeBase
import com.medstock.pro.domain.util.CatalogueFileImporter
import com.medstock.pro.domain.util.CataloguePreviewResult
import com.medstock.pro.domain.util.CatalogueRowStatus
import com.medstock.pro.domain.util.DuplicatePolicy
import com.medstock.pro.domain.util.ExistingStockSignature
import com.medstock.pro.domain.util.FormatUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File

data class CatalogueImportCommitSummary(
    val importId: Long,
    val inserted: Int,
    val updated: Int,
    val skipped: Int
)

/**
 * Explicit user-confirmed payload required before ANY catalogue product enters physical stock.
 * Guarantees zero fake stock quantities, zero fake batches, and zero fake expiry dates.
 */
data class CatalogueStockEntryPayload(
    val catalogueItem: CatalogueProductEntity,
    val batchNumber: String,
    val mfgLabel: String = "",
    val expiryLabel: String,
    val qtyPacks: Int,
    val ptrPerPack: Double,
    val mrpPerPack: Double,
    val saleRatePerPack: Double,
    val supplierId: Long? = null,
    val purchaseDateMillis: Long = System.currentTimeMillis()
)

/**
 * Dedicated repository for the Preloaded Medicine Catalogue / Product Master Library.
 * Strictly separated from physical inventory (`products` / `batches`) except during explicit
 * user-confirmed `commitStockEntries(...)`.
 */
class CatalogueRepository(
    private val context: Context,
    private val db: AppDatabase,
    private val pharmacyRepository: PharmacyRepository
) {
    private val dao = db.catalogueDao()

    val importsFlow: Flow<List<CatalogueImportEntity>> = dao.observeImports()
    val catalogueCountFlow: Flow<Int> = dao.observeCatalogueCount()
    val manufacturersFlow: Flow<List<String>> = dao.observeManufacturers()
    val categoriesFlow: Flow<List<String>> = dao.observeCategories()

    suspend fun getAllCatalogueOnce(): List<CatalogueProductEntity> =
        withContext(Dispatchers.IO) { dao.getAllCatalogueOnce() }

    suspend fun getExistingInventorySignatures(): List<ExistingStockSignature> =
        withContext(Dispatchers.IO) {
            db.productDao().getAllProductsOnce().map {
                ExistingStockSignature(
                    productId = it.id,
                    name = it.name,
                    genericName = it.genericName,
                    barcode = it.barcode
                )
            }
        }

    suspend fun searchPaged(
        query: String,
        category: String,
        manufacturer: String,
        limit: Int
    ): Pair<List<CatalogueProductEntity>, Int> = withContext(Dispatchers.IO) {
        val q = query.trim()
        val rows = dao.searchPaged(q, category, manufacturer, limit)
        val total = dao.countFiltered(q, category, manufacturer)
        rows to total
    }

    suspend fun getMatchingIds(query: String, category: String, manufacturer: String): List<Long> =
        withContext(Dispatchers.IO) {
            dao.getMatchingIds(query.trim(), category, manufacturer)
        }

    suspend fun getByIds(ids: List<Long>): List<CatalogueProductEntity> =
        withContext(Dispatchers.IO) {
            if (ids.isEmpty()) emptyList()
            else ids.chunked(500).flatMap { chunk -> dao.getByIds(chunk) }
        }

    /**
     * Commits a verified preview ONLY into `catalogue_imports` & `catalogue_products`.
     * Uses chunked transactions (250 rows/chunk) so 2,000+ rows remain responsive and recoverable.
     * NEVER touches actual stock, batches, purchases, sales, or profit tables.
     */
    suspend fun commitCatalogueImport(
        fileName: String,
        fileType: String,
        preview: CataloguePreviewResult,
        policy: DuplicatePolicy,
        onProgress: (done: Int, total: Int) -> Unit
    ): CatalogueImportCommitSummary = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val importId = dao.insertImport(
            CatalogueImportEntity(
                fileName = fileName,
                fileType = fileType,
                importedAtMillis = now,
                totalDetected = preview.totalDetected,
                recognizedCount = preview.recognizedCount,
                duplicateCount = preview.duplicateCount,
                incompleteCount = preview.incompleteCount,
                skippedCount = 0,
                status = "PARTIAL"
            )
        )

        val existingById = dao.getAllCatalogueOnce().associateBy { it.id }
        val toInsert = ArrayList<CatalogueProductEntity>()
        val toUpdate = ArrayList<CatalogueProductEntity>()
        var skipped = 0
        val seenKeys = HashSet<String>(preview.rows.size)

        for (row in preview.rows) {
            val key = CatalogueFileImporter.duplicateKey(row.name, row.brandName, row.genericName, row.strength, row.packSize)
            if (row.status == CatalogueRowStatus.DUPLICATE_CATALOGUE) {
                val existing = row.matchedCatalogueId?.let { existingById[it] }
                when {
                    existing == null -> {
                        // Intra-file duplicate
                        skipped++
                    }
                    policy == DuplicatePolicy.SKIP -> {
                        skipped++
                    }
                    policy == DuplicatePolicy.MERGE -> {
                        toUpdate.add(
                            existing.copy(
                                brandName = existing.brandName.ifBlank { row.brandName },
                                genericName = existing.genericName.ifBlank { row.genericName },
                                strength = existing.strength.ifBlank { row.strength },
                                dosageForm = existing.dosageForm.ifBlank { row.dosageForm },
                                packSize = existing.packSize.ifBlank { row.packSize },
                                manufacturer = existing.manufacturer.ifBlank { row.manufacturer },
                                category = existing.category.ifBlank { row.category },
                                mrp = if (existing.mrp > 0.0) existing.mrp else row.mrp,
                                barcode = existing.barcode ?: row.barcode,
                                extraInfo = existing.extraInfo.ifBlank { row.extraInfo },
                                isIncomplete = existing.isIncomplete && row.isIncomplete,
                                updatedAt = now
                            )
                        )
                    }
                    policy == DuplicatePolicy.UPDATE -> {
                        toUpdate.add(
                            existing.copy(
                                name = row.name,
                                brandName = row.brandName.ifBlank { existing.brandName },
                                genericName = row.genericName.ifBlank { existing.genericName },
                                strength = row.strength.ifBlank { existing.strength },
                                dosageForm = row.dosageForm.ifBlank { existing.dosageForm },
                                packSize = row.packSize.ifBlank { existing.packSize },
                                manufacturer = row.manufacturer.ifBlank { existing.manufacturer },
                                category = row.category.ifBlank { existing.category },
                                hsnCode = row.hsnCode.ifBlank { existing.hsnCode },
                                gstPercent = if (row.gstPercent > 0.0) row.gstPercent else existing.gstPercent,
                                mrp = if (row.mrp > 0.0) row.mrp else existing.mrp,
                                barcode = row.barcode ?: existing.barcode,
                                extraInfo = row.extraInfo.ifBlank { existing.extraInfo },
                                isIncomplete = row.isIncomplete,
                                updatedAt = now
                            )
                        )
                    }
                }
            } else {
                if (!seenKeys.add(key)) {
                    skipped++
                } else {
                    toInsert.add(
                        CatalogueProductEntity(
                            sourceImportId = importId,
                            sourceFileName = fileName,
                            name = row.name,
                            brandName = row.brandName,
                            genericName = row.genericName,
                            strength = row.strength,
                            dosageForm = row.dosageForm,
                            packSize = row.packSize,
                            manufacturer = row.manufacturer,
                            category = row.category,
                            hsnCode = row.hsnCode,
                            gstPercent = row.gstPercent,
                            mrp = row.mrp,
                            barcode = row.barcode,
                            extraInfo = row.extraInfo,
                            isIncomplete = row.isIncomplete,
                            createdAt = now,
                            updatedAt = now
                        )
                    )
                }
            }
        }

        val totalWork = (toInsert.size + toUpdate.size).coerceAtLeast(1)
        var done = 0
        for (chunk in toInsert.chunked(250)) {
            db.withTransaction { dao.insertAll(chunk) }
            done += chunk.size
            onProgress(done, totalWork)
        }
        for (chunk in toUpdate.chunked(250)) {
            db.withTransaction { dao.updateAll(chunk) }
            done += chunk.size
            onProgress(done, totalWork)
        }

        dao.updateImport(
            CatalogueImportEntity(
                id = importId,
                fileName = fileName,
                fileType = fileType,
                importedAtMillis = now,
                totalDetected = preview.totalDetected,
                recognizedCount = toInsert.size + toUpdate.size,
                duplicateCount = preview.duplicateCount,
                incompleteCount = preview.incompleteCount,
                skippedCount = skipped,
                status = "COMPLETED"
            )
        )

        CatalogueImportCommitSummary(
            importId = importId,
            inserted = toInsert.size,
            updated = toUpdate.size,
            skipped = skipped
        )
    }

    suspend fun updateCatalogueItem(item: CatalogueProductEntity) = withContext(Dispatchers.IO) {
        dao.updateProduct(item.copy(updatedAt = System.currentTimeMillis()))
    }

    suspend fun deleteSelected(ids: List<Long>) = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext
        db.withTransaction {
            ids.chunked(500).forEach { dao.deleteByIds(it) }
        }
    }

    /** Deletes an import record & its catalogue rows. NEVER deletes physical inventory or sales! */
    suspend fun deleteImport(importId: Long) = withContext(Dispatchers.IO) {
        db.withTransaction {
            dao.deleteByImportId(importId)
            dao.deleteImportById(importId)
        }
    }

    /**
     * Converts explicitly confirmed catalogue items into REAL physical stock batches.
     * If a matching product already exists in `products`, reuses it and adds a new batch
     * without creating a duplicate product master!
     */
    suspend fun commitStockEntries(payloads: List<CatalogueStockEntryPayload>): Int =
        withContext(Dispatchers.IO) {
            var addedCount = 0
            for (entry in payloads) {
                if (entry.qtyPacks <= 0 || entry.batchNumber.isBlank() || entry.expiryLabel.isBlank()) continue
                val cat = entry.catalogueItem
                val formInfo = ProductKnowledgeBase.detectForm(cat.dosageForm.ifBlank { cat.name })
                val existingProduct = cat.barcode?.takeIf { it.isNotBlank() }?.let { db.productDao().getProductByBarcode(it) }
                    ?: db.productDao().getProductByName(cat.name)

                val targetProduct = existingProduct ?: ProductEntity(
                    name = cat.name,
                    genericName = cat.genericName,
                    manufacturer = cat.manufacturer,
                    category = cat.category.ifBlank { formInfo?.category ?: "Tablet" },
                    barcode = cat.barcode,
                    hsnCode = cat.hsnCode.ifBlank { formInfo?.hsnCode ?: "3004" },
                    gstPercent = cat.gstPercent.takeIf { it >= 0.0 } ?: (formInfo?.gstPercent ?: 12.0),
                    packUnit = formInfo?.packUnit ?: "Strip",
                    unitsPerPack = formInfo?.defaultUnitsPerPack ?: 10
                )

                pharmacyRepository.saveProductWithOptionalBatch(
                    product = targetProduct,
                    batchNumber = entry.batchNumber.trim().uppercase(),
                    expiryLabel = entry.expiryLabel.trim(),
                    qtyPacks = entry.qtyPacks,
                    looseUnits = 0,
                    ptrPerPack = entry.ptrPerPack,
                    mrpPerPack = entry.mrpPerPack,
                    saleRatePerPack = if (entry.saleRatePerPack > 0.0) entry.saleRatePerPack else entry.mrpPerPack,
                    supplierId = entry.supplierId
                )
                addedCount++
            }
            addedCount
        }

    suspend fun exportCatalogueCsv(): File = withContext(Dispatchers.IO) {
        val all = dao.getAllCatalogueOnce()
        val file = File(context.cacheDir, "medstock_catalogue_${System.currentTimeMillis()}.csv")
        val sb = StringBuilder()
        sb.appendLine("Product Name,Brand,Composition / Salt,Strength,Dosage Form,Pack Size,Manufacturer,Category,HSN,GST %,MRP,Barcode,Source File")
        for (item in all) {
            sb.appendLine(
                listOf(
                    FormatUtils.csvEscape(item.name),
                    FormatUtils.csvEscape(item.brandName),
                    FormatUtils.csvEscape(item.genericName),
                    FormatUtils.csvEscape(item.strength),
                    FormatUtils.csvEscape(item.dosageForm),
                    FormatUtils.csvEscape(item.packSize),
                    FormatUtils.csvEscape(item.manufacturer),
                    FormatUtils.csvEscape(item.category),
                    FormatUtils.csvEscape(item.hsnCode),
                    item.gstPercent.toString(),
                    "%.2f".format(item.mrp),
                    FormatUtils.csvEscape(item.barcode),
                    FormatUtils.csvEscape(item.sourceFileName)
                ).joinToString(",")
            )
        }
        file.writeText(sb.toString(), Charsets.UTF_8)
        file
    }
}

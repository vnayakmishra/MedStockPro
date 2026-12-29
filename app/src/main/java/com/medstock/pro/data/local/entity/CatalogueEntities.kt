package com.medstock.pro.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Import file history for the Preloaded Medicine Catalogue / Product Master Library.
 * Completely separate from physical purchase invoices and actual stock.
 */
@Entity(
    tableName = "catalogue_imports",
    indices = [
        Index(value = ["importedAtMillis"]),
        Index(value = ["fileName"])
    ]
)
data class CatalogueImportEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val fileName: String,
    val fileType: String, // "PDF", "XLSX", "XLS", "CSV", "TSV"
    val importedAtMillis: Long = System.currentTimeMillis(),
    val totalDetected: Int = 0,
    val recognizedCount: Int = 0,
    val duplicateCount: Int = 0,
    val incompleteCount: Int = 0,
    val skippedCount: Int = 0,
    val status: String = "COMPLETED" // "COMPLETED" | "PARTIAL"
)

/**
 * Master reference record for medicines & cosmetics imported from external PDF/Excel/CSV lists.
 *
 * CRITICAL GUARANTEE:
 * Records here NEVER affect actual stock quantity, batch inventory, stock valuation,
 * purchases, sales, or profit calculations. A product enters physical inventory ONLY
 * when the user explicitly selects it and submits the Add-to-Stock form with real batch,
 * expiry, quantity, and pricing details.
 */
@Entity(
    tableName = "catalogue_products",
    foreignKeys = [
        ForeignKey(
            entity = CatalogueImportEntity::class,
            parentColumns = ["id"],
            childColumns = ["sourceImportId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["sourceImportId"]),
        Index(value = ["name"]),
        Index(value = ["brandName"]),
        Index(value = ["genericName"]),
        Index(value = ["manufacturer"]),
        Index(value = ["category"]),
        Index(value = ["barcode"]),
        Index(value = ["is_deleted"])
    ]
)
data class CatalogueProductEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val sourceImportId: Long,
    val sourceFileName: String = "",
    val name: String,
    val brandName: String = "",
    val genericName: String = "",
    val strength: String = "",
    val dosageForm: String = "",
    val packSize: String = "",
    val manufacturer: String = "",
    val category: String = "Tablet",
    val hsnCode: String = "3004",
    val gstPercent: Double = 12.0,
    val mrp: Double = 0.0,
    val barcode: String? = null,
    val extraInfo: String = "",
    val isIncomplete: Boolean = false,
    @ColumnInfo(name = "is_deleted")
    val isDeleted: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

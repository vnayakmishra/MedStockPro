package com.medstock.pro.data.local.entity

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "batches",
    foreignKeys = [
        ForeignKey(
            entity = ProductEntity::class,
            parentColumns = ["id"],
            childColumns = ["productId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["productId"]),
        Index(value = ["expiryDateMillis"]),
        Index(value = ["batchNumber"])
    ]
)
data class BatchEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val productId: Long,
    val batchNumber: String,
    val expiryDateMillis: Long,
    val expiryLabel: String, // e.g., "08/27"
    val quantityUnits: Int,  // Total individual units (e.g., tablets or bottles)
    val purchaseRatePerPack: Double, // PTR ex-GST
    val mrpPerPack: Double,          // Maximum Retail Price (inclusive of GST)
    val saleRatePerPack: Double,     // Default selling price per pack (inclusive of GST)
    val gstPercent: Double,
    val supplierId: Long? = null,
    val purchaseInvoiceId: Long? = null,
    @Embedded val sync: SyncMeta = SyncMeta()
)

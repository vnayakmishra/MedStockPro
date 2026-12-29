package com.medstock.pro.data.local.entity

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "purchase_invoices",
    indices = [Index(value = ["supplierId"]), Index(value = ["invoiceDateMillis"])]
)
data class PurchaseInvoiceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val invoiceNumber: String,
    val supplierId: Long?,
    val supplierName: String,
    val invoiceDateMillis: Long,
    val subTotal: Double,
    val discountAmount: Double,
    val gstAmount: Double,
    val roundOff: Double,
    val totalAmount: Double,
    val paidAmount: Double,
    val paymentStatus: String, // PAID, PARTIAL, CREDIT
    val ocrRawText: String? = null,
    val notes: String = "",
    @Embedded val sync: SyncMeta = SyncMeta()
)

@Entity(
    tableName = "purchase_items",
    foreignKeys = [
        ForeignKey(
            entity = PurchaseInvoiceEntity::class,
            parentColumns = ["id"],
            childColumns = ["purchaseInvoiceId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["purchaseInvoiceId"]), Index(value = ["productId"])]
)
data class PurchaseItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val purchaseInvoiceId: Long,
    val productId: Long,
    val productName: String,
    val hsnCode: String,
    val batchNumber: String,
    val expiryLabel: String,
    val qtyPacks: Int,
    val freePacks: Int = 0,
    val ptrPerPack: Double,
    val mrpPerPack: Double,
    val discountPercent: Double = 0.0,
    val gstPercent: Double = 12.0,
    val lineTotal: Double
)

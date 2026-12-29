package com.medstock.pro.data.local.entity

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "sale_invoices",
    indices = [Index(value = ["customerId"]), Index(value = ["invoiceDateMillis"])]
)
data class SaleInvoiceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val invoiceNumber: String,
    val customerId: Long? = null,
    val customerName: String = "Walk-in Customer",
    val customerPhone: String = "",
    val doctorName: String = "",
    val invoiceDateMillis: Long,
    val subTotal: Double,
    val discountAmount: Double,
    val taxableAmount: Double,
    val cgstAmount: Double,
    val sgstAmount: Double,
    val gstAmount: Double,
    val roundOff: Double,
    val totalAmount: Double,
    val paidAmount: Double,
    val paymentMode: String, // CASH, UPI, CARD, CREDIT, MIXED
    val paymentStatus: String, // PAID, PARTIAL, CREDIT
    val totalCostAmount: Double,
    val grossProfitAmount: Double,
    val notes: String = "",
    @Embedded val sync: SyncMeta = SyncMeta()
)

@Entity(
    tableName = "sale_items",
    foreignKeys = [
        ForeignKey(
            entity = SaleInvoiceEntity::class,
            parentColumns = ["id"],
            childColumns = ["saleInvoiceId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["saleInvoiceId"]), Index(value = ["productId"])]
)
data class SaleItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val saleInvoiceId: Long,
    val productId: Long,
    val productName: String,
    val hsnCode: String,
    val batchId: Long,
    val batchNumber: String,
    val expiryLabel: String,
    val qtyUnits: Int,
    val unitsPerPack: Int,
    val packUnit: String,
    val mrpPerPack: Double,
    val saleRatePerPack: Double,
    val costPerUnitSnapshot: Double,
    val discountPercent: Double,
    val gstPercent: Double,
    val taxableAmount: Double,
    val gstAmount: Double,
    val lineTotal: Double,
    val lineProfit: Double
)

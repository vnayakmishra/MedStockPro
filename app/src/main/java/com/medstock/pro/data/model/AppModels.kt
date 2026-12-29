package com.medstock.pro.data.model

import com.medstock.pro.data.local.entity.BatchEntity
import com.medstock.pro.data.local.entity.PartyEntity
import com.medstock.pro.data.local.entity.ProductEntity
import com.medstock.pro.domain.util.ExpiryBucket
import com.medstock.pro.domain.util.FormatUtils

data class StoreProfile(
    val storeName: String = "Arogya Medical & Chemist",
    val address: String = "14, MG Road, Bengaluru 560001",
    val phone: String = "9876543210",
    val gstin: String = "29ABCDE1234F1Z5",
    val drugLicenseNo: String = "KA-BG-20B-10421 / 21B-10422",
    val invoicePrefix: String = "MSP",
    val defaultGstPercent: Double = 12.0,
    val expiryAlertDays: Int = 60,
    val nextInvoiceSeq: Int = 1001,
    val upiId: String = "",
    val isDemoDataLoaded: Boolean = false
)

data class ProductWithBatches(
    val product: ProductEntity,
    val batches: List<BatchEntity>
) {
    val activeBatches: List<BatchEntity>
        get() = batches.filter { !it.sync.isDeleted && it.quantityUnits > 0 }
            .sortedBy { it.expiryDateMillis }

    val totalUnits: Int
        get() = activeBatches.sumOf { it.quantityUnits }

    val totalPacksApprox: Double
        get() = totalUnits.toDouble() / product.unitsPerPack.coerceAtLeast(1)

    val stockValueAtCost: Double
        get() = activeBatches.sumOf { batch ->
            val packs = batch.quantityUnits.toDouble() / product.unitsPerPack.coerceAtLeast(1)
            val effectiveCostPerPack = batch.purchaseRatePerPack * (1.0 + batch.gstPercent / 100.0)
            packs * effectiveCostPerPack
        }

    val stockValueAtMrp: Double
        get() = activeBatches.sumOf { batch ->
            val packs = batch.quantityUnits.toDouble() / product.unitsPerPack.coerceAtLeast(1)
            packs * batch.mrpPerPack
        }

    val isLowStock: Boolean
        get() = totalUnits > 0 && totalPacksApprox <= product.reorderLevel

    val isOutOfStock: Boolean
        get() = totalUnits <= 0

    val earliestExpiryMillis: Long?
        get() = activeBatches.minOfOrNull { it.expiryDateMillis }

    val earliestExpiryLabel: String
        get() = activeBatches.firstOrNull()?.expiryLabel ?: "—"

    val worstExpiryBucket: ExpiryBucket
        get() {
            val earliest = earliestExpiryMillis ?: return ExpiryBucket.SAFE
            return FormatUtils.expiryBucket(earliest)
        }

    /** First non-expired batch with positive stock (FEFO). */
    val fefoBatch: BatchEntity?
        get() {
            val now = System.currentTimeMillis()
            return activeBatches.firstOrNull { it.expiryDateMillis >= now } ?: activeBatches.firstOrNull()
        }
}

data class ExpiringBatchRow(
    val product: ProductEntity,
    val batch: BatchEntity,
    val bucket: ExpiryBucket,
    val daysLeft: Long,
    val costValue: Double,
    val mrpValue: Double
)

data class PartyWithBalance(
    val party: PartyEntity,
    val currentBalance: Double, // +ve means due/pending
    val txCount: Int,
    val lastTxMillis: Long?
)

data class CartItem(
    val product: ProductEntity,
    val batch: BatchEntity,
    val qtyUnits: Int,
    val discountPercent: Double = 0.0,
    val overrideSaleRatePerPack: Double? = null,
    val overrideCostPerUnit: Double? = null,
    /** "BATCH", "BILL_HISTORY", "PATENT_EST", or "GENERIC_EST" */
    val costSource: String = COST_BATCH,
    val estimatedMarginPercent: Double = 0.0
) {
    val unitsPerPack: Int get() = product.unitsPerPack.coerceAtLeast(1)

    val effectiveSaleRatePerPack: Double
        get() = overrideSaleRatePerPack?.takeIf { it > 0.0 }
            ?: batch.saleRatePerPack.takeIf { it > 0.0 }
            ?: batch.mrpPerPack.takeIf { it > 0.0 }
            ?: 0.0

    val effectiveMrpPerPack: Double
        get() = batch.mrpPerPack.takeIf { it > 0.0 } ?: effectiveSaleRatePerPack

    val hasMissingSaleRate: Boolean get() = effectiveSaleRatePerPack <= 0.0

    val hasMissingBatchCost: Boolean
        get() = batch.purchaseRatePerPack <= 0.0 && (overrideCostPerUnit == null || overrideCostPerUnit <= 0.0)

    val unitMrp: Double get() = effectiveMrpPerPack / unitsPerPack
    val unitSaleRate: Double get() = effectiveSaleRatePerPack / unitsPerPack

    val unitEffectiveCost: Double
        get() = when {
            overrideCostPerUnit != null && overrideCostPerUnit > 0.0 -> overrideCostPerUnit
            batch.purchaseRatePerPack > 0.0 ->
                (batch.purchaseRatePerPack * (1.0 + batch.gstPercent / 100.0)) / unitsPerPack
            costSource == COST_GENERIC_EST -> {
                val margin = if (estimatedMarginPercent > 0.0) estimatedMarginPercent else DEFAULT_GENERIC_MARGIN
                unitSaleRate * (1.0 - margin.coerceIn(0.0, 90.0) / 100.0)
            }
            costSource == COST_PATENT_EST -> {
                val margin = if (estimatedMarginPercent > 0.0) estimatedMarginPercent else DEFAULT_PATENT_MARGIN
                unitSaleRate * (1.0 - margin.coerceIn(0.0, 90.0) / 100.0)
            }
            else -> {
                // Safe fallback when cost is missing: assume standard branded/patent margin
                unitSaleRate * (1.0 - DEFAULT_PATENT_MARGIN / 100.0)
            }
        }

    val isEstimatedProfit: Boolean
        get() = costSource == COST_GENERIC_EST || costSource == COST_PATENT_EST ||
            (overrideCostPerUnit == null && batch.purchaseRatePerPack <= 0.0)

    val grossAmount: Double get() = qtyUnits * unitSaleRate
    val discountAmount: Double get() = grossAmount * (discountPercent / 100.0)
    val lineTotalInclusive: Double get() = FormatUtils.round2(grossAmount - discountAmount)
    val taxableAmount: Double
        get() = FormatUtils.round2(lineTotalInclusive / (1.0 + batch.gstPercent / 100.0))
    val gstAmount: Double
        get() = FormatUtils.round2(lineTotalInclusive - taxableAmount)
    val lineCost: Double get() = FormatUtils.round2(qtyUnits * unitEffectiveCost)
    val lineProfit: Double get() = FormatUtils.round2(lineTotalInclusive - lineCost)

    companion object {
        const val COST_BATCH = "BATCH"
        const val COST_BILL_HISTORY = "BILL_HISTORY"
        const val COST_PATENT_EST = "PATENT_EST"
        const val COST_GENERIC_EST = "GENERIC_EST"
        const val DEFAULT_PATENT_MARGIN = 20.0
        const val DEFAULT_GENERIC_MARGIN = 45.0
    }
}

data class DailyProfitPoint(
    val label: String,
    val sales: Double,
    val profit: Double
)

data class TopProductStat(
    val productName: String,
    val revenue: Double,
    val profit: Double,
    val unitsSold: Int
)

data class DashboardMetrics(
    val todaySales: Double = 0.0,
    val todayProfit: Double = 0.0,
    val todayBills: Int = 0,
    val monthSales: Double = 0.0,
    val monthProfit: Double = 0.0,
    val totalProducts: Int = 0,
    val totalStockCost: Double = 0.0,
    val totalStockMrp: Double = 0.0,
    val lowStockCount: Int = 0,
    val outOfStockCount: Int = 0,
    val expiredBatchCount: Int = 0,
    val expiringSoonCount: Int = 0,
    val supplierPayable: Double = 0.0,
    val customerReceivable: Double = 0.0
)

data class PromiseOrderItem(
    val id: Int,
    val name: String,
    val qty: Int,
    val customerNote: String
)

data class BackupPayload(
    val version: Int = 2,
    val exportedAtMillis: Long = System.currentTimeMillis(),
    val storeProfile: StoreProfile? = null,
    val products: List<ProductEntity>? = emptyList(),
    val batches: List<BatchEntity>? = emptyList(),
    val parties: List<PartyEntity>? = emptyList(),
    val transactions: List<com.medstock.pro.data.local.entity.PartyTransactionEntity>? = emptyList(),
    val purchaseInvoices: List<com.medstock.pro.data.local.entity.PurchaseInvoiceEntity>? = emptyList(),
    val purchaseItems: List<com.medstock.pro.data.local.entity.PurchaseItemEntity>? = emptyList(),
    val saleInvoices: List<com.medstock.pro.data.local.entity.SaleInvoiceEntity>? = emptyList(),
    val saleItems: List<com.medstock.pro.data.local.entity.SaleItemEntity>? = emptyList(),
    val expiryActions: List<com.medstock.pro.data.local.entity.ExpiryActionEntity>? = emptyList()
)

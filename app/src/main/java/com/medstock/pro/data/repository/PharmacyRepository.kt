package com.medstock.pro.data.repository

import android.content.Context
import androidx.room.withTransaction
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.medstock.pro.data.local.AppDatabase
import com.medstock.pro.data.local.entity.*
import com.medstock.pro.data.model.*
import com.medstock.pro.data.seed.SampleDataSeeder
import com.medstock.pro.data.sync.LocalOnlySyncRepository
import com.medstock.pro.data.sync.SyncRepository
import com.medstock.pro.domain.util.ExpiryBucket
import com.medstock.pro.domain.util.FormatUtils
import com.medstock.pro.domain.util.ScannedBillLine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import java.io.File
import java.io.InputStream
import kotlin.math.round

class PharmacyRepository(
    private val context: Context,
    private val db: AppDatabase,
    val settings: SettingsRepository
) {
    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()

    val syncRepository: SyncRepository = LocalOnlySyncRepository {
        val prods = db.productDao().getAllProductsOnce().count { it.sync.syncStatus == SyncMeta.STATUS_PENDING }
        val sales = db.saleDao().getAllSalesOnce().count { it.sync.syncStatus == SyncMeta.STATUS_PENDING }
        val parties = db.partyDao().getAllPartiesOnce().count { it.sync.syncStatus == SyncMeta.STATUS_PENDING }
        prods + sales + parties
    }

    val inventoryFlow: Flow<List<ProductWithBatches>> = combine(
        db.productDao().observeAllProducts(),
        db.batchDao().observeAllBatches()
    ) { products, batches ->
        val grouped = batches.groupBy { it.productId }
        products.map { p -> ProductWithBatches(p, grouped[p.id].orEmpty()) }
    }

    val partiesWithBalanceFlow: Flow<List<PartyWithBalance>> = combine(
        db.partyDao().observeAllParties(),
        db.partyTransactionDao().observeAllTransactions()
    ) { parties, txs ->
        val grouped = txs.groupBy { it.partyId }
        parties.map { party ->
            val partyTxs = grouped[party.id].orEmpty()
            val balance = FormatUtils.round2(party.openingBalance + partyTxs.sumOf { it.amount })
            PartyWithBalance(
                party = party,
                currentBalance = balance,
                txCount = partyTxs.size,
                lastTxMillis = partyTxs.maxOfOrNull { it.dateMillis }
            )
        }
    }

    val salesFlow: Flow<List<SaleInvoiceEntity>> = db.saleDao().observeAllSales()
    val saleItemsFlow: Flow<List<SaleItemEntity>> = db.saleDao().observeAllSaleItems()
    val purchasesFlow: Flow<List<PurchaseInvoiceEntity>> = db.purchaseDao().observeAllPurchases()
    val expiryActionsFlow: Flow<List<ExpiryActionEntity>> = db.expiryActionDao().observeAll()

    fun observeTransactionsForParty(partyId: Long): Flow<List<PartyTransactionEntity>> =
        db.partyTransactionDao().observeTransactionsForParty(partyId)

    suspend fun ensureInitialSampleData() {
        if (!settings.isInitializedOnce() && db.productDao().countProducts() == 0) {
            SampleDataSeeder.seedRealisticPharmacyData(db)
            settings.setDemoStatus(loaded = true, initialized = true)
        }
    }

    suspend fun loadDemoData() {
        clearAllData()
        SampleDataSeeder.seedRealisticPharmacyData(db)
        settings.setDemoStatus(loaded = true, initialized = true)
    }

    suspend fun clearAllData() {
        db.withTransaction {
            db.saleDao().deleteAllItems()
            db.saleDao().deleteAllInvoices()
            db.purchaseDao().deleteAllItems()
            db.purchaseDao().deleteAllInvoices()
            db.partyTransactionDao().deleteAll()
            db.expiryActionDao().deleteAll()
            db.batchDao().deleteAll()
            db.productDao().deleteAll()
            db.partyDao().deleteAll()
        }
        settings.setDemoStatus(loaded = false, initialized = true)
    }

    suspend fun findProductByBarcode(barcode: String): ProductEntity? {
        val clean = barcode.trim()
        if (clean.isEmpty()) return null
        db.productDao().getProductByBarcode(clean)?.let { return it }
        val noLeadingZeros = clean.trimStart('0')
        if (noLeadingZeros.isNotEmpty() && noLeadingZeros != clean) {
            db.productDao().getProductByBarcode(noLeadingZeros)?.let { return it }
        }
        if (clean.length == 13 && clean.all(Char::isDigit)) {
            db.productDao().getProductByBarcode("0$clean")?.let { return it }
        }
        return null
    }

    suspend fun getProductWithBatches(productId: Long): ProductWithBatches? {
        val product = db.productDao().getProductById(productId) ?: return null
        val batches = db.batchDao().getBatchesForProductOnce(productId)
        return ProductWithBatches(product, batches)
    }

    suspend fun getSaleItems(invoiceId: Long): List<SaleItemEntity> =
        db.saleDao().getItemsForSale(invoiceId)

    suspend fun getPurchaseItems(invoiceId: Long): List<PurchaseItemEntity> =
        db.purchaseDao().getItemsForPurchase(invoiceId)

    suspend fun findLatestPurchaseItemForProduct(productId: Long, productName: String): PurchaseItemEntity? =
        db.purchaseDao().findLatestItemForProduct(productId, productName)

    suspend fun saveProductWithOptionalBatch(
        product: ProductEntity,
        batchNumber: String?,
        expiryLabel: String?,
        qtyPacks: Int,
        looseUnits: Int,
        ptrPerPack: Double,
        mrpPerPack: Double,
        saleRatePerPack: Double,
        supplierId: Long? = null
    ): Long = db.withTransaction {
        val productId = if (product.id == 0L) {
            db.productDao().insertProduct(product.copy(sync = SyncMeta()))
        } else {
            db.productDao().updateProduct(
                product.copy(sync = product.sync.copy(updatedAt = System.currentTimeMillis(), syncStatus = SyncMeta.STATUS_PENDING))
            )
            product.id
        }

        val totalUnits = qtyPacks.coerceAtLeast(0) * product.unitsPerPack.coerceAtLeast(1) + looseUnits.coerceAtLeast(0)
        if (!batchNumber.isNullOrBlank() && !expiryLabel.isNullOrBlank() && totalUnits > 0) {
            val (expMillis, canonExp) = FormatUtils.parseExpiryToMillis(expiryLabel)
                ?: FormatUtils.monthsFromNowExpiry(12)
            val existing = db.batchDao().findBatch(productId, batchNumber.trim())
            if (existing != null) {
                db.batchDao().updateBatch(
                    existing.copy(
                        expiryDateMillis = expMillis,
                        expiryLabel = canonExp,
                        quantityUnits = existing.quantityUnits + totalUnits,
                        purchaseRatePerPack = if (ptrPerPack > 0) ptrPerPack else existing.purchaseRatePerPack,
                        mrpPerPack = if (mrpPerPack > 0) mrpPerPack else existing.mrpPerPack,
                        saleRatePerPack = if (saleRatePerPack > 0) saleRatePerPack else existing.saleRatePerPack,
                        gstPercent = product.gstPercent,
                        supplierId = supplierId ?: existing.supplierId,
                        sync = existing.sync.copy(updatedAt = System.currentTimeMillis(), syncStatus = SyncMeta.STATUS_PENDING)
                    )
                )
            } else {
                db.batchDao().insertBatch(
                    BatchEntity(
                        productId = productId,
                        batchNumber = batchNumber.trim().uppercase(),
                        expiryDateMillis = expMillis,
                        expiryLabel = canonExp,
                        quantityUnits = totalUnits,
                        purchaseRatePerPack = ptrPerPack,
                        mrpPerPack = mrpPerPack,
                        saleRatePerPack = if (saleRatePerPack > 0) saleRatePerPack else mrpPerPack,
                        gstPercent = product.gstPercent,
                        supplierId = supplierId
                    )
                )
            }
        }
        productId
    }

    suspend fun deleteProduct(productId: Long) {
        db.productDao().softDeleteProduct(productId)
    }

    suspend fun adjustBatchQuantity(batchId: Long, deltaUnits: Int) {
        val batch = db.batchDao().getBatchById(batchId) ?: return
        val newQty = (batch.quantityUnits + deltaUnits).coerceAtLeast(0)
        db.batchDao().updateBatch(
            batch.copy(
                quantityUnits = newQty,
                sync = batch.sync.copy(updatedAt = System.currentTimeMillis(), syncStatus = SyncMeta.STATUS_PENDING)
            )
        )
    }

    /**
     * Atomically commits a scanned/manual purchase bill:
     * 1. Finds or creates Supplier party
     * 2. Inserts PurchaseInvoice & PurchaseItems
     * 3. Finds or creates Products & adds/merges Batches (including free packs & cosmetic auto-detection!)
     * 4. Records PartyTransaction ledger debit (and payment out if paid > 0)
     */
    suspend fun commitPurchaseBill(
        invoiceNumber: String,
        supplierName: String,
        supplierGstin: String,
        existingSupplierId: Long?,
        lines: List<ScannedBillLine>,
        paidAmount: Double,
        paymentMode: String,
        ocrRawText: String?,
        notes: String,
        invoiceDateMillis: Long = System.currentTimeMillis()
    ): Long = db.withTransaction {
        val now = System.currentTimeMillis()
        val cleanInvoiceNo = invoiceNumber.trim().ifBlank { "PUR-${now % 100000}" }
        val cleanSupplierName = supplierName.trim()
        val billDate = if (invoiceDateMillis > 0L) invoiceDateMillis else now

        val resolvedSupplierId = when {
            existingSupplierId != null && existingSupplierId > 0L -> existingSupplierId
            cleanSupplierName.isNotBlank() -> {
                val found = db.partyDao().findPartyByName(cleanSupplierName, PartyEntity.TYPE_SUPPLIER)
                found?.id ?: db.partyDao().insertParty(
                    PartyEntity(
                        name = cleanSupplierName,
                        type = PartyEntity.TYPE_SUPPLIER,
                        gstin = supplierGstin.trim().uppercase(),
                        notes = "Auto-created from scanned bill $cleanInvoiceNo"
                    )
                )
            }
            else -> null
        }

        var subTotal = 0.0
        var discountTotal = 0.0
        var gstTotal = 0.0

        val purchaseItems = mutableListOf<PurchaseItemEntity>()
        for (line in lines) {
            if (line.productName.isBlank() || line.qtyPacks <= 0) continue

            val cleanName = line.productName.trim()
            val product = line.matchedProductId?.let { db.productDao().getProductById(it) }
                ?: db.productDao().getProductByName(cleanName)

            val hsn = line.hsnCode.trim().ifBlank { "3004" }
            val inferred = inferNewSkuDefaults(cleanName, hsn, line.gstPercent)

            val prodId = product?.id ?: db.productDao().insertProduct(
                ProductEntity(
                    name = cleanName,
                    category = inferred.category,
                    hsnCode = inferred.hsnCode,
                    gstPercent = inferred.gstPercent,
                    packUnit = inferred.packUnit,
                    unitsPerPack = inferred.unitsPerPack,
                    reorderLevel = 5
                )
            )
            val unitsPerPack = product?.unitsPerPack?.coerceAtLeast(1) ?: inferred.unitsPerPack
            val effectiveGst = if (line.gstPercent >= 0.0) line.gstPercent else inferred.gstPercent
            val base = line.qtyPacks * line.ptrPerPack.coerceAtLeast(0.0)
            val disc = base * (line.discountPercent.coerceIn(0.0, 100.0) / 100.0)
            val taxable = base - disc
            val gst = taxable * (effectiveGst / 100.0)
            val lineTot = FormatUtils.round2(taxable + gst)

            subTotal += base
            discountTotal += disc
            gstTotal += gst

            val batchNo = line.batchNumber.trim().uppercase().ifBlank { "B${now % 10000}" }
            val (expMillis, canonExp) = FormatUtils.parseExpiryToMillis(line.expiryLabel)
                ?: FormatUtils.monthsFromNowExpiry(12)
            val safeMrp = if (line.mrpPerPack > 0) line.mrpPerPack else FormatUtils.round2(line.ptrPerPack * 1.25)

            purchaseItems.add(
                PurchaseItemEntity(
                    purchaseInvoiceId = 0,
                    productId = prodId,
                    productName = product?.name ?: cleanName,
                    hsnCode = inferred.hsnCode,
                    batchNumber = batchNo,
                    expiryLabel = canonExp,
                    qtyPacks = line.qtyPacks,
                    freePacks = line.freePacks.coerceAtLeast(0),
                    ptrPerPack = line.ptrPerPack.coerceAtLeast(0.0),
                    mrpPerPack = safeMrp,
                    discountPercent = line.discountPercent.coerceIn(0.0, 100.0),
                    gstPercent = effectiveGst,
                    lineTotal = lineTot
                )
            )

            // Update batch stock including free scheme packs
            val totalStockPacks = line.qtyPacks + line.freePacks.coerceAtLeast(0)
            val totalUnits = totalStockPacks * unitsPerPack
            val existingBatch = db.batchDao().findBatch(prodId, batchNo)

            // Spread cost across paid+free packs if scheme given
            val effectivePtr = FormatUtils.round2(
                (line.qtyPacks * line.ptrPerPack.coerceAtLeast(0.0) * (1.0 - line.discountPercent.coerceIn(0.0, 100.0) / 100.0)) /
                    totalStockPacks.coerceAtLeast(1)
            )

            if (existingBatch != null) {
                db.batchDao().updateBatch(
                    existingBatch.copy(
                        quantityUnits = existingBatch.quantityUnits + totalUnits,
                        expiryDateMillis = expMillis,
                        expiryLabel = canonExp,
                        purchaseRatePerPack = effectivePtr,
                        mrpPerPack = if (line.mrpPerPack > 0) line.mrpPerPack else existingBatch.mrpPerPack,
                        saleRatePerPack = if (line.mrpPerPack > 0) line.mrpPerPack else existingBatch.saleRatePerPack,
                        gstPercent = effectiveGst,
                        supplierId = resolvedSupplierId ?: existingBatch.supplierId,
                        sync = existingBatch.sync.copy(updatedAt = now, syncStatus = SyncMeta.STATUS_PENDING)
                    )
                )
            } else {
                db.batchDao().insertBatch(
                    BatchEntity(
                        productId = prodId,
                        batchNumber = batchNo,
                        expiryDateMillis = expMillis,
                        expiryLabel = canonExp,
                        quantityUnits = totalUnits,
                        purchaseRatePerPack = effectivePtr,
                        mrpPerPack = safeMrp,
                        saleRatePerPack = safeMrp,
                        gstPercent = effectiveGst,
                        supplierId = resolvedSupplierId
                    )
                )
            }
        }

        if (purchaseItems.isEmpty()) {
            error("No valid line items with quantity > 0.")
        }

        val rawTotal = subTotal - discountTotal + gstTotal
        val grandTotal = round(rawTotal)
        val roundOff = FormatUtils.round2(grandTotal - rawTotal)
        val actualPaid = paidAmount.coerceIn(0.0, grandTotal)
        val status = when {
            actualPaid >= grandTotal - 0.01 -> "PAID"
            actualPaid > 0.01 -> "PARTIAL"
            else -> "CREDIT"
        }

        val invId = db.purchaseDao().insertInvoice(
            PurchaseInvoiceEntity(
                invoiceNumber = cleanInvoiceNo,
                supplierId = resolvedSupplierId,
                supplierName = cleanSupplierName.ifBlank { "Cash Supplier" },
                invoiceDateMillis = billDate,
                subTotal = FormatUtils.round2(subTotal),
                discountAmount = FormatUtils.round2(discountTotal),
                gstAmount = FormatUtils.round2(gstTotal),
                roundOff = roundOff,
                totalAmount = grandTotal,
                paidAmount = FormatUtils.round2(actualPaid),
                paymentStatus = status,
                ocrRawText = ocrRawText,
                notes = notes
            )
        )
        db.purchaseDao().insertItems(purchaseItems.map { it.copy(purchaseInvoiceId = invId) })

        if (resolvedSupplierId != null) {
            db.partyTransactionDao().insertTransaction(
                PartyTransactionEntity(
                    partyId = resolvedSupplierId,
                    dateMillis = billDate,
                    txType = PartyTransactionEntity.TX_PURCHASE,
                    amount = grandTotal,
                    paymentMode = if (status == "PAID") paymentMode else "CREDIT",
                    referenceNo = cleanInvoiceNo,
                    linkedInvoiceId = invId,
                    notes = "Purchase bill $cleanInvoiceNo"
                )
            )
            if (actualPaid > 0.01) {
                db.partyTransactionDao().insertTransaction(
                    PartyTransactionEntity(
                        partyId = resolvedSupplierId,
                        dateMillis = billDate + 1000,
                        txType = PartyTransactionEntity.TX_PAYMENT_OUT,
                        amount = -actualPaid,
                        paymentMode = paymentMode,
                        referenceNo = cleanInvoiceNo,
                        linkedInvoiceId = invId,
                        notes = "Paid on bill $cleanInvoiceNo"
                    )
                )
            }
        }
        invId
    }

    /**
     * Atomically completes a POS sale invoice:
     * 1. Validates live batch stock inside DB transaction (prevents negative stock)
     * 2. Allocates sequential invoice number only after validation succeeds
     * 3. Proportionally allocates any extra bill discount across line items so taxable + GST == net total
     * 4. Deducts sold quantities & saves GST split (CGST/SGST) + cost/profit snapshot
     * 5. Records receivable ledger entry if credit/partial and customer linked
     */
    suspend fun completeSale(
        cartItems: List<CartItem>,
        customerId: Long?,
        customerName: String,
        customerPhone: String,
        doctorName: String,
        extraDiscountAmount: Double,
        paymentMode: String,
        paidAmountInput: Double,
        notes: String,
        invoiceNumberOverride: String? = null,
        invoiceDateMillisOverride: Long? = null
    ): SaleInvoiceEntity {
        if (cartItems.isEmpty()) error("Cart is empty")
        val breakdown = computeSaleBreakdown(cartItems, extraDiscountAmount)

        return db.withTransaction {
            val now = System.currentTimeMillis()
            val billDate = invoiceDateMillisOverride?.takeIf { it > 0L } ?: now
            // Verify every batch still exists and has sufficient stock before mutating anything
            for (item in cartItems) {
                val liveBatch = db.batchDao().getBatchById(item.batch.id)
                    ?: error("${item.product.name} (batch ${item.batch.batchNumber}) is no longer available.")
                if (liveBatch.sync.isDeleted || liveBatch.quantityUnits < item.qtyUnits) {
                    error("Insufficient stock for ${item.product.name} (B:${item.batch.batchNumber}). Available: ${liveBatch.quantityUnits} units.")
                }
            }

            val customNo = invoiceNumberOverride?.trim().orEmpty()
            val invoiceNo = if (customNo.isNotBlank()) customNo else settings.allocateNextInvoiceNumber()

            val paid = if (paymentMode == "CREDIT") {
                paidAmountInput.coerceIn(0.0, breakdown.grandTotal)
            } else {
                paidAmountInput.coerceIn(0.0, breakdown.grandTotal).let { if (it <= 0.0) breakdown.grandTotal else it }
            }
            val status = when {
                paid >= breakdown.grandTotal - 0.01 -> "PAID"
                paid > 0.01 -> "PARTIAL"
                else -> "CREDIT"
            }

            // Deduct stock from each batch
            for (item in cartItems) {
                db.batchDao().adjustQuantity(item.batch.id, -item.qtyUnits, now)
            }

            val invoice = SaleInvoiceEntity(
                invoiceNumber = invoiceNo,
                customerId = customerId,
                customerName = customerName.trim().ifBlank { "Walk-in Customer" },
                customerPhone = customerPhone.trim(),
                doctorName = doctorName.trim(),
                invoiceDateMillis = billDate,
                subTotal = breakdown.subTotal,
                discountAmount = breakdown.totalDiscount,
                taxableAmount = breakdown.taxableTotal,
                cgstAmount = breakdown.cgstTotal,
                sgstAmount = breakdown.sgstTotal,
                gstAmount = breakdown.gstTotal,
                roundOff = breakdown.roundOff,
                totalAmount = breakdown.grandTotal,
                paidAmount = FormatUtils.round2(paid),
                paymentMode = paymentMode,
                paymentStatus = status,
                totalCostAmount = breakdown.totalCost,
                grossProfitAmount = breakdown.grossProfit,
                notes = notes.trim()
            )
            val invId = db.saleDao().insertInvoice(invoice)

            val saleItems = cartItems.zip(breakdown.lines).map { (item, lineCalc) ->
                SaleItemEntity(
                    saleInvoiceId = invId,
                    productId = item.product.id,
                    productName = item.product.name,
                    hsnCode = item.product.hsnCode,
                    batchId = item.batch.id,
                    batchNumber = item.batch.batchNumber,
                    expiryLabel = item.batch.expiryLabel,
                    qtyUnits = item.qtyUnits,
                    unitsPerPack = item.unitsPerPack,
                    packUnit = item.product.packUnit,
                    mrpPerPack = item.effectiveMrpPerPack,
                    saleRatePerPack = item.effectiveSaleRatePerPack,
                    costPerUnitSnapshot = item.unitEffectiveCost,
                    discountPercent = item.discountPercent,
                    gstPercent = item.batch.gstPercent,
                    taxableAmount = lineCalc.taxableAmount,
                    gstAmount = lineCalc.gstAmount,
                    lineTotal = lineCalc.lineTotal,
                    lineProfit = lineCalc.lineProfit
                )
            }
            db.saleDao().insertItems(saleItems)

            val balanceDue = FormatUtils.round2(breakdown.grandTotal - paid)
            if (customerId != null && balanceDue > 0.01) {
                db.partyTransactionDao().insertTransaction(
                    PartyTransactionEntity(
                        partyId = customerId,
                        dateMillis = billDate,
                        txType = PartyTransactionEntity.TX_SALE,
                        amount = balanceDue,
                        paymentMode = paymentMode,
                        referenceNo = invoiceNo,
                        linkedInvoiceId = invId,
                        notes = "Credit balance on invoice $invoiceNo"
                    )
                )
            }
            invoice.copy(id = invId)
        }
    }

    /**
     * Updates an existing sale invoice's header/payment metadata (bill number, date, patient,
     * mobile, doctor, payment mode, paid amount, notes) and keeps any linked party ledger entry in sync.
     */
    suspend fun updateSaleInvoiceMetadata(
        existing: SaleInvoiceEntity,
        invoiceNumber: String,
        invoiceDateMillis: Long,
        customerName: String,
        customerPhone: String,
        doctorName: String,
        paymentMode: String,
        paidAmount: Double,
        notes: String
    ): SaleInvoiceEntity = db.withTransaction {
        val now = System.currentTimeMillis()
        val cleanNo = invoiceNumber.trim().ifBlank { existing.invoiceNumber }
        val cleanDate = if (invoiceDateMillis > 0L) invoiceDateMillis else existing.invoiceDateMillis
        val clampedPaid = paidAmount.coerceIn(0.0, existing.totalAmount)
        val newStatus = when {
            clampedPaid >= existing.totalAmount - 0.01 -> "PAID"
            clampedPaid > 0.01 -> "PARTIAL"
            else -> "CREDIT"
        }
        val updated = existing.copy(
            invoiceNumber = cleanNo,
            invoiceDateMillis = cleanDate,
            customerName = customerName.trim().ifBlank { "Walk-in Customer" },
            customerPhone = customerPhone.trim(),
            doctorName = doctorName.trim(),
            paymentMode = paymentMode,
            paidAmount = FormatUtils.round2(clampedPaid),
            paymentStatus = newStatus,
            notes = notes.trim(),
            sync = existing.sync.copy(updatedAt = now, syncStatus = SyncMeta.STATUS_PENDING)
        )
        db.saleDao().updateInvoice(updated)

        val balanceDue = FormatUtils.round2(updated.totalAmount - updated.paidAmount)
        val linkedTx = db.partyTransactionDao().findSaleTransaction(updated.id)
        if (linkedTx != null) {
            if (balanceDue > 0.01) {
                db.partyTransactionDao().updateTransaction(
                    linkedTx.copy(
                        dateMillis = cleanDate,
                        amount = balanceDue,
                        paymentMode = paymentMode,
                        referenceNo = cleanNo,
                        notes = "Credit balance on invoice $cleanNo",
                        sync = linkedTx.sync.copy(updatedAt = now, syncStatus = SyncMeta.STATUS_PENDING)
                    )
                )
            } else {
                db.partyTransactionDao().deleteTransactionById(linkedTx.id)
            }
        } else if (updated.customerId != null && balanceDue > 0.01) {
            db.partyTransactionDao().insertTransaction(
                PartyTransactionEntity(
                    partyId = updated.customerId,
                    dateMillis = cleanDate,
                    txType = PartyTransactionEntity.TX_SALE,
                    amount = balanceDue,
                    paymentMode = paymentMode,
                    referenceNo = cleanNo,
                    linkedInvoiceId = updated.id,
                    notes = "Credit balance on invoice $cleanNo"
                )
            )
        }
        updated
    }

    suspend fun saveParty(party: PartyEntity): Long {
        return if (party.id == 0L) {
            db.partyDao().insertParty(party.copy(sync = SyncMeta()))
        } else {
            db.partyDao().updateParty(
                party.copy(sync = party.sync.copy(updatedAt = System.currentTimeMillis(), syncStatus = SyncMeta.STATUS_PENDING))
            )
            party.id
        }
    }

    suspend fun deleteParty(partyId: Long) {
        db.partyDao().softDeleteParty(partyId)
    }

    suspend fun recordPartyPayment(
        party: PartyEntity,
        amount: Double,
        paymentMode: String,
        referenceNo: String,
        notes: String
    ) {
        if (amount <= 0.0) return
        val txType = if (party.type == PartyEntity.TYPE_SUPPLIER) {
            PartyTransactionEntity.TX_PAYMENT_OUT
        } else {
            PartyTransactionEntity.TX_PAYMENT_IN
        }
        db.partyTransactionDao().insertTransaction(
            PartyTransactionEntity(
                partyId = party.id,
                dateMillis = System.currentTimeMillis(),
                txType = txType,
                amount = -FormatUtils.round2(amount),
                paymentMode = paymentMode,
                referenceNo = referenceNo.trim(),
                notes = notes.trim().ifBlank {
                    if (txType == PartyTransactionEntity.TX_PAYMENT_OUT) "Payment to supplier" else "Payment received"
                }
            )
        )
    }

    suspend fun handleExpiryAction(
        row: ExpiringBatchRow,
        actionType: String, // "RETURN_TO_SUPPLIER" or "WRITE_OFF"
        recoveryAmount: Double,
        supplierPartyId: Long?,
        notes: String
    ) = db.withTransaction {
        val now = System.currentTimeMillis()
        // Zero out expired batch
        db.batchDao().updateBatch(
            row.batch.copy(
                quantityUnits = 0,
                sync = row.batch.sync.copy(updatedAt = now, syncStatus = SyncMeta.STATUS_PENDING)
            )
        )
        db.expiryActionDao().insert(
            ExpiryActionEntity(
                productId = row.product.id,
                productName = row.product.name,
                batchId = row.batch.id,
                batchNumber = row.batch.batchNumber,
                expiryLabel = row.batch.expiryLabel,
                actionType = actionType,
                qtyUnits = row.batch.quantityUnits,
                recoveryValue = recoveryAmount.coerceAtLeast(0.0),
                partyId = supplierPartyId,
                actionDateMillis = now,
                notes = notes
            )
        )
        if (actionType == "RETURN_TO_SUPPLIER" && supplierPartyId != null && recoveryAmount > 0.0) {
            db.partyTransactionDao().insertTransaction(
                PartyTransactionEntity(
                    partyId = supplierPartyId,
                    dateMillis = now,
                    txType = PartyTransactionEntity.TX_EXPIRY_RETURN,
                    amount = -FormatUtils.round2(recoveryAmount),
                    paymentMode = "DEBIT_NOTE",
                    referenceNo = row.batch.batchNumber,
                    notes = "Expiry return: ${row.product.name} (B:${row.batch.batchNumber}, Exp:${row.batch.expiryLabel})"
                )
            )
        }
    }

    /** Computes full JSON backup file in cache/exports/ for free local/Drive backup. */
    suspend fun exportJsonBackup(): File = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val payload = BackupPayload(
            version = 2,
            storeProfile = settings.getStoreProfile(),
            products = db.productDao().getAllProductsOnce(),
            batches = db.batchDao().getAllBatchesOnce(),
            parties = db.partyDao().getAllPartiesOnce(),
            transactions = db.partyTransactionDao().getAllTransactionsOnce(),
            purchaseInvoices = db.purchaseDao().getAllPurchasesOnce(),
            purchaseItems = db.purchaseDao().getAllPurchaseItemsOnce(),
            saleInvoices = db.saleDao().getAllSalesOnce(),
            saleItems = db.saleDao().getAllSaleItemsOnce(),
            expiryActions = db.expiryActionDao().getAllOnce()
        )
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, "MedStockPro_Backup_${System.currentTimeMillis()}.json")
        file.writeText(gson.toJson(payload))
        file
    }

    suspend fun importJsonBackup(inputStream: InputStream): Result<Int> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val json = inputStream.bufferedReader().use { it.readText() }
                if (json.isBlank()) error("Backup file is empty.")
                val payload = gson.fromJson(json, BackupPayload::class.java)
                    ?: error("Invalid backup file format.")
                if (payload.version < 1) error("Unsupported backup version.")

                val products = payload.products.orEmpty()
                val batches = payload.batches.orEmpty()
                val parties = payload.parties.orEmpty()
                val transactions = payload.transactions.orEmpty()
                val purchaseInvoices = payload.purchaseInvoices.orEmpty()
                val purchaseItems = payload.purchaseItems.orEmpty()
                val saleInvoices = payload.saleInvoices.orEmpty()
                val saleItems = payload.saleItems.orEmpty()
                val expiryActions = payload.expiryActions.orEmpty()

                db.withTransaction {
                    db.saleDao().deleteAllItems()
                    db.saleDao().deleteAllInvoices()
                    db.purchaseDao().deleteAllItems()
                    db.purchaseDao().deleteAllInvoices()
                    db.partyTransactionDao().deleteAll()
                    db.expiryActionDao().deleteAll()
                    db.batchDao().deleteAll()
                    db.productDao().deleteAll()
                    db.partyDao().deleteAll()

                    products.forEach { db.productDao().insertProduct(it) }
                    batches.forEach { db.batchDao().insertBatch(it) }
                    parties.forEach { db.partyDao().insertParty(it) }
                    transactions.forEach { db.partyTransactionDao().insertTransaction(it) }
                    purchaseInvoices.forEach { db.purchaseDao().insertInvoice(it) }
                    if (purchaseItems.isNotEmpty()) db.purchaseDao().insertItems(purchaseItems)
                    saleInvoices.forEach { db.saleDao().insertInvoice(it) }
                    if (saleItems.isNotEmpty()) db.saleDao().insertItems(saleItems)
                    expiryActions.forEach { db.expiryActionDao().insert(it) }
                }
                payload.storeProfile?.let { settings.updateStoreProfile(it) }
                products.size
            }
        }

    suspend fun exportInventoryCsv(): File = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val products = db.productDao().getAllProductsOnce()
        val batches = db.batchDao().getAllBatchesOnce().groupBy { it.productId }
        val sb = StringBuilder()
        sb.appendLine("Product,Generic,Manufacturer,Category,Barcode,HSN,GST%,Batch,Expiry,QtyUnits,PackUnit,UnitsPerPack,PTR,MRP")
        for (p in products) {
            val pBatches = batches[p.id].orEmpty()
            val pFields = listOf(
                FormatUtils.csvEscape(p.name),
                FormatUtils.csvEscape(p.genericName),
                FormatUtils.csvEscape(p.manufacturer),
                FormatUtils.csvEscape(p.category),
                FormatUtils.csvEscape(p.barcode),
                FormatUtils.csvEscape(p.hsnCode)
            ).joinToString(",")
            if (pBatches.isEmpty()) {
                sb.appendLine("$pFields,${p.gstPercent},,,0,${FormatUtils.csvEscape(p.packUnit)},${p.unitsPerPack},0,0")
            } else {
                for (b in pBatches) {
                    sb.appendLine("$pFields,${b.gstPercent},${FormatUtils.csvEscape(b.batchNumber)},${FormatUtils.csvEscape(b.expiryLabel)},${b.quantityUnits},${FormatUtils.csvEscape(p.packUnit)},${p.unitsPerPack},${b.purchaseRatePerPack},${b.mrpPerPack}")
                }
            }
        }
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, "MedStockPro_Inventory.csv")
        file.writeText(sb.toString())
        file
    }

    suspend fun exportSalesCsv(): File = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val sales = db.saleDao().getAllSalesOnce()
        val sb = StringBuilder()
        sb.appendLine("InvoiceNo,Date,Customer,Phone,Doctor,PaymentMode,Status,SubTotal,Discount,Taxable,CGST,SGST,Total,Paid,Cost,GrossProfit")
        for (s in sales) {
            val row = listOf(
                FormatUtils.csvEscape(s.invoiceNumber),
                FormatUtils.formatShortDate(s.invoiceDateMillis),
                FormatUtils.csvEscape(s.customerName),
                FormatUtils.csvEscape(s.customerPhone),
                FormatUtils.csvEscape(s.doctorName),
                FormatUtils.csvEscape(s.paymentMode),
                FormatUtils.csvEscape(s.paymentStatus),
                s.subTotal, s.discountAmount, s.taxableAmount,
                s.cgstAmount, s.sgstAmount, s.totalAmount,
                s.paidAmount, s.totalCostAmount, s.grossProfitAmount
            )
            sb.appendLine(row.joinToString(","))
        }
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, "MedStockPro_Sales_Profit.csv")
        file.writeText(sb.toString())
        file
    }

    data class SkuDefaults(
        val category: String,
        val hsnCode: String,
        val gstPercent: Double,
        val packUnit: String,
        val unitsPerPack: Int
    )

    data class SaleLineBreakdown(
        val lineTotal: Double,
        val taxableAmount: Double,
        val gstAmount: Double,
        val lineProfit: Double
    )

    data class SaleBreakdown(
        val lines: List<SaleLineBreakdown>,
        val subTotal: Double,
        val totalDiscount: Double,
        val taxableTotal: Double,
        val cgstTotal: Double,
        val sgstTotal: Double,
        val gstTotal: Double,
        val roundOff: Double,
        val grandTotal: Double,
        val totalCost: Double,
        val grossProfit: Double
    )

    companion object {
        /** Detects cosmetic SKUs by HSN (33xx/34xx/9619) or product name keywords when creating items from a bill. */
        fun inferNewSkuDefaults(name: String, hsnCode: String, parsedGst: Double): SkuDefaults {
            val cleanHsn = hsnCode.trim().ifBlank { "3004" }
            val labelHint = com.medstock.pro.domain.util.ProductLabelOcrParser.parse(name)
            val isCosmeticHsn = cleanHsn.startsWith("33") || cleanHsn.startsWith("34") || cleanHsn.startsWith("9619")
            return when {
                labelHint.suggestedCategory != null -> SkuDefaults(
                    category = labelHint.suggestedCategory,
                    hsnCode = if (cleanHsn == "3004" && labelHint.suggestedHsn != null) labelHint.suggestedHsn else cleanHsn,
                    gstPercent = if (parsedGst > 0.0) parsedGst else 18.0,
                    packUnit = labelHint.suggestedPackUnit ?: "Piece",
                    unitsPerPack = labelHint.suggestedUnitsPerPack ?: 1
                )
                isCosmeticHsn -> SkuDefaults(
                    category = "Cosmetics",
                    hsnCode = cleanHsn,
                    gstPercent = if (parsedGst > 0.0) parsedGst else 18.0,
                    packUnit = "Piece",
                    unitsPerPack = 1
                )
                else -> SkuDefaults(
                    category = "Tablet",
                    hsnCode = cleanHsn,
                    gstPercent = if (parsedGst >= 0.0) parsedGst else 12.0,
                    packUnit = "Strip",
                    unitsPerPack = 10
                )
            }
        }

        /**
         * Pure GST-inclusive sale calculation with proportional allocation of extra bill discount.
         * Guarantees each line's taxable + GST == net line total, and invoice totals match summed lines.
         */
        fun computeSaleBreakdown(cartItems: List<CartItem>, extraDiscountAmount: Double): SaleBreakdown {
            val subTotal = cartItems.sumOf { it.grossAmount }
            val lineDiscounts = cartItems.sumOf { it.discountAmount }
            val preExtraNet = (subTotal - lineDiscounts).coerceAtLeast(0.0)
            val appliedExtra = extraDiscountAmount.coerceIn(0.0, preExtraNet)
            val totalDiscount = (lineDiscounts + appliedExtra).coerceAtMost(subTotal)

            var remainingExtra = appliedExtra
            val lineCalcs = cartItems.mapIndexed { idx, item ->
                val itemBaseNet = item.lineTotalInclusive
                val share = if (preExtraNet > 0.0 && appliedExtra > 0.0) {
                    if (idx == cartItems.lastIndex) remainingExtra
                    else FormatUtils.round2(appliedExtra * (itemBaseNet / preExtraNet)).also {
                        remainingExtra = FormatUtils.round2((remainingExtra - it).coerceAtLeast(0.0))
                    }
                } else 0.0
                val netLine = FormatUtils.round2((itemBaseNet - share).coerceAtLeast(0.0))
                val gstRate = item.batch.gstPercent.coerceAtLeast(0.0)
                val taxable = FormatUtils.round2(netLine / (1.0 + gstRate / 100.0))
                val gst = FormatUtils.round2(netLine - taxable)
                val profit = FormatUtils.round2(netLine - item.lineCost)
                SaleLineBreakdown(netLine, taxable, gst, profit)
            }

            val taxableTotal = FormatUtils.round2(lineCalcs.sumOf { it.taxableAmount })
            val gstTotal = FormatUtils.round2(lineCalcs.sumOf { it.gstAmount })
            val cgstTotal = FormatUtils.round2(lineCalcs.sumOf { FormatUtils.round2(it.gstAmount / 2.0) })
            val sgstTotal = FormatUtils.round2(gstTotal - cgstTotal)
            val rawNet = FormatUtils.round2(lineCalcs.sumOf { it.lineTotal })
            val grandTotal = round(rawNet)
            val roundOff = FormatUtils.round2(grandTotal - rawNet)
            val totalCost = FormatUtils.round2(cartItems.sumOf { it.lineCost })
            val grossProfit = FormatUtils.round2(grandTotal - totalCost)

            return SaleBreakdown(
                lines = lineCalcs,
                subTotal = FormatUtils.round2(subTotal),
                totalDiscount = FormatUtils.round2(totalDiscount),
                taxableTotal = taxableTotal,
                cgstTotal = cgstTotal,
                sgstTotal = sgstTotal,
                gstTotal = gstTotal,
                roundOff = roundOff,
                grandTotal = grandTotal,
                totalCost = totalCost,
                grossProfit = grossProfit
            )
        }

        fun computeExpiringRows(inventory: List<ProductWithBatches>): List<ExpiringBatchRow> {
            val now = System.currentTimeMillis()
            return inventory.flatMap { pwb ->
                pwb.activeBatches.map { b ->
                    val packs = b.quantityUnits.toDouble() / pwb.product.unitsPerPack.coerceAtLeast(1)
                    val cost = FormatUtils.round2(packs * b.purchaseRatePerPack * (1.0 + b.gstPercent / 100.0))
                    val mrp = FormatUtils.round2(packs * b.mrpPerPack)
                    ExpiringBatchRow(
                        product = pwb.product,
                        batch = b,
                        bucket = FormatUtils.expiryBucket(b.expiryDateMillis, now),
                        daysLeft = FormatUtils.daysUntil(b.expiryDateMillis, now),
                        costValue = cost,
                        mrpValue = mrp
                    )
                }
            }.sortedBy { it.batch.expiryDateMillis }
        }

        fun computeDashboardMetrics(
            inventory: List<ProductWithBatches>,
            sales: List<SaleInvoiceEntity>,
            parties: List<PartyWithBalance>,
            expiryAlertDays: Int = 60
        ): DashboardMetrics {
            val todayStart = FormatUtils.startOfDayMillis(0)
            val monthStart = FormatUtils.startOfMonthMillis()
            val todaySalesList = sales.filter { it.invoiceDateMillis >= todayStart }
            val monthSalesList = sales.filter { it.invoiceDateMillis >= monthStart }
            val expRows = computeExpiringRows(inventory)

            return DashboardMetrics(
                todaySales = todaySalesList.sumOf { it.totalAmount },
                todayProfit = todaySalesList.sumOf { it.grossProfitAmount },
                todayBills = todaySalesList.size,
                monthSales = monthSalesList.sumOf { it.totalAmount },
                monthProfit = monthSalesList.sumOf { it.grossProfitAmount },
                totalProducts = inventory.size,
                totalStockCost = inventory.sumOf { it.stockValueAtCost },
                totalStockMrp = inventory.sumOf { it.stockValueAtMrp },
                lowStockCount = inventory.count { it.isLowStock },
                outOfStockCount = inventory.count { it.isOutOfStock },
                expiredBatchCount = expRows.count { it.bucket == ExpiryBucket.EXPIRED },
                expiringSoonCount = expRows.count { it.bucket != ExpiryBucket.EXPIRED && it.daysLeft <= expiryAlertDays },
                supplierPayable = parties.filter { it.party.type == PartyEntity.TYPE_SUPPLIER && it.currentBalance > 0 }.sumOf { it.currentBalance },
                customerReceivable = parties.filter { it.party.type == PartyEntity.TYPE_CUSTOMER && it.currentBalance > 0 }.sumOf { it.currentBalance }
            )
        }
    }

    /**
     * Atomically records a Sale Return (Credit Note prefixed "CN-"):
     * - Restores returned units back into their original batch
     * - Inserts negative CN- SaleInvoiceEntity & SaleItemEntity rows so Profit, Daybook & GSTR-1 adjust automatically
     * - Credits customer ledger when refundMode == "CREDIT" (or original sale was on credit)
     */
    suspend fun createSaleReturnCreditNote(
        original: SaleInvoiceEntity,
        originalItems: List<SaleItemEntity>,
        returnUnitsByItemId: Map<Long, Int>,
        refundMode: String, // "CASH", "UPI", "CARD", "CREDIT"
        notes: String = ""
    ): SaleInvoiceEntity = db.withTransaction {
        val now = System.currentTimeMillis()
        val chosen = originalItems.mapNotNull { item ->
            val retQty = (returnUnitsByItemId[item.id] ?: 0).coerceIn(0, item.qtyUnits)
            if (retQty <= 0) null else item to retQty
        }
        require(chosen.isNotEmpty()) { "Select at least one item quantity to return." }

        var subTotal = 0.0
        var gstTotal = 0.0
        var costTotal = 0.0
        var profitTotal = 0.0

        val returnItems = mutableListOf<SaleItemEntity>()
        for ((item, retQty) in chosen) {
            val ratio = retQty.toDouble() / item.qtyUnits.coerceAtLeast(1).toDouble()
            val lineTotal = -FormatUtils.round2(item.lineTotal * ratio)
            val lineGst = -FormatUtils.round2(item.gstAmount * ratio)
            val lineTaxable = FormatUtils.round2(lineTotal - lineGst)
            val lineCost = -FormatUtils.round2(item.costPerUnitSnapshot * retQty)
            val lineProfit = -FormatUtils.round2(item.lineProfit * ratio)

            subTotal += lineTotal
            gstTotal += lineGst
            costTotal += lineCost
            profitTotal += lineProfit

            // Restore returned stock to original batch
            val batch = db.batchDao().getBatchById(item.batchId)
            if (batch != null) {
                db.batchDao().updateBatch(
                    batch.copy(
                        quantityUnits = batch.quantityUnits + retQty,
                        sync = batch.sync.copy(updatedAt = now, syncStatus = SyncMeta.STATUS_PENDING)
                    )
                )
            }

            returnItems.add(
                item.copy(
                    id = 0L,
                    saleInvoiceId = 0L,
                    qtyUnits = -retQty,
                    taxableAmount = lineTaxable,
                    gstAmount = lineGst,
                    lineTotal = lineTotal,
                    lineProfit = lineProfit
                )
            )
        }

        val totalAmount = FormatUtils.round2(subTotal)
        val totalGst = FormatUtils.round2(gstTotal)
        val cgst = FormatUtils.round2(totalGst / 2.0)
        val sgst = FormatUtils.round2(totalGst - cgst)
        val taxable = FormatUtils.round2(totalAmount - totalGst)
        val mode = refundMode.uppercase()
        val paidAmt = if (mode == "CREDIT") 0.0 else totalAmount // negative refund for Cash/UPI/Card
        val cnNumber = "CN-${original.invoiceNumber}-${now % 1000}"

        val cnInvoice = SaleInvoiceEntity(
            invoiceNumber = cnNumber,
            customerId = original.customerId,
            customerName = original.customerName,
            customerPhone = original.customerPhone,
            doctorName = original.doctorName,
            invoiceDateMillis = now,
            subTotal = totalAmount,
            discountAmount = 0.0,
            taxableAmount = taxable,
            cgstAmount = cgst,
            sgstAmount = sgst,
            gstAmount = totalGst,
            roundOff = 0.0,
            totalAmount = totalAmount,
            paidAmount = paidAmt,
            paymentMode = mode,
            paymentStatus = if (mode == "CREDIT") "CREDIT" else "PAID",
            totalCostAmount = FormatUtils.round2(costTotal),
            grossProfitAmount = FormatUtils.round2(profitTotal),
            notes = notes.ifBlank { "Return against ${original.invoiceNumber}" }
        )

        val cnId = db.saleDao().insertInvoice(cnInvoice)
        db.saleDao().insertItems(returnItems.map { it.copy(saleInvoiceId = cnId) })

        if (original.customerId != null && mode == "CREDIT") {
            db.partyTransactionDao().insertTransaction(
                PartyTransactionEntity(
                    partyId = original.customerId,
                    dateMillis = now,
                    txType = PartyTransactionEntity.TX_ADJUSTMENT,
                    amount = totalAmount, // negative -> reduces customer balance owed!
                    paymentMode = "CREDIT",
                    referenceNo = cnNumber,
                    linkedInvoiceId = cnId,
                    notes = "Sale return credit note against ${original.invoiceNumber}"
                )
            )
        }

        cnInvoice.copy(id = cnId)
    }

    /**
     * Atomically records a Purchase Return (Debit Note) against a supplier purchase bill:
     * - Deducts returned packs from matching batch safely (never goes negative)
     * - Inserts negative supplier ledger transaction reducing payable balance
     */
    suspend fun createPurchaseReturnDebitNote(
        original: PurchaseInvoiceEntity,
        originalItems: List<PurchaseItemEntity>,
        returnPacksByItemId: Map<Long, Int>,
        notes: String = ""
    ): Double = db.withTransaction {
        val now = System.currentTimeMillis()
        var debitTotal = 0.0
        val returnedNames = mutableListOf<String>()

        for (item in originalItems) {
            val retPacks = (returnPacksByItemId[item.id] ?: 0).coerceIn(0, item.qtyPacks)
            if (retPacks <= 0) continue

            val batch = db.batchDao().findBatch(item.productId, item.batchNumber)
            val unitsPerPack = (db.productDao().getProductById(item.productId)?.unitsPerPack ?: 1).coerceAtLeast(1)
            val deductUnits = retPacks * unitsPerPack
            if (batch != null) {
                val safeQty = (batch.quantityUnits - deductUnits).coerceAtLeast(0)
                db.batchDao().updateBatch(
                    batch.copy(
                        quantityUnits = safeQty,
                        sync = batch.sync.copy(updatedAt = now, syncStatus = SyncMeta.STATUS_PENDING)
                    )
                )
            }
            val unitGross = if (item.qtyPacks > 0) item.lineTotal / item.qtyPacks else item.ptrPerPack
            debitTotal += FormatUtils.round2(unitGross * retPacks)
            returnedNames.add("${item.productName} x$retPacks")
        }

        require(debitTotal > 0.0) { "Select at least one item pack to return to supplier." }
        val finalDebit = FormatUtils.round2(debitTotal)
        val dnRef = "DN-${original.invoiceNumber}-${now % 1000}"

        if (original.supplierId != null) {
            db.partyTransactionDao().insertTransaction(
                PartyTransactionEntity(
                    partyId = original.supplierId,
                    dateMillis = now,
                    txType = PartyTransactionEntity.TX_EXPIRY_RETURN,
                    amount = -finalDebit, // lowers amount owed to supplier!
                    paymentMode = "CREDIT",
                    referenceNo = dnRef,
                    linkedInvoiceId = original.id,
                    notes = notes.ifBlank { "Debit note ($dnRef): ${returnedNames.joinToString(", ")}" }
                )
            )
        }
        finalDebit
    }
}

package com.medstock.pro.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.medstock.pro.MedStockApp
import com.medstock.pro.data.local.entity.*
import com.medstock.pro.data.model.*
import com.medstock.pro.data.repository.CatalogueImportCommitSummary
import com.medstock.pro.data.repository.CatalogueRepository
import com.medstock.pro.data.repository.CatalogueStockEntryPayload
import com.medstock.pro.data.repository.PharmacyRepository
import com.medstock.pro.data.sync.SyncSummary
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.medstock.pro.domain.util.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class InvoicePreviewState(
    val invoice: SaleInvoiceEntity,
    val items: List<SaleItemEntity>
)

data class PurchasePreviewState(
    val invoice: PurchaseInvoiceEntity,
    val items: List<PurchaseItemEntity>
)

data class CatalogueImportProgress(
    val active: Boolean = false,
    val stage: String = "",
    val done: Int = 0,
    val total: Int = 0
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as MedStockApp
    val repo: PharmacyRepository = app.pharmacyRepository
    val catalogueRepo: CatalogueRepository = app.catalogueRepository
    private val gson = Gson()
    private val promiseListType = object : TypeToken<List<PromiseOrderItem>>() {}.type

    // Bounded LRU caches for instant repeat View Bill opening without repeated SQLite reads
    private val invoicePreviewCache = LruPreviewCache<Long, InvoicePreviewState>(maxEntries = 60)
    private val purchasePreviewCache = LruPreviewCache<Long, PurchasePreviewState>(maxEntries = 30)
    private val inFlightInvoicePreviewId = AtomicLong(-1L)
    private val inFlightPurchasePreviewId = AtomicLong(-1L)

    val storeProfile: StateFlow<StoreProfile> = repo.settings.storeProfileFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), StoreProfile())

    val geminiApiKey: StateFlow<String> = repo.settings.geminiApiKeyFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")

    fun saveGeminiApiKey(key: String) {
        viewModelScope.launch {
            repo.settings.saveGeminiApiKey(key)
            emitMessage(if (key.isBlank()) "AI key removed — using 100% offline bill scanner" else "Free Gemini AI bill boost enabled!")
        }
    }

    val promiseOrders: StateFlow<List<PromiseOrderItem>> = repo.settings.promiseOrdersJsonFlow
        .map { json ->
            if (json.isBlank()) emptyList()
            else runCatching { gson.fromJson<List<PromiseOrderItem>>(json, promiseListType).orEmpty() }.getOrDefault(emptyList())
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val inventory: StateFlow<List<ProductWithBatches>> = repo.inventoryFlow
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val expiringRows: StateFlow<List<ExpiringBatchRow>> = inventory
        .map { PharmacyRepository.computeExpiringRows(it) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val parties: StateFlow<List<PartyWithBalance>> = repo.partiesWithBalanceFlow
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val sales: StateFlow<List<SaleInvoiceEntity>> = repo.salesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val saleItems: StateFlow<List<SaleItemEntity>> = repo.saleItemsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val purchases: StateFlow<List<PurchaseInvoiceEntity>> = repo.purchasesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val expiryActions: StateFlow<List<ExpiryActionEntity>> = repo.expiryActionsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Separate Preloaded Medicine Catalogue flows (NEVER mixed into stock/sales/profit!)
    val catalogueCount: StateFlow<Int> = catalogueRepo.catalogueCountFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val catalogueImports: StateFlow<List<CatalogueImportEntity>> = catalogueRepo.importsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val catalogueManufacturers: StateFlow<List<String>> = catalogueRepo.manufacturersFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val catalogueCategories: StateFlow<List<String>> = catalogueRepo.categoriesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _catalogueProgress = MutableStateFlow(CatalogueImportProgress())
    val catalogueProgress: StateFlow<CatalogueImportProgress> = _catalogueProgress.asStateFlow()

    val dashboardMetrics: StateFlow<DashboardMetrics> = combine(
        inventory, sales, parties, storeProfile
    ) { inv, sls, pts, prof ->
        PharmacyRepository.computeDashboardMetrics(inv, sls, pts, prof.expiryAlertDays)
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), DashboardMetrics())

    // Toast / Snackbar messages
    private val _message = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val message: SharedFlow<String> = _message.asSharedFlow()

    // POS Cart state
    private val _cart = MutableStateFlow<List<CartItem>>(emptyList())
    val cart: StateFlow<List<CartItem>> = _cart.asStateFlow()

    // OCR Bill Review Draft
    private val _billDraft = MutableStateFlow<ScannedBillDraft?>(null)
    val billDraft: StateFlow<ScannedBillDraft?> = _billDraft.asStateFlow()

    // Invoice Preview Modal state + Loading state
    private val _invoicePreview = MutableStateFlow<InvoicePreviewState?>(null)
    val invoicePreview: StateFlow<InvoicePreviewState?> = _invoicePreview.asStateFlow()

    private val _isLoadingPreview = MutableStateFlow(false)
    val isLoadingPreview: StateFlow<Boolean> = _isLoadingPreview.asStateFlow()

    // Purchase Invoice Detail Modal state
    private val _purchasePreview = MutableStateFlow<PurchasePreviewState?>(null)
    val purchasePreview: StateFlow<PurchasePreviewState?> = _purchasePreview.asStateFlow()

    // Double-tap / in-flight operation guards
    private val savingBillFlag = AtomicBoolean(false)
    private val _isSavingBill = MutableStateFlow(false)
    val isSavingBill: StateFlow<Boolean> = _isSavingBill.asStateFlow()

    private val committingPurchaseFlag = AtomicBoolean(false)
    private val _isCommittingPurchase = MutableStateFlow(false)
    val isCommittingPurchase: StateFlow<Boolean> = _isCommittingPurchase.asStateFlow()

    // Sync status preview
    private val _syncSummary = MutableStateFlow<SyncSummary?>(null)
    val syncSummary: StateFlow<SyncSummary?> = _syncSummary.asStateFlow()

    init {
        viewModelScope.launch {
            runCatching {
                repo.ensureInitialSampleData()
                refreshSyncSummary()
            }.onFailure { e ->
                if (e is CancellationException) throw e
                emitMessage("Startup check failed: ${e.message ?: "unexpected error"}")
            }
        }
    }

    private fun launchSafe(errorPrefix: String, block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Throwable) {
                emitMessage("$errorPrefix: ${e.message ?: "unexpected error"}")
            }
        }
    }

    fun emitMessage(text: String) {
        _message.tryEmit(text)
    }

    fun refreshSyncSummary() {
        launchSafe("Sync status error") {
            _syncSummary.value = repo.syncRepository.getSyncSummary()
        }
    }

    // ---- Shortbook Promise Orders (persisted in DataStore) ----
    fun addPromiseOrder(name: String, qty: Int, customerNote: String) {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) return
        launchSafe("Could not save order") {
            val current = promiseOrders.value
            val nextId = (current.maxOfOrNull { it.id } ?: 0) + 1
            val updated = current + PromiseOrderItem(nextId, cleanName, qty.coerceAtLeast(1), customerNote.trim())
            repo.settings.savePromiseOrdersJson(gson.toJson(updated))
            emitMessage("Added promise order for $cleanName")
        }
    }

    fun removePromiseOrder(id: Int) {
        launchSafe("Could not remove order") {
            val updated = promiseOrders.value.filterNot { it.id == id }
            repo.settings.savePromiseOrdersJson(gson.toJson(updated))
        }
    }

    // ---- Product & Batch actions ----
    fun saveProduct(
        product: ProductEntity,
        batchNumber: String?,
        expiryLabel: String?,
        qtyPacks: Int,
        looseUnits: Int,
        ptrPerPack: Double,
        mrpPerPack: Double,
        saleRatePerPack: Double,
        supplierId: Long? = null,
        onSaved: () -> Unit = {}
    ) {
        launchSafe("Could not save product") {
            repo.saveProductWithOptionalBatch(
                product, batchNumber, expiryLabel, qtyPacks, looseUnits,
                ptrPerPack, mrpPerPack, saleRatePerPack, supplierId
            )
            emitMessage("Saved ${product.name}")
            refreshSyncSummary()
            onSaved()
        }
    }

    fun deleteProduct(productId: Long, name: String) {
        launchSafe("Could not delete $name") {
            repo.deleteProduct(productId)
            emitMessage("Deleted $name")
        }
    }

    fun adjustBatchUnits(batchId: Long, deltaUnits: Int) {
        launchSafe("Stock update failed") {
            repo.adjustBatchQuantity(batchId, deltaUnits)
        }
    }

    suspend fun lookupByBarcode(parsed: ParsedBarcode): ProductEntity? {
        return repo.findProductByBarcode(parsed.primaryCode)
            ?: repo.findProductByBarcode(parsed.rawValue)
    }

    // ---- Bill OCR Scan & Commit ----
    fun processOcrText(rawText: String) {
        val existingPairs = inventory.value.map { it.product.id to it.product.name }
        val draft = BillOcrParser.parse(rawText, existingPairs)
        _billDraft.value = draft
    }

    fun processOcrLayout(layout: com.medstock.pro.domain.util.OcrLayoutResult) {
        val existingPairs = inventory.value.map { it.product.id to it.product.name }
        val draft = BillOcrParser.parseFromLayout(
            tokens = layout.tokens,
            rowText = layout.rowText,
            elementTokens = layout.elementTokens,
            existingProductNames = existingPairs,
            skewSlope = layout.skewSlope
        )
        _billDraft.value = draft
    }

    fun startEmptyPurchaseDraft() {
        _billDraft.value = ScannedBillDraft(
            invoiceNumber = "PUR-${System.currentTimeMillis() % 100000}",
            items = listOf(
                ScannedBillLine(
                    id = 1,
                    productName = "",
                    expiryLabel = FormatUtils.monthsFromNowExpiry(12).second,
                    qtyPacks = 1
                )
            )
        )
    }

    fun loadDemoScannedBill() {
        val sampleBill = """
            SRI BALAJI PHARMA DISTRIBUTORS
            GSTIN: 29AABCS1429B1Z1
            TAX INVOICE
            Inv No: BP-2026-9921
            Date: 28/12/2026
            1 Dolo 650 3004 DL2612Z 08/28 20 2 21.50 34.00 12%
            2 Pan-D Capsule 3004 PD2688A 11/27 15 1 136.00 199.00 12%
            3 Augmentin 625 Duo 3004 AG7731 05/28 10 0 140.00 204.00 12%
            4 Nivea Soft Cream 3304 NV4499 09/28 12 0 162.00 235.00 18%
        """.trimIndent()
        processOcrText(sampleBill)
    }

    fun setBillDraftAndProceed(draft: ScannedBillDraft) {
        _billDraft.value = draft
    }

    fun importBillFile(context: Context, uri: Uri, onReady: () -> Unit, onError: (String) -> Unit) {
        viewModelScope.launch {
            try {
                val existingPairs = inventory.value.map { it.product.id to it.product.name }
                val apiKey = repo.settings.getGeminiApiKey()
                val result = BillFileImporter.importFromUri(context, uri, existingPairs, geminiApiKey = apiKey)
                result.onSuccess { draft ->
                    if (draft.items.isEmpty()) {
                        onError("No bill line items detected. Try clearer photo/PDF or CSV/XLSX with header row.")
                    } else {
                        _billDraft.value = draft
                        emitMessage("Imported ${draft.items.size} items from file")
                        onReady()
                    }
                }.onFailure { e ->
                    onError(e.message ?: "Failed to read file")
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Throwable) {
                onError(e.message ?: "Failed to read file")
            }
        }
    }

    fun updateBillDraft(draft: ScannedBillDraft) {
        _billDraft.value = draft
    }

    fun commitBillDraft(
        draft: ScannedBillDraft,
        existingSupplierId: Long?,
        paidAmount: Double,
        paymentMode: String,
        notes: String,
        onDone: () -> Unit
    ) {
        val validLines = draft.items.filter { it.productName.isNotBlank() && it.qtyPacks > 0 }
        if (validLines.isEmpty()) {
            emitMessage("Add at least one medicine line item")
            return
        }
        if (!committingPurchaseFlag.compareAndSet(false, true)) return
        _isCommittingPurchase.value = true
        viewModelScope.launch {
            try {
                repo.commitPurchaseBill(
                    invoiceNumber = draft.invoiceNumber,
                    supplierName = draft.supplierName,
                    supplierGstin = draft.supplierGstin,
                    existingSupplierId = existingSupplierId,
                    lines = validLines,
                    paidAmount = paidAmount,
                    paymentMode = paymentMode,
                    ocrRawText = draft.rawText,
                    notes = notes,
                    invoiceDateMillis = draft.invoiceDateMillis
                )
                _billDraft.value = null
                emitMessage("Purchase bill saved & stock updated (${validLines.size} items)")
                refreshSyncSummary()
                onDone()
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Throwable) {
                emitMessage("Failed to save purchase bill: ${e.message ?: "unexpected error"}")
            } finally {
                committingPurchaseFlag.set(false)
                _isCommittingPurchase.value = false
            }
        }
    }

    // ---- POS Cart & Billing ----
    fun addToCart(pwb: ProductWithBatches, batch: BatchEntity? = null, qtyUnits: Int? = null): Boolean {
        val chosen = batch ?: pwb.fefoBatch ?: return false
        if (chosen.quantityUnits <= 0) {
            emitMessage("${pwb.product.name} is out of stock")
            return false
        }
        val isExpired = FormatUtils.daysUntil(chosen.expiryDateMillis) < 0
        if (isExpired) {
            emitMessage("Warning: Batch ${chosen.batchNumber} is EXPIRED!")
        }
        val defaultQty = qtyUnits ?: pwb.product.unitsPerPack.coerceAtLeast(1)
        val current = _cart.value.toMutableList()
        val idx = current.indexOfFirst { it.batch.id == chosen.id }
        if (idx >= 0) {
            val existing = current[idx]
            val newQty = (existing.qtyUnits + defaultQty).coerceAtMost(chosen.quantityUnits)
            current[idx] = existing.copy(qtyUnits = newQty)
            _cart.value = current
            return true
        }

        val needsRateLookup = chosen.purchaseRatePerPack <= 0.0 || chosen.saleRatePerPack <= 0.0
        val guessedGeneric = looksLikeGenericProduct(pwb.product)
        val initialCostSource = when {
            chosen.purchaseRatePerPack > 0.0 -> CartItem.COST_BATCH
            guessedGeneric -> CartItem.COST_GENERIC_EST
            else -> CartItem.COST_PATENT_EST
        }
        val initialMargin = when (initialCostSource) {
            CartItem.COST_GENERIC_EST -> CartItem.DEFAULT_GENERIC_MARGIN
            CartItem.COST_PATENT_EST -> CartItem.DEFAULT_PATENT_MARGIN
            else -> 0.0
        }

        current.add(
            CartItem(
                product = pwb.product,
                batch = chosen,
                qtyUnits = defaultQty.coerceAtMost(chosen.quantityUnits),
                costSource = initialCostSource,
                estimatedMarginPercent = initialMargin
            )
        )
        _cart.value = current

        if (needsRateLookup) {
            viewModelScope.launch {
                val hist = runCatching {
                    repo.findLatestPurchaseItemForProduct(pwb.product.id, pwb.product.name)
                }.getOrNull()
                if (hist != null) {
                    val unitsPerPack = pwb.product.unitsPerPack.coerceAtLeast(1)
                    val histSaleRate = chosen.saleRatePerPack.takeIf { it > 0.0 }
                        ?: hist.mrpPerPack.takeIf { it > 0.0 }
                        ?: chosen.mrpPerPack.takeIf { it > 0.0 }
                    val histCostPerUnit = if (chosen.purchaseRatePerPack <= 0.0 && hist.ptrPerPack > 0.0) {
                        val effectivePackCost = hist.ptrPerPack *
                            (1.0 - hist.discountPercent.coerceIn(0.0, 100.0) / 100.0) *
                            (1.0 + hist.gstPercent.coerceAtLeast(0.0) / 100.0)
                        effectivePackCost / unitsPerPack
                    } else null
                    if (histSaleRate != null || histCostPerUnit != null) {
                        _cart.value = _cart.value.map { item ->
                            if (item.batch.id == chosen.id) {
                                item.copy(
                                    overrideSaleRatePerPack = item.overrideSaleRatePerPack ?: histSaleRate,
                                    overrideCostPerUnit = histCostPerUnit ?: item.overrideCostPerUnit,
                                    costSource = if (histCostPerUnit != null) CartItem.COST_BILL_HISTORY else item.costSource
                                )
                            } else item
                        }
                        emitMessage("Loaded rate for ${pwb.product.name} from uploaded purchase bill")
                    }
                } else if (chosen.saleRatePerPack <= 0.0 && chosen.mrpPerPack <= 0.0) {
                    emitMessage("${pwb.product.name} has no rate — tap 'Set Rate' on bill card")
                }
            }
        }
        return true
    }

    private fun looksLikeGenericProduct(product: ProductEntity): Boolean {
        val nameL = product.name.lowercase()
        val saltL = product.genericName.lowercase().trim()
        return nameL.contains("generic") ||
            nameL.contains("jan aushadhi") ||
            nameL.contains("pmbi") ||
            nameL.contains("zeelab") ||
            nameL.contains("dava india") ||
            (saltL.length >= 6 && nameL.startsWith(saltL.take(6)))
    }

    fun updateCartItemRate(
        batchId: Long,
        saleRatePerPack: Double?,
        costSource: String,
        estimatedMarginPercent: Double
    ) {
        _cart.value = _cart.value.map { item ->
            if (item.batch.id == batchId) {
                item.copy(
                    overrideSaleRatePerPack = saleRatePerPack?.takeIf { it > 0.0 },
                    overrideCostPerUnit = if (costSource == CartItem.COST_BATCH || costSource == CartItem.COST_BILL_HISTORY) item.overrideCostPerUnit else null,
                    costSource = costSource,
                    estimatedMarginPercent = estimatedMarginPercent.coerceIn(0.0, 90.0)
                )
            } else item
        }
    }

    fun updateCartItemQty(batchId: Long, newQtyUnits: Int) {
        _cart.value = _cart.value.mapNotNull { item ->
            if (item.batch.id == batchId) {
                if (newQtyUnits <= 0) null
                else item.copy(qtyUnits = newQtyUnits.coerceAtMost(item.batch.quantityUnits))
            } else item
        }
    }

    fun updateCartItemDiscount(batchId: Long, discountPercent: Double) {
        _cart.value = _cart.value.map { item ->
            if (item.batch.id == batchId) item.copy(discountPercent = discountPercent.coerceIn(0.0, 100.0))
            else item
        }
    }

    fun clearCart() {
        _cart.value = emptyList()
    }

    fun completeSale(
        customerId: Long?,
        customerName: String,
        customerPhone: String,
        doctorName: String,
        extraDiscount: Double,
        paymentMode: String,
        paidAmount: Double,
        notes: String,
        customInvoiceNo: String? = null,
        customDateMillis: Long? = null,
        onCreated: (InvoicePreviewState) -> Unit = {}
    ) {
        val currentCart = _cart.value
        if (currentCart.isEmpty()) {
            emitMessage("Cart is empty")
            return
        }
        if (!savingBillFlag.compareAndSet(false, true)) return
        _isSavingBill.value = true
        viewModelScope.launch {
            try {
                val savedInvoice = repo.completeSale(
                    cartItems = currentCart,
                    customerId = customerId,
                    customerName = customerName,
                    customerPhone = customerPhone,
                    doctorName = doctorName,
                    extraDiscountAmount = extraDiscount,
                    paymentMode = paymentMode,
                    paidAmountInput = paidAmount,
                    notes = notes,
                    invoiceNumberOverride = customInvoiceNo,
                    invoiceDateMillisOverride = customDateMillis
                )
                val savedItems = withContext(Dispatchers.IO) { repo.getSaleItems(savedInvoice.id) }
                val preview = InvoicePreviewState(savedInvoice, savedItems)
                invoicePreviewCache.put(savedInvoice.id, preview)
                _cart.value = emptyList()
                _invoicePreview.value = preview
                emitMessage("Bill ${savedInvoice.invoiceNumber} saved — review or edit before sharing")
                refreshSyncSummary()
                onCreated(preview)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Throwable) {
                emitMessage("Could not create bill: ${e.message ?: "unexpected error"}")
            } finally {
                savingBillFlag.set(false)
                _isSavingBill.value = false
            }
        }
    }

    fun updateSaleInvoice(
        preview: InvoicePreviewState,
        invoiceNumber: String,
        invoiceDateMillis: Long,
        customerName: String,
        customerPhone: String,
        doctorName: String,
        paymentMode: String,
        paidAmount: Double,
        notes: String
    ) {
        launchSafe("Could not update bill") {
            val saved = withContext(Dispatchers.IO) {
                repo.updateSaleInvoiceMetadata(
                    existing = preview.invoice,
                    invoiceNumber = invoiceNumber,
                    invoiceDateMillis = invoiceDateMillis,
                    customerName = customerName,
                    customerPhone = customerPhone,
                    doctorName = doctorName,
                    paymentMode = paymentMode,
                    paidAmount = paidAmount,
                    notes = notes
                )
            }
            val updated = preview.copy(invoice = saved)
            invoicePreviewCache.put(saved.id, updated)
            _invoicePreview.value = updated
            emitMessage("Updated bill ${saved.invoiceNumber}")
            refreshSyncSummary()
        }
    }

    fun openInvoicePreview(invoice: SaleInvoiceEntity) {
        // Fast path: serve immediately from bounded LRU cache
        invoicePreviewCache.get(invoice.id)?.let { cached ->
            _invoicePreview.value = if (cached.invoice == invoice) cached else cached.copy(invoice = invoice)
            return
        }
        // Prevent duplicate simultaneous queries for the same bill
        if (!inFlightInvoicePreviewId.compareAndSet(-1L, invoice.id)) return
        _isLoadingPreview.value = true
        viewModelScope.launch {
            try {
                val items = withContext(Dispatchers.IO) { repo.getSaleItems(invoice.id) }
                val preview = InvoicePreviewState(invoice, items)
                invoicePreviewCache.put(invoice.id, preview)
                _invoicePreview.value = preview
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Throwable) {
                emitMessage("Could not load invoice: ${e.message ?: "unexpected error"}")
            } finally {
                inFlightInvoicePreviewId.set(-1L)
                _isLoadingPreview.value = false
            }
        }
    }

    fun openPurchasePreview(invoice: PurchaseInvoiceEntity) {
        purchasePreviewCache.get(invoice.id)?.let { cached ->
            _purchasePreview.value = if (cached.invoice == invoice) cached else cached.copy(invoice = invoice)
            return
        }
        if (!inFlightPurchasePreviewId.compareAndSet(-1L, invoice.id)) return
        _isLoadingPreview.value = true
        viewModelScope.launch {
            try {
                val items = withContext(Dispatchers.IO) { repo.getPurchaseItems(invoice.id) }
                val preview = PurchasePreviewState(invoice, items)
                purchasePreviewCache.put(invoice.id, preview)
                _purchasePreview.value = preview
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Throwable) {
                emitMessage("Could not load purchase bill: ${e.message ?: "unexpected error"}")
            } finally {
                inFlightPurchasePreviewId.set(-1L)
                _isLoadingPreview.value = false
            }
        }
    }

    fun closePurchasePreview() {
        _purchasePreview.value = null
    }

    fun replicateSaleIntoCart(preview: InvoicePreviewState, onLoaded: () -> Unit) {
        val currentInv = inventory.value
        var added = 0
        for (item in preview.items) {
            val pwb = currentInv.firstOrNull { it.product.id == item.productId && it.totalUnits > 0 }
                ?: continue
            if (addToCart(pwb, qtyUnits = item.qtyUnits)) {
                added++
            }
        }
        _invoicePreview.value = null
        if (added > 0) {
            emitMessage("Loaded $added items from ${preview.invoice.invoiceNumber} into bill")
            onLoaded()
        } else {
            emitMessage("Items from ${preview.invoice.invoiceNumber} are currently out of stock")
        }
    }

    fun closeInvoicePreview() {
        _invoicePreview.value = null
    }

    // ---- Party & Ledger ----
    fun observePartyTransactions(partyId: Long): Flow<List<PartyTransactionEntity>> =
        repo.observeTransactionsForParty(partyId)

    fun saveParty(party: PartyEntity, onDone: () -> Unit = {}) {
        launchSafe("Could not save party") {
            repo.saveParty(party)
            emitMessage("Saved ${party.name}")
            onDone()
        }
    }

    fun deleteParty(partyId: Long, partyName: String, onDone: () -> Unit = {}) {
        launchSafe("Could not delete party") {
            repo.deleteParty(partyId)
            emitMessage("Deleted party $partyName")
            onDone()
        }
    }

    fun recordPayment(party: PartyEntity, amount: Double, mode: String, ref: String, notes: String) {
        if (amount <= 0.0) {
            emitMessage("Enter a payment amount greater than zero")
            return
        }
        launchSafe("Could not record payment") {
            repo.recordPartyPayment(party, amount, mode, ref, notes)
            emitMessage("Recorded ${FormatUtils.formatInr(amount)} payment")
        }
    }

    // ---- Expiry actions ----
    fun handleExpiryAction(
        row: ExpiringBatchRow,
        actionType: String,
        recoveryAmount: Double,
        supplierPartyId: Long?,
        notes: String
    ) {
        launchSafe("Expiry action failed") {
            repo.handleExpiryAction(row, actionType, recoveryAmount, supplierPartyId, notes)
            val msg = if (actionType == "RETURN_TO_SUPPLIER") "Marked returned to supplier" else "Batch written off"
            emitMessage(msg)
        }
    }

    // ---- Settings & Backup ----
    fun saveStoreProfile(profile: StoreProfile) {
        launchSafe("Could not save store profile") {
            repo.settings.updateStoreProfile(profile)
            emitMessage("Store profile updated")
        }
    }

    fun loadDemoData() {
        launchSafe("Could not load demo data") {
            repo.loadDemoData()
            invoicePreviewCache.clear()
            purchasePreviewCache.clear()
            emitMessage("Demo pharmacy data loaded")
            refreshSyncSummary()
        }
    }

    fun clearAllData() {
        launchSafe("Could not clear data") {
            repo.clearAllData()
            invoicePreviewCache.clear()
            purchasePreviewCache.clear()
            emitMessage("All data cleared")
            refreshSyncSummary()
        }
    }

    fun exportJsonBackup(context: Context) {
        launchSafe("Backup failed") {
            val file = repo.exportJsonBackup()
            PdfInvoiceGenerator.shareFile(context, file, "application/json", "Save / Share MedStock Pro Backup")
        }
    }

    fun importJsonBackup(context: Context, uri: Uri) {
        launchSafe("Restore failed") {
            val count = withContext(Dispatchers.IO) {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    repo.importJsonBackup(stream).getOrThrow()
                } ?: error("Could not read file")
            }
            invoicePreviewCache.clear()
            purchasePreviewCache.clear()
            emitMessage("Restored $count products from backup")
            refreshSyncSummary()
        }
    }

    fun exportCsv(context: Context, type: String) {
        launchSafe("Export failed") {
            val file: File = if (type == "INVENTORY") repo.exportInventoryCsv() else repo.exportSalesCsv()
            PdfInvoiceGenerator.shareFile(context, file, "text/csv", "Share CSV Report")
        }
    }

    fun shareA4Pdf(context: Context, preview: InvoicePreviewState) {
        launchSafe("Could not create A4 PDF") {
            val profile = storeProfile.value
            val file = withContext(Dispatchers.IO) {
                PdfInvoiceGenerator.generateA4InvoicePdf(context, profile, preview.invoice, preview.items)
            }
            PdfInvoiceGenerator.shareFile(context, file, "application/pdf", "Share A4 GST Invoice PDF")
        }
    }

    fun shareA3LandscapePdf(context: Context, preview: InvoicePreviewState) {
        launchSafe("Could not create A3 PDF") {
            val profile = storeProfile.value
            val file = withContext(Dispatchers.IO) {
                PdfInvoiceGenerator.generateA3LandscapeInvoicePdf(context, profile, preview.invoice, preview.items)
            }
            PdfInvoiceGenerator.shareFile(context, file, "application/pdf", "Share A3 Landscape GST Invoice")
        }
    }

    fun printA4Pdf(context: Context, preview: InvoicePreviewState) {
        launchSafe("Could not print invoice") {
            val profile = storeProfile.value
            val file = withContext(Dispatchers.IO) {
                PdfInvoiceGenerator.generateA4InvoicePdf(context, profile, preview.invoice, preview.items)
            }
            PdfInvoiceGenerator.printPdfFile(context, file, preview.invoice.invoiceNumber)
        }
    }

    fun shareThermalPdf(context: Context, preview: InvoicePreviewState, is80mm: Boolean) {
        launchSafe("Could not create thermal PDF") {
            val profile = storeProfile.value
            val file = withContext(Dispatchers.IO) {
                PdfInvoiceGenerator.generateThermalPdf(context, profile, preview.invoice, preview.items, is80mm)
            }
            PdfInvoiceGenerator.shareFile(context, file, "application/pdf", "Share ${if (is80mm) "80mm" else "58mm"} Thermal Receipt")
        }
    }

    fun shareThermalText(context: Context, preview: InvoicePreviewState) {
        val text = ThermalReceiptFormatter.formatReceipt(storeProfile.value, preview.invoice, preview.items, 32)
        PdfInvoiceGenerator.shareText(context, text, "Share Receipt")
    }

    fun shareBillWhatsAppDirect(context: Context, preview: InvoicePreviewState) {
        val text = ThermalReceiptFormatter.formatReceipt(storeProfile.value, preview.invoice, preview.items, 32)
        PdfInvoiceGenerator.shareWhatsAppDirect(context, preview.invoice.customerPhone, text)
    }

    // ---- Preloaded Medicine Catalogue (Strictly Separate from Physical Stock) ----
    suspend fun loadCatalogueRawFromUri(context: Context, uri: Uri): Result<CatalogueRawImport> {
        _catalogueProgress.value = CatalogueImportProgress(active = true, stage = "Reading file...")
        return try {
            CatalogueFileImporter.loadRawFromUri(context, uri) { stage ->
                _catalogueProgress.value = CatalogueImportProgress(active = true, stage = stage)
            }
        } finally {
            _catalogueProgress.value = CatalogueImportProgress(active = false)
        }
    }

    suspend fun buildCataloguePreview(
        raw: CatalogueRawImport,
        mapping: CatalogueColumnMapping
    ): CataloguePreviewResult = withContext(Dispatchers.Default) {
        val existingCat = catalogueRepo.getAllCatalogueOnce()
        val existingInv = catalogueRepo.getExistingInventorySignatures()
        CatalogueFileImporter.buildPreview(raw, mapping, existingCat, existingInv)
    }

    fun commitCatalogueImport(
        fileName: String,
        fileType: String,
        preview: CataloguePreviewResult,
        policy: DuplicatePolicy,
        onDone: (CatalogueImportCommitSummary) -> Unit
    ) {
        if (_catalogueProgress.value.active) return
        _catalogueProgress.value = CatalogueImportProgress(active = true, stage = "Saving to catalogue...", done = 0, total = preview.totalDetected)
        viewModelScope.launch {
            try {
                val summary = catalogueRepo.commitCatalogueImport(
                    fileName = fileName,
                    fileType = fileType,
                    preview = preview,
                    policy = policy
                ) { done, total ->
                    _catalogueProgress.value = CatalogueImportProgress(
                        active = true,
                        stage = "Saving to catalogue ($done / $total)...",
                        done = done,
                        total = total
                    )
                }
                emitMessage(
                    "Catalogue updated: ${summary.inserted} added, ${summary.updated} updated, ${summary.skipped} skipped (stock unchanged)"
                )
                onDone(summary)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Throwable) {
                emitMessage("Catalogue import failed: ${e.message ?: "unexpected error"}")
            } finally {
                _catalogueProgress.value = CatalogueImportProgress(active = false)
            }
        }
    }

    fun updateCatalogueItem(item: CatalogueProductEntity, onDone: () -> Unit = {}) {
        launchSafe("Could not update catalogue item") {
            catalogueRepo.updateCatalogueItem(item)
            emitMessage("Updated ${item.name} in catalogue")
            onDone()
        }
    }

    fun deleteCatalogueSelected(ids: List<Long>, onDone: () -> Unit = {}) {
        launchSafe("Could not delete selected entries") {
            catalogueRepo.deleteSelected(ids)
            emitMessage("Removed ${ids.size} catalogue item(s) — actual stock untouched")
            onDone()
        }
    }

    fun deleteCatalogueImport(importId: Long, fileName: String) {
        launchSafe("Could not remove imported file") {
            catalogueRepo.deleteImport(importId)
            emitMessage("Removed catalogue from $fileName — actual stock untouched")
        }
    }

    fun commitCatalogueToStock(payloads: List<CatalogueStockEntryPayload>, onDone: (Int) -> Unit = {}) {
        launchSafe("Could not add items to stock") {
            val added = catalogueRepo.commitStockEntries(payloads)
            emitMessage("Added $added item(s) with real batch & expiry to physical stock")
            refreshSyncSummary()
            onDone(added)
        }
    }

    fun exportCatalogueCsv(context: Context) {
        launchSafe("Could not export catalogue") {
            val file = catalogueRepo.exportCatalogueCsv()
            PdfInvoiceGenerator.shareFile(context, file, "text/csv", "Export Preloaded Medicine Catalogue CSV")
        }
    }

    // ---- LocalWell-inspired Pro Suite (Returns, GSTR-1, Schedule H/H1/X) ----
    fun createSaleReturn(
        preview: InvoicePreviewState,
        returnUnitsByItemId: Map<Long, Int>,
        refundMode: String,
        notes: String = "",
        onDone: () -> Unit = {}
    ) {
        launchSafe("Could not create credit note") {
            val cn = withContext(Dispatchers.IO) {
                repo.createSaleReturnCreditNote(
                    original = preview.invoice,
                    originalItems = preview.items,
                    returnUnitsByItemId = returnUnitsByItemId,
                    refundMode = refundMode,
                    notes = notes
                )
            }
            invoicePreviewCache.clear()
            _invoicePreview.value = null
            emitMessage("Credit Note ${cn.invoiceNumber} created — stock restored")
            refreshSyncSummary()
            onDone()
        }
    }

    fun createPurchaseReturn(
        preview: PurchasePreviewState,
        returnPacksByItemId: Map<Long, Int>,
        notes: String = "",
        onDone: () -> Unit = {}
    ) {
        launchSafe("Could not create debit note") {
            val debit = withContext(Dispatchers.IO) {
                repo.createPurchaseReturnDebitNote(
                    original = preview.invoice,
                    originalItems = preview.items,
                    returnPacksByItemId = returnPacksByItemId,
                    notes = notes
                )
            }
            purchasePreviewCache.clear()
            _purchasePreview.value = null
            emitMessage("Debit Note ${FormatUtils.formatInr(debit)} created — supplier balance updated")
            refreshSyncSummary()
            onDone()
        }
    }

    fun exportGstr1Csv(
        context: Context,
        filteredSales: List<SaleInvoiceEntity>,
        allSaleItems: List<SaleItemEntity>
    ) {
        launchSafe("GSTR-1 export failed") {
            val file = withContext(Dispatchers.IO) {
                val ids = filteredSales.map { it.id }.toSet()
                val slabs = PharmacyProUtils.computeGstSlabs(allSaleItems, ids)
                val hsn = PharmacyProUtils.computeHsnSummary(allSaleItems, ids)
                val csv = PharmacyProUtils.buildGstr1Csv(slabs, hsn)
                File(context.cacheDir, "medstock_gstr1_${System.currentTimeMillis()}.csv").apply {
                    writeText(csv, Charsets.UTF_8)
                }
            }
            PdfInvoiceGenerator.shareFile(context, file, "text/csv", "Share GSTR-1 / HSN Summary CSV")
        }
    }

    fun exportScheduleRegisterCsv(
        context: Context,
        filteredSales: List<SaleInvoiceEntity>,
        allSaleItems: List<SaleItemEntity>
    ) {
        launchSafe("Schedule Register export failed") {
            val file = withContext(Dispatchers.IO) {
                val productsById = inventory.value.associate { it.product.id to it.product }
                val rows = PharmacyProUtils.buildScheduleRegister(filteredSales, allSaleItems, productsById)
                val csv = PharmacyProUtils.buildScheduleRegisterCsv(rows)
                File(context.cacheDir, "medstock_schedule_register_${System.currentTimeMillis()}.csv").apply {
                    writeText(csv, Charsets.UTF_8)
                }
            }
            PdfInvoiceGenerator.shareFile(context, file, "text/csv", "Share Schedule H / H1 / X Register CSV")
        }
    }
}

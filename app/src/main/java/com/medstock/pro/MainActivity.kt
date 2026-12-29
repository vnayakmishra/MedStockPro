package com.medstock.pro

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.*
import androidx.navigation.navArgument
import com.medstock.pro.data.local.entity.PartyEntity
import com.medstock.pro.ui.MainViewModel
import com.medstock.pro.ui.navigation.BottomTab
import com.medstock.pro.ui.navigation.Routes
import com.medstock.pro.ui.screens.billing.BillingScreen
import com.medstock.pro.ui.screens.billing.InvoiceHistoryScreen
import com.medstock.pro.ui.screens.billing.InvoicePreviewDialog
import com.medstock.pro.ui.screens.dashboard.DashboardScreen
import com.medstock.pro.ui.screens.expiry.ExpiryTrackerScreen
import com.medstock.pro.ui.screens.inventory.CatalogueMasterScreen
import com.medstock.pro.ui.screens.inventory.InventoryScreen
import com.medstock.pro.ui.screens.inventory.ProductEditorScreen
import com.medstock.pro.ui.screens.inventory.ShortbookScreen
import com.medstock.pro.ui.screens.parties.PartiesScreen
import com.medstock.pro.ui.screens.parties.PartyDetailScreen
import com.medstock.pro.ui.screens.reports.ReportsScreen
import com.medstock.pro.ui.screens.scanner.BarcodeScannerScreen
import com.medstock.pro.ui.screens.scanner.BillReviewScreen
import com.medstock.pro.ui.screens.scanner.BillScannerScreen
import com.medstock.pro.ui.screens.scanner.LiveProductScannerScreen
import com.medstock.pro.ui.screens.settings.SettingsScreen
import com.medstock.pro.ui.theme.CardBg
import com.medstock.pro.ui.theme.MedStockTheme
import com.medstock.pro.ui.theme.MintSurface
import com.medstock.pro.ui.theme.TealDark
import com.medstock.pro.ui.theme.TealPrimary
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MedStockTheme {
                MedStockRoot()
            }
        }
    }
}

@Composable
private fun MedStockRoot(vm: MainViewModel = viewModel()) {
    val navController = rememberNavController()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val storeProfile by vm.storeProfile.collectAsStateWithLifecycle()
    val geminiApiKey by vm.geminiApiKey.collectAsStateWithLifecycle()
    val promiseOrders by vm.promiseOrders.collectAsStateWithLifecycle()
    val inventory by vm.inventory.collectAsStateWithLifecycle()
    val expiringRows by vm.expiringRows.collectAsStateWithLifecycle()
    val parties by vm.parties.collectAsStateWithLifecycle()
    val sales by vm.sales.collectAsStateWithLifecycle()
    val saleItems by vm.saleItems.collectAsStateWithLifecycle()
    val purchases by vm.purchases.collectAsStateWithLifecycle()
    val metrics by vm.dashboardMetrics.collectAsStateWithLifecycle()
    val cart by vm.cart.collectAsStateWithLifecycle()
    val billDraft by vm.billDraft.collectAsStateWithLifecycle()
    val invoicePreview by vm.invoicePreview.collectAsStateWithLifecycle()
    val purchasePreview by vm.purchasePreview.collectAsStateWithLifecycle()
    val isLoadingPreview by vm.isLoadingPreview.collectAsStateWithLifecycle()
    val isSavingBill by vm.isSavingBill.collectAsStateWithLifecycle()
    val isCommittingPurchase by vm.isCommittingPurchase.collectAsStateWithLifecycle()
    val syncSummary by vm.syncSummary.collectAsStateWithLifecycle()
    val catalogueCount by vm.catalogueCount.collectAsStateWithLifecycle()
    val catalogueImports by vm.catalogueImports.collectAsStateWithLifecycle()
    val catalogueManufacturers by vm.catalogueManufacturers.collectAsStateWithLifecycle()
    val catalogueCategories by vm.catalogueCategories.collectAsStateWithLifecycle()
    val catalogueProgress by vm.catalogueProgress.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        vm.message.collect { msg ->
            snackbarHostState.showSnackbar(msg, duration = SnackbarDuration.Short)
        }
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    val showBottomBar = currentRoute in BottomTab.entries.map { it.route }

    Scaffold(
        snackbarHost = {
            SnackbarHost(snackbarHostState) { data ->
                Snackbar(
                    snackbarData = data,
                    containerColor = TealDark,
                    contentColor = androidx.compose.ui.graphics.Color.White,
                    actionColor = com.medstock.pro.ui.theme.MintAccent,
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(androidx.compose.ui.unit.Dp(12f))
                )
            }
        },
        bottomBar = {
            if (showBottomBar) {
                NavigationBar(containerColor = CardBg) {
                    BottomTab.entries.forEach { tab ->
                        val selected = currentRoute == tab.route
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                if (currentRoute != tab.route) {
                                    navController.navigate(tab.route) {
                                        popUpTo(Routes.DASHBOARD) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                }
                            },
                            icon = {
                                if (tab == BottomTab.BILLING && cart.isNotEmpty()) {
                                    BadgedBox(badge = { Badge { Text("${cart.size}") } }) {
                                        Icon(tab.icon, contentDescription = tab.label)
                                    }
                                } else {
                                    Icon(tab.icon, contentDescription = tab.label)
                                }
                            },
                            label = { Text(tab.label) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = TealDark,
                                selectedTextColor = TealPrimary,
                                indicatorColor = MintSurface
                            )
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = Routes.DASHBOARD,
            modifier = Modifier.padding(innerPadding)
        ) {
            composable(Routes.DASHBOARD) {
                DashboardScreen(
                    storeProfile = storeProfile,
                    metrics = metrics,
                    recentSales = sales,
                    onQuickSaleScan = { navController.navigate(Routes.barcodeScanner("BILLING")) },
                    onOpenLiveScan = { navController.navigate(Routes.LIVE_SCANNER) },
                    onScanBill = { navController.navigate(Routes.BILL_SCANNER) },
                    onOpenExpiry = { navController.navigate(Routes.EXPIRY) },
                    onOpenShortbook = { navController.navigate(Routes.SHORTBOOK) },
                    onOpenInventoryLow = { navController.navigate(Routes.INVENTORY) },
                    onOpenParties = { navController.navigate(Routes.PARTIES) },
                    onOpenReports = { navController.navigate(Routes.REPORTS) },
                    onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                    onOpenInvoice = { vm.openInvoicePreview(it) }
                )
            }

            composable(Routes.INVENTORY) {
                InventoryScreen(
                    inventory = inventory,
                    catalogueCount = catalogueCount,
                    onOpenLiveScan = { navController.navigate(Routes.LIVE_SCANNER) },
                    onScanBarcode = { navController.navigate(Routes.barcodeScanner("INVENTORY")) },
                    onScanBill = { navController.navigate(Routes.BILL_SCANNER) },
                    onOpenCatalogue = { navController.navigate(Routes.CATALOGUE) },
                    onAddProduct = { navController.navigate(Routes.productEditor()) },
                    onEditProduct = { id -> navController.navigate(Routes.productEditor(productId = id)) },
                    onAddToBill = { pwb ->
                        if (vm.addToCart(pwb)) {
                            vm.emitMessage("Added ${pwb.product.name} to bill")
                        }
                    },
                    onOpenExpiry = { navController.navigate(Routes.EXPIRY) }
                )
            }

            composable(Routes.BILLING) {
                BillingScreen(
                    inventory = inventory,
                    customers = parties.filter { it.party.type == PartyEntity.TYPE_CUSTOMER },
                    cart = cart,
                    isSavingBill = isSavingBill,
                    nextInvoiceNoPreview = "${storeProfile.invoicePrefix}-${storeProfile.nextInvoiceSeq}",
                    onScanBarcode = { navController.navigate(Routes.barcodeScanner("BILLING")) },
                    onAddToCart = { pwb, qtyUnits -> vm.addToCart(pwb, qtyUnits = qtyUnits) },
                    onUpdateQty = { batchId, qty -> vm.updateCartItemQty(batchId, qty) },
                    onUpdateDiscount = { batchId, disc -> vm.updateCartItemDiscount(batchId, disc) },
                    onUpdateRate = { batchId, saleRate, costSource, marginPct ->
                        vm.updateCartItemRate(batchId, saleRate, costSource, marginPct)
                    },
                    onClearCart = { vm.clearCart() },
                    onCompleteSale = { cId, cName, cPhone, doc, disc, mode, paid, notes, customNo, customDate ->
                        vm.completeSale(
                            customerId = cId,
                            customerName = cName,
                            customerPhone = cPhone,
                            doctorName = doc,
                            extraDiscount = disc,
                            paymentMode = mode,
                            paidAmount = paid,
                            notes = notes,
                            customInvoiceNo = customNo,
                            customDateMillis = customDate
                        )
                    },
                    onOpenInvoiceHistory = { navController.navigate(Routes.INVOICE_HISTORY) }
                )
            }

            composable(Routes.PARTIES) {
                PartiesScreen(
                    parties = parties,
                    storeName = storeProfile.storeName,
                    onOpenParty = { id -> navController.navigate(Routes.partyDetail(id)) },
                    onSaveParty = { party -> vm.saveParty(party) },
                    onDeleteParty = { party -> vm.deleteParty(party.id, party.name) }
                )
            }

            composable(
                route = Routes.PARTY_DETAIL,
                arguments = listOf(navArgument("partyId") { type = NavType.LongType })
            ) { entry ->
                val partyId = entry.arguments?.getLong("partyId") ?: 0L
                val partyItem = parties.firstOrNull { it.party.id == partyId }
                val txs by remember(partyId) { vm.observePartyTransactions(partyId) }
                    .collectAsStateWithLifecycle(initialValue = emptyList())
                if (partyItem != null) {
                    PartyDetailScreen(
                        partyWithBalance = partyItem,
                        transactions = txs,
                        storeName = storeProfile.storeName,
                        onBack = { navController.popBackStack() },
                        onRecordPayment = { p, amt, mode, ref, notes ->
                            vm.recordPayment(p, amt, mode, ref, notes)
                        },
                        onDeleteParty = { p ->
                            vm.deleteParty(p.id, p.name) {
                                navController.popBackStack()
                            }
                        }
                    )
                }
            }

            composable(Routes.REPORTS) {
                ReportsScreen(
                    sales = sales,
                    saleItems = saleItems,
                    purchases = purchases,
                    inventory = inventory,
                    onExportSalesCsv = { vm.exportCsv(context, "SALES") },
                    onExportInventoryCsv = { vm.exportCsv(context, "INVENTORY") },
                    onExportGstr1 = { filtered -> vm.exportGstr1Csv(context, filtered, saleItems) },
                    onExportScheduleRegister = { filtered -> vm.exportScheduleRegisterCsv(context, filtered, saleItems) },
                    onOpenInvoice = { vm.openInvoicePreview(it) }
                )
            }

            composable(Routes.EXPIRY) {
                ExpiryTrackerScreen(
                    rows = expiringRows,
                    suppliers = parties.filter { it.party.type == PartyEntity.TYPE_SUPPLIER },
                    onBack = { navController.popBackStack() },
                    onExpiryAction = { row, type, recovery, supId, notes ->
                        vm.handleExpiryAction(row, type, recovery, supId, notes)
                    }
                )
            }

            composable(Routes.INVOICE_HISTORY) {
                InvoiceHistoryScreen(
                    sales = sales,
                    purchases = purchases,
                    onBack = { navController.popBackStack() },
                    onOpenSale = { vm.openInvoicePreview(it) },
                    onOpenPurchase = { vm.openPurchasePreview(it) }
                )
            }

            composable(Routes.SETTINGS) {
                SettingsScreen(
                    storeProfile = storeProfile,
                    syncSummary = syncSummary,
                    onBack = { navController.popBackStack() },
                    onSaveProfile = { vm.saveStoreProfile(it) },
                    onExportJsonBackup = { vm.exportJsonBackup(context) },
                    onImportJsonBackup = { uri -> vm.importJsonBackup(context, uri) },
                    onExportInventoryCsv = { vm.exportCsv(context, "INVENTORY") },
                    onExportSalesCsv = { vm.exportCsv(context, "SALES") },
                    onLoadDemoData = { vm.loadDemoData() },
                    onClearAllData = { vm.clearAllData() },
                    geminiApiKey = geminiApiKey,
                    onSaveGeminiApiKey = { vm.saveGeminiApiKey(it) }
                )
            }

            composable(
                route = Routes.BARCODE_SCANNER,
                arguments = listOf(navArgument("mode") { type = NavType.StringType })
            ) { entry ->
                val mode = entry.arguments?.getString("mode") ?: "INVENTORY"
                var lastBillingFeedback by remember { mutableStateOf<String?>(null) }
                BarcodeScannerScreen(
                    mode = mode,
                    inventory = inventory,
                    cartCount = cart.size,
                    lastScannedFeedback = lastBillingFeedback,
                    onBack = { navController.popBackStack() },
                    onOpenCart = {
                        navController.navigate(Routes.BILLING) {
                            popUpTo(Routes.DASHBOARD) { inclusive = false }
                            launchSingleTop = true
                        }
                    },
                    onAddMatchedProduct = { pwb ->
                        if (vm.addToCart(pwb)) {
                            lastBillingFeedback = "✓ Added ${pwb.product.name} to bill"
                        } else {
                            lastBillingFeedback = "Out of stock: ${pwb.product.name}"
                        }
                    },
                    onBarcodeScanned = { parsed ->
                        scope.launch {
                            val existing = vm.lookupByBarcode(parsed)
                            when (mode) {
                                "BILLING" -> {
                                    if (existing != null) {
                                        val pwb = inventory.firstOrNull { it.product.id == existing.id }
                                        if (pwb != null && vm.addToCart(pwb)) {
                                            lastBillingFeedback = "✓ Added ${existing.name} to bill"
                                        } else {
                                            lastBillingFeedback = "Out of stock: ${existing.name}"
                                        }
                                    } else {
                                        vm.emitMessage("New barcode ${parsed.primaryCode} — add medicine details")
                                        navController.popBackStack()
                                        navController.navigate(
                                            Routes.productEditor(
                                                barcode = parsed.primaryCode,
                                                batch = parsed.batchNumber.orEmpty(),
                                                expiry = parsed.expiryLabel.orEmpty()
                                            )
                                        )
                                    }
                                }
                                "ADD_PRODUCT" -> {
                                    navController.previousBackStackEntry?.savedStateHandle?.set("scanned_barcode", parsed.primaryCode)
                                    navController.popBackStack()
                                }
                                else -> {
                                    navController.popBackStack()
                                    if (existing != null) {
                                        vm.emitMessage("Found ${existing.name} — ready to update stock")
                                        navController.navigate(
                                            Routes.productEditor(
                                                productId = existing.id,
                                                barcode = parsed.primaryCode,
                                                batch = parsed.batchNumber.orEmpty(),
                                                expiry = parsed.expiryLabel.orEmpty()
                                            )
                                        )
                                    } else {
                                        vm.emitMessage("New barcode detected — fill details to add")
                                        navController.navigate(
                                            Routes.productEditor(
                                                barcode = parsed.primaryCode,
                                                batch = parsed.batchNumber.orEmpty(),
                                                expiry = parsed.expiryLabel.orEmpty()
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }
                )
            }

            composable(Routes.BILL_SCANNER) {
                BillScannerScreen(
                    onBack = { navController.popBackStack() },
                    onOcrTextReady = { rawText ->
                        vm.processOcrText(rawText)
                        navController.navigate(Routes.BILL_REVIEW) {
                            popUpTo(Routes.BILL_SCANNER) { inclusive = true }
                        }
                    },
                    onBillFileSelected = { uri, onErr ->
                        vm.importBillFile(
                            context = context,
                            uri = uri,
                            onReady = {
                                navController.navigate(Routes.BILL_REVIEW) {
                                    popUpTo(Routes.BILL_SCANNER) { inclusive = true }
                                }
                            },
                            onError = onErr
                        )
                    },
                    onManualEntry = {
                        vm.startEmptyPurchaseDraft()
                        navController.navigate(Routes.BILL_REVIEW) {
                            popUpTo(Routes.BILL_SCANNER) { inclusive = true }
                        }
                    },
                    onLoadSampleBill = {
                        vm.loadDemoScannedBill()
                        navController.navigate(Routes.BILL_REVIEW) {
                            popUpTo(Routes.BILL_SCANNER) { inclusive = true }
                        }
                    },
                    geminiApiKey = geminiApiKey,
                    onOcrLayoutReady = { layout ->
                        vm.processOcrLayout(layout)
                        navController.navigate(Routes.BILL_REVIEW) {
                            popUpTo(Routes.BILL_SCANNER) { inclusive = true }
                        }
                    },
                    onDraftReady = { draft ->
                        vm.setBillDraftAndProceed(draft)
                        navController.navigate(Routes.BILL_REVIEW) {
                            popUpTo(Routes.BILL_SCANNER) { inclusive = true }
                        }
                    }
                )
            }

            composable(Routes.BILL_REVIEW) {
                val draft = billDraft
                if (draft != null) {
                    BillReviewScreen(
                        draft = draft,
                        suppliers = parties.filter { it.party.type == PartyEntity.TYPE_SUPPLIER },
                        isCommitting = isCommittingPurchase,
                        onBack = { navController.popBackStack() },
                        onUpdateDraft = { vm.updateBillDraft(it) },
                        onCommit = { d, supId, paid, mode, notes ->
                            vm.commitBillDraft(d, supId, paid, mode, notes) {
                                navController.navigate(Routes.INVENTORY) {
                                    popUpTo(Routes.DASHBOARD) { saveState = true }
                                    launchSingleTop = true
                                }
                            }
                        }
                    )
                } else {
                    LaunchedEffect(Unit) {
                        navController.popBackStack()
                    }
                }
            }

            composable(
                route = Routes.PRODUCT_EDITOR,
                arguments = listOf(
                    navArgument("productId") { type = NavType.LongType; defaultValue = 0L },
                    navArgument("barcode") { type = NavType.StringType; defaultValue = "" },
                    navArgument("batch") { type = NavType.StringType; defaultValue = "" },
                    navArgument("expiry") { type = NavType.StringType; defaultValue = "" }
                )
            ) { entry ->
                val productId = entry.arguments?.getLong("productId") ?: 0L
                val initialBarcode = entry.arguments?.getString("barcode").orEmpty()
                val scannedOverride by entry.savedStateHandle.getStateFlow("scanned_barcode", "").collectAsStateWithLifecycle()
                val effectiveBarcode = scannedOverride.ifBlank { initialBarcode }
                val batch = entry.arguments?.getString("batch").orEmpty()
                val expiry = entry.arguments?.getString("expiry").orEmpty()
                val existing = inventory.firstOrNull { it.product.id == productId }

                ProductEditorScreen(
                    existing = existing,
                    initialBarcode = effectiveBarcode,
                    initialBatch = batch,
                    initialExpiry = expiry,
                    defaultGst = storeProfile.defaultGstPercent,
                    onBack = { navController.popBackStack() },
                    onScanBarcode = { navController.navigate(Routes.barcodeScanner("ADD_PRODUCT")) },
                    onSave = { product, bNo, exp, qPacks, loose, ptr, mrp, sale ->
                        vm.saveProduct(product, bNo, exp, qPacks, loose, ptr, mrp, sale) {
                            navController.popBackStack()
                        }
                    },
                    onDelete = { id, name ->
                        vm.deleteProduct(id, name)
                        navController.popBackStack()
                    },
                    onAdjustBatch = { batchId, delta -> vm.adjustBatchUnits(batchId, delta) }
                )
            }
            composable(Routes.LIVE_SCANNER) {
                LiveProductScannerScreen(
                    inventory = inventory,
                    onBack = { navController.popBackStack() },
                    onQuickSave = { product, batchNo, expiry, qtyPacks, ptr, mrp, onDone ->
                        vm.saveProduct(
                            product = product,
                            batchNumber = batchNo,
                            expiryLabel = expiry,
                            qtyPacks = qtyPacks,
                            looseUnits = 0,
                            ptrPerPack = ptr,
                            mrpPerPack = mrp,
                            saleRatePerPack = mrp,
                            onSaved = onDone
                        )
                    },
                    onOpenFullEditor = { productId, bc, batchNo, exp ->
                        navController.navigate(
                            Routes.productEditor(
                                productId = productId,
                                barcode = bc,
                                batch = batchNo,
                                expiry = exp
                            )
                        )
                    }
                )
            }

            composable(Routes.SHORTBOOK) {
                ShortbookScreen(
                    storeName = storeProfile.storeName,
                    inventory = inventory,
                    suppliers = parties.filter { it.party.type == PartyEntity.TYPE_SUPPLIER }.map { it.party },
                    promiseOrders = promiseOrders,
                    onAddPromiseOrder = { n, q, note -> vm.addPromiseOrder(n, q, note) },
                    onRemovePromiseOrder = { id -> vm.removePromiseOrder(id) },
                    onBack = { navController.popBackStack() }
                )
            }

            composable(Routes.CATALOGUE) {
                CatalogueMasterScreen(
                    catalogueRepo = vm.catalogueRepo,
                    totalCount = catalogueCount,
                    imports = catalogueImports,
                    manufacturers = catalogueManufacturers,
                    categories = catalogueCategories,
                    suppliers = parties.filter { it.party.type == PartyEntity.TYPE_SUPPLIER }.map { it.party },
                    progress = catalogueProgress,
                    onBack = { navController.popBackStack() },
                    onLoadFile = { uri -> vm.loadCatalogueRawFromUri(context, uri) },
                    onBuildPreview = { raw, mapping -> vm.buildCataloguePreview(raw, mapping) },
                    onCommitImport = { fileName, fileType, preview, policy, onDone ->
                        vm.commitCatalogueImport(fileName, fileType, preview, policy) { onDone() }
                    },
                    onUpdateItem = { item, onDone -> vm.updateCatalogueItem(item, onDone) },
                    onDeleteSelected = { ids, onDone -> vm.deleteCatalogueSelected(ids, onDone) },
                    onDeleteImport = { id, fileName -> vm.deleteCatalogueImport(id, fileName) },
                    onCommitToStock = { payloads, onDone -> vm.commitCatalogueToStock(payloads) { onDone() } },
                    onExportCsv = { vm.exportCatalogueCsv(context) },
                    onError = { msg -> vm.emitMessage(msg) }
                )
            }
        }
    }

    if (isLoadingPreview && invoicePreview == null && purchasePreview == null) {
        AlertDialog(
            onDismissRequest = {},
            text = {
                androidx.compose.foundation.layout.Row(
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(androidx.compose.ui.unit.Dp(12f))
                ) {
                    CircularProgressIndicator(color = TealPrimary)
                    Text("Loading bill details...")
                }
            },
            confirmButton = {}
        )
    }

    invoicePreview?.let { preview ->
        InvoicePreviewDialog(
            storeProfile = storeProfile,
            preview = preview,
            onDismiss = { vm.closeInvoicePreview() },
            onUpdateInvoice = { invNo, dateMillis, custName, custPhone, docName, mode, paid, notes ->
                vm.updateSaleInvoice(
                    preview = preview,
                    invoiceNumber = invNo,
                    invoiceDateMillis = dateMillis,
                    customerName = custName,
                    customerPhone = custPhone,
                    doctorName = docName,
                    paymentMode = mode,
                    paidAmount = paid,
                    notes = notes
                )
            },
            onShareWhatsAppDirect = { vm.shareBillWhatsAppDirect(context, preview) },
            onShareA3Pdf = { vm.shareA3LandscapePdf(context, preview) },
            onShareA4Pdf = { vm.shareA4Pdf(context, preview) },
            onPrintA4 = { vm.printA4Pdf(context, preview) },
            onShareThermal58 = { vm.shareThermalPdf(context, preview, is80mm = false) },
            onShareThermal80 = { vm.shareThermalPdf(context, preview, is80mm = true) },
            onShareWhatsAppText = { vm.shareThermalText(context, preview) },
            onRepeatBill = {
                vm.replicateSaleIntoCart(preview) {
                    navController.navigate(Routes.BILLING) {
                        popUpTo(Routes.DASHBOARD) { saveState = true }
                        launchSingleTop = true
                    }
                }
            },
            onCreateSaleReturn = { retUnits, refundMode, notes ->
                vm.createSaleReturn(preview, retUnits, refundMode, notes)
            }
        )
    }

    purchasePreview?.let { preview ->
        com.medstock.pro.ui.screens.billing.PurchaseDetailDialog(
            preview = preview,
            onDismiss = { vm.closePurchasePreview() },
            onCreatePurchaseReturn = { retPacks, notes ->
                vm.createPurchaseReturn(preview, retPacks, notes)
            }
        )
    }
}

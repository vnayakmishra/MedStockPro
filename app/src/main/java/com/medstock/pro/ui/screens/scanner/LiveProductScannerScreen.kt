package com.medstock.pro.ui.screens.scanner

import android.Manifest
import android.content.pm.PackageManager
import android.util.Size
import android.view.HapticFeedbackConstants
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.medstock.pro.data.intelligence.ProductIntelligenceStore
import com.medstock.pro.data.local.entity.ProductEntity
import com.medstock.pro.data.local.entity.SyncMeta
import com.medstock.pro.data.model.ProductWithBatches
import com.medstock.pro.domain.intelligence.IssueSeverity
import com.medstock.pro.domain.intelligence.ProductAnalysis
import com.medstock.pro.domain.intelligence.ProductField
import com.medstock.pro.domain.intelligence.ProductIntelligenceEngine
import com.medstock.pro.domain.intelligence.ProductKnowledgeBase
import com.medstock.pro.domain.util.FieldConfidence
import com.medstock.pro.domain.util.FormatUtils
import com.medstock.pro.domain.util.Gs1BarcodeParser
import com.medstock.pro.domain.util.ImageOcrHelper
import com.medstock.pro.domain.util.OcrToken
import com.medstock.pro.domain.util.OnlineProductVerifier
import com.medstock.pro.ui.theme.*
import kotlinx.coroutines.launch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Intelligent In-App Live Product Scanner (v7.0):
 * - Simultaneous Barcode + semantic layout-aware OCR (zero paid APIs, 100% offline-first)
 * - Understands Product Name vs Brand vs Composition vs Strength vs Form vs Net Content vs Batch/MFG/EXP/MRP
 * - Ranked 1-tap Product Name candidate chips when ambiguous
 * - Targeted single-field camera correction (tap crosshair on ANY field to point & recapture just that field!)
 * - Records approved manual/camera corrections locally in ProductIntelligenceStore
 * - Cross-field validation prevents saving batch numbers/net content/ingredients as name or swapped dates
 * - Automatic optional background lookup (cached locally) only when packaging is incomplete
 */
@Composable
fun LiveProductScannerScreen(
    inventory: List<ProductWithBatches>,
    onBack: () -> Unit,
    onQuickSave: (
        product: ProductEntity,
        batchNo: String,
        expiry: String,
        qtyPacks: Int,
        ptr: Double,
        mrp: Double,
        onDone: () -> Unit
    ) -> Unit,
    onOpenFullEditor: (
        productId: Long,
        barcode: String,
        batch: String,
        expiry: String
    ) -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    val kbSnapshot by ProductIntelligenceStore.snapshot.collectAsState()
    LaunchedEffect(Unit) {
        ProductIntelligenceStore.ensureLoaded(context)
    }

    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    var torchOn by remember { mutableStateOf(false) }
    var paused by remember { mutableStateOf(false) }
    var cameraRef by remember { mutableStateOf<Camera?>(null) }

    // Smart camera-based single-field correction target
    var targetField by remember { mutableStateOf<ProductField?>(null) }
    var pendingCaptureField by remember { mutableStateOf(false) }

    // Analysis & original OCR baseline (for correction learning!)
    var analysis by remember { mutableStateOf(ProductAnalysis()) }
    var originalOcrValues by remember { mutableStateOf<Map<ProductField, String>>(emptyMap()) }
    var onlineCheckDoneForKey by remember { mutableStateOf<String?>(null) }
    var isVerifyingOnline by remember { mutableStateOf(false) }

    // Live editable fields
    var matchedProductId by remember { mutableStateOf(0L) }
    var barcode by remember { mutableStateOf("") }
    var productName by remember { mutableStateOf("") }
    var brandName by remember { mutableStateOf("") }
    var composition by remember { mutableStateOf("") }
    var strength by remember { mutableStateOf("") }
    var dosageForm by remember { mutableStateOf("") }
    var netContent by remember { mutableStateOf("") }
    var packSize by remember { mutableStateOf("") }
    var manufacturer by remember { mutableStateOf("") }
    var mrpText by remember { mutableStateOf("") }
    var batch by remember { mutableStateOf("") }
    var mfgLabel by remember { mutableStateOf("") }
    var expiry by remember { mutableStateOf("") }
    var expiryIsCalculated by remember { mutableStateOf(false) }
    var category by remember { mutableStateOf("Tablet") }
    var hsnCode by remember { mutableStateOf("3004") }
    var gstPercent by remember { mutableStateOf(12.0) }
    var packUnit by remember { mutableStateOf("Strip") }
    var unitsPerPack by remember { mutableIntStateOf(10) }

    // Quick-entry fields
    var qtyText by remember { mutableStateOf("10") }
    var ptrText by remember { mutableStateOf("") }
    var addedCount by remember { mutableIntStateOf(0) }

    // Standardized live display name
    val displayName = remember(productName, dosageForm, netContent, packSize) {
        if (productName.isBlank()) ""
        else ProductKnowledgeBase.buildDisplayName(
            baseProductName = productName,
            dosageForm = dosageForm.ifBlank { null },
            netContent = netContent.ifBlank { null },
            packSize = packSize.ifBlank { null }
        )
    }

    // Live validation over current editable state
    val liveValidation = remember(productName, brandName, composition, strength, dosageForm, netContent, manufacturer, batch, mfgLabel, expiry, mrpText) {
        val currentState = analysis.copy(
            productName = productName.ifBlank { null },
            displayName = displayName,
            brandName = brandName.ifBlank { null },
            genericName = composition.ifBlank { null },
            strength = strength.ifBlank { null },
            dosageForm = dosageForm.ifBlank { null },
            netContent = netContent.ifBlank { null },
            packSize = packSize.ifBlank { null },
            manufacturer = manufacturer.ifBlank { null },
            batchNumber = batch.ifBlank { null },
            mfgLabel = mfgLabel.ifBlank { null },
            expiryLabel = expiry.ifBlank { null },
            mrp = mrpText.toDoubleOrNull()
        )
        ProductIntelligenceEngine.validate(currentState)
    }

    fun recordOcrBaseline(field: ProductField, value: String) {
        if (value.isNotBlank() && field !in originalOcrValues) {
            originalOcrValues = originalOcrValues + (field to value)
        }
    }

    fun resetFields() {
        matchedProductId = 0L
        barcode = ""
        productName = ""
        brandName = ""
        composition = ""
        strength = ""
        dosageForm = ""
        netContent = ""
        packSize = ""
        manufacturer = ""
        mrpText = ""
        batch = ""
        mfgLabel = ""
        expiry = ""
        expiryIsCalculated = false
        category = "Tablet"
        hsnCode = "3004"
        gstPercent = 12.0
        packUnit = "Strip"
        unitsPerPack = 10
        qtyText = "10"
        ptrText = ""
        targetField = null
        pendingCaptureField = false
        analysis = ProductAnalysis()
        originalOcrValues = emptyMap()
        onlineCheckDoneForKey = null
        paused = false
    }

    fun applyAnalysisToUi(next: ProductAnalysis, forceField: ProductField? = null) {
        analysis = next
        if (forceField != null) {
            when (forceField) {
                ProductField.PRODUCT_NAME -> next.productName?.let { productName = it }
                ProductField.BRAND -> next.brandName?.let { brandName = it }
                ProductField.COMPOSITION -> next.genericName?.let { composition = it }
                ProductField.STRENGTH -> next.strength?.let { strength = it }
                ProductField.DOSAGE_FORM -> {
                    next.dosageForm?.let { dosageForm = it }
                    next.category?.let { category = it }
                    next.hsnCode?.let { hsnCode = it }
                    next.gstPercent?.let { gstPercent = it }
                    next.packUnit?.let { packUnit = it }
                    next.unitsPerPack?.let { unitsPerPack = it }
                }
                ProductField.NET_CONTENT -> {
                    next.netContent?.let { netContent = it }
                    next.packSize?.let { packSize = it }
                }
                ProductField.PACK_SIZE -> next.packSize?.let { packSize = it }
                ProductField.MANUFACTURER -> next.manufacturer?.let { manufacturer = it }
                ProductField.BATCH -> next.batchNumber?.let { batch = it }
                ProductField.MFG -> next.mfgLabel?.let { mfgLabel = it }
                ProductField.EXP -> next.expiryLabel?.let { expiry = it; expiryIsCalculated = next.expiryIsCalculated }
                ProductField.MRP -> next.mrp?.let { mrpText = "%.2f".format(it) }
                ProductField.BARCODE -> Unit
            }
            return
        }

        if (productName.isBlank() && !next.productName.isNullOrBlank() && next.nameConfidence != FieldConfidence.LOW) {
            productName = next.productName
            recordOcrBaseline(ProductField.PRODUCT_NAME, next.productName)
        }
        if (brandName.isBlank() && !next.brandName.isNullOrBlank() && next.brandConfidence != FieldConfidence.LOW) {
            brandName = next.brandName
            recordOcrBaseline(ProductField.BRAND, next.brandName)
        }
        if (composition.isBlank() && !next.genericName.isNullOrBlank() && next.genericConfidence != FieldConfidence.LOW) {
            composition = next.genericName
            recordOcrBaseline(ProductField.COMPOSITION, next.genericName)
        }
        if (strength.isBlank() && !next.strength.isNullOrBlank()) {
            strength = next.strength
        }
        if (dosageForm.isBlank() && !next.dosageForm.isNullOrBlank()) {
            dosageForm = next.dosageForm
            recordOcrBaseline(ProductField.DOSAGE_FORM, next.dosageForm)
        }
        if (netContent.isBlank() && !next.netContent.isNullOrBlank()) {
            netContent = next.netContent
            recordOcrBaseline(ProductField.NET_CONTENT, next.netContent)
        }
        if (packSize.isBlank() && !next.packSize.isNullOrBlank()) {
            packSize = next.packSize
        }
        if (manufacturer.isBlank() && !next.manufacturer.isNullOrBlank() && next.manufacturerConfidence != FieldConfidence.LOW) {
            manufacturer = next.manufacturer
            recordOcrBaseline(ProductField.MANUFACTURER, next.manufacturer)
        }
        if (mrpText.isBlank() && next.mrp != null && next.mrpConfidence != FieldConfidence.LOW) {
            val fmt = "%.2f".format(next.mrp)
            mrpText = fmt
            recordOcrBaseline(ProductField.MRP, fmt)
        }
        if (batch.isBlank() && !next.batchNumber.isNullOrBlank() && next.batchConfidence != FieldConfidence.LOW) {
            batch = next.batchNumber
            recordOcrBaseline(ProductField.BATCH, next.batchNumber)
        }
        if (mfgLabel.isBlank() && !next.mfgLabel.isNullOrBlank() && next.mfgConfidence != FieldConfidence.LOW) {
            mfgLabel = next.mfgLabel
            recordOcrBaseline(ProductField.MFG, next.mfgLabel)
        }
        if (expiry.isBlank() && !next.expiryLabel.isNullOrBlank() && next.expiryConfidence != FieldConfidence.LOW) {
            expiry = next.expiryLabel
            expiryIsCalculated = next.expiryIsCalculated
            recordOcrBaseline(ProductField.EXP, next.expiryLabel)
        }
        if (matchedProductId == 0L && next.category != null) {
            category = next.category
            next.hsnCode?.let { hsnCode = it }
            next.gstPercent?.let { gstPercent = it }
            next.packUnit?.let { packUnit = it }
            next.unitsPerPack?.let { unitsPerPack = it }
        }
    }

    fun applyExistingMatch(pwb: ProductWithBatches) {
        val p = pwb.product
        matchedProductId = p.id
        if (productName.isBlank()) productName = p.name
        if (composition.isBlank()) composition = p.genericName
        if (manufacturer.isBlank()) manufacturer = p.manufacturer
        category = p.category
        hsnCode = p.hsnCode
        gstPercent = p.gstPercent
        packUnit = p.packUnit
        unitsPerPack = p.unitsPerPack
        val fefo = pwb.fefoBatch
        if (mrpText.isBlank() && fefo != null && fefo.mrpPerPack > 0) {
            mrpText = "%.2f".format(fefo.mrpPerPack)
        }
        if (ptrText.isBlank() && fefo != null && fefo.purchaseRatePerPack > 0) {
            ptrText = "%.2f".format(fefo.purchaseRatePerPack)
        }
    }

    fun triggerOptionalOnlineCheck() {
        val key = barcode.ifBlank { productName.lowercase().trim() }
        if (key.length < 3 || key == onlineCheckDoneForKey || isVerifyingOnline) return
        if (!analysis.shouldVerifyOnline() && barcode.isBlank()) return
        onlineCheckDoneForKey = key
        isVerifyingOnline = true
        scope.launch {
            val online = OnlineProductVerifier.verifyIfNeeded(analysis.toParsedLabel(), barcode.ifBlank { null })
            if (online != null) {
                ProductIntelligenceStore.cacheOnlineResult(context, barcode.ifBlank { null }, productName.ifBlank { null }, online)
                val mergedLabel = OnlineProductVerifier.mergePackagingFirst(analysis.toParsedLabel(), online)
                if (productName.isBlank() && !mergedLabel.suggestedName.isNullOrBlank()) productName = mergedLabel.suggestedName
                if (brandName.isBlank() && !mergedLabel.brandName.isNullOrBlank()) brandName = mergedLabel.brandName
                if (composition.isBlank() && !mergedLabel.genericName.isNullOrBlank()) composition = mergedLabel.genericName
                if (manufacturer.isBlank() && !mergedLabel.manufacturer.isNullOrBlank()) manufacturer = mergedLabel.manufacturer
                if (strength.isBlank() && !mergedLabel.strength.isNullOrBlank()) strength = mergedLabel.strength
                if (dosageForm.isBlank() && !mergedLabel.dosageForm.isNullOrBlank()) dosageForm = mergedLabel.dosageForm
                if (netContent.isBlank() && !mergedLabel.netQty.isNullOrBlank()) netContent = mergedLabel.netQty
                analysis = analysis.copy(onlineVerifiedSource = online.sourceName).withRebuiltDisplayName()
            }
            isVerifyingOnline = false
        }
    }

    fun tickHaptic() {
        runCatching { view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasPermission = granted }

    LaunchedEffect(Unit) {
        if (!hasPermission) permLauncher.launch(Manifest.permission.CAMERA)
    }

    val inventoryNames = remember(inventory) { inventory.map { it.product.name } }
    val currentInventory by rememberUpdatedState(inventory)
    val currentInventoryNames by rememberUpdatedState(inventoryNames)
    val currentSnapshot by rememberUpdatedState(kbSnapshot)
    val currentTargetField by rememberUpdatedState(targetField)
    val currentPendingCapture by rememberUpdatedState(pendingCaptureField)
    val currentAnalysis by rememberUpdatedState(analysis)
    val isPaused by rememberUpdatedState(paused)
    val allCoreLocked = remember(productName, mrpText, batch, mfgLabel, expiry, composition) {
        productName.isNotBlank() && mrpText.isNotBlank() && batch.isNotBlank() &&
            mfgLabel.isNotBlank() && expiry.isNotBlank() && composition.isNotBlank()
    }
    val shouldSkipOcr by rememberUpdatedState(isPaused || (allCoreLocked && targetField == null))

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        if (hasPermission) {
            val executor = remember { Executors.newSingleThreadExecutor() }
            val barcodeScanner = remember {
                runCatching {
                    BarcodeScanning.getClient(
                        BarcodeScannerOptions.Builder()
                            .setBarcodeFormats(
                                Barcode.FORMAT_EAN_13, Barcode.FORMAT_EAN_8,
                                Barcode.FORMAT_UPC_A, Barcode.FORMAT_UPC_E,
                                Barcode.FORMAT_CODE_128, Barcode.FORMAT_CODE_39,
                                Barcode.FORMAT_DATA_MATRIX, Barcode.FORMAT_QR_CODE
                            ).build()
                    )
                }.getOrNull()
            }
            val textRecognizer = remember {
                runCatching { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }.getOrNull()
            }
            val lastOcrMs = remember { AtomicLong(0L) }
            val ocrBusy = remember { AtomicBoolean(false) }
            val isActive = remember { AtomicBoolean(true) }
            var cameraProviderRef by remember { mutableStateOf<ProcessCameraProvider?>(null) }

            DisposableEffect(Unit) {
                onDispose {
                    isActive.set(false)
                    val provider = cameraProviderRef
                    cameraProviderRef = null
                    if (provider != null) {
                        view.post { runCatching { provider.unbindAll() } }
                    }
                    runCatching {
                        executor.execute {
                            runCatching { barcodeScanner?.close() }
                            runCatching { textRecognizer?.close() }
                        }
                    }
                    runCatching { executor.shutdown() }
                }
            }

            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    val previewView = PreviewView(ctx)
                    val future = runCatching { ProcessCameraProvider.getInstance(ctx) }.getOrNull()
                    future?.addListener({
                        if (!isActive.get()) return@addListener
                        val provider = runCatching { future.get() }.getOrNull() ?: return@addListener
                        cameraProviderRef = provider
                        val preview = Preview.Builder().build().also {
                            it.setSurfaceProvider(previewView.surfaceProvider)
                        }
                        val resolutionSelector = ResolutionSelector.Builder()
                            .setResolutionStrategy(
                                ResolutionStrategy(
                                    Size(1280, 720),
                                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER
                                )
                            ).build()
                        val analysisUseCase = ImageAnalysis.Builder()
                            .setResolutionSelector(resolutionSelector)
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .build()

                        analysisUseCase.setAnalyzer(executor) { imageProxy ->
                            try {
                                val tf = currentTargetField
                                val captureNow = currentPendingCapture
                                val skipOcr = if (tf != null) !captureNow else shouldSkipOcr

                                analyzeLiveFrameV7(
                                    imageProxy = imageProxy,
                                    executor = executor,
                                    paused = !isActive.get() || (isPaused && tf == null),
                                    skipOcr = skipOcr,
                                    barcodeScanner = barcodeScanner,
                                    textRecognizer = textRecognizer,
                                    lastOcrMs = lastOcrMs,
                                    ocrBusy = ocrBusy,
                                    onBarcode = { raw ->
                                        if (!isActive.get()) return@analyzeLiveFrameV7
                                        runCatching {
                                            val parsed = Gs1BarcodeParser.parse(raw)
                                            view.post {
                                                runCatching {
                                                    if (!isActive.get()) return@post
                                                    var updated = false
                                                    if (barcode.isBlank() && parsed.primaryCode.isNotBlank()) {
                                                        barcode = parsed.primaryCode
                                                        updated = true
                                                        val hit = currentInventory.firstOrNull {
                                                            it.product.barcode == parsed.primaryCode || it.product.barcode == raw
                                                        }
                                                        if (hit != null) applyExistingMatch(hit)
                                                    }
                                                    if (batch.isBlank() && !parsed.batchNumber.isNullOrBlank()) {
                                                        batch = parsed.batchNumber; updated = true
                                                    }
                                                    if (expiry.isBlank() && !parsed.expiryLabel.isNullOrBlank()) {
                                                        expiry = parsed.expiryLabel; expiryIsCalculated = false; updated = true
                                                    }
                                                    if (updated) {
                                                        tickHaptic()
                                                        triggerOptionalOnlineCheck()
                                                    }
                                                }
                                            }
                                        }
                                    },
                                    onVisionText = { tokens, rowText, frameHeight ->
                                        if (!isActive.get()) return@analyzeLiveFrameV7
                                        runCatching {
                                            val target = currentTargetField
                                            if (target != null && currentPendingCapture) {
                                                val focused = tokens.filter { t ->
                                                    val relY = if (frameHeight > 0) t.centerY / frameHeight.toFloat() else 0.5f
                                                    relY in 0.14f..0.60f
                                                }.ifEmpty { tokens }
                                                val focusedText = ImageOcrHelper.reconstructRowsFromTokens(focused).ifBlank { rowText }
                                                val updatedAnalysis = ProductIntelligenceEngine.extractForTargetField(
                                                    targetField = target,
                                                    tokens = focused,
                                                    rawText = focusedText,
                                                    current = currentAnalysis
                                                )
                                                view.post {
                                                    runCatching {
                                                        if (!isActive.get()) return@post
                                                        pendingCaptureField = false
                                                        applyAnalysisToUi(updatedAnalysis, forceField = target)
                                                        targetField = null
                                                        tickHaptic()
                                                    }
                                                }
                                            } else {
                                                val fresh = ProductIntelligenceEngine.analyze(
                                                    tokens = tokens,
                                                    rawTextFallback = rowText,
                                                    barcode = barcode.ifBlank { null },
                                                    learnedCorrections = currentSnapshot.corrections,
                                                    cachedPatterns = currentSnapshot.cachedProducts,
                                                    knownInventoryNames = currentInventoryNames
                                                )
                                                val merged = if (currentAnalysis.rawText.isBlank()) fresh else currentAnalysis.mergeWith(fresh)
                                                view.post {
                                                    runCatching {
                                                        if (!isActive.get()) return@post
                                                        val beforeSummary = "${productName}|${mrpText}|${batch}|${expiry}|${composition}|${mfgLabel}|${netContent}"
                                                        applyAnalysisToUi(merged)
                                                        val afterSummary = "${productName}|${mrpText}|${batch}|${expiry}|${composition}|${mfgLabel}|${netContent}"
                                                        if (beforeSummary != afterSummary) {
                                                            tickHaptic()
                                                            if (barcode.isNotBlank() || productName.isNotBlank()) {
                                                                triggerOptionalOnlineCheck()
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                )
                            } catch (_: Throwable) {
                                runCatching { imageProxy.close() }
                            }
                        }

                        runCatching {
                            provider.unbindAll()
                            cameraRef = provider.bindToLifecycle(
                                lifecycleOwner,
                                CameraSelector.DEFAULT_BACK_CAMERA,
                                preview,
                                analysisUseCase
                            )
                        }
                    }, ContextCompat.getMainExecutor(ctx))
                    previewView
                }
            )
        } else {
            Column(
                modifier = Modifier.fillMaxSize().padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = MintAccent, modifier = Modifier.size(56.dp))
                Spacer(Modifier.height(12.dp))
                Text("Allow camera to run Smart Scan with Barcode + Packaging Intelligence.", color = Color.White)
                Spacer(Modifier.height(16.dp))
                Button(onClick = { permLauncher.launch(Manifest.permission.CAMERA) }) { Text("Allow Camera") }
            }
        }

        // Top Bar
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.68f))
                .statusBarsPadding()
                .padding(horizontal = 8.dp, vertical = 8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                    Text(
                        if (targetField != null) "Target: ${targetField!!.label}" else "Smart Product Scan",
                        color = if (targetField != null) WarnAmber else Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    Text(
                        when {
                            targetField != null -> "Align ${targetField!!.label} inside yellow box & tap Capture"
                            isVerifyingOnline -> "Checking free public DB in background..."
                            allCoreLocked -> "All core fields captured (OCR paused to save battery)"
                            addedCount > 0 -> "$addedCount added • Rotate pack to read all sides"
                            else -> "Tap crosshair on any field to fix it with camera"
                        },
                        color = if (targetField != null) Color.White else MintAccent,
                        fontSize = 10.sp,
                        maxLines = 1
                    )
                }
                Row {
                    IconButton(onClick = { paused = !paused }) {
                        Icon(if (paused) Icons.Default.PlayArrow else Icons.Default.Pause, contentDescription = "Pause", tint = Color.White)
                    }
                    IconButton(onClick = {
                        torchOn = !torchOn
                        cameraRef?.cameraControl?.enableTorch(torchOn)
                    }) {
                        Icon(if (torchOn) Icons.Default.FlashOn else Icons.Default.FlashOff, contentDescription = "Flash", tint = if (torchOn) Color.Yellow else Color.White)
                    }
                }
            }

            // Semantic Lock Chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                LockChip("Barcode", barcode.isNotBlank())
                LockChip("Name", productName.isNotBlank())
                LockChip("Brand", brandName.isNotBlank())
                LockChip("Form/Size", dosageForm.isNotBlank() || netContent.isNotBlank())
                LockChip("Salt", composition.isNotBlank())
                LockChip("MRP", mrpText.isNotBlank())
                LockChip("Batch", batch.isNotBlank())
                LockChip("MFG", mfgLabel.isNotBlank())
                LockChip(if (expiryIsCalculated) "EXP(calc)" else "EXP", expiry.isNotBlank())
            }
        }

        // Viewfinder reticle (normal box OR narrow horizontal target-field capture bar)
        if (hasPermission) {
            if (targetField != null) {
                Column(
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = 148.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 310.dp, height = 84.dp)
                            .border(BorderStroke(3.dp, WarnAmber), RoundedCornerShape(14.dp))
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { pendingCaptureField = true },
                            colors = ButtonDefaults.buttonColors(containerColor = WarnAmber, contentColor = InkDark),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.Camera, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Capture ${targetField!!.label}", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                        OutlinedButton(
                            onClick = { targetField = null; pendingCaptureField = false },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                            border = BorderStroke(1.dp, Color.White),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Cancel", fontSize = 12.sp)
                        }
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 152.dp)
                        .size(width = 290.dp, height = 180.dp)
                        .border(
                            BorderStroke(2.5.dp, if (paused) WarnAmber else MintAccent),
                            RoundedCornerShape(20.dp)
                        )
                )
            }
        }

        // Intelligent Confirm / Target-Correct Bottom Sheet (IME-safe + scrollable)
        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding(),
            color = CardBg,
            shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
            shadowElevation = 12.dp
        ) {
            Column(
                modifier = Modifier
                    .heightIn(max = 390.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            when {
                                matchedProductId > 0L -> "Matched Store Item • Top-Up"
                                analysis.appliedCorrections.isNotEmpty() -> "Applied Learned Correction ✓"
                                analysis.onlineVerifiedSource != null -> "Verified: ${analysis.onlineVerifiedSource}"
                                else -> "Product Intelligence Result"
                            },
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = if (matchedProductId > 0L || analysis.appliedCorrections.isNotEmpty()) ProfitGreen else InkDark
                        )
                        if (displayName.isNotBlank()) {
                            Text(
                                "Final Name: $displayName",
                                fontSize = 11.sp,
                                color = TealDark,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                    }
                    TextButton(onClick = { resetFields() }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(3.dp))
                        Text("Clear", fontSize = 12.sp)
                    }
                }

                // Cross-field Validation Warnings / Errors
                if (liveValidation.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        liveValidation.take(3).forEach { issue ->
                            val isErr = issue.severity == IssueSeverity.ERROR
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (isErr) DangerRedBg else WarnAmberBg)
                                    .padding(horizontal = 8.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    if (isErr) Icons.Default.ErrorOutline else Icons.Default.WarningAmber,
                                    contentDescription = null,
                                    tint = if (isErr) DangerRed else WarnAmber,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    issue.message,
                                    fontSize = 10.sp,
                                    color = if (isErr) DangerRed else InkDark,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }

                // Product Name + Target Camera icon + Confidence chip
                OutlinedTextField(
                    value = productName,
                    onValueChange = { productName = it },
                    label = { Text("Product Name * (${analysis.nameConfidence.label})") },
                    trailingIcon = {
                        IconButton(onClick = { targetField = ProductField.PRODUCT_NAME; pendingCaptureField = false }) {
                            Icon(Icons.Default.CenterFocusStrong, contentDescription = "Scan Product Name", tint = TealPrimary, modifier = Modifier.size(18.dp))
                        }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                // Ranked Product Name Candidates (1-tap confirmation when multiple found!)
                if (analysis.nameCandidates.size > 1) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text("Pick:", fontSize = 10.sp, color = InkMuted, modifier = Modifier.align(Alignment.CenterVertically))
                        analysis.nameCandidates.take(4).forEach { cand ->
                            FilterChip(
                                selected = productName.equals(cand.name, ignoreCase = true),
                                onClick = {
                                    productName = cand.name
                                    if (!cand.brand.isNullOrBlank()) brandName = cand.brand
                                },
                                label = { Text("${cand.name} (${cand.confidence.label})", fontSize = 10.sp) }
                            )
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = brandName,
                        onValueChange = { brandName = it },
                        label = { Text("Brand") },
                        trailingIcon = {
                            IconButton(onClick = { targetField = ProductField.BRAND; pendingCaptureField = false }) {
                                Icon(Icons.Default.CenterFocusStrong, contentDescription = "Scan Brand", tint = TealPrimary, modifier = Modifier.size(16.dp))
                            }
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = netContent,
                        onValueChange = { netContent = it },
                        label = { Text("Size (ml/g)") },
                        trailingIcon = {
                            IconButton(onClick = { targetField = ProductField.NET_CONTENT; pendingCaptureField = false }) {
                                Icon(Icons.Default.CenterFocusStrong, contentDescription = "Scan Size", tint = TealPrimary, modifier = Modifier.size(16.dp))
                            }
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        singleLine = true,
                        modifier = Modifier.weight(0.95f)
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = dosageForm,
                        onValueChange = {
                            dosageForm = it
                            ProductKnowledgeBase.detectForm(it)?.let { spec ->
                                category = spec.category
                                hsnCode = spec.hsnCode
                                gstPercent = spec.gstPercent
                                packUnit = spec.packUnit
                                unitsPerPack = spec.defaultUnitsPerPack
                            }
                        },
                        label = { Text("Form (Gel/Tab)") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = strength,
                        onValueChange = { strength = it },
                        label = { Text("Strength (mg)") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        singleLine = true,
                        modifier = Modifier.weight(0.9f)
                    )
                    OutlinedTextField(
                        value = packSize,
                        onValueChange = { packSize = it },
                        label = { Text("Pack (10's)") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        singleLine = true,
                        modifier = Modifier.weight(0.8f)
                    )
                }

                OutlinedTextField(
                    value = composition,
                    onValueChange = { composition = it },
                    label = { Text("Composition / Ingredients") },
                    trailingIcon = {
                        IconButton(onClick = { targetField = ProductField.COMPOSITION; pendingCaptureField = false }) {
                            Icon(Icons.Default.CenterFocusStrong, contentDescription = "Scan Composition", tint = TealPrimary, modifier = Modifier.size(16.dp))
                        }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = mrpText,
                        onValueChange = { mrpText = it.filter { ch -> ch.isDigit() || ch == '.' } },
                        label = { Text("MRP ₹") },
                        trailingIcon = {
                            IconButton(onClick = { targetField = ProductField.MRP; pendingCaptureField = false }) {
                                Icon(Icons.Default.CenterFocusStrong, contentDescription = "Scan MRP", tint = TealPrimary, modifier = Modifier.size(15.dp))
                            }
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = batch,
                        onValueChange = { batch = it.uppercase() },
                        label = { Text("Batch") },
                        trailingIcon = {
                            IconButton(onClick = { targetField = ProductField.BATCH; pendingCaptureField = false }) {
                                Icon(Icons.Default.CenterFocusStrong, contentDescription = "Scan Batch", tint = TealPrimary, modifier = Modifier.size(15.dp))
                            }
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        singleLine = true,
                        modifier = Modifier.weight(1.1f)
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = mfgLabel,
                        onValueChange = { mfgLabel = it },
                        label = { Text("MFG MM/YY") },
                        trailingIcon = {
                            IconButton(onClick = { targetField = ProductField.MFG; pendingCaptureField = false }) {
                                Icon(Icons.Default.CenterFocusStrong, contentDescription = "Scan MFG", tint = TealPrimary, modifier = Modifier.size(15.dp))
                            }
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = expiry,
                        onValueChange = { expiry = it; expiryIsCalculated = false },
                        label = { Text(if (expiryIsCalculated) "EXP (calc)" else "EXP MM/YY") },
                        trailingIcon = {
                            IconButton(onClick = { targetField = ProductField.EXP; pendingCaptureField = false }) {
                                Icon(Icons.Default.CenterFocusStrong, contentDescription = "Scan EXP", tint = TealPrimary, modifier = Modifier.size(15.dp))
                            }
                        },
                        isError = expiry.isNotBlank() && FormatUtils.parseExpiryToMillis(expiry) == null,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = barcode,
                        onValueChange = { barcode = it },
                        label = { Text("Barcode") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        singleLine = true,
                        modifier = Modifier.weight(1.3f)
                    )
                    OutlinedTextField(
                        value = qtyText,
                        onValueChange = { qtyText = it.filter(Char::isDigit) },
                        label = { Text("Qty") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                        singleLine = true,
                        modifier = Modifier.weight(0.65f)
                    )
                    OutlinedTextField(
                        value = ptrText,
                        onValueChange = { ptrText = it.filter { ch -> ch.isDigit() || ch == '.' } },
                        label = { Text("PTR ₹") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                        singleLine = true,
                        modifier = Modifier.weight(0.85f)
                    )
                }

                val hasValidExpiry = expiry.isNotBlank() && FormatUtils.parseExpiryToMillis(expiry) != null
                val hasBlockingError = liveValidation.any { it.severity == IssueSeverity.ERROR }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { onOpenFullEditor(matchedProductId, barcode, batch, expiry) },
                        modifier = Modifier.weight(0.8f),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(vertical = 10.dp)
                    ) {
                        Text("Full Form", fontSize = 12.sp)
                    }
                    Button(
                        onClick = {
                            val finalDisplay = displayName.ifBlank { productName.trim() }
                            val mrpVal = mrpText.toDoubleOrNull() ?: 0.0
                            val ptrVal = ptrText.toDoubleOrNull() ?: 0.0

                            // Record user-approved corrections into local learning store!
                            val ctxKey = brandName.ifBlank { composition.take(24) }
                            scope.launch {
                                val pairs = listOf(
                                    ProductField.PRODUCT_NAME to productName.trim(),
                                    ProductField.BRAND to brandName.trim(),
                                    ProductField.COMPOSITION to composition.trim(),
                                    ProductField.MANUFACTURER to manufacturer.trim(),
                                    ProductField.NET_CONTENT to netContent.trim(),
                                    ProductField.DOSAGE_FORM to dosageForm.trim()
                                )
                                for ((field, newVal) in pairs) {
                                    val orig = originalOcrValues[field].orEmpty()
                                    if (newVal.isNotBlank() && orig.isNotBlank() && !orig.equals(newVal, ignoreCase = true)) {
                                        ProductIntelligenceStore.recordCorrection(
                                            context = context,
                                            field = field,
                                            originalOcr = orig,
                                            correctedValue = newVal,
                                            barcode = barcode.ifBlank { null },
                                            contextKey = ctxKey
                                        )
                                    }
                                }
                            }

                            val existingProd = inventory.firstOrNull { it.product.id == matchedProductId }?.product
                            val product = existingProd?.copy(
                                name = finalDisplay.ifBlank { existingProd.name },
                                genericName = composition.trim().ifBlank { existingProd.genericName },
                                manufacturer = manufacturer.trim().ifBlank { existingProd.manufacturer },
                                barcode = barcode.trim().ifBlank { existingProd.barcode }
                            ) ?: ProductEntity(
                                name = finalDisplay,
                                genericName = composition.trim(),
                                manufacturer = manufacturer.trim(),
                                category = category,
                                barcode = barcode.trim().ifBlank { null },
                                hsnCode = hsnCode,
                                gstPercent = gstPercent,
                                packUnit = packUnit,
                                unitsPerPack = unitsPerPack,
                                scheduleType = "OTC",
                                sync = SyncMeta()
                            )
                            val bNo = batch.trim().ifBlank { "B${System.currentTimeMillis() % 10000}" }
                            val qty = qtyText.toIntOrNull()?.coerceAtLeast(1) ?: 1
                            onQuickSave(product, bNo, expiry.trim(), qty, ptrVal, mrpVal) {
                                addedCount++
                                resetFields()
                            }
                        },
                        enabled = productName.isNotBlank() && hasValidExpiry && !hasBlockingError,
                        modifier = Modifier.weight(1.5f),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(vertical = 10.dp)
                    ) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            when {
                                hasBlockingError -> "Fix Flagged Error"
                                !hasValidExpiry -> "Add EXP to Save"
                                else -> "Save & Scan Next"
                            },
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LockChip(label: String, locked: Boolean) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (locked) ProfitGreen.copy(alpha = 0.92f) else Color.White.copy(alpha = 0.18f))
            .padding(horizontal = 9.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            if (locked) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(11.dp)
        )
        Spacer(Modifier.width(4.dp))
        Text(label, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@OptIn(ExperimentalGetImage::class)
private fun analyzeLiveFrameV7(
    imageProxy: androidx.camera.core.ImageProxy,
    executor: java.util.concurrent.Executor,
    paused: Boolean,
    skipOcr: Boolean,
    barcodeScanner: com.google.mlkit.vision.barcode.BarcodeScanner?,
    textRecognizer: com.google.mlkit.vision.text.TextRecognizer?,
    lastOcrMs: AtomicLong,
    ocrBusy: AtomicBoolean,
    onBarcode: (String) -> Unit,
    onVisionText: (List<OcrToken>, String, Int) -> Unit
) {
    if (paused || (barcodeScanner == null && textRecognizer == null)) {
        runCatching { imageProxy.close() }
        return
    }
    val mediaImage = imageProxy.image
    if (mediaImage == null) {
        runCatching { imageProxy.close() }
        return
    }
    val rotation = imageProxy.imageInfo.rotationDegrees
    val effectiveHeight = if (rotation == 90 || rotation == 270) imageProxy.width else imageProxy.height
    val image = try {
        InputImage.fromMediaImage(mediaImage, rotation)
    } catch (_: Throwable) {
        runCatching { imageProxy.close() }
        return
    }

    val now = System.currentTimeMillis()
    val shouldRunOcr = !skipOcr &&
        textRecognizer != null &&
        (now - lastOcrMs.get() >= 450L) &&
        ocrBusy.compareAndSet(false, true)

    // CRITICAL FIX: NEVER pass the same InputImage/android.media.Image to two ML Kit
    // detectors concurrently — sharing YUV ByteBuffer planes corrupts buffer position()
    // and causes native/JVM crashes when a product enters the camera view!
    if (shouldRunOcr) {
        val activeRecognizer = textRecognizer!!
        lastOcrMs.set(now)
        try {
            activeRecognizer.process(image)
                .addOnSuccessListener(executor) { result ->
                    runCatching {
                        val tokens = ImageOcrHelper.extractTokensFromVisionText(result)
                        val rowText = if (tokens.isNotEmpty()) ImageOcrHelper.reconstructRowsFromTokens(tokens) else result.text
                        if (rowText.isNotBlank() || tokens.isNotEmpty()) {
                            onVisionText(tokens, rowText, effectiveHeight)
                        }
                    }
                }
                .addOnCompleteListener(executor) {
                    ocrBusy.set(false)
                    runCatching { imageProxy.close() }
                }
        } catch (_: Throwable) {
            ocrBusy.set(false)
            runCatching { imageProxy.close() }
        }
    } else if (barcodeScanner != null) {
        try {
            barcodeScanner.process(image)
                .addOnSuccessListener(executor) { codes ->
                    runCatching {
                        val raw = codes.firstOrNull { !it.rawValue.isNullOrBlank() }?.rawValue
                        if (raw != null) onBarcode(raw)
                    }
                }
                .addOnCompleteListener(executor) {
                    runCatching { imageProxy.close() }
                }
        } catch (_: Throwable) {
            runCatching { imageProxy.close() }
        }
    } else {
        runCatching { imageProxy.close() }
    }
}

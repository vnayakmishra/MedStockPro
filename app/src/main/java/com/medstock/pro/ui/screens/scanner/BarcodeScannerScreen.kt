package com.medstock.pro.ui.screens.scanner

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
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
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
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
import com.medstock.pro.data.model.ProductWithBatches
import com.medstock.pro.domain.intelligence.InventoryVisualMatcher
import com.medstock.pro.domain.intelligence.ProductIntelligenceEngine
import com.medstock.pro.domain.intelligence.StockCandidate
import com.medstock.pro.domain.intelligence.StockMatchResult
import com.medstock.pro.domain.util.FormatUtils
import com.medstock.pro.domain.util.Gs1BarcodeParser
import com.medstock.pro.domain.util.ImageOcrHelper
import com.medstock.pro.domain.util.OcrToken
import com.medstock.pro.domain.util.ParsedBarcode
import com.medstock.pro.ui.theme.*
import kotlinx.coroutines.launch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Dual-mode Scanner:
 * - INVENTORY / ADD_PRODUCT: instant high-speed barcode lock.
 * - BILLING (Quick Sale): continuous Barcode + LIVE Product Packaging Recognition +
 *   Upload Product Photo! Even if NO barcode is visible, just show the product or its photo
 *   and MedStock Pro matches it from your store stock and adds it straight to the bill.
 */
@Composable
fun BarcodeScannerScreen(
    mode: String, // "INVENTORY" | "ADD_PRODUCT" | "BILLING"
    inventory: List<ProductWithBatches> = emptyList(),
    cartCount: Int = 0,
    lastScannedFeedback: String? = null,
    onBack: () -> Unit,
    onOpenCart: () -> Unit = {},
    onAddMatchedProduct: (ProductWithBatches) -> Unit = {},
    onBarcodeScanned: (ParsedBarcode) -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    val isContinuousBilling = mode == "BILLING"
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    var torchOn by remember { mutableStateOf(false) }
    var cameraRef by remember { mutableStateOf<Camera?>(null) }
    var showManualDialog by remember { mutableStateOf(false) }

    // Visual product-matching state for BILLING mode (no barcode required!)
    val kbSnapshot by ProductIntelligenceStore.snapshot.collectAsState()
    var stockMatches by remember { mutableStateOf<List<StockMatchResult>>(emptyList()) }
    var detectedHint by remember { mutableStateOf<String?>(null) }
    var isScanningPhoto by remember { mutableStateOf(false) }
    var localToast by remember { mutableStateOf<String?>(null) }

    val handled = remember { AtomicBoolean(false) }
    val lastScanMs = remember { AtomicLong(0L) }
    val lastCodeRef = remember { AtomicReference("") }
    val lastAutoAddProductId = remember { AtomicLong(-1L) }
    val lastAutoAddMs = remember { AtomicLong(0L) }

    LaunchedEffect(Unit) {
        if (isContinuousBilling) {
            ProductIntelligenceStore.ensureLoaded(context)
        }
    }

    // Prepare compact stock index for fast matching
    val stockCandidates = remember(inventory) {
        inventory.map { pwb ->
            StockCandidate(
                id = pwb.product.id,
                name = pwb.product.name,
                genericName = pwb.product.genericName,
                manufacturer = pwb.product.manufacturer,
                barcode = pwb.product.barcode,
                category = pwb.product.category,
                batchNumbers = pwb.activeBatches.map { it.batchNumber },
                inStock = pwb.totalUnits > 0
            )
        }
    }
    val inventoryNames = remember(inventory) { inventory.map { it.product.name } }
    val currentCandidates by rememberUpdatedState(stockCandidates)
    val currentInventory by rememberUpdatedState(inventory)
    val currentInventoryNames by rememberUpdatedState(inventoryNames)
    val currentSnapshot by rememberUpdatedState(kbSnapshot)

    fun safeConfirmHaptic() {
        runCatching {
            val flag = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                HapticFeedbackConstants.CONFIRM
            } else {
                HapticFeedbackConstants.LONG_PRESS
            }
            view.performHapticFeedback(flag)
        }
    }

    fun addProductFromMatch(pwb: ProductWithBatches, autoLabel: String = "Added") {
        safeConfirmHaptic()
        onAddMatchedProduct(pwb)
        localToast = "✓ $autoLabel: ${pwb.product.name}"
        stockMatches = emptyList()
        detectedHint = null
    }

    fun handleVisualMatchesAsync(tokens: List<OcrToken>, rawText: String, fromPhoto: Boolean) {
        val snapshotCopy = currentSnapshot
        val candidatesCopy = currentCandidates
        val inventoryCopy = currentInventory
        val namesCopy = currentInventoryNames
        scope.launch(kotlinx.coroutines.Dispatchers.Default) {
            try {
                val analysis = ProductIntelligenceEngine.analyze(
                    tokens = tokens,
                    rawTextFallback = rawText,
                    learnedCorrections = snapshotCopy.corrections,
                    cachedPatterns = snapshotCopy.cachedProducts,
                    knownInventoryNames = namesCopy
                )
                val matches = InventoryVisualMatcher.match(
                    analysis = analysis,
                    inventory = candidatesCopy,
                    maxResults = 3
                )
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    if (matches.isEmpty()) {
                        if (fromPhoto) {
                            detectedHint = analysis.displayName.ifBlank { analysis.productName ?: "No matching item in stock" }
                            localToast = "No stock match for \"${detectedHint}\""
                            stockMatches = emptyList()
                        } else if (!analysis.productName.isNullOrBlank()) {
                            detectedHint = analysis.displayName.ifBlank { analysis.productName }
                        }
                        return@withContext
                    }

                    val top = matches.first()
                    val now = System.currentTimeMillis()
                    val isUniqueStrongAutoMatch = top.inStock && top.score >= 90 &&
                        (matches.size == 1 || (top.score - matches[1].score >= 15))
                    if (isUniqueStrongAutoMatch && (fromPhoto || lastAutoAddProductId.get() != top.productId || now - lastAutoAddMs.get() > 3500L)) {
                        val pwb = inventoryCopy.firstOrNull { it.product.id == top.productId }
                        if (pwb != null) {
                            lastAutoAddProductId.set(top.productId)
                            lastAutoAddMs.set(now)
                            addProductFromMatch(pwb, autoLabel = "Matched & Added (${top.reason})")
                            return@withContext
                        }
                    }

                    stockMatches = matches
                    detectedHint = analysis.displayName.ifBlank { analysis.productName }
                }
            } catch (_: Throwable) {
                if (fromPhoto) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        localToast = "Could not match this photo — try again"
                    }
                }
            }
        }
    }

    val photoLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null && isContinuousBilling) {
            isScanningPhoto = true
            localToast = null
            scope.launch {
                val res = ImageOcrHelper.recognizeLayoutFromUri(context, uri)
                res.onSuccess { layout ->
                    handleVisualMatchesAsync(layout.tokens, layout.rowText.ifBlank { layout.rawText }, fromPhoto = true)
                }.onFailure { e ->
                    localToast = "Could not read photo: ${e.message}"
                }
                isScanningPhoto = false
            }
        }
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasPermission = granted }

    LaunchedEffect(Unit) {
        if (!hasPermission) permLauncher.launch(Manifest.permission.CAMERA)
    }

    val title = when (mode) {
        "BILLING" -> "Quick Sale (Barcode / Product Photo)"
        "ADD_PRODUCT" -> "Scan Product Barcode"
        else -> "Scan to Add / Find"
    }
    val activeToast = localToast ?: lastScannedFeedback

    val isActive = remember { AtomicBoolean(true) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        if (hasPermission) {
            val executor = remember { Executors.newSingleThreadExecutor() }
            val scanner = remember {
                runCatching {
                    val options = BarcodeScannerOptions.Builder()
                        .setBarcodeFormats(
                            Barcode.FORMAT_EAN_13,
                            Barcode.FORMAT_EAN_8,
                            Barcode.FORMAT_UPC_A,
                            Barcode.FORMAT_UPC_E,
                            Barcode.FORMAT_CODE_128,
                            Barcode.FORMAT_CODE_39,
                            Barcode.FORMAT_DATA_MATRIX,
                            Barcode.FORMAT_QR_CODE
                        )
                        .build()
                    BarcodeScanning.getClient(options)
                }.getOrNull()
            }
            val textRecognizer = remember(isContinuousBilling) {
                if (isContinuousBilling) {
                    runCatching { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }.getOrNull()
                } else null
            }
            val lastOcrMs = remember { AtomicLong(0L) }
            val ocrBusy = remember { AtomicBoolean(false) }
            var cameraProviderRef by remember { mutableStateOf<ProcessCameraProvider?>(null) }

            DisposableEffect(Unit) {
                onDispose {
                    isActive.set(false)
                    val provider = cameraProviderRef
                    cameraProviderRef = null
                    // Defer unbind safely to next frame loop if still on main so Compose navigation doesn't stall
                    if (provider != null) {
                        view.post { runCatching { provider.unbindAll() } }
                    }
                    runCatching {
                        executor.execute {
                            runCatching { scanner?.close() }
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
                    val cameraProviderFuture = runCatching { ProcessCameraProvider.getInstance(ctx) }.getOrNull()
                    cameraProviderFuture?.addListener({
                        if (!isActive.get()) return@addListener
                        val provider = runCatching { cameraProviderFuture.get() }.getOrNull() ?: return@addListener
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
                            )
                            .build()
                        val analysis = ImageAnalysis.Builder()
                            .setResolutionSelector(resolutionSelector)
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .build()

                        analysis.setAnalyzer(executor) { imageProxy ->
                            try {
                                processDualBillingFrame(
                                    imageProxy = imageProxy,
                                    executor = executor,
                                    scanner = scanner,
                                    textRecognizer = textRecognizer,
                                    lastOcrMs = lastOcrMs,
                                    ocrBusy = ocrBusy,
                                    isActive = isActive,
                                    onBarcode = { raw ->
                                        val now = System.currentTimeMillis()
                                        val shouldFire = if (isContinuousBilling) {
                                            val sameCode = lastCodeRef.get() == raw
                                            val elapsed = now - lastScanMs.get()
                                            if (!sameCode || elapsed > 1600L) {
                                                if (elapsed > 850L) {
                                                    lastScanMs.set(now)
                                                    lastCodeRef.set(raw)
                                                    true
                                                } else false
                                            } else false
                                        } else {
                                            handled.compareAndSet(false, true)
                                        }

                                        if (shouldFire) {
                                            view.post {
                                                runCatching {
                                                    if (!isActive.get()) return@post
                                                    safeConfirmHaptic()
                                                    stockMatches = emptyList()
                                                    onBarcodeScanned(Gs1BarcodeParser.parse(raw))
                                                }
                                            }
                                        }
                                    },
                                    onVisionText = { tokens, rowText ->
                                        if (!isContinuousBilling || !isActive.get() || isScanningPhoto) return@processDualBillingFrame
                                        handleVisualMatchesAsync(tokens, rowText, fromPhoto = false)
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
                                analysis
                            )
                        }.onFailure {
                            view.post {
                                localToast = "Could not start camera — use Photo or Code button"
                            }
                        }
                    }, ContextCompat.getMainExecutor(ctx))
                    previewView
                }
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(Icons.Default.CameraAlt, contentDescription = null, tint = Color.White, modifier = Modifier.size(56.dp))
                Spacer(Modifier.height(12.dp))
                Text(
                    if (isContinuousBilling) "Allow camera to scan barcodes or products directly into your bill — or upload a product photo."
                    else "Camera permission is needed to scan product barcodes.",
                    color = Color.White
                )
                Spacer(Modifier.height(16.dp))
                Button(onClick = { permLauncher.launch(Manifest.permission.CAMERA) }) {
                    Text("Allow Camera")
                }
                if (isContinuousBilling) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { photoLauncher.launch("image/*") }) {
                        Icon(Icons.Default.PhotoLibrary, contentDescription = null, tint = Color.White)
                        Spacer(Modifier.width(6.dp))
                        Text("Upload Product Photo", color = Color.White)
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { showManualDialog = true }) {
                    Text("Enter Barcode Manually", color = Color.White)
                }
            }
        }

        // Top Bar overlay
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.6f))
                .statusBarsPadding()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            IconButton(onClick = {
                isActive.set(false)
                onBack()
            }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
            }
            Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.weight(1f), maxLines = 1)
            IconButton(onClick = {
                torchOn = !torchOn
                cameraRef?.cameraControl?.enableTorch(torchOn)
            }) {
                Icon(
                    if (torchOn) Icons.Default.FlashOn else Icons.Default.FlashOff,
                    contentDescription = "Flash",
                    tint = if (torchOn) Color.Yellow else Color.White
                )
            }
        }

        // Live Added Toast Pill in continuous billing mode
        if (isContinuousBilling && !activeToast.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 68.dp)
                    .clip(RoundedCornerShape(50))
                    .background(if (activeToast.startsWith("No ") || activeToast.startsWith("Could ")) WarnAmber.copy(alpha = 0.94f) else ProfitGreen.copy(alpha = 0.94f))
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Text(activeToast, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1)
            }
        }

        // Center Viewfinder Frame
        if (hasPermission) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .offset(y = if (stockMatches.isNotEmpty()) (-85).dp else 0.dp)
                    .size(width = 285.dp, height = 185.dp)
                    .border(BorderStroke(3.dp, MintAccent), RoundedCornerShape(20.dp))
            )
        }

        // Bottom Controls + Matched Stock Results Sheet (BILLING mode)
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.8f))
                .navigationBarsPadding()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Instant Stock Match Card (when product shown without barcode or photo uploaded!)
            if (isContinuousBilling && isScanningPhoto) {
                Row(
                    modifier = Modifier.padding(bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = MintAccent)
                    Spacer(Modifier.width(8.dp))
                    Text("Matching product photo with your stock...", color = MintAccent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            } else if (isContinuousBilling && stockMatches.isNotEmpty()) {
                Surface(
                    color = CardBg,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "Matched from Stock (${stockMatches.size})",
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                color = TealDark
                            )
                            TextButton(
                                onClick = { stockMatches = emptyList(); detectedHint = null },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                            ) {
                                Text("Dismiss", fontSize = 11.sp, color = InkMuted)
                            }
                        }
                        stockMatches.forEach { m ->
                            val pwb = inventory.firstOrNull { it.product.id == m.productId } ?: return@forEach
                            val fefo = pwb.fefoBatch
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (m.inStock) MintSurface else DangerRedBg)
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(pwb.product.name, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = InkDark, maxLines = 1)
                                    val sub = buildList {
                                        add(m.reason)
                                        if (fefo != null) {
                                            add("Exp ${fefo.expiryLabel}")
                                            if (fefo.mrpPerPack > 0) add("MRP ₹${"%.2f".format(fefo.mrpPerPack)}")
                                        }
                                        add(
                                            if (m.inStock) FormatUtils.formatPackQty(pwb.totalUnits, pwb.product.unitsPerPack, pwb.product.packUnit)
                                            else "Out of Stock"
                                        )
                                    }.joinToString(" • ")
                                    Text(sub, fontSize = 10.sp, color = if (m.inStock) InkMuted else DangerRed, maxLines = 1)
                                }
                                Spacer(Modifier.width(8.dp))
                                Button(
                                    onClick = { addProductFromMatch(pwb, autoLabel = "Added") },
                                    enabled = m.inStock,
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = ProfitGreen),
                                    modifier = Modifier.height(34.dp)
                                ) {
                                    Text("+ Add", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }

            Text(
                if (isContinuousBilling) {
                    if (!detectedHint.isNullOrBlank()) "Seen: $detectedHint • Tap + Add or show barcode/front side"
                    else "Show barcode OR product front/back directly — or upload photo!"
                } else "Align EAN-13, Code-128, or GS1 DataMatrix barcode inside the frame",
                color = Color.White.copy(alpha = 0.92f),
                fontSize = 11.sp,
                maxLines = 2
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isContinuousBilling) {
                    OutlinedButton(
                        onClick = { photoLauncher.launch("image/*") },
                        border = BorderStroke(1.dp, MintAccent.copy(alpha = 0.8f)),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.PhotoLibrary, contentDescription = null, tint = MintAccent, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Photo", color = MintAccent, fontSize = 12.sp, maxLines = 1)
                    }
                }
                OutlinedButton(
                    onClick = { showManualDialog = true },
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.6f)),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Keyboard, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Code", color = Color.White, fontSize = 12.sp, maxLines = 1)
                }
                if (isContinuousBilling) {
                    Button(
                        onClick = {
                            if (isActive.compareAndSet(true, false)) {
                                onOpenCart()
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = ProfitGreen),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1.3f)
                    ) {
                        Icon(Icons.Default.ShoppingCartCheckout, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("View Bill ($cartCount)", fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1)
                    }
                }
            }
        }
    }

    if (showManualDialog) {
        var code by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showManualDialog = false },
            title = { Text("Enter Barcode / GS1 String") },
            text = {
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it },
                    label = { Text("e.g., 8906010810014") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    enabled = code.isNotBlank(),
                    onClick = {
                        showManualDialog = false
                        onBarcodeScanned(Gs1BarcodeParser.parse(code.trim()))
                    }
                ) { Text("Use Barcode") }
            },
            dismissButton = {
                TextButton(onClick = { showManualDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@OptIn(ExperimentalGetImage::class)
private fun processDualBillingFrame(
    imageProxy: androidx.camera.core.ImageProxy,
    executor: java.util.concurrent.Executor,
    scanner: com.google.mlkit.vision.barcode.BarcodeScanner?,
    textRecognizer: com.google.mlkit.vision.text.TextRecognizer?,
    lastOcrMs: AtomicLong,
    ocrBusy: AtomicBoolean,
    isActive: AtomicBoolean,
    onBarcode: (String) -> Unit,
    onVisionText: (List<OcrToken>, String) -> Unit
) {
    if (!isActive.get() || (scanner == null && textRecognizer == null)) {
        runCatching { imageProxy.close() }
        return
    }
    val mediaImage = imageProxy.image
    if (mediaImage == null) {
        runCatching { imageProxy.close() }
        return
    }
    val image = try {
        InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)
    } catch (_: Throwable) {
        runCatching { imageProxy.close() }
        return
    }

    val now = System.currentTimeMillis()
    val shouldRunOcr = textRecognizer != null &&
        (now - lastOcrMs.get() >= 550L) &&
        ocrBusy.compareAndSet(false, true)

    // CRITICAL FIX: NEVER pass the same InputImage/android.media.Image to two ML Kit
    // detectors concurrently — sharing YUV ByteBuffer planes corrupts buffer position()
    // and causes native/JVM crashes when a product enters the frame!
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
                            onVisionText(tokens, rowText)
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
    } else if (scanner != null) {
        try {
            scanner.process(image)
                .addOnSuccessListener(executor) { barcodes ->
                    runCatching {
                        val raw = barcodes.firstOrNull { !it.rawValue.isNullOrBlank() }?.rawValue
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

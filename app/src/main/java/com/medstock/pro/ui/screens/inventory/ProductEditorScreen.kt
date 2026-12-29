package com.medstock.pro.ui.screens.inventory

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.medstock.pro.data.intelligence.ProductIntelligenceStore
import com.medstock.pro.data.local.entity.BatchEntity
import com.medstock.pro.data.local.entity.ProductEntity
import com.medstock.pro.data.local.entity.SyncMeta
import com.medstock.pro.data.model.ProductWithBatches
import com.medstock.pro.domain.intelligence.IssueSeverity
import com.medstock.pro.domain.intelligence.NameCandidate
import com.medstock.pro.domain.intelligence.ProductAnalysis
import com.medstock.pro.domain.intelligence.ProductField
import com.medstock.pro.domain.intelligence.ProductIntelligenceEngine
import com.medstock.pro.domain.intelligence.ValidationIssue
import com.medstock.pro.domain.util.FieldConfidence
import com.medstock.pro.domain.util.FormatUtils
import com.medstock.pro.domain.util.ImageOcrHelper
import com.medstock.pro.domain.util.OnlineProductVerifier
import com.medstock.pro.domain.util.ParsedProductLabel
import com.medstock.pro.domain.util.ProductLabelOcrParser
import com.medstock.pro.ui.components.ExpiryBadge
import com.medstock.pro.ui.components.MedCard
import com.medstock.pro.ui.theme.*
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ProductEditorScreen(
    existing: ProductWithBatches?,
    initialBarcode: String,
    initialBatch: String,
    initialExpiry: String,
    defaultGst: Double,
    onBack: () -> Unit,
    onScanBarcode: () -> Unit,
    onSave: (
        product: ProductEntity,
        batchNumber: String?,
        expiryLabel: String?,
        qtyPacks: Int,
        looseUnits: Int,
        ptrPerPack: Double,
        mrpPerPack: Double,
        saleRatePerPack: Double
    ) -> Unit,
    onDelete: (Long, String) -> Unit,
    onAdjustBatch: (Long, Int) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val p = existing?.product
    var name by remember(p?.id) { mutableStateOf(p?.name ?: "") }
    var genericName by remember(p?.id) { mutableStateOf(p?.genericName ?: "") }
    var manufacturer by remember(p?.id) { mutableStateOf(p?.manufacturer ?: "") }
    var category by remember(p?.id) { mutableStateOf(p?.category ?: "Tablet") }
    var barcode by remember(p?.id, initialBarcode) {
        mutableStateOf(if (initialBarcode.isNotBlank()) initialBarcode else p?.barcode.orEmpty())
    }
    var hsnCode by remember(p?.id) { mutableStateOf(p?.hsnCode ?: "3004") }
    var gstPercent by remember(p?.id) { mutableStateOf(p?.gstPercent ?: defaultGst) }
    var packUnit by remember(p?.id) { mutableStateOf(p?.packUnit ?: "Strip") }
    var unitsPerPackText by remember(p?.id) { mutableStateOf((p?.unitsPerPack ?: 10).toString()) }
    var rack by remember(p?.id) { mutableStateOf(p?.rackLocation ?: "") }
    var reorderText by remember(p?.id) { mutableStateOf((p?.reorderLevel ?: 5).toString()) }
    var scheduleType by remember(p?.id) { mutableStateOf(p?.scheduleType ?: "OTC") }

    // New / Opening Batch stock (do NOT invent a fake default expiry!)
    var batchNumber by remember(initialBatch) { mutableStateOf(initialBatch) }
    var mfgLabel by remember { mutableStateOf("") }
    var validityText by remember { mutableStateOf("") }
    var expiryLabel by remember(initialExpiry) { mutableStateOf(initialExpiry) }
    var expiryIsCalculated by remember { mutableStateOf(false) }
    var expiryCalcNote by remember { mutableStateOf<String?>(null) }

    var qtyPacksText by remember { mutableStateOf(if (existing == null) "10" else "0") }
    var looseUnitsText by remember { mutableStateOf("0") }
    var ptrText by remember { mutableStateOf("") }
    var mrpText by remember { mutableStateOf("") }
    var saleRateText by remember { mutableStateOf("") }

    val kbSnapshot by ProductIntelligenceStore.snapshot.collectAsState()
    LaunchedEffect(Unit) { ProductIntelligenceStore.ensureLoaded(context) }

    // Smart Pack Photo OCR + Confidence + Multi-Side Merge + Optional Online Verification
    var isScanningLabel by remember { mutableStateOf(false) }
    var isVerifyingOnline by remember { mutableStateOf(false) }
    var scanCount by remember { mutableIntStateOf(0) }
    var lastParsed by remember { mutableStateOf<ParsedProductLabel?>(null) }
    var lastAnalysis by remember { mutableStateOf<ProductAnalysis?>(null) }
    var nameCandidates by remember { mutableStateOf<List<NameCandidate>>(emptyList()) }
    var validationIssues by remember { mutableStateOf<List<ValidationIssue>>(emptyList()) }
    var originalOcrValues by remember { mutableStateOf<Map<ProductField, String>>(emptyMap()) }
    var labelOcrMessage by remember { mutableStateOf<String?>(null) }
    var labelRawText by remember { mutableStateOf<String?>(null) }
    var showRawTextDialog by remember { mutableStateOf(false) }
    var pendingPhotoFile by remember { mutableStateOf<File?>(null) }

    // Per-field confidence badges (null = user/existing value, no OCR badge shown)
    var nameConf by remember { mutableStateOf<FieldConfidence?>(null) }
    var genericConf by remember { mutableStateOf<FieldConfidence?>(null) }
    var mfrConf by remember { mutableStateOf<FieldConfidence?>(null) }
    var mrpConf by remember { mutableStateOf<FieldConfidence?>(null) }
    var batchConf by remember { mutableStateOf<FieldConfidence?>(null) }
    var mfgConf by remember { mutableStateOf<FieldConfidence?>(null) }
    var expConf by remember { mutableStateOf<FieldConfidence?>(null) }

    // Extra recognized attributes displayed as smart chips
    var detectedBrand by remember { mutableStateOf<String?>(null) }
    var detectedStrength by remember { mutableStateOf<String?>(null) }
    var detectedForm by remember { mutableStateOf<String?>(null) }
    var detectedNetQty by remember { mutableStateOf<String?>(null) }
    var onlineSource by remember { mutableStateOf<String?>(null) }

    var showDeleteConfirm by remember { mutableStateOf(false) }

    fun applyParsedFields(parsed: ParsedProductLabel, fromOnlineUpdate: Boolean = false) {
        // Packaging always wins; online updates only fill missing or LOW-confidence catalog fields.
        if (!parsed.suggestedName.isNullOrBlank() && parsed.nameConfidence != FieldConfidence.LOW) {
            if (!fromOnlineUpdate || name.isBlank()) {
                name = parsed.suggestedName
                nameConf = parsed.nameConfidence
            }
        } else if (!fromOnlineUpdate && name.isBlank()) {
            nameConf = FieldConfidence.LOW
        }

        if (!parsed.genericName.isNullOrBlank() && parsed.genericConfidence != FieldConfidence.LOW) {
            if (!fromOnlineUpdate || genericName.isBlank()) {
                genericName = parsed.genericName
                genericConf = parsed.genericConfidence
            }
        }

        if (!parsed.manufacturer.isNullOrBlank() && parsed.manufacturerConfidence != FieldConfidence.LOW) {
            if (!fromOnlineUpdate || manufacturer.isBlank()) {
                manufacturer = parsed.manufacturer
                mfrConf = parsed.manufacturerConfidence
            }
        }

        // Physical batch/date/price fields are NEVER overwritten by online lookup
        if (!fromOnlineUpdate) {
            if (parsed.mrp != null && parsed.mrpConfidence != FieldConfidence.LOW) {
                val formatted = "%.2f".format(parsed.mrp)
                mrpText = formatted
                if (saleRateText.isBlank()) saleRateText = formatted
                mrpConf = parsed.mrpConfidence
            } else if (mrpText.isBlank()) {
                mrpConf = FieldConfidence.LOW
            }

            if (!parsed.batchNumber.isNullOrBlank() && parsed.batchConfidence != FieldConfidence.LOW) {
                batchNumber = parsed.batchNumber
                batchConf = parsed.batchConfidence
            } else if (batchNumber.isBlank()) {
                batchConf = FieldConfidence.LOW
            }

            if (!parsed.mfgLabel.isNullOrBlank() && parsed.mfgConfidence != FieldConfidence.LOW) {
                mfgLabel = parsed.mfgLabel
                mfgConf = parsed.mfgConfidence
            } else if (mfgLabel.isBlank()) {
                mfgConf = FieldConfidence.LOW
            }

            if (parsed.validityMonths != null && validityText.isBlank()) {
                validityText = "${parsed.validityMonths} months"
            }

            if (!parsed.expiryLabel.isNullOrBlank() && parsed.expiryConfidence != FieldConfidence.LOW) {
                expiryLabel = parsed.expiryLabel
                expConf = parsed.expiryConfidence
                expiryIsCalculated = parsed.expiryIsCalculated
                expiryCalcNote = if (parsed.expiryIsCalculated) {
                    parsed.validityDescription ?: parsed.expirySource
                } else null
            } else if (expiryLabel.isBlank()) {
                expConf = FieldConfidence.LOW
                expiryIsCalculated = false
                expiryCalcNote = parsed.validityDescription
            }
        }

        if (existing == null && parsed.suggestedCategory != null) {
            if (!fromOnlineUpdate || category == "Tablet") {
                category = parsed.suggestedCategory
                parsed.suggestedHsn?.let { hsnCode = it }
                parsed.suggestedGst?.let { gstPercent = it }
                parsed.suggestedPackUnit?.let { packUnit = it }
                parsed.suggestedUnitsPerPack?.let { unitsPerPackText = it.toString() }
                scheduleType = "OTC"
            }
        }

        detectedBrand = parsed.brandName ?: detectedBrand
        detectedStrength = parsed.strength ?: detectedStrength
        detectedForm = parsed.dosageForm ?: detectedForm
        detectedNetQty = parsed.netQty ?: detectedNetQty
        onlineSource = parsed.onlineVerifiedSource ?: onlineSource
        labelOcrMessage = parsed.summary()
    }

    fun recalculateExpiryFromMfgAndValidity(mfgInput: String, valInput: String) {
        val months = ProductLabelOcrParser.parseValidityInputMonths(valInput)
        if (mfgInput.isBlank() || months == null) {
            if (expiryIsCalculated) {
                expiryLabel = ""
                expiryIsCalculated = false
                expiryCalcNote = if (months != null) "$months months from MFG (enter MFG to calculate)" else null
            }
            return
        }
        val computed = ProductLabelOcrParser.addMonthsToExpiry(mfgInput, months)
        if (computed != null) {
            expiryLabel = computed
            expiryIsCalculated = true
            expConf = if (FormatUtils.parseExpiryToMillis(mfgInput) != null) FieldConfidence.HIGH else FieldConfidence.MEDIUM
            expiryCalcNote = "Calculated from MFG ($mfgInput) + $months months → $computed"
        }
    }

    fun resetScanSession() {
        lastParsed = null
        lastAnalysis = null
        nameCandidates = emptyList()
        validationIssues = emptyList()
        originalOcrValues = emptyMap()
        scanCount = 0
        labelOcrMessage = null
        labelRawText = null
        detectedBrand = null
        detectedStrength = null
        detectedForm = null
        detectedNetQty = null
        onlineSource = null
        nameConf = null
        genericConf = null
        mfrConf = null
        mrpConf = null
        batchConf = null
        mfgConf = null
        expConf = null
    }

    fun processLabelPhoto(uri: Uri, tempFile: File? = null) {
        isScanningLabel = true
        labelOcrMessage = null
        scope.launch {
            val result = ImageOcrHelper.recognizeLayoutFromUri(context, uri, tempFile)
            result.onSuccess { layout ->
                val intel = ProductIntelligenceEngine.analyze(
                    tokens = layout.tokens,
                    rawTextFallback = layout.rowText.ifBlank { layout.rawText },
                    barcode = barcode.ifBlank { null },
                    learnedCorrections = kbSnapshot.corrections,
                    cachedPatterns = kbSnapshot.cachedProducts
                )
                val mergedIntel = lastAnalysis?.mergeWith(intel) ?: intel
                lastAnalysis = mergedIntel
                nameCandidates = mergedIntel.nameCandidates
                validationIssues = mergedIntel.validationIssues

                val merged = mergedIntel.toParsedLabel()
                lastParsed = merged
                scanCount += 1
                labelRawText = merged.rawText.ifBlank { layout.rawText }
                if (!mergedIntel.productName.isNullOrBlank() && ProductField.PRODUCT_NAME !in originalOcrValues) {
                    originalOcrValues = originalOcrValues + (ProductField.PRODUCT_NAME to mergedIntel.productName)
                }
                if (!mergedIntel.genericName.isNullOrBlank() && ProductField.COMPOSITION !in originalOcrValues) {
                    originalOcrValues = originalOcrValues + (ProductField.COMPOSITION to mergedIntel.genericName)
                }
                if (!mergedIntel.manufacturer.isNullOrBlank() && ProductField.MANUFACTURER !in originalOcrValues) {
                    originalOcrValues = originalOcrValues + (ProductField.MANUFACTURER to mergedIntel.manufacturer)
                }
                applyParsedFields(merged, fromOnlineUpdate = false)
                labelOcrMessage = mergedIntel.summary()

                // Background online verification ONLY when packaging info is incomplete/unclear
                if (mergedIntel.shouldVerifyOnline() || (barcode.isNotBlank() && (merged.suggestedName.isNullOrBlank() || merged.genericName.isNullOrBlank()))) {
                    isVerifyingOnline = true
                    val online = OnlineProductVerifier.verifyIfNeeded(merged, barcode.ifBlank { null })
                    if (online != null) {
                        ProductIntelligenceStore.cacheOnlineResult(
                            context = context,
                            barcode = barcode.ifBlank { null },
                            queryKey = mergedIntel.productName,
                            online = online
                        )
                        val enriched = OnlineProductVerifier.mergePackagingFirst(merged, online)
                        lastParsed = enriched
                        applyParsedFields(enriched, fromOnlineUpdate = true)
                    }
                    isVerifyingOnline = false
                }
            }.onFailure { e ->
                labelOcrMessage = "Could not read photo: ${e.message}"
            }
            isScanningLabel = false
        }
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) processLabelPhoto(uri)
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        val file = pendingPhotoFile
        if (success && file != null) {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            processLabelPhoto(uri, tempFile = file)
        } else {
            file?.delete()
        }
        pendingPhotoFile = null
    }

    fun launchCameraForLabel() {
        runCatching {
            val dir = File(context.cacheDir, "scans").apply { mkdirs() }
            val file = File(dir, "label_${System.currentTimeMillis()}.jpg")
            pendingPhotoFile = file
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            cameraLauncher.launch(uri)
        }.onFailure {
            labelOcrMessage = "Camera unavailable: ${it.message}. Use Upload Photo instead."
        }
    }

    val ptrVal = ptrText.toDoubleOrNull() ?: 0.0
    val mrpVal = mrpText.toDoubleOrNull() ?: 0.0
    val effCost = ptrVal * (1.0 + gstPercent / 100.0)
    val marginPct = if (mrpVal > 0 && ptrVal > 0) ((mrpVal - effCost) / mrpVal) * 100.0 else 0.0

    val allCategories = listOf(
        "Tablet", "Capsule", "Syrup", "Suspension", "Injection", "Gel", "Ointment",
        "Cream", "Lotion", "Drops", "Inhaler", "Sachet", "Powder",
        "Cosmetics", "Skincare", "Haircare", "Personal Care", "Baby Care",
        "Perfume / Deo", "Ayurvedic", "Device", "OTC"
    )

    Scaffold(
        containerColor = AppBg,
        topBar = {
            TopAppBar(
                title = { Text(if (existing == null) "Add Medicine / Cosmetic" else "Edit Item") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (existing != null) {
                        IconButton(onClick = { showDeleteConfirm = true }) {
                            Icon(Icons.Default.DeleteOutline, contentDescription = "Delete", tint = DangerRed)
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = CardBg)
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Smart Auto-Fill from Pack Photo Card (Front + Back merging, spatial OCR, optional online verify)
            MedCard(containerColor = MintSurface, borderColor = TealPrimary.copy(alpha = 0.25f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = TealPrimary, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Smart Packaging Scan (Layout OCR + Online Check)", fontWeight = FontWeight.Bold, color = TealDark, fontSize = 13.sp)
                        Text(
                            if (scanCount > 0) "Side $scanCount scanned • Snap or upload the back/other side to merge missing details"
                            else "Reads Name, Salt, Company, MRP, Batch, MFG, EXP & Best Before (auto-calculates EXP!)",
                            fontSize = 11.sp,
                            color = InkMuted
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { launchCameraForLabel() },
                        enabled = !isScanningLabel,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Icon(Icons.Default.CameraAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (scanCount > 0) "Scan 2nd Side" else "Take Photo", fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = { galleryLauncher.launch("image/*") },
                        enabled = !isScanningLabel,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (scanCount > 0) "Upload 2nd Side" else "Upload Photo", fontSize = 12.sp)
                    }
                }
                if (isScanningLabel) {
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = TealPrimary)
                        Spacer(Modifier.width(8.dp))
                        Text("Analysing packaging layout, dates & composition...", fontSize = 12.sp, color = TealDark)
                    }
                } else if (isVerifyingOnline) {
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = InfoBlue)
                        Spacer(Modifier.width(8.dp))
                        Text("Verifying missing details online (free public DB)...", fontSize = 11.sp, color = InfoBlue)
                    }
                } else if (labelOcrMessage != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        labelOcrMessage!!,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = TealDark
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!labelRawText.isNullOrBlank()) {
                            TextButton(
                                onClick = { showRawTextDialog = true },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                            ) {
                                Text("Raw Text", fontSize = 11.sp)
                            }
                        }
                        if (scanCount > 0) {
                            TextButton(
                                onClick = { resetScanSession() },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                            ) {
                                Text("Start New Scan", fontSize = 11.sp, color = InkMuted)
                            }
                        }
                    }
                }

                // Recognized Metadata Chips (Brand / Strength / Form / Net Qty / Online Verified)
                val chips = buildList {
                    detectedBrand?.let { add("Brand: $it") }
                    detectedStrength?.let { add("Strength: $it") }
                    detectedForm?.let { add("Form: $it") }
                    detectedNetQty?.let { add("Net: $it") }
                    onlineSource?.let { add("Verified: $it") }
                }
                if (chips.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        chips.forEach { tag ->
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(CardBg)
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            ) {
                                Text(tag, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = TealDark)
                            }
                        }
                    }
                }
            }

            if (validationIssues.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    validationIssues.forEach { issue ->
                        val isErr = issue.severity == IssueSeverity.ERROR
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (isErr) DangerRedBg else WarnAmberBg)
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                if (isErr) Icons.Default.ErrorOutline else Icons.Default.WarningAmber,
                                contentDescription = null,
                                tint = if (isErr) DangerRed else WarnAmber,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(issue.message, fontSize = 11.sp, color = if (isErr) DangerRed else InkDark, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }

            MedCard {
                Text("Product Details (Medicine / Cosmetic)", fontWeight = FontWeight.Bold, color = InkDark)
                Spacer(Modifier.height(10.dp))

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; if (nameConf != null) nameConf = null },
                    label = { Text("Product Name *") },
                    trailingIcon = { ConfidenceTrailingBadge(nameConf) },
                    supportingText = confidenceHint(nameConf, "Actual product name + form/size (not salt/manufacturer)"),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (nameCandidates.size > 1) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text("Candidates:", fontSize = 10.sp, color = InkMuted, modifier = Modifier.align(Alignment.CenterVertically))
                        nameCandidates.take(4).forEach { cand ->
                            val composed = com.medstock.pro.domain.intelligence.ProductKnowledgeBase.buildDisplayName(
                                baseProductName = cand.name,
                                dosageForm = detectedForm,
                                netContent = lastAnalysis?.netContent,
                                packSize = lastAnalysis?.packSize
                            ).ifBlank { cand.name }
                            FilterChip(
                                selected = name.equals(composed, ignoreCase = true) || name.equals(cand.name, ignoreCase = true),
                                onClick = {
                                    name = composed
                                    nameConf = cand.confidence
                                    if (!cand.brand.isNullOrBlank()) detectedBrand = cand.brand
                                },
                                label = { Text("$composed (${cand.confidence.label})", fontSize = 10.sp) }
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = genericName,
                    onValueChange = { genericName = it; if (genericConf != null) genericConf = null },
                    label = { Text("Salt / Generic Composition") },
                    trailingIcon = { ConfidenceTrailingBadge(genericConf) },
                    supportingText = confidenceHint(genericConf, null),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = manufacturer,
                        onValueChange = { manufacturer = it; if (mfrConf != null) mfrConf = null },
                        label = { Text("Manufacturer / Company") },
                        trailingIcon = { ConfidenceTrailingBadge(mfrConf) },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        singleLine = true,
                        modifier = Modifier.weight(1.1f)
                    )
                    OutlinedTextField(
                        value = rack,
                        onValueChange = { rack = it },
                        label = { Text("Rack / Shelf") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        singleLine = true,
                        modifier = Modifier.weight(0.65f)
                    )
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = barcode,
                    onValueChange = { barcode = it },
                    label = { Text("Barcode (EAN-13 / GS1)") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    singleLine = true,
                    trailingIcon = {
                        IconButton(onClick = onScanBarcode) {
                            Icon(Icons.Default.QrCodeScanner, contentDescription = "Scan", tint = TealPrimary)
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(10.dp))
                Text("Category (Medicines & Cosmetics)", fontSize = 12.sp, color = InkMuted)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    allCategories.forEach { c ->
                        FilterChip(
                            selected = category == c,
                            onClick = {
                                category = c
                                when (c) {
                                    "Syrup", "Suspension", "Lotion", "Drops" -> { packUnit = "Bottle"; unitsPerPackText = "1" }
                                    "Injection" -> { packUnit = "Vial"; unitsPerPackText = "1" }
                                    "Gel", "Ointment", "Cream" -> { packUnit = "Tube"; unitsPerPackText = "1" }
                                    "Inhaler" -> { packUnit = "Piece"; unitsPerPackText = "1" }
                                    "Sachet" -> { packUnit = "Sachet"; unitsPerPackText = "1" }
                                    "Powder", "Device", "OTC", "Ayurvedic" -> { packUnit = "Box"; unitsPerPackText = "1" }
                                    "Cosmetics", "Skincare" -> {
                                        packUnit = "Piece"; unitsPerPackText = "1"
                                        hsnCode = "3304"; gstPercent = 18.0; scheduleType = "OTC"
                                    }
                                    "Haircare" -> {
                                        packUnit = "Bottle"; unitsPerPackText = "1"
                                        hsnCode = "3305"; gstPercent = 18.0; scheduleType = "OTC"
                                    }
                                    "Personal Care" -> {
                                        packUnit = "Piece"; unitsPerPackText = "1"
                                        hsnCode = "3401"; gstPercent = 18.0; scheduleType = "OTC"
                                    }
                                    "Baby Care" -> {
                                        packUnit = "Pack"; unitsPerPackText = "1"
                                        hsnCode = "3304"; gstPercent = 18.0; scheduleType = "OTC"
                                    }
                                    "Perfume / Deo" -> {
                                        packUnit = "Bottle"; unitsPerPackText = "1"
                                        hsnCode = "3303"; gstPercent = 18.0; scheduleType = "OTC"
                                    }
                                    else -> { packUnit = "Strip" }
                                }
                            },
                            label = { Text(c, fontSize = 12.sp) }
                        )
                    }
                }

                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = packUnit,
                        onValueChange = { packUnit = it },
                        label = { Text("Pack Unit") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = unitsPerPackText,
                        onValueChange = { unitsPerPackText = it.filter(Char::isDigit) },
                        label = { Text("Units/Pack") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                        singleLine = true,
                        modifier = Modifier.weight(0.8f)
                    )
                    OutlinedTextField(
                        value = reorderText,
                        onValueChange = { reorderText = it.filter(Char::isDigit) },
                        label = { Text("Alert Lv") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                        singleLine = true,
                        modifier = Modifier.weight(0.75f)
                    )
                }

                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = hsnCode,
                        onValueChange = { hsnCode = it },
                        label = { Text("HSN Code") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Row(
                        modifier = Modifier.weight(1.3f),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        listOf("OTC", "H", "H1", "X").forEach { s ->
                            FilterChip(
                                selected = scheduleType == s,
                                onClick = { scheduleType = s },
                                label = { Text(s, fontSize = 11.sp) }
                            )
                        }
                    }
                }

                Spacer(Modifier.height(6.dp))
                Text("GST Rate %", fontSize = 12.sp, color = InkMuted)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0.0, 5.0, 12.0, 18.0, 28.0).forEach { g ->
                        FilterChip(
                            selected = gstPercent == g,
                            onClick = { gstPercent = g },
                            label = { Text("${g.toInt()}%", fontSize = 12.sp) }
                        )
                    }
                }
            }

            // Existing Batches (if editing)
            if (existing != null && existing.batches.isNotEmpty()) {
                MedCard {
                    Text("Existing Batches (${existing.batches.size})", fontWeight = FontWeight.Bold, color = InkDark)
                    Spacer(Modifier.height(8.dp))
                    existing.batches.forEach { batch: BatchEntity ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("B: ${batch.batchNumber}", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                    Spacer(Modifier.width(8.dp))
                                    ExpiryBadge(FormatUtils.expiryBucket(batch.expiryDateMillis), "Exp ${batch.expiryLabel}")
                                }
                                Text(
                                    "PTR ₹${"%.2f".format(batch.purchaseRatePerPack)} • MRP ₹${"%.2f".format(batch.mrpPerPack)}",
                                    fontSize = 11.sp,
                                    color = InkMuted
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(onClick = { onAdjustBatch(batch.id, -(p?.unitsPerPack ?: 1)) }) {
                                    Icon(Icons.Default.RemoveCircleOutline, contentDescription = "Decrease", tint = DangerRed)
                                }
                                Text(
                                    FormatUtils.formatPackQty(batch.quantityUnits, p?.unitsPerPack ?: 1, p?.packUnit ?: "Pack"),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                IconButton(onClick = { onAdjustBatch(batch.id, (p?.unitsPerPack ?: 1)) }) {
                                    Icon(Icons.Default.AddCircleOutline, contentDescription = "Increase", tint = ProfitGreen)
                                }
                            }
                        }
                        HorizontalDivider(color = BorderLight)
                    }
                }
            }

            // Add Stock Batch Section with MFG + Validity → Auto-Calculated EXP
            MedCard {
                Text(
                    if (existing == null) "Opening Stock Batch" else "Add / Top-Up Batch Stock",
                    fontWeight = FontWeight.Bold,
                    color = InkDark
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = batchNumber,
                    onValueChange = { batchNumber = it.uppercase(); if (batchConf != null) batchConf = null },
                    label = { Text("Batch No.") },
                    trailingIcon = { ConfidenceTrailingBadge(batchConf) },
                    supportingText = confidenceHint(batchConf, null),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val mfgInvalid = mfgLabel.isNotBlank() && FormatUtils.parseExpiryToMillis(mfgLabel) == null
                    OutlinedTextField(
                        value = mfgLabel,
                        onValueChange = { raw ->
                            mfgLabel = raw
                            if (mfgConf != null) mfgConf = null
                            if (expiryIsCalculated || expiryLabel.isBlank()) {
                                recalculateExpiryFromMfgAndValidity(raw, validityText)
                            }
                        },
                        label = { Text("MFG (MM/YY)") },
                        placeholder = { Text("08/25") },
                        trailingIcon = { ConfidenceTrailingBadge(mfgConf) },
                        isError = mfgInvalid,
                        supportingText = if (mfgInvalid) { { Text("Use MM/YY") } } else confidenceHint(mfgConf, null),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = validityText,
                        onValueChange = { raw ->
                            validityText = raw
                            if (expiryIsCalculated || expiryLabel.isBlank()) {
                                recalculateExpiryFromMfgAndValidity(mfgLabel, raw)
                            }
                        },
                        label = { Text("Validity (opt.)") },
                        placeholder = { Text("24 mo / 2 yr") },
                        supportingText = { Text("Auto-calculates EXP") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(8.dp))
                val expiryInvalid = expiryLabel.isNotBlank() && FormatUtils.parseExpiryToMillis(expiryLabel) == null
                OutlinedTextField(
                    value = expiryLabel,
                    onValueChange = {
                        expiryLabel = it
                        expiryIsCalculated = false
                        expiryCalcNote = null
                        if (expConf != null) expConf = null
                    },
                    label = { Text(if (expiryIsCalculated) "Expiry (MM/YY) — Calculated" else "Expiry (MM/YY)") },
                    placeholder = { Text("08/27") },
                    trailingIcon = { ConfidenceTrailingBadge(expConf, isCalculated = expiryIsCalculated) },
                    singleLine = true,
                    isError = expiryInvalid,
                    supportingText = if (expiryInvalid) {
                        { Text("Use MM/YY (e.g. 08/27)") }
                    } else if (!expiryCalcNote.isNullOrBlank()) {
                        { Text(expiryCalcNote!!, color = InfoBlue, fontWeight = FontWeight.Medium) }
                    } else {
                        confidenceHint(expConf, "Leave blank if unclear — never guess expiry")
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth()
                )
                if (expiryIsCalculated) {
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(InfoBlue.copy(alpha = 0.1f))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Calculate, contentDescription = null, tint = InfoBlue, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(
                            "Calculated EXP from MFG + validity (not directly printed)",
                            fontSize = 11.sp,
                            color = InfoBlue,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = qtyPacksText,
                        onValueChange = { qtyPacksText = it.filter(Char::isDigit) },
                        label = { Text("Qty ($packUnit)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = looseUnitsText,
                        onValueChange = { looseUnitsText = it.filter(Char::isDigit) },
                        label = { Text("Loose Units") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = ptrText,
                        onValueChange = { ptrText = it.filter { ch -> ch.isDigit() || ch == '.' } },
                        label = { Text("PTR / Cost (₹)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = mrpText,
                        onValueChange = { raw ->
                            val filtered = raw.filter { ch -> ch.isDigit() || ch == '.' }
                            mrpText = filtered
                            if (mrpConf != null) mrpConf = null
                            if (saleRateText.isBlank()) saleRateText = filtered
                        },
                        label = { Text("MRP (₹)") },
                        trailingIcon = { ConfidenceTrailingBadge(mrpConf) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = saleRateText,
                        onValueChange = { saleRateText = it.filter { ch -> ch.isDigit() || ch == '.' } },
                        label = { Text("Sale Rate") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                if (ptrVal > 0 && mrpVal > 0) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (ptrVal > mrpVal) "Warning: PTR (₹${"%.2f".format(ptrVal)}) is higher than MRP (₹${"%.2f".format(mrpVal)})"
                        else "Effective Cost (incl. ${gstPercent.toInt()}% GST): ₹${"%.2f".format(effCost)}  •  Est. Margin: ${FormatUtils.formatPercent(marginPct)}",
                        fontSize = 12.sp,
                        color = when {
                            ptrVal > mrpVal -> DangerRed
                            marginPct >= 15 -> ProfitGreen
                            else -> WarnAmber
                        },
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            val pendingPacks = qtyPacksText.toIntOrNull() ?: 0
            val pendingLoose = looseUnitsText.toIntOrNull() ?: 0
            if ((pendingPacks > 0 || pendingLoose > 0) && expiryLabel.isBlank()) {
                Text(
                    "Note: Expiry is blank — product details will save safely without inventing a batch expiry date.",
                    fontSize = 11.sp,
                    color = WarnAmber,
                    fontWeight = FontWeight.Medium
                )
            }
            Spacer(Modifier.height(4.dp))
            Button(
                onClick = {
                    if (name.isBlank()) return@Button
                    val product = ProductEntity(
                        id = p?.id ?: 0L,
                        name = name.trim(),
                        genericName = genericName.trim(),
                        manufacturer = manufacturer.trim(),
                        category = category,
                        barcode = barcode.trim().ifBlank { null },
                        hsnCode = hsnCode.trim().ifBlank { "3004" },
                        gstPercent = gstPercent,
                        packUnit = packUnit.trim().ifBlank { "Strip" },
                        unitsPerPack = unitsPerPackText.toIntOrNull()?.coerceAtLeast(1) ?: 10,
                        rackLocation = rack.trim(),
                        reorderLevel = reorderText.toIntOrNull()?.coerceAtLeast(0) ?: 5,
                        scheduleType = scheduleType,
                        sync = p?.sync ?: SyncMeta()
                    )
                    val qPacks = qtyPacksText.toIntOrNull() ?: 0
                    val loose = looseUnitsText.toIntOrNull() ?: 0
                    val batchArg = if (batchNumber.isNotBlank() || qPacks > 0 || loose > 0) {
                        batchNumber.ifBlank { "B${System.currentTimeMillis() % 10000}" }
                    } else null
                    if (originalOcrValues.isNotEmpty()) {
                        val ctxKey = detectedBrand.orEmpty().ifBlank { genericName.take(24) }
                        scope.launch {
                            listOf(
                                ProductField.PRODUCT_NAME to name.trim(),
                                ProductField.COMPOSITION to genericName.trim(),
                                ProductField.MANUFACTURER to manufacturer.trim()
                            ).forEach { (field, newVal) ->
                                val orig = originalOcrValues[field].orEmpty()
                                if (newVal.isNotBlank() && orig.isNotBlank() && !orig.equals(newVal, ignoreCase = true)) {
                                    ProductIntelligenceStore.recordCorrection(
                                        context = context,
                                        field = field,
                                        originalOcr = orig,
                                        correctedValue = newVal,
                                        barcode = barcode.trim().ifBlank { null },
                                        contextKey = ctxKey
                                    )
                                }
                            }
                        }
                    }
                    onSave(
                        product,
                        batchArg,
                        expiryLabel.ifBlank { null },
                        qPacks,
                        loose,
                        ptrVal,
                        mrpVal,
                        saleRateText.toDoubleOrNull() ?: mrpVal
                    )
                },
                enabled = name.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Default.Check, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(if (existing == null) "Save Item" else "Update Item", fontWeight = FontWeight.Bold)
            }
            // Extra breathing room so bottom fields and Save button stay clear above the soft keyboard
            Spacer(Modifier.height(96.dp))
        }
    }

    if (showRawTextDialog && !labelRawText.isNullOrBlank()) {
        AlertDialog(
            onDismissRequest = { showRawTextDialog = false },
            title = { Text("Extracted Pack Text") },
            text = {
                Text(
                    labelRawText!!,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    modifier = Modifier.verticalScroll(rememberScrollState())
                )
            },
            confirmButton = { TextButton(onClick = { showRawTextDialog = false }) { Text("Close") } }
        )
    }

    if (showDeleteConfirm && existing != null) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete Item?") },
            text = { Text("Remove ${existing.product.name} and hide its batches from inventory?") },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteConfirm = false
                    onDelete(existing.product.id, existing.product.name)
                }) {
                    Text("Delete", color = DangerRed)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun ConfidenceTrailingBadge(
    confidence: FieldConfidence?,
    isCalculated: Boolean = false
) {
    if (confidence == null && !isCalculated) return
    val (label, bgColor, fgColor) = when {
        isCalculated -> Triple("Calc", InfoBlue.copy(alpha = 0.14f), InfoBlue)
        confidence == FieldConfidence.HIGH -> Triple("High", ProfitGreen.copy(alpha = 0.14f), ProfitGreen)
        confidence == FieldConfidence.MEDIUM -> Triple("Verify", WarnAmber.copy(alpha = 0.18f), WarnAmber)
        else -> Triple("Manual", DangerRed.copy(alpha = 0.12f), DangerRed)
    }
    Box(
        modifier = Modifier
            .padding(end = 6.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(bgColor)
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(label, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = fgColor)
    }
}

private fun confidenceHint(
    confidence: FieldConfidence?,
    defaultHint: String?
): (@Composable () -> Unit)? {
    return when (confidence) {
        FieldConfidence.MEDIUM -> { { Text("Medium confidence — please verify", color = WarnAmber) } }
        FieldConfidence.LOW -> { { Text("Low confidence — enter manually", color = DangerRed) } }
        else -> defaultHint?.let { msg -> { Text(msg, color = InkMuted) } }
    }
}

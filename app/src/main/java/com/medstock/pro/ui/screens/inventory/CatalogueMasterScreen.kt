package com.medstock.pro.ui.screens.inventory

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.medstock.pro.data.local.entity.CatalogueImportEntity
import com.medstock.pro.data.local.entity.CatalogueProductEntity
import com.medstock.pro.data.local.entity.PartyEntity
import com.medstock.pro.data.repository.CatalogueRepository
import com.medstock.pro.data.repository.CatalogueStockEntryPayload
import com.medstock.pro.domain.util.*
import com.medstock.pro.ui.CatalogueImportProgress
import com.medstock.pro.ui.components.EmptyState
import com.medstock.pro.ui.components.MedCard
import com.medstock.pro.ui.components.StatusBadge
import com.medstock.pro.ui.theme.*
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CatalogueMasterScreen(
    catalogueRepo: CatalogueRepository,
    totalCount: Int,
    imports: List<CatalogueImportEntity>,
    manufacturers: List<String>,
    categories: List<String>,
    suppliers: List<PartyEntity>,
    progress: CatalogueImportProgress,
    onBack: () -> Unit,
    onLoadFile: suspend (Uri) -> Result<CatalogueRawImport>,
    onBuildPreview: suspend (CatalogueRawImport, CatalogueColumnMapping) -> CataloguePreviewResult,
    onCommitImport: (String, String, CataloguePreviewResult, DuplicatePolicy, onDone: () -> Unit) -> Unit,
    onUpdateItem: (CatalogueProductEntity, onDone: () -> Unit) -> Unit,
    onDeleteSelected: (List<Long>, onDone: () -> Unit) -> Unit,
    onDeleteImport: (Long, String) -> Unit,
    onCommitToStock: (List<CatalogueStockEntryPayload>, onDone: () -> Unit) -> Unit,
    onExportCsv: () -> Unit,
    onError: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(0) }
    var search by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("") }
    var selectedManufacturer by remember { mutableStateOf("") }
    val pageSize = 80
    var pageLimit by remember { mutableIntStateOf(pageSize) }
    var refreshTick by remember { mutableIntStateOf(0) }

    var rows by remember { mutableStateOf<List<CatalogueProductEntity>>(emptyList()) }
    var filteredTotal by remember { mutableIntStateOf(0) }
    var isLoadingList by remember { mutableStateOf(false) }

    // Selection state
    var selectedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }

    // Modals
    var rawImportForPreview by remember { mutableStateOf<CatalogueRawImport?>(null) }
    var columnMapping by remember { mutableStateOf(CatalogueColumnMapping()) }
    var previewResult by remember { mutableStateOf<CataloguePreviewResult?>(null) }
    var editingItem by remember { mutableStateOf<CatalogueProductEntity?>(null) }
    var stockWizardItems by remember { mutableStateOf<List<CatalogueProductEntity>>(emptyList()) }
    var confirmDeleteImport by remember { mutableStateOf<CatalogueImportEntity?>(null) }
    var confirmDeleteSelected by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }

    LaunchedEffect(search, selectedCategory, selectedManufacturer) {
        pageLimit = pageSize
    }

    LaunchedEffect(search, selectedCategory, selectedManufacturer, pageLimit, totalCount, refreshTick) {
        isLoadingList = true
        val res = runCatching {
            catalogueRepo.searchPaged(search, selectedCategory, selectedManufacturer, pageLimit)
        }.getOrNull()
        if (res != null) {
            rows = res.first
            filteredTotal = res.second
        }
        isLoadingList = false
    }

    LaunchedEffect(rawImportForPreview, columnMapping) {
        val raw = rawImportForPreview ?: return@LaunchedEffect
        previewResult = onBuildPreview(raw, columnMapping)
    }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val res = onLoadFile(uri)
                res.onSuccess { raw ->
                    if (raw.rows.isEmpty()) {
                        onError(raw.errors.firstOrNull() ?: "No product rows found in ${raw.fileName}")
                    } else {
                        val detectedMapping = CatalogueFileImporter.autoDetectMapping(raw.headers)
                        columnMapping = detectedMapping
                        rawImportForPreview = raw
                    }
                }.onFailure { e ->
                    onError(e.message ?: "Failed to read file")
                }
            }
        }
    }

    fun openImportPicker() {
        filePicker.launch(
            arrayOf(
                "application/pdf",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "application/vnd.ms-excel",
                "text/csv",
                "text/comma-separated-values",
                "text/tab-separated-values",
                "text/plain",
                "*/*"
            )
        )
    }

    Scaffold(
        containerColor = AppBg,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Preloaded Catalogue", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        Text(
                            "Offline master library • Separate from actual stock",
                            fontSize = 11.sp,
                            color = InkMuted
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    FilledTonalButton(
                        onClick = { openImportPicker() },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Import", fontSize = 12.sp)
                    }
                    Box {
                        IconButton(onClick = { showOverflowMenu = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = "More catalogue options")
                        }
                        DropdownMenu(expanded = showOverflowMenu, onDismissRequest = { showOverflowMenu = false }) {
                            DropdownMenuItem(
                                text = { Text("Select All Filtered ($filteredTotal)") },
                                leadingIcon = { Icon(Icons.Default.SelectAll, contentDescription = null, tint = TealPrimary) },
                                enabled = tab == 0 && filteredTotal > 0,
                                onClick = {
                                    showOverflowMenu = false
                                    scope.launch {
                                        val ids = catalogueRepo.getMatchingIds(search, selectedCategory, selectedManufacturer)
                                        selectedIds = ids.toSet()
                                    }
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Export Catalogue CSV") },
                                leadingIcon = { Icon(Icons.Default.Download, contentDescription = null, tint = InfoBlue) },
                                enabled = totalCount > 0,
                                onClick = {
                                    showOverflowMenu = false
                                    onExportCsv()
                                }
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = CardBg)
            )
        },
        bottomBar = {
            if (selectedIds.isNotEmpty() && tab == 0) {
                Surface(color = CardBg, shadowElevation = 8.dp) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            "${selectedIds.size} selected",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = TealDark,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { selectedIds = emptySet() }) {
                            Text("Clear", fontSize = 12.sp)
                        }
                        OutlinedButton(
                            onClick = { confirmDeleteSelected = true },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = DangerRed)
                        ) {
                            Icon(Icons.Default.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Delete", fontSize = 12.sp)
                        }
                        Button(
                            onClick = {
                                scope.launch {
                                    val chosen = catalogueRepo.getByIds(selectedIds.toList())
                                    if (chosen.isNotEmpty()) {
                                        stockWizardItems = chosen
                                    }
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = ProfitGreen),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Default.AddBox, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Add to Stock", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 14.dp)
        ) {
            TabRow(selectedTabIndex = tab, containerColor = CardBg, contentColor = TealPrimary) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Catalogue ($totalCount)") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Imported Files (${imports.size})") })
            }
            Spacer(Modifier.height(8.dp))

            if (tab == 0) {
                Surface(color = MintSurface, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Info, contentDescription = null, tint = TealDark, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "Importing a PDF/Excel/CSV never changes actual stock or valuation. Tap + Add to Stock to enter batch, expiry & qty.",
                            fontSize = 10.5.sp,
                            color = TealDark,
                            lineHeight = 14.sp
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))

                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = { Text("Search name, brand, salt/composition...") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = InkMuted) },
                    trailingIcon = {
                        if (search.isNotEmpty()) {
                            IconButton(onClick = { search = "" }) {
                                Icon(Icons.Default.Close, contentDescription = "Clear")
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = CardBg,
                        unfocusedContainerColor = CardBg,
                        focusedBorderColor = TealPrimary,
                        unfocusedBorderColor = BorderLight
                    )
                )
                Spacer(Modifier.height(6.dp))

                // Category & Manufacturer filters
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = selectedCategory.isEmpty() && selectedManufacturer.isEmpty(),
                        onClick = { selectedCategory = ""; selectedManufacturer = "" },
                        label = { Text("All ($totalCount)", fontSize = 11.sp) }
                    )
                    categories.take(12).forEach { cat ->
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = { selectedCategory = if (selectedCategory == cat) "" else cat },
                            label = { Text(cat, fontSize = 11.sp) }
                        )
                    }
                    manufacturers.take(12).forEach { mfr ->
                        FilterChip(
                            selected = selectedManufacturer == mfr,
                            onClick = { selectedManufacturer = if (selectedManufacturer == mfr) "" else mfr },
                            label = { Text(mfr, fontSize = 11.sp) },
                            leadingIcon = {
                                Icon(Icons.Default.Business, contentDescription = null, modifier = Modifier.size(13.dp))
                            }
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))

                if (isLoadingList && rows.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = TealPrimary)
                    }
                } else if (rows.isEmpty()) {
                    EmptyState(
                        icon = Icons.AutoMirrored.Filled.MenuBook,
                        title = if (totalCount == 0) "No Preloaded Catalogue Yet" else "No Matching Catalogue Items",
                        subtitle = if (totalCount == 0) {
                            "Import a PDF, Excel (.xlsx/.xls), or CSV list of medicines & cosmetics. They stay completely separate until you add them to stock."
                        } else {
                            "Try clearing your search or category/manufacturer filters."
                        },
                        actionLabel = if (totalCount == 0) "Import PDF / Excel / CSV" else null,
                        onAction = if (totalCount == 0) ({ openImportPicker() }) else null
                    )
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(bottom = if (selectedIds.isNotEmpty()) 84.dp else 20.dp)
                    ) {
                        items(rows, key = { it.id }, contentType = { "catalogue_row" }) { item ->
                            val isSelected = item.id in selectedIds
                            CatalogueItemCard(
                                item = item,
                                selected = isSelected,
                                onToggleSelect = {
                                    selectedIds = if (isSelected) selectedIds - item.id else selectedIds + item.id
                                },
                                onEdit = { editingItem = item },
                                onAddToStock = { stockWizardItems = listOf(item) }
                            )
                        }
                        if (filteredTotal > rows.size) {
                            item(key = "load_more_cat") {
                                OutlinedButton(
                                    onClick = { pageLimit += pageSize },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Load More (showing ${rows.size} of $filteredTotal)")
                                }
                            }
                        }
                    }
                }
            } else {
                // Imported Files History tab
                if (imports.isEmpty()) {
                    EmptyState(
                        icon = Icons.Default.FolderOpen,
                        title = "No Imported Catalogue Files",
                        subtitle = "Upload a medicine/cosmetic list (PDF, Excel, CSV) to keep it searchable offline.",
                        actionLabel = "Import File",
                        onAction = { openImportPicker() }
                    )
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(bottom = 20.dp)
                    ) {
                        items(imports, key = { it.id }) { imp ->
                            MedCard {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            StatusBadge(imp.fileType, InfoBlue, InfoBlueBg)
                                            Spacer(Modifier.width(6.dp))
                                            Text(imp.fileName, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1)
                                        }
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            "Imported ${FormatUtils.formatDateTime(imp.importedAtMillis)}",
                                            fontSize = 11.sp,
                                            color = InkMuted
                                        )
                                        Text(
                                            "Detected ${imp.totalDetected} • Saved ${imp.recognizedCount} • Dup ${imp.duplicateCount} • Skipped ${imp.skippedCount}",
                                            fontSize = 11.sp,
                                            color = InkDark
                                        )
                                    }
                                    IconButton(onClick = { confirmDeleteImport = imp }) {
                                        Icon(Icons.Default.DeleteOutline, contentDescription = "Remove imported catalogue", tint = DangerRed)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // ---- Progress Modal (File Parse / Scanned PDF OCR / Chunked Save) ----
    if (progress.active) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Processing Catalogue", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(progress.stage.ifBlank { "Working..." }, fontSize = 13.sp, color = InkDark)
                    if (progress.total > 0) {
                        LinearProgressIndicator(
                            progress = { (progress.done.toFloat() / progress.total.toFloat()).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                            color = TealPrimary
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = TealPrimary)
                    }
                    Text(
                        "Actual stock and sales remain completely untouched.",
                        fontSize = 11.sp,
                        color = InkMuted
                    )
                }
            },
            confirmButton = {}
        )
    }

    // ---- Import Preview & Column Mapping Dialog ----
    val activeRaw = rawImportForPreview
    val activePreview = previewResult
    if (activeRaw != null) {
        CatalogueImportPreviewDialog(
            raw = activeRaw,
            mapping = columnMapping,
            preview = activePreview,
            onMappingChange = { colIdx, field ->
                columnMapping = columnMapping.withColumn(colIdx, field)
            },
            onCancel = {
                rawImportForPreview = null
                previewResult = null
            },
            onConfirmSave = { policy ->
                val p = activePreview ?: return@CatalogueImportPreviewDialog
                rawImportForPreview = null
                previewResult = null
                onCommitImport(activeRaw.fileName, activeRaw.fileType, p, policy) {
                    refreshTick++
                    tab = 0
                }
            }
        )
    }

    // ---- Edit Catalogue Entry Dialog ----
    editingItem?.let { item ->
        EditCatalogueItemDialog(
            item = item,
            onDismiss = { editingItem = null },
            onSave = { updated ->
                onUpdateItem(updated) {
                    editingItem = null
                    refreshTick++
                }
            }
        )
    }

    // ---- Explicit Add-to-Stock Wizard Dialog (single OR multi-selected items) ----
    if (stockWizardItems.isNotEmpty()) {
        AddToStockWizardDialog(
            items = stockWizardItems,
            suppliers = suppliers,
            onDismiss = { stockWizardItems = emptyList() },
            onCommit = { payloads ->
                onCommitToStock(payloads) {
                    stockWizardItems = emptyList()
                    selectedIds = emptySet()
                }
            }
        )
    }

    // ---- Confirm Delete Selected Catalogue Items ----
    if (confirmDeleteSelected) {
        AlertDialog(
            onDismissRequest = { confirmDeleteSelected = false },
            title = { Text("Delete ${selectedIds.size} Catalogue Item(s)?") },
            text = { Text("These items will be removed from the Preloaded Catalogue only. Your actual inventory, batches, and billing history will NOT be touched.") },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = DangerRed),
                    onClick = {
                        val ids = selectedIds.toList()
                        confirmDeleteSelected = false
                        onDeleteSelected(ids) {
                            selectedIds = emptySet()
                            refreshTick++
                        }
                    }
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteSelected = false }) { Text("Cancel") }
            }
        )
    }

    // ---- Confirm Remove Imported File ----
    confirmDeleteImport?.let { imp ->
        AlertDialog(
            onDismissRequest = { confirmDeleteImport = null },
            title = { Text("Remove ${imp.fileName}?") },
            text = {
                Text("This removes all catalogue entries imported from this file. Any products already added to your actual stock or sales history remain completely safe.")
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = DangerRed),
                    onClick = {
                        confirmDeleteImport = null
                        onDeleteImport(imp.id, imp.fileName)
                        refreshTick++
                    }
                ) { Text("Remove") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteImport = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun CatalogueItemCard(
    item: CatalogueProductEntity,
    selected: Boolean,
    onToggleSelect: () -> Unit,
    onEdit: () -> Unit,
    onAddToStock: () -> Unit
) {
    MedCard(onClick = onToggleSelect) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Checkbox(
                checked = selected,
                onCheckedChange = { onToggleSelect() },
                modifier = Modifier.size(34.dp).padding(end = 4.dp),
                colors = CheckboxDefaults.colors(checkedColor = TealPrimary)
            )
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(item.name, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = InkDark, modifier = Modifier.weight(1f))
                    if (item.isIncomplete) {
                        StatusBadge("Partial", WarnAmber, WarnAmberBg)
                    }
                }
                if (item.genericName.isNotBlank()) {
                    Text(item.genericName, fontSize = 11.sp, color = InkMuted, maxLines = 2)
                }
                Spacer(Modifier.height(3.dp))
                val meta = buildList {
                    if (item.manufacturer.isNotBlank()) add(item.manufacturer)
                    if (item.packSize.isNotBlank()) add(item.packSize)
                    if (item.category.isNotBlank()) add(item.category)
                    if (item.mrp > 0.0) add("MRP ₹${"%.2f".format(item.mrp)}")
                }.joinToString(" • ")
                if (meta.isNotBlank()) {
                    Text(meta, fontSize = 11.sp, color = TealDark)
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = onEdit,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        modifier = Modifier.height(30.dp)
                    ) {
                        Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Edit", fontSize = 11.sp)
                    }
                    Button(
                        onClick = onAddToStock,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                        modifier = Modifier.height(30.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = ProfitGreen),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Icon(Icons.Default.AddBox, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Add to Stock", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun CatalogueImportPreviewDialog(
    raw: CatalogueRawImport,
    mapping: CatalogueColumnMapping,
    preview: CataloguePreviewResult?,
    onMappingChange: (Int, CatalogueField) -> Unit,
    onCancel: () -> Unit,
    onConfirmSave: (DuplicatePolicy) -> Unit
) {
    var policy by remember { mutableStateOf(DuplicatePolicy.SKIP) }
    var expandedCol by remember { mutableStateOf<Int?>(null) }

    AlertDialog(
        onDismissRequest = onCancel,
        title = {
            Column {
                Text("Import Preview (${raw.fileType})", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(raw.fileName, fontSize = 11.sp, color = InkMuted, maxLines = 1)
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (preview != null) {
                    Surface(color = MintSurface, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("Detected: ${preview.totalDetected} • Recognized: ${preview.recognizedCount}", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = TealDark)
                            Text("Duplicates: ${preview.duplicateCount} • Already in Stock: ${preview.alreadyInStockCount} • Incomplete: ${preview.incompleteCount}", fontSize = 11.sp, color = InkDark)
                            if (preview.unrecognizedHeaders.isNotEmpty()) {
                                Text("Extra/Unmapped columns saved in notes: ${preview.unrecognizedHeaders.joinToString(", ")}", fontSize = 10.sp, color = WarnAmber)
                            }
                        }
                    }
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = TealPrimary)
                }

                raw.warnings.forEach { w ->
                    Text("• $w", fontSize = 10.5.sp, color = WarnAmber)
                }

                // Duplicate handling selector
                Text("If Duplicate Exists in Catalogue:", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    DuplicatePolicy.entries.forEach { dp ->
                        FilterChip(
                            selected = policy == dp,
                            onClick = { policy = dp },
                            label = { Text(dp.label, fontSize = 11.sp) }
                        )
                    }
                }

                // Column Mapping editor
                if (raw.headers.isNotEmpty()) {
                    HorizontalDivider(color = BorderLight)
                    Text("Column Mapping (tap to adjust):", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                    raw.headers.forEachIndexed { idx, header ->
                        val assigned = mapping.fieldFor(idx)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { expandedCol = idx }
                                .background(AppBg, RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(header, fontSize = 12.sp, color = InkDark, modifier = Modifier.weight(1f), maxLines = 1)
                            Box {
                                Text(
                                    "${assigned.label} ▾",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (assigned == CatalogueField.IGNORE) InkMuted else TealPrimary
                                )
                                DropdownMenu(
                                    expanded = expandedCol == idx,
                                    onDismissRequest = { expandedCol = null }
                                ) {
                                    CatalogueField.entries.forEach { f ->
                                        DropdownMenuItem(
                                            text = { Text(f.label, fontSize = 12.sp) },
                                            onClick = {
                                                onMappingChange(idx, f)
                                                expandedCol = null
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Preview table (first 15 rows)
                if (preview != null && preview.rows.isNotEmpty()) {
                    HorizontalDivider(color = BorderLight)
                    Text("Preview (first ${preview.rows.size.coerceAtMost(15)} of ${preview.rows.size}):", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                    preview.rows.take(15).forEach { r ->
                        Surface(
                            color = when (r.status) {
                                CatalogueRowStatus.DUPLICATE_CATALOGUE -> WarnAmberBg
                                CatalogueRowStatus.ALREADY_IN_STOCK -> InfoBlueBg
                                CatalogueRowStatus.NEW -> CardBg
                            },
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(8.dp)) {
                                Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                                    Text(r.name, fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(1f))
                                    when (r.status) {
                                        CatalogueRowStatus.DUPLICATE_CATALOGUE -> StatusBadge("Dup", WarnAmber, WarnAmberBg)
                                        CatalogueRowStatus.ALREADY_IN_STOCK -> StatusBadge("In Stock", InfoBlue, InfoBlueBg)
                                        CatalogueRowStatus.NEW -> StatusBadge("New", ProfitGreen, ProfitGreenBg)
                                    }
                                }
                                val details = listOfNotNull(
                                    r.manufacturer.ifBlank { null },
                                    r.genericName.ifBlank { null },
                                    r.packSize.ifBlank { null },
                                    if (r.mrp > 0) "MRP ₹${"%.2f".format(r.mrp)}" else null
                                ).joinToString(" • ")
                                if (details.isNotBlank()) Text(details, fontSize = 10.sp, color = InkMuted, maxLines = 1)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = preview != null && preview.totalDetected > 0,
                onClick = { onConfirmSave(policy) },
                colors = ButtonDefaults.buttonColors(containerColor = TealPrimary)
            ) {
                Text("Save to Catalogue (${preview?.totalDetected ?: 0})")
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text("Cancel") }
        }
    )
}

@Composable
private fun EditCatalogueItemDialog(
    item: CatalogueProductEntity,
    onDismiss: () -> Unit,
    onSave: (CatalogueProductEntity) -> Unit
) {
    var name by remember { mutableStateOf(item.name) }
    var brand by remember { mutableStateOf(item.brandName) }
    var salt by remember { mutableStateOf(item.genericName) }
    var mfr by remember { mutableStateOf(item.manufacturer) }
    var pack by remember { mutableStateOf(item.packSize) }
    var category by remember { mutableStateOf(item.category) }
    var mrpText by remember { mutableStateOf(if (item.mrp > 0) "%.2f".format(item.mrp) else "") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit Catalogue Entry", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(name, { name = it }, label = { Text("Product Name *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(brand, { brand = it }, label = { Text("Brand Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(salt, { salt = it }, label = { Text("Composition / Salt") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(mfr, { mfr = it }, label = { Text("Manufacturer / Company") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(pack, { pack = it }, label = { Text("Pack Size") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(category, { category = it }, label = { Text("Category") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                OutlinedTextField(
                    mrpText,
                    { mrpText = it },
                    label = { Text("MRP (₹)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                enabled = name.isNotBlank(),
                onClick = {
                    val mrp = mrpText.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
                    onSave(
                        item.copy(
                            name = name.trim(),
                            brandName = brand.trim(),
                            genericName = salt.trim(),
                            manufacturer = mfr.trim(),
                            packSize = pack.trim(),
                            category = category.trim().ifBlank { "Tablet" },
                            mrp = mrp,
                            isIncomplete = mfr.isBlank() && salt.isBlank() && mrp <= 0.0
                        )
                    )
                }
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun AddToStockWizardDialog(
    items: List<CatalogueProductEntity>,
    suppliers: List<PartyEntity>,
    onDismiss: () -> Unit,
    onCommit: (List<CatalogueStockEntryPayload>) -> Unit
) {
    var step by remember { mutableIntStateOf(0) }
    val collected = remember { mutableStateListOf<CatalogueStockEntryPayload>() }
    val current = items[step.coerceIn(0, items.lastIndex)]

    var batch by remember(step) { mutableStateOf("") }
    var mfg by remember(step) { mutableStateOf("") }
    var expiry by remember(step) { mutableStateOf("") }
    var qtyText by remember(step) { mutableStateOf("") }
    var ptrText by remember(step) { mutableStateOf("") }
    var mrpText by remember(step) { mutableStateOf(if (current.mrp > 0.0) "%.2f".format(current.mrp) else "") }
    var saleText by remember(step) { mutableStateOf(if (current.mrp > 0.0) "%.2f".format(current.mrp) else "") }
    var selectedSupplierId by remember(step) { mutableStateOf<Long?>(null) }
    var supplierMenuOpen by remember { mutableStateOf(false) }

    val qtyVal = qtyText.toIntOrNull() ?: 0
    val validExpiry = FormatUtils.parseExpiryToMillis(expiry) != null
    val canProceed = batch.isNotBlank() && validExpiry && qtyVal > 0

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(
                    "Add to Actual Stock (${step + 1} / ${items.size})",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(current.name, fontSize = 12.sp, color = TealPrimary, fontWeight = FontWeight.SemiBold)
            }
        },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 430.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "Enter real physical stock details. Nothing is added until you confirm.",
                    fontSize = 11.sp,
                    color = InkMuted
                )
                OutlinedTextField(
                    value = batch,
                    onValueChange = { batch = it.uppercase() },
                    label = { Text("Batch Number *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = mfg,
                        onValueChange = { mfg = it },
                        label = { Text("MFG (MM/YY)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = expiry,
                        onValueChange = { expiry = it },
                        label = { Text("EXP (MM/YY) *") },
                        isError = expiry.isNotBlank() && !validExpiry,
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                OutlinedTextField(
                    value = qtyText,
                    onValueChange = { qtyText = it.filter(Char::isDigit) },
                    label = { Text("Quantity (Packs) *") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = ptrText,
                        onValueChange = { ptrText = it },
                        label = { Text("PTR / Cost ₹") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = mrpText,
                        onValueChange = { mrpText = it },
                        label = { Text("MRP ₹") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                OutlinedTextField(
                    value = saleText,
                    onValueChange = { saleText = it },
                    label = { Text("Selling Price / Pack ₹") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (suppliers.isNotEmpty()) {
                    val chosenSup = suppliers.firstOrNull { it.id == selectedSupplierId }
                    Box {
                        OutlinedButton(onClick = { supplierMenuOpen = true }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.LocalShipping, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(chosenSup?.name ?: "Supplier (Optional)")
                        }
                        DropdownMenu(expanded = supplierMenuOpen, onDismissRequest = { supplierMenuOpen = false }) {
                            DropdownMenuItem(text = { Text("None") }, onClick = { selectedSupplierId = null; supplierMenuOpen = false })
                            suppliers.forEach { sup ->
                                DropdownMenuItem(
                                    text = { Text(sup.name) },
                                    onClick = { selectedSupplierId = sup.id; supplierMenuOpen = false }
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = canProceed,
                colors = ButtonDefaults.buttonColors(containerColor = ProfitGreen),
                onClick = {
                    val mrp = mrpText.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
                    val payload = CatalogueStockEntryPayload(
                        catalogueItem = current,
                        batchNumber = batch.trim().uppercase(),
                        mfgLabel = mfg.trim(),
                        expiryLabel = expiry.trim(),
                        qtyPacks = qtyVal,
                        ptrPerPack = ptrText.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0,
                        mrpPerPack = mrp,
                        saleRatePerPack = saleText.toDoubleOrNull()?.coerceAtLeast(0.0) ?: mrp,
                        supplierId = selectedSupplierId
                    )
                    collected.add(payload)
                    if (step < items.lastIndex) {
                        step++
                    } else {
                        onCommit(collected.toList())
                    }
                }
            ) {
                Text(if (step < items.lastIndex) "Next Item →" else "Confirm & Add to Stock")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

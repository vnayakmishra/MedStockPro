package com.medstock.pro.ui.screens.scanner

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.medstock.pro.data.model.PartyWithBalance
import com.medstock.pro.domain.util.FormatUtils
import com.medstock.pro.domain.util.ScannedBillDraft
import com.medstock.pro.domain.util.ScannedBillLine
import com.medstock.pro.ui.components.MedCard
import com.medstock.pro.ui.components.StatusBadge
import com.medstock.pro.ui.theme.*
import kotlin.math.round

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BillReviewScreen(
    draft: ScannedBillDraft,
    suppliers: List<PartyWithBalance>,
    isCommitting: Boolean = false,
    onBack: () -> Unit,
    onUpdateDraft: (ScannedBillDraft) -> Unit,
    onCommit: (
        draft: ScannedBillDraft,
        existingSupplierId: Long?,
        paidAmount: Double,
        paymentMode: String,
        notes: String
    ) -> Unit
) {
    var selectedSupplierId by remember {
        mutableStateOf(
            suppliers.firstOrNull {
                draft.supplierName.isNotBlank() &&
                    it.party.name.contains(draft.supplierName.take(8), ignoreCase = true)
            }?.party?.id
        )
    }
    var supplierMenuOpen by remember { mutableStateOf(false) }
    var paymentMode by remember { mutableStateOf("CREDIT") }
    var showRawOcr by remember { mutableStateOf(false) }
    var userEditedPaid by remember { mutableStateOf(false) }

    val summary = remember(draft.items) {
        var sub = 0.0
        var disc = 0.0
        var gst = 0.0
        for (line in draft.items) {
            if (line.productName.isBlank() || line.qtyPacks <= 0) continue
            val base = line.qtyPacks * line.ptrPerPack.coerceAtLeast(0.0)
            val d = base * (line.discountPercent.coerceIn(0.0, 100.0) / 100.0)
            val taxable = base - d
            sub += base
            disc += d
            gst += taxable * (line.gstPercent.coerceAtLeast(0.0) / 100.0)
        }
        val raw = sub - disc + gst
        val grand = round(raw)
        Triple(
            FormatUtils.round2(sub) to FormatUtils.round2(disc),
            FormatUtils.round2(gst) to FormatUtils.round2(grand - raw),
            grand
        )
    }
    val subTotal = summary.first.first
    val discTotal = summary.first.second
    val gstTotal = summary.second.first
    val roundOff = summary.second.second
    val grandTotal = summary.third

    var paidText by remember { mutableStateOf("0") }
    LaunchedEffect(grandTotal, paymentMode) {
        if (!userEditedPaid) {
            paidText = if (paymentMode == "CREDIT") "0" else "%.2f".format(grandTotal)
        }
    }

    val validItemCount = draft.items.count { it.productName.isNotBlank() && it.qtyPacks > 0 }

    Scaffold(
        containerColor = AppBg,
        topBar = {
            TopAppBar(
                title = { Text("Review Scanned Bill") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                actions = {
                    if (draft.rawText.isNotBlank()) {
                        TextButton(onClick = { showRawOcr = !showRawOcr }) {
                            Text(if (showRawOcr) "Hide OCR" else "Raw Text")
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = CardBg)
            )
        },
        bottomBar = {
            Surface(color = CardBg, shadowElevation = 10.dp) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                        .navigationBarsPadding(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("$validItemCount valid items • incl. GST", fontSize = 11.sp, color = InkMuted, maxLines = 1)
                        Text(FormatUtils.formatInr(grandTotal), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = InkDark)
                    }
                    Spacer(Modifier.width(10.dp))
                    Button(
                        onClick = {
                            onCommit(
                                draft,
                                selectedSupplierId,
                                (paidText.toDoubleOrNull() ?: 0.0).coerceIn(0.0, grandTotal),
                                paymentMode,
                                "Added via bill import"
                            )
                        },
                        enabled = !isCommitting && validItemCount > 0,
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        if (isCommitting) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = CardBg)
                        } else {
                            Icon(Icons.Default.Inventory, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(if (isCommitting) "Saving..." else "Save Stock", fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
            }
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .imePadding()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 32.dp)
        ) {
            if (showRawOcr) {
                item(key = "raw_ocr") {
                    MedCard(containerColor = CardBg) {
                        Text("Extracted OCR Text", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Spacer(Modifier.height(6.dp))
                        Text(draft.rawText, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = InkMuted)
                    }
                }
            }

            // Invoice Header Card
            item(key = "bill_header") {
                MedCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Supplier & Invoice Details", fontWeight = FontWeight.Bold, color = InkDark)
                        Text(
                            FormatUtils.formatDate(draft.invoiceDateMillis),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = TealDark
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = draft.supplierName,
                        onValueChange = { newName ->
                            onUpdateDraft(draft.copy(supplierName = newName))
                            val linkedName = suppliers.firstOrNull { it.party.id == selectedSupplierId }?.party?.name
                            if (linkedName != null && !linkedName.equals(newName.trim(), ignoreCase = true)) {
                                selectedSupplierId = null
                            }
                        },
                        label = { Text("Supplier / Wholesaler Name") },
                        singleLine = true,
                        trailingIcon = {
                            if (suppliers.isNotEmpty()) {
                                Box {
                                    IconButton(onClick = { supplierMenuOpen = true }) {
                                        Icon(Icons.Default.ArrowDropDown, contentDescription = "Pick saved supplier")
                                    }
                                    DropdownMenu(
                                        expanded = supplierMenuOpen,
                                        onDismissRequest = { supplierMenuOpen = false }
                                    ) {
                                        suppliers.forEach { s ->
                                            DropdownMenuItem(
                                                text = { Text(s.party.name) },
                                                onClick = {
                                                    selectedSupplierId = s.party.id
                                                    onUpdateDraft(
                                                        draft.copy(
                                                            supplierName = s.party.name,
                                                            supplierGstin = s.party.gstin.ifBlank { draft.supplierGstin }
                                                        )
                                                    )
                                                    supplierMenuOpen = false
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (selectedSupplierId != null) {
                        Spacer(Modifier.height(4.dp))
                        StatusBadge("Linked to existing Supplier Ledger", ProfitGreen, ProfitGreenBg)
                    } else if (draft.supplierName.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        StatusBadge("Will auto-create / match by exact name", InfoBlue, InfoBlueBg)
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = draft.invoiceNumber,
                            onValueChange = { onUpdateDraft(draft.copy(invoiceNumber = it.uppercase())) },
                            label = { Text("Invoice No.") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = draft.supplierGstin,
                            onValueChange = { onUpdateDraft(draft.copy(supplierGstin = it.uppercase())) },
                            label = { Text("GSTIN") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf("CREDIT", "CASH", "UPI", "BANK").forEach { mode ->
                            FilterChip(
                                selected = paymentMode == mode,
                                onClick = {
                                    paymentMode = mode
                                    userEditedPaid = false
                                    paidText = if (mode == "CREDIT") "0" else "%.2f".format(grandTotal)
                                },
                                label = { Text(mode, fontSize = 11.sp) }
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = paidText,
                        onValueChange = {
                            userEditedPaid = true
                            paidText = it.filter { ch -> ch.isDigit() || ch == '.' }
                        },
                        label = { Text("Amount Paid Now (₹) — rest added to Party Credit") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            item(key = "bill_summary") {
                MedCard(containerColor = MintSurface) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Subtotal", fontSize = 12.sp, color = InkMuted)
                        Text(FormatUtils.formatInr(subTotal), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Discount", fontSize = 12.sp, color = InkMuted)
                        Text("-${FormatUtils.formatInr(discTotal)}", fontSize = 12.sp, color = WarnAmber)
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("GST Total", fontSize = 12.sp, color = InkMuted)
                        Text(FormatUtils.formatInr(gstTotal), fontSize = 12.sp, color = InfoBlue)
                    }
                    if (roundOff != 0.0) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Round Off", fontSize = 12.sp, color = InkMuted)
                            Text(FormatUtils.formatInr(roundOff), fontSize = 12.sp, color = InkMuted)
                        }
                    }
                }
            }

            item(key = "line_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Scanned Line Items (${draft.items.size})", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = InkDark)
                    TextButton(onClick = {
                        val nextId = (draft.items.maxOfOrNull { it.id } ?: 0) + 1
                        onUpdateDraft(
                            draft.copy(
                                items = draft.items + ScannedBillLine(
                                    id = nextId,
                                    productName = "",
                                    expiryLabel = FormatUtils.monthsFromNowExpiry(12).second,
                                    qtyPacks = 1
                                )
                            )
                        )
                    }) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Add Row")
                    }
                }
            }

            itemsIndexed(
                items = draft.items,
                key = { _, line -> line.id },
                contentType = { _, _ -> "bill_line" }
            ) { idx, line ->
                EditableBillLineCard(
                    line = line,
                    onChange = { updated ->
                        val next = draft.items.toMutableList()
                        next[idx] = updated
                        onUpdateDraft(draft.copy(items = next))
                    },
                    onRemove = {
                        onUpdateDraft(draft.copy(items = draft.items.filterNot { it.id == line.id }))
                    }
                )
            }
        }
    }
}

private fun formatCleanNum(value: Double): String =
    if (value == 0.0) "" else "%.2f".format(value).trimEnd('0').trimEnd('.')

@Composable
private fun EditableBillLineCard(
    line: ScannedBillLine,
    onChange: (ScannedBillLine) -> Unit,
    onRemove: () -> Unit
) {
    // Keep raw text states keyed by line.id so users can smoothly type "12.", "0.5", or clear a box
    var discText by remember(line.id) { mutableStateOf(formatCleanNum(line.discountPercent)) }
    var gstText by remember(line.id) { mutableStateOf(formatCleanNum(line.gstPercent).ifEmpty { "0" }) }
    var qtyText by remember(line.id) { mutableStateOf(if (line.qtyPacks == 0) "" else line.qtyPacks.toString()) }
    var freeText by remember(line.id) { mutableStateOf(if (line.freePacks == 0) "0" else line.freePacks.toString()) }
    var ptrText by remember(line.id) { mutableStateOf(formatCleanNum(line.ptrPerPack)) }
    var mrpText by remember(line.id) { mutableStateOf(formatCleanNum(line.mrpPerPack)) }

    MedCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (line.matchedProductId != null) {
                    StatusBadge("Matched", ProfitGreen, ProfitGreenBg)
                } else {
                    StatusBadge("New SKU", InfoBlue, InfoBlueBg)
                }
                if (line.hsnCode.isNotBlank()) {
                    StatusBadge("HSN ${line.hsnCode}", InkMuted, AppBg)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(FormatUtils.formatInr(line.lineTotal), fontWeight = FontWeight.Bold, color = TealDark, fontSize = 13.sp)
                IconButton(onClick = onRemove, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Default.Close, contentDescription = "Remove", tint = DangerRed, modifier = Modifier.size(18.dp))
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = line.productName,
            onValueChange = { onChange(line.copy(productName = it)) },
            label = { Text("Medicine / Cosmetic Name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(
                value = line.batchNumber,
                onValueChange = { onChange(line.copy(batchNumber = it.uppercase())) },
                label = { Text("Batch") },
                singleLine = true,
                modifier = Modifier.weight(1.1f)
            )
            OutlinedTextField(
                value = line.expiryLabel,
                onValueChange = { onChange(line.copy(expiryLabel = it)) },
                label = { Text("Exp MM/YY") },
                singleLine = true,
                isError = line.expiryLabel.isNotBlank() && FormatUtils.parseExpiryToMillis(line.expiryLabel) == null,
                modifier = Modifier.weight(0.9f)
            )
            OutlinedTextField(
                value = discText,
                onValueChange = { raw ->
                    val filtered = raw.filter { it.isDigit() || it == '.' }
                    discText = filtered
                    onChange(line.copy(discountPercent = (filtered.toDoubleOrNull() ?: 0.0).coerceIn(0.0, 100.0)))
                },
                label = { Text("Disc%") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.weight(0.65f)
            )
            OutlinedTextField(
                value = gstText,
                onValueChange = { raw ->
                    val filtered = raw.filter { it.isDigit() || it == '.' }
                    gstText = filtered
                    onChange(line.copy(gstPercent = (filtered.toDoubleOrNull() ?: 0.0).coerceIn(0.0, 28.0)))
                },
                label = { Text("GST%") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.weight(0.65f)
            )
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(
                value = qtyText,
                onValueChange = { raw ->
                    val filtered = raw.filter(Char::isDigit)
                    qtyText = filtered
                    onChange(line.copy(qtyPacks = filtered.toIntOrNull() ?: 0))
                },
                label = { Text("Qty") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.weight(0.75f)
            )
            OutlinedTextField(
                value = freeText,
                onValueChange = { raw ->
                    val filtered = raw.filter(Char::isDigit)
                    freeText = filtered
                    onChange(line.copy(freePacks = filtered.toIntOrNull() ?: 0))
                },
                label = { Text("Free") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.weight(0.75f)
            )
            OutlinedTextField(
                value = ptrText,
                onValueChange = { raw ->
                    val filtered = raw.filter { it.isDigit() || it == '.' }
                    ptrText = filtered
                    onChange(line.copy(ptrPerPack = filtered.toDoubleOrNull() ?: 0.0))
                },
                label = { Text("PTR") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.weight(1.0f)
            )
            OutlinedTextField(
                value = mrpText,
                onValueChange = { raw ->
                    val filtered = raw.filter { it.isDigit() || it == '.' }
                    mrpText = filtered
                    onChange(line.copy(mrpPerPack = filtered.toDoubleOrNull() ?: 0.0))
                },
                label = { Text("MRP") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.weight(1.0f)
            )
        }
    }
}

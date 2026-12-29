package com.medstock.pro.ui.screens.billing

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.medstock.pro.data.local.entity.PurchaseInvoiceEntity
import com.medstock.pro.data.local.entity.SaleInvoiceEntity
import com.medstock.pro.domain.util.FormatUtils
import com.medstock.pro.ui.PurchasePreviewState
import com.medstock.pro.ui.components.EmptyState
import com.medstock.pro.ui.components.MedCard
import com.medstock.pro.ui.components.StatusBadge
import com.medstock.pro.ui.theme.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InvoiceHistoryScreen(
    sales: List<SaleInvoiceEntity>,
    purchases: List<PurchaseInvoiceEntity>,
    onBack: () -> Unit,
    onOpenSale: (SaleInvoiceEntity) -> Unit,
    onOpenPurchase: (PurchaseInvoiceEntity) -> Unit = {}
) {
    var tab by remember { mutableIntStateOf(0) }
    var search by remember { mutableStateOf("") }
    val pageSize = 40
    var salesLimit by remember { mutableIntStateOf(pageSize) }
    var purchasesLimit by remember { mutableIntStateOf(pageSize) }

    LaunchedEffect(search, tab) {
        salesLimit = pageSize
        purchasesLimit = pageSize
    }

    val filteredSales by produceState(initialValue = sales, key1 = sales, key2 = search) {
        val q = search.trim().lowercase()
        value = if (q.isEmpty()) sales
        else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            sales.filter {
                it.invoiceNumber.lowercase().contains(q) ||
                    it.customerName.lowercase().contains(q) ||
                    it.customerPhone.contains(q)
            }
        }
    }
    val filteredPurchases by produceState(initialValue = purchases, key1 = purchases, key2 = search) {
        val q = search.trim().lowercase()
        value = if (q.isEmpty()) purchases
        else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            purchases.filter {
                it.invoiceNumber.lowercase().contains(q) ||
                    it.supplierName.lowercase().contains(q)
            }
        }
    }

    val visibleSales = remember(filteredSales, salesLimit) {
        if (filteredSales.size <= salesLimit) filteredSales else filteredSales.take(salesLimit)
    }
    val visiblePurchases = remember(filteredPurchases, purchasesLimit) {
        if (filteredPurchases.size <= purchasesLimit) filteredPurchases else filteredPurchases.take(purchasesLimit)
    }

    Scaffold(
        containerColor = AppBg,
        topBar = {
            TopAppBar(
                title = { Text("Bills & Invoices") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = CardBg)
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp)
        ) {
            TabRow(selectedTabIndex = tab, containerColor = CardBg, contentColor = TealPrimary) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Sales (${sales.size})") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Purchases (${purchases.size})") })
            }
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text(if (tab == 0) "Search invoice, customer, phone..." else "Search bill no. or supplier...") },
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
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))

            if (tab == 0) {
                if (filteredSales.isEmpty()) {
                    EmptyState(
                        Icons.AutoMirrored.Filled.ReceiptLong,
                        if (search.isBlank()) "No sales bills yet" else "No matching sales bills",
                        if (search.isBlank()) "Created bills will appear here." else "Try another bill number or customer name."
                    )
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 24.dp)
                    ) {
                        items(visibleSales, key = { it.id }, contentType = { "sale_row" }) { s ->
                            MedCard(onClick = { onOpenSale(s) }) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(s.invoiceNumber, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                        Text("${s.customerName} • ${FormatUtils.formatDate(s.invoiceDateMillis)}", fontSize = 12.sp, color = InkMuted)
                                        Text("${s.paymentMode} • GST ${FormatUtils.formatInr(s.gstAmount)}", fontSize = 11.sp, color = InfoBlue)
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text(FormatUtils.formatInr(s.totalAmount), fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                        Text("Profit ${FormatUtils.formatInr(s.grossProfitAmount)}", fontSize = 11.sp, color = ProfitGreen)
                                    }
                                }
                            }
                        }
                        if (filteredSales.size > visibleSales.size) {
                            item(key = "load_more_sales") {
                                OutlinedButton(
                                    onClick = { salesLimit += pageSize },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Load More (showing ${visibleSales.size} of ${filteredSales.size})")
                                }
                            }
                        }
                    }
                }
            } else {
                if (filteredPurchases.isEmpty()) {
                    EmptyState(
                        Icons.AutoMirrored.Filled.ReceiptLong,
                        if (search.isBlank()) "No purchase bills yet" else "No matching purchase bills",
                        if (search.isBlank()) "Scanned wholesale bills will appear here." else "Try another invoice number or supplier."
                    )
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 24.dp)
                    ) {
                        items(visiblePurchases, key = { it.id }, contentType = { "purchase_row" }) { p ->
                            MedCard(onClick = { onOpenPurchase(p) }) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(p.invoiceNumber, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                            Spacer(Modifier.width(8.dp))
                                            StatusBadge(p.paymentStatus, if (p.paymentStatus == "PAID") ProfitGreen else WarnAmber, if (p.paymentStatus == "PAID") ProfitGreenBg else WarnAmberBg)
                                        }
                                        Text(p.supplierName, fontSize = 12.sp, color = InkDark)
                                        Text("${FormatUtils.formatDate(p.invoiceDateMillis)} • GST ${FormatUtils.formatInr(p.gstAmount)}", fontSize = 11.sp, color = InkMuted)
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text(FormatUtils.formatInr(p.totalAmount), fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                        Text("Paid ${FormatUtils.formatInr(p.paidAmount)}", fontSize = 11.sp, color = InkMuted)
                                    }
                                }
                            }
                        }
                        if (filteredPurchases.size > visiblePurchases.size) {
                            item(key = "load_more_purchases") {
                                OutlinedButton(
                                    onClick = { purchasesLimit += pageSize },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Load More (showing ${visiblePurchases.size} of ${filteredPurchases.size})")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PurchaseDetailDialog(
    preview: PurchasePreviewState,
    onDismiss: () -> Unit,
    onCreatePurchaseReturn: (returnPacksByItemId: Map<Long, Int>, notes: String) -> Unit = { _, _ -> }
) {
    val inv = preview.invoice
    var showReturnMode by remember { mutableStateOf(false) }
    val returnQtyMap = remember(inv.id) { mutableStateMapOf<Long, Int>() }
    var returnNotes by remember(inv.id) { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(if (showReturnMode) "Debit Note — ${inv.invoiceNumber}" else "Purchase ${inv.invoiceNumber}", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text("${inv.supplierName} • ${FormatUtils.formatDate(inv.invoiceDateMillis)}", fontSize = 12.sp, color = InkMuted)
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (showReturnMode) {
                    Text("Select packs to return to ${inv.supplierName}. Stock will be deducted and supplier payable reduced.", fontSize = 11.sp, color = InkMuted)
                    preview.items.forEach { item ->
                        val curRet = returnQtyMap[item.id] ?: 0
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(item.productName, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                                Text("Bought: ${item.qtyPacks} pks • B:${item.batchNumber}", fontSize = 10.sp, color = InkMuted)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(
                                    onClick = { returnQtyMap[item.id] = (curRet - 1).coerceAtLeast(0) },
                                    contentPadding = PaddingValues(0.dp),
                                    modifier = Modifier.size(30.dp)
                                ) { Text("-", fontWeight = FontWeight.Bold, color = DangerRed) }
                                Text("$curRet", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                TextButton(
                                    onClick = { returnQtyMap[item.id] = (curRet + 1).coerceAtMost(item.qtyPacks) },
                                    contentPadding = PaddingValues(0.dp),
                                    modifier = Modifier.size(30.dp)
                                ) { Text("+", fontWeight = FontWeight.Bold, color = TealPrimary) }
                            }
                        }
                        HorizontalDivider(color = BorderLight)
                    }
                    OutlinedTextField(
                        value = returnNotes,
                        onValueChange = { returnNotes = it },
                        label = { Text("Reason / Note (Optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        StatusBadge(inv.paymentStatus, if (inv.paymentStatus == "PAID") ProfitGreen else WarnAmber, if (inv.paymentStatus == "PAID") ProfitGreenBg else WarnAmberBg)
                        Text("Total ${FormatUtils.formatInr(inv.totalAmount)}", fontWeight = FontWeight.Bold, color = TealDark)
                    }
                    Text(
                        "Subtotal ${FormatUtils.formatInr(inv.subTotal)} • Disc -${FormatUtils.formatInr(inv.discountAmount)} • GST ${FormatUtils.formatInr(inv.gstAmount)} • Paid ${FormatUtils.formatInr(inv.paidAmount)}",
                        fontSize = 11.sp,
                        color = InkMuted
                    )
                    HorizontalDivider(color = BorderLight)
                    if (preview.items.isEmpty()) {
                        Text("No line items recorded.", fontSize = 12.sp, color = InkMuted)
                    } else {
                        preview.items.forEach { item ->
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(item.productName, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.weight(1f))
                                    Text(FormatUtils.formatInr(item.lineTotal), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                                Text(
                                    "B:${item.batchNumber} • Exp:${item.expiryLabel} • Qty ${item.qtyPacks}${if (item.freePacks > 0) "+${item.freePacks}F" else ""} • PTR ₹${"%.2f".format(item.ptrPerPack)} • MRP ₹${"%.2f".format(item.mrpPerPack)} • GST ${item.gstPercent.toInt()}%",
                                    fontSize = 11.sp,
                                    color = InkMuted
                                )
                            }
                            HorizontalDivider(color = BorderLight)
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (showReturnMode) {
                Button(
                    enabled = returnQtyMap.values.any { it > 0 },
                    colors = ButtonDefaults.buttonColors(containerColor = DangerRed),
                    onClick = { onCreatePurchaseReturn(returnQtyMap.toMap(), returnNotes.trim()) }
                ) { Text("Create Debit Note") }
            } else {
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        },
        dismissButton = {
            if (showReturnMode) {
                TextButton(onClick = { showReturnMode = false }) { Text("Cancel") }
            } else if (preview.items.isNotEmpty()) {
                TextButton(onClick = { showReturnMode = true }) {
                    Text("Return / DN", color = DangerRed, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    )
}

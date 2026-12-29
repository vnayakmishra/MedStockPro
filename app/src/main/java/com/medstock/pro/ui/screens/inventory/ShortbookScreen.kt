package com.medstock.pro.ui.screens.inventory

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.medstock.pro.data.model.ProductWithBatches
import com.medstock.pro.data.model.PromiseOrderItem
import com.medstock.pro.domain.util.FormatUtils
import com.medstock.pro.domain.util.PdfInvoiceGenerator
import com.medstock.pro.ui.components.EmptyState
import com.medstock.pro.ui.components.MedCard
import com.medstock.pro.ui.components.StatusBadge
import com.medstock.pro.ui.theme.*

/**
 * Digital Shortbook & persisted Promise Orders.
 * Auto-lists Out-of-Stock and Low-Stock items + custom customer requests,
 * with 1-tap WhatsApp Purchase Order sharing to any supplier!
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShortbookScreen(
    storeName: String,
    inventory: List<ProductWithBatches>,
    promiseOrders: List<PromiseOrderItem> = emptyList(),
    onAddPromiseOrder: (name: String, qty: Int, note: String) -> Unit = { _, _, _ -> },
    onRemovePromiseOrder: (Int) -> Unit = {},
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val shortItems = remember(inventory) {
        inventory.filter { it.isOutOfStock || it.isLowStock }.sortedBy { it.totalUnits }
    }
    val customQtyMap = remember { mutableStateMapOf<Long, Int>() }
    var showAddPromise by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = AppBg,
        topBar = {
            TopAppBar(
                title = { Text("Shortbook & Orders") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                actions = {
                    IconButton(onClick = { showAddPromise = true }) {
                        Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = "Add Request", tint = TealPrimary)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = CardBg)
            )
        },
        bottomBar = {
            if (shortItems.isNotEmpty() || promiseOrders.isNotEmpty()) {
                Surface(color = CardBg, shadowElevation = 8.dp) {
                    Button(
                        onClick = {
                            val po = buildString {
                                appendLine("Purchase Order — $storeName")
                                appendLine("Date: ${FormatUtils.formatDate(System.currentTimeMillis())}")
                                appendLine("------------------------")
                                shortItems.forEachIndexed { idx, pwb ->
                                    val orderQty = customQtyMap[pwb.product.id] ?: (pwb.product.reorderLevel * 2).coerceAtLeast(10)
                                    appendLine("${idx + 1}. ${pwb.product.name} — $orderQty ${pwb.product.packUnit}s")
                                }
                                promiseOrders.forEach { poItem ->
                                    appendLine("* ${poItem.name} — ${poItem.qty} pcs (${poItem.customerNote.ifBlank { "Customer Request" }})")
                                }
                                appendLine("------------------------")
                                appendLine("Please confirm availability & rate.")
                            }
                            PdfInvoiceGenerator.shareText(context, po, "Send Shortbook Order via WhatsApp")
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp)
                            .navigationBarsPadding()
                            .height(50.dp),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Send Order on WhatsApp (${shortItems.size + promiseOrders.size})", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    ) { innerPadding ->
        if (shortItems.isEmpty() && promiseOrders.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                EmptyState(
                    icon = Icons.Default.CheckCircle,
                    title = "Stock is healthy!",
                    subtitle = "No low-stock or out-of-stock items. Tap + above to log a customer Promise Order.",
                    actionLabel = "Add Customer Request",
                    onAction = { showAddPromise = true }
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp)
            ) {
                if (promiseOrders.isNotEmpty()) {
                    item(key = "po_header") { Text("Customer Promise Orders (${promiseOrders.size})", fontWeight = FontWeight.Bold, color = InkDark) }
                    items(promiseOrders, key = { "po_${it.id}" }, contentType = { "promise_order" }) { poItem ->
                        MedCard(containerColor = InfoBlueBg) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(poItem.name, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    Text("Order: ${poItem.qty} • ${poItem.customerNote.ifBlank { "Requested by patient" }}", fontSize = 12.sp, color = InkMuted)
                                }
                                IconButton(onClick = { onRemovePromiseOrder(poItem.id) }) {
                                    Icon(Icons.Default.Close, contentDescription = "Remove", tint = DangerRed)
                                }
                            }
                        }
                    }
                }

                if (shortItems.isNotEmpty()) {
                    item(key = "short_header") { Text("Low / Out of Stock (${shortItems.size})", fontWeight = FontWeight.Bold, color = InkDark) }
                    items(shortItems, key = { it.product.id }, contentType = { "short_item" }) { pwb ->
                        val p = pwb.product
                        val qty = customQtyMap[p.id] ?: (p.reorderLevel * 2).coerceAtLeast(10)
                        MedCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(p.name, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                        Spacer(Modifier.width(6.dp))
                                        StatusBadge(
                                            if (pwb.isOutOfStock) "OUT" else "LOW",
                                            if (pwb.isOutOfStock) DangerRed else WarnAmber,
                                            if (pwb.isOutOfStock) DangerRedBg else WarnAmberBg
                                        )
                                    }
                                    Text(
                                        "In stock: ${FormatUtils.formatPackQty(pwb.totalUnits, p.unitsPerPack, p.packUnit)} • Alert at ${p.reorderLevel}",
                                        fontSize = 11.sp,
                                        color = InkMuted
                                    )
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(onClick = { customQtyMap[p.id] = (qty - 5).coerceAtLeast(1) }) {
                                        Icon(Icons.Default.RemoveCircleOutline, contentDescription = "Less", tint = DangerRed)
                                    }
                                    Text("$qty", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    IconButton(onClick = { customQtyMap[p.id] = qty + 5 }) {
                                        Icon(Icons.Default.AddCircleOutline, contentDescription = "More", tint = TealPrimary)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddPromise) {
        var reqName by remember { mutableStateOf("") }
        var reqQty by remember { mutableStateOf("1") }
        var note by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddPromise = false },
            title = { Text("Add Customer Promise Order") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = reqName, onValueChange = { reqName = it }, label = { Text("Medicine / Cosmetic Name *") }, singleLine = true)
                    OutlinedTextField(value = reqQty, onValueChange = { reqQty = it.filter(Char::isDigit) }, label = { Text("Qty") }, singleLine = true)
                    OutlinedTextField(value = note, onValueChange = { note = it }, label = { Text("Customer Name / Phone") }, singleLine = true)
                }
            },
            confirmButton = {
                Button(enabled = reqName.isNotBlank(), onClick = {
                    onAddPromiseOrder(reqName.trim(), reqQty.toIntOrNull()?.coerceAtLeast(1) ?: 1, note.trim())
                    showAddPromise = false
                }) { Text("Add") }
            },
            dismissButton = { TextButton(onClick = { showAddPromise = false }) { Text("Cancel") } }
        )
    }
}

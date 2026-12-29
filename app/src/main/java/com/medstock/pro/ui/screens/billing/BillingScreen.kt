package com.medstock.pro.ui.screens.billing

import androidx.compose.foundation.Image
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
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.medstock.pro.data.local.entity.PartyEntity
import com.medstock.pro.data.model.CartItem
import com.medstock.pro.data.model.PartyWithBalance
import com.medstock.pro.data.model.ProductWithBatches
import com.medstock.pro.data.model.StoreProfile
import com.medstock.pro.domain.util.FormatUtils
import com.medstock.pro.domain.util.ThermalReceiptFormatter
import com.medstock.pro.domain.util.UpiQrGenerator
import com.medstock.pro.ui.InvoicePreviewState
import com.medstock.pro.ui.components.EmptyState
import com.medstock.pro.ui.components.MedCard
import com.medstock.pro.ui.components.StatusBadge
import com.medstock.pro.ui.theme.*
import kotlin.math.round

@Composable
fun BillingScreen(
    inventory: List<ProductWithBatches>,
    customers: List<PartyWithBalance>,
    cart: List<CartItem>,
    isSavingBill: Boolean = false,
    nextInvoiceNoPreview: String = "",
    onScanBarcode: () -> Unit,
    onAddToCart: (ProductWithBatches, Int?) -> Unit,
    onUpdateQty: (Long, Int) -> Unit,
    onUpdateDiscount: (Long, Double) -> Unit,
    onUpdateRate: (batchId: Long, saleRatePerPack: Double?, costSource: String, estimatedMarginPercent: Double) -> Unit = { _, _, _, _ -> },
    onClearCart: () -> Unit,
    onCompleteSale: (
        customerId: Long?,
        customerName: String,
        customerPhone: String,
        doctorName: String,
        extraDiscount: Double,
        paymentMode: String,
        paidAmount: Double,
        notes: String,
        customInvoiceNo: String?,
        customDateMillis: Long?
    ) -> Unit,
    onOpenInvoiceHistory: () -> Unit
) {
    var search by remember { mutableStateOf("") }
    var showCheckoutSheet by remember { mutableStateOf(false) }

    val matchingProducts = remember(inventory, search) {
        val q = search.trim().lowercase()
        if (q.isEmpty()) emptyList()
        else {
            val direct = inventory.filter { pwb ->
                pwb.product.name.lowercase().contains(q) ||
                    pwb.product.genericName.lowercase().contains(q) ||
                    (pwb.product.barcode?.contains(q) == true)
            }
            val directSalts = direct.mapNotNull {
                it.product.genericName.trim().lowercase().takeIf { s -> s.length >= 4 }
            }.toSet()
            val directIds = direct.map { it.product.id }.toSet()
            val substitutes = if (directSalts.isNotEmpty()) {
                inventory.filter { pwb ->
                    pwb.product.id !in directIds && pwb.totalUnits > 0 &&
                        directSalts.any { salt ->
                            val firstWord = salt.split(" ", "+").firstOrNull().orEmpty()
                            firstWord.length >= 4 && pwb.product.genericName.lowercase().contains(firstWord)
                        }
                }
            } else emptyList()
            (direct.filter { it.totalUnits > 0 }.map { it to false } +
                substitutes.map { it to true }).take(10)
        }
    }

    val subTotal = remember(cart) { cart.sumOf { it.grossAmount } }
    val lineDisc = remember(cart) { cart.sumOf { it.discountAmount } }
    val estGst = remember(cart) { cart.sumOf { it.gstAmount } }
    val estProfit = remember(cart) { cart.sumOf { it.lineProfit } }
    val estGrandTotal = round(subTotal - lineDisc)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AppBg)
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text("POS GST Billing", style = MaterialTheme.typography.titleLarge)
                Text("${cart.size} items in bill • Sell Strip or 1 Tab", style = MaterialTheme.typography.bodySmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(onClick = onOpenInvoiceHistory) {
                    Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Bills")
                }
                if (cart.isNotEmpty()) {
                    IconButton(onClick = onClearCart) {
                        Icon(Icons.Default.DeleteSweep, contentDescription = "Clear cart", tint = DangerRed)
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text("Search name, salt, cosmetic, barcode...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (search.isNotEmpty()) {
                        IconButton(onClick = { search = "" }) { Icon(Icons.Default.Clear, contentDescription = null) }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = CardBg,
                    unfocusedContainerColor = CardBg,
                    focusedBorderColor = TealPrimary,
                    unfocusedBorderColor = BorderLight
                )
            )
            FilledIconButton(
                onClick = onScanBarcode,
                modifier = Modifier.size(52.dp),
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = ProfitGreen)
            ) {
                Icon(Icons.Default.QrCodeScanner, contentDescription = "Scan to bill", tint = Color.White)
            }
        }

        // Instant Search Dropdown Results (+ Same-Salt Substitutes + 1 Tab button!)
        if (matchingProducts.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            MedCard(contentPadding = PaddingValues(vertical = 4.dp)) {
                matchingProducts.forEach { (pwb, isSubstitute) ->
                    val fefo = pwb.fefoBatch
                    val perPack = pwb.product.unitsPerPack.coerceAtLeast(1)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onAddToCart(pwb, null)
                                search = ""
                            }
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(pwb.product.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                    if (isSubstitute) {
                                        Spacer(Modifier.width(6.dp))
                                        StatusBadge("Substitute", InfoBlue, InfoBlueBg)
                                    }
                                }
                                Text(
                                    "B:${fefo?.batchNumber ?: "-"} Exp:${fefo?.expiryLabel ?: "-"} • ${FormatUtils.formatPackQty(pwb.totalUnits, perPack, pwb.product.packUnit)}",
                                    fontSize = 11.sp,
                                    color = InkMuted
                                )
                            }
                            Text(
                                "₹${"%.2f".format(fefo?.mrpPerPack ?: 0.0)}",
                                fontWeight = FontWeight.Bold,
                                color = TealPrimary,
                                fontSize = 13.sp
                            )
                        }
                        if (perPack > 1) {
                            Spacer(Modifier.height(4.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                AssistChip(
                                    onClick = {
                                        onAddToCart(pwb, perPack)
                                        search = ""
                                    },
                                    label = { Text("+1 ${pwb.product.packUnit}", fontSize = 11.sp) },
                                    modifier = Modifier.height(28.dp)
                                )
                                AssistChip(
                                    onClick = {
                                        onAddToCart(pwb, 1)
                                        search = ""
                                    },
                                    label = { Text("+1 Tab (₹${"%.2f".format((fefo?.saleRatePerPack ?: 0.0) / perPack)})", fontSize = 11.sp) },
                                    modifier = Modifier.height(28.dp)
                                )
                            }
                        }
                    }
                    HorizontalDivider(color = BorderLight)
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        if (cart.isEmpty()) {
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                EmptyState(
                    icon = Icons.Default.PointOfSale,
                    title = "Ready to create a bill",
                    subtitle = "Scan a barcode continuously or search any medicine/cosmetic above. Sell full strips OR even 1 single tablet!",
                    actionLabel = "Quick Scan & Bill",
                    onAction = onScanBarcode
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 12.dp)
            ) {
                items(cart, key = { it.batch.id }) { item ->
                    CartItemCard(
                        item = item,
                        onUpdateQty = { onUpdateQty(item.batch.id, it) },
                        onUpdateDisc = { onUpdateDiscount(item.batch.id, it) },
                        onUpdateRate = { saleRate, costSource, margin ->
                            onUpdateRate(item.batch.id, saleRate, costSource, margin)
                        }
                    )
                }
            }

            // Bottom Checkout Bar
            Surface(
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                color = CardBg,
                shadowElevation = 8.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text("Grand Total (incl. GST ₹${"%.2f".format(estGst)})", fontSize = 11.sp, color = InkMuted)
                            Text(
                                FormatUtils.formatInr(estGrandTotal),
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold,
                                color = InkDark
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            val hasEst = cart.any { it.isEstimatedProfit }
                            Text(if (hasEst) "Est. Profit (~)" else "Est. Profit", fontSize = 11.sp, color = if (hasEst) WarnAmber else InkMuted)
                            Text(
                                FormatUtils.formatInr(estProfit),
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = ProfitGreen
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = { showCheckoutSheet = true },
                        enabled = !isSavingBill && cart.isNotEmpty(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        if (isSavingBill) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = CardBg)
                        } else {
                            Icon(Icons.AutoMirrored.Filled.ReceiptLong, contentDescription = null)
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(if (isSavingBill) "Saving Bill..." else "Review, Edit & Save Bill", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }

    if (showCheckoutSheet) {
        CheckoutDialog(
            customers = customers,
            grandTotal = estGrandTotal,
            nextInvoiceNoPreview = nextInvoiceNoPreview,
            isSaving = isSavingBill,
            onDismiss = { showCheckoutSheet = false },
            onConfirm = { custId, custName, custPhone, docName, extraDisc, mode, paid, notes, customNo, customDate ->
                showCheckoutSheet = false
                onCompleteSale(custId, custName, custPhone, docName, extraDisc, mode, paid, notes, customNo, customDate)
            }
        )
    }
}

@Composable
private fun CartItemCard(
    item: CartItem,
    onUpdateQty: (Int) -> Unit,
    onUpdateDisc: (Double) -> Unit,
    onUpdateRate: (saleRatePerPack: Double?, costSource: String, estimatedMarginPercent: Double) -> Unit
) {
    val step = item.unitsPerPack
    var showDiscRow by remember { mutableStateOf(item.discountPercent > 0) }
    var showRateDialog by remember { mutableStateOf(false) }

    MedCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(item.product.name, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = InkDark)
                Text(
                    "B:${item.batch.batchNumber} • Exp:${item.batch.expiryLabel} • ₹${"%.2f".format(item.unitSaleRate)}/unit",
                    fontSize = 11.sp,
                    color = if (item.hasMissingSaleRate) DangerRed else InkMuted
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(FormatUtils.formatInr(item.lineTotalInclusive), fontWeight = FontWeight.Bold, color = InkDark, fontSize = 15.sp)
                Text(
                    "${if (item.isEstimatedProfit) "~" else ""}Profit ${FormatUtils.formatInr(item.lineProfit)}",
                    fontSize = 11.sp,
                    color = if (item.isEstimatedProfit) WarnAmber else ProfitGreen
                )
            }
        }

        // Rate / Approx Profit status row (always accessible for zero-rate items, or bill-history loaded items)
        if (item.hasMissingSaleRate || item.hasMissingBatchCost || item.costSource == CartItem.COST_BILL_HISTORY || item.overrideSaleRatePerPack != null) {
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val (badgeLabel, badgeColor, badgeBg) = when {
                    item.hasMissingSaleRate -> Triple("No Rate • Tap Set Rate", DangerRed, DangerRedBg)
                    item.costSource == CartItem.COST_BILL_HISTORY -> Triple("Rate from Uploaded Bill", ProfitGreen, ProfitGreenBg)
                    item.costSource == CartItem.COST_GENERIC_EST -> Triple(
                        "Generic ~${(if (item.estimatedMarginPercent > 0) item.estimatedMarginPercent else CartItem.DEFAULT_GENERIC_MARGIN).toInt()}% Est.",
                        InfoBlue,
                        InfoBlueBg
                    )
                    item.costSource == CartItem.COST_PATENT_EST -> Triple(
                        "Patent ~${(if (item.estimatedMarginPercent > 0) item.estimatedMarginPercent else CartItem.DEFAULT_PATENT_MARGIN).toInt()}% Est.",
                        WarnAmber,
                        WarnAmberBg
                    )
                    else -> Triple("Custom Rate", TealDark, MintSurface)
                }
                Box(modifier = Modifier.clickable { showRateDialog = true }) {
                    StatusBadge(badgeLabel, badgeColor, badgeBg)
                }
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = { showRateDialog = true },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                    modifier = Modifier.height(26.dp)
                ) {
                    Text(if (item.hasMissingSaleRate) "Set Rate" else "Edit Rate", fontSize = 11.sp, color = TealPrimary)
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = { onUpdateQty(item.qtyUnits - step) },
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(Icons.Default.RemoveCircleOutline, contentDescription = "Minus pack", tint = DangerRed)
                }
                Text(
                    FormatUtils.formatPackQty(item.qtyUnits, step, item.product.packUnit),
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = TealDark,
                    modifier = Modifier.padding(horizontal = 6.dp)
                )
                IconButton(
                    onClick = { onUpdateQty(item.qtyUnits + step) },
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(Icons.Default.AddCircleOutline, contentDescription = "Plus pack", tint = TealPrimary)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!item.hasMissingSaleRate && !item.hasMissingBatchCost && item.costSource == CartItem.COST_BATCH && item.overrideSaleRatePerPack == null) {
                    TextButton(
                        onClick = { showRateDialog = true },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                    ) {
                        Text("Rate", fontSize = 12.sp, color = TealDark)
                    }
                }
                TextButton(
                    onClick = { showDiscRow = !showDiscRow },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                ) {
                    Text(
                        if (item.discountPercent > 0) "Disc ${item.discountPercent.toInt()}%" else "+ Disc",
                        fontSize = 12.sp,
                        color = InfoBlue
                    )
                }
            }
        }

        if (step > 1) {
            Spacer(Modifier.height(4.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = { onUpdateQty(item.qtyUnits - 1) },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                    modifier = Modifier.height(28.dp)
                ) { Text("-1 Tab", fontSize = 11.sp) }
                OutlinedButton(
                    onClick = { onUpdateQty(1) },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                    modifier = Modifier.height(28.dp)
                ) { Text("Only 1 Tab", fontSize = 11.sp) }
                OutlinedButton(
                    onClick = { onUpdateQty(item.qtyUnits + 1) },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                    modifier = Modifier.height(28.dp)
                ) { Text("+1 Tab", fontSize = 11.sp) }
            }
        }

        if (showDiscRow) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Disc:", fontSize = 11.sp, color = InkMuted)
                listOf(0.0, 5.0, 10.0, 15.0, 20.0).forEach { d ->
                    FilterChip(
                        selected = item.discountPercent == d,
                        onClick = { onUpdateDisc(d) },
                        label = { Text("${d.toInt()}%", fontSize = 11.sp) }
                    )
                }
            }
        }
    }

    if (showRateDialog) {
        ItemRateDialog(
            item = item,
            onDismiss = { showRateDialog = false },
            onSave = { saleRate, source, margin ->
                showRateDialog = false
                onUpdateRate(saleRate, source, margin)
            }
        )
    }
}

@Composable
private fun ItemRateDialog(
    item: CartItem,
    onDismiss: () -> Unit,
    onSave: (saleRatePerPack: Double?, costSource: String, estimatedMarginPercent: Double) -> Unit
) {
    var rateText by remember {
        mutableStateOf(
            if (item.effectiveSaleRatePerPack > 0.0) "%.2f".format(item.effectiveSaleRatePerPack).trimEnd('0').trimEnd('.') else ""
        )
    }
    var costMode by remember {
        mutableStateOf(
            when {
                item.costSource == CartItem.COST_GENERIC_EST -> CartItem.COST_GENERIC_EST
                item.costSource == CartItem.COST_PATENT_EST -> CartItem.COST_PATENT_EST
                item.costSource == CartItem.COST_BILL_HISTORY -> CartItem.COST_BILL_HISTORY
                item.batch.purchaseRatePerPack > 0.0 -> CartItem.COST_BATCH
                else -> CartItem.COST_PATENT_EST
            }
        )
    }
    var marginText by remember {
        mutableStateOf(
            when (costMode) {
                CartItem.COST_GENERIC_EST -> (if (item.estimatedMarginPercent > 0) item.estimatedMarginPercent else CartItem.DEFAULT_GENERIC_MARGIN).toInt().toString()
                CartItem.COST_PATENT_EST -> (if (item.estimatedMarginPercent > 0) item.estimatedMarginPercent else CartItem.DEFAULT_PATENT_MARGIN).toInt().toString()
                else -> "20"
            }
        )
    }

    val previewSale = rateText.toDoubleOrNull() ?: item.effectiveSaleRatePerPack
    val marginVal = (marginText.toDoubleOrNull() ?: 20.0).coerceIn(0.0, 90.0)
    val approxProfitPack = when (costMode) {
        CartItem.COST_BILL_HISTORY -> {
            val packCost = (item.overrideCostPerUnit ?: 0.0) * item.unitsPerPack
            FormatUtils.round2(previewSale - packCost)
        }
        CartItem.COST_BATCH -> {
            val packCost = item.batch.purchaseRatePerPack * (1.0 + item.batch.gstPercent / 100.0)
            FormatUtils.round2(previewSale - packCost)
        }
        else -> FormatUtils.round2(previewSale * (marginVal / 100.0))
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rate & Approx Profit") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(item.product.name, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = InkDark)
                OutlinedTextField(
                    value = rateText,
                    onValueChange = { rateText = it.filter { ch -> ch.isDigit() || ch == '.' } },
                    label = { Text("Sale Rate / MRP per ${item.product.packUnit} (₹)") },
                    placeholder = { Text("e.g. 120") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Profit Calculation Basis:", fontSize = 12.sp, color = InkMuted, fontWeight = FontWeight.SemiBold)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (item.batch.purchaseRatePerPack > 0.0) {
                        FilterChip(
                            selected = costMode == CartItem.COST_BATCH,
                            onClick = { costMode = CartItem.COST_BATCH },
                            label = { Text("Batch Cost", fontSize = 11.sp) }
                        )
                    }
                    if (item.overrideCostPerUnit != null && item.overrideCostPerUnit > 0.0) {
                        FilterChip(
                            selected = costMode == CartItem.COST_BILL_HISTORY,
                            onClick = { costMode = CartItem.COST_BILL_HISTORY },
                            label = { Text("Uploaded Bill", fontSize = 11.sp) }
                        )
                    }
                    FilterChip(
                        selected = costMode == CartItem.COST_PATENT_EST,
                        onClick = {
                            costMode = CartItem.COST_PATENT_EST
                            marginText = CartItem.DEFAULT_PATENT_MARGIN.toInt().toString()
                        },
                        label = { Text("Patent (~20%)", fontSize = 11.sp) }
                    )
                    FilterChip(
                        selected = costMode == CartItem.COST_GENERIC_EST,
                        onClick = {
                            costMode = CartItem.COST_GENERIC_EST
                            marginText = CartItem.DEFAULT_GENERIC_MARGIN.toInt().toString()
                        },
                        label = { Text("Generic (~45%)", fontSize = 11.sp) }
                    )
                }
                if (costMode == CartItem.COST_PATENT_EST || costMode == CartItem.COST_GENERIC_EST) {
                    OutlinedTextField(
                        value = marginText,
                        onValueChange = { marginText = it.filter { ch -> ch.isDigit() || ch == '.' } },
                        label = { Text("Approx Margin %") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (previewSale > 0.0) {
                    Text(
                        "Est. Profit per ${item.product.packUnit}: ${FormatUtils.formatInr(approxProfitPack)}",
                        fontWeight = FontWeight.Bold,
                        color = if (approxProfitPack >= 0) ProfitGreen else DangerRed,
                        fontSize = 13.sp
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                onSave(rateText.toDoubleOrNull()?.takeIf { it > 0.0 }, costMode, marginVal)
            }) { Text("Apply") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InvoiceDatePickerField(
    dateMillis: Long,
    onDateSelected: (Long) -> Unit
) {
    var dateText by remember(dateMillis) { mutableStateOf(FormatUtils.formatShortDate(dateMillis)) }
    var showPicker by remember { mutableStateOf(false) }
    val invalid = dateText.isNotBlank() && FormatUtils.parseShortDateToMillis(dateText) == null

    OutlinedTextField(
        value = dateText,
        onValueChange = { raw ->
            dateText = raw.filter { it.isDigit() || it == '/' || it == '-' }.take(10)
            FormatUtils.parseShortDateToMillis(dateText)?.let(onDateSelected)
        },
        label = { Text("Bill Date (DD/MM/YYYY)") },
        singleLine = true,
        isError = invalid,
        trailingIcon = {
            IconButton(onClick = { showPicker = true }) {
                Icon(Icons.Default.CalendarToday, contentDescription = "Pick date", modifier = Modifier.size(18.dp))
            }
        },
        modifier = Modifier.fillMaxWidth()
    )

    if (showPicker) {
        val state = rememberDatePickerState(initialSelectedDateMillis = dateMillis)
        DatePickerDialog(
            onDismissRequest = { showPicker = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { picked ->
                        val cal = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply {
                            timeInMillis = picked
                        }
                        val localCal = java.util.Calendar.getInstance().apply {
                            set(cal.get(java.util.Calendar.YEAR), cal.get(java.util.Calendar.MONTH), cal.get(java.util.Calendar.DAY_OF_MONTH), 12, 0, 0)
                            set(java.util.Calendar.MILLISECOND, 0)
                        }
                        onDateSelected(localCal.timeInMillis)
                    }
                    showPicker = false
                }) { Text("OK") }
            },
            dismissButton = {
                TextButton(onClick = { showPicker = false }) { Text("Cancel") }
            }
        ) {
            DatePicker(state = state)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CheckoutDialog(
    customers: List<PartyWithBalance>,
    grandTotal: Double,
    nextInvoiceNoPreview: String,
    isSaving: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: (Long?, String, String, String, Double, String, Double, String, String?, Long?) -> Unit
) {
    var selectedCustomer by remember { mutableStateOf<PartyEntity?>(null) }
    var billNoText by remember(nextInvoiceNoPreview) { mutableStateOf(nextInvoiceNoPreview) }
    var billDateMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var custName by remember { mutableStateOf("Walk-in Customer") }
    var custPhone by remember { mutableStateOf("") }
    var includeDoctor by remember { mutableStateOf(false) }
    var doctorName by remember { mutableStateOf("") }
    var extraDiscText by remember { mutableStateOf("0") }
    var notesText by remember { mutableStateOf("") }
    var paymentMode by remember { mutableStateOf("CASH") }
    var userEditedPaid by remember { mutableStateOf(false) }
    var paidText by remember { mutableStateOf("%.2f".format(grandTotal)) }
    var dropdownOpen by remember { mutableStateOf(false) }

    val extraDisc = (extraDiscText.toDoubleOrNull() ?: 0.0).coerceIn(0.0, grandTotal)
    val finalTotal = round((grandTotal - extraDisc).coerceAtLeast(0.0))

    LaunchedEffect(finalTotal, paymentMode) {
        if (!userEditedPaid) {
            paidText = if (paymentMode == "CREDIT") "0" else "%.2f".format(finalTotal)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Save & Preview Bill") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = billNoText,
                    onValueChange = { billNoText = it.uppercase() },
                    label = { Text("Bill / Invoice No. (Editable)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                InvoiceDatePickerField(
                    dateMillis = billDateMillis,
                    onDateSelected = { billDateMillis = it }
                )

                ExposedDropdownMenuBox(expanded = dropdownOpen, onExpandedChange = { dropdownOpen = !dropdownOpen }) {
                    OutlinedTextField(
                        value = selectedCustomer?.name ?: "Walk-in / New Customer",
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Customer Party") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(dropdownOpen) },
                        modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable, enabled = true).fillMaxWidth()
                    )
                    ExposedDropdownMenu(expanded = dropdownOpen, onDismissRequest = { dropdownOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("Walk-in Customer") },
                            onClick = {
                                selectedCustomer = null
                                custName = "Walk-in Customer"
                                custPhone = ""
                                dropdownOpen = false
                            }
                        )
                        customers.forEach { c ->
                            DropdownMenuItem(
                                text = { Text(c.party.name) },
                                onClick = {
                                    selectedCustomer = c.party
                                    custName = c.party.name
                                    custPhone = c.party.phone
                                    dropdownOpen = false
                                }
                            )
                        }
                    }
                }
                if (selectedCustomer == null) {
                    OutlinedTextField(
                        value = custName,
                        onValueChange = { custName = it },
                        label = { Text("Patient / Customer Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                OutlinedTextField(
                    value = custPhone,
                    onValueChange = { custPhone = it.filter { ch -> ch.isDigit() || ch == '+' }.take(13) },
                    label = { Text("Customer Mobile / WhatsApp No.") },
                    placeholder = { Text("10-digit mobile number") },
                    leadingIcon = { Icon(Icons.Default.Phone, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    modifier = Modifier.fillMaxWidth()
                )

                // Optional Doctor Name toggle
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Add Doctor Name (Optional)", fontSize = 12.sp, color = InkDark)
                    Switch(
                        checked = includeDoctor,
                        onCheckedChange = {
                            includeDoctor = it
                            if (!it) doctorName = ""
                        }
                    )
                }
                if (includeDoctor) {
                    OutlinedTextField(
                        value = doctorName,
                        onValueChange = { doctorName = it },
                        label = { Text("Doctor Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = extraDiscText,
                        onValueChange = { extraDiscText = it.filter { ch -> ch.isDigit() || ch == '.' } },
                        label = { Text("Extra Disc") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = paidText,
                        onValueChange = {
                            userEditedPaid = true
                            paidText = it.filter { ch -> ch.isDigit() || ch == '.' }
                        },
                        label = { Text("Paid Amt") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf("CASH", "UPI", "CARD", "CREDIT").forEach { mode ->
                        FilterChip(
                            selected = paymentMode == mode,
                            onClick = {
                                paymentMode = mode
                                userEditedPaid = false
                                paidText = if (mode == "CREDIT") "0" else "%.2f".format(finalTotal)
                            },
                            label = { Text(mode, fontSize = 11.sp) }
                        )
                    }
                }
                OutlinedTextField(
                    value = notesText,
                    onValueChange = { notesText = it },
                    label = { Text("Remarks / Notes (Optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    "Net Payable: ${FormatUtils.formatInr(finalTotal)}",
                    fontWeight = FontWeight.Bold,
                    color = TealDark,
                    fontSize = 16.sp
                )
                Text(
                    "Bill will open for preview & edit first. Nothing is shared until you tap Share.",
                    fontSize = 11.sp,
                    color = InkMuted
                )
            }
        },
        confirmButton = {
            Button(
                enabled = !isSaving,
                onClick = {
                    val customNo = billNoText.trim().takeIf { it.isNotBlank() && it != nextInvoiceNoPreview }
                    onConfirm(
                        selectedCustomer?.id,
                        custName,
                        custPhone.trim(),
                        if (includeDoctor) doctorName.trim() else "",
                        extraDisc,
                        paymentMode,
                        (paidText.toDoubleOrNull() ?: finalTotal).coerceIn(0.0, finalTotal),
                        notesText.trim(),
                        customNo,
                        billDateMillis
                    )
                }
            ) {
                Text("Save & Preview Bill")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun InvoicePreviewDialog(
    storeProfile: StoreProfile,
    preview: InvoicePreviewState,
    onDismiss: () -> Unit,
    onUpdateInvoice: (
        invoiceNumber: String,
        invoiceDateMillis: Long,
        customerName: String,
        customerPhone: String,
        doctorName: String,
        paymentMode: String,
        paidAmount: Double,
        notes: String
    ) -> Unit = { _, _, _, _, _, _, _, _ -> },
    onShareWhatsAppDirect: () -> Unit,
    onShareA3Pdf: () -> Unit,
    onShareA4Pdf: () -> Unit,
    onPrintA4: () -> Unit,
    onShareThermal58: () -> Unit,
    onShareThermal80: () -> Unit,
    onShareWhatsAppText: () -> Unit,
    onRepeatBill: () -> Unit = {},
    onCreateSaleReturn: (returnUnitsByItemId: Map<Long, Int>, refundMode: String, notes: String) -> Unit = { _, _, _ -> }
) {
    val inv = preview.invoice
    val receiptText = remember(preview, storeProfile) {
        ThermalReceiptFormatter.formatReceipt(storeProfile, inv, preview.items, 32)
    }
    var showQr by remember { mutableStateOf(false) }
    var isEditing by remember { mutableStateOf(false) }
    var showReturnDialog by remember { mutableStateOf(false) }

    // Editable fields synced when switching previewed invoice
    var editInvNo by remember(inv.id, inv.invoiceNumber) { mutableStateOf(inv.invoiceNumber) }
    var editDateMillis by remember(inv.id, inv.invoiceDateMillis) { mutableLongStateOf(inv.invoiceDateMillis) }
    var editCustName by remember(inv.id, inv.customerName) { mutableStateOf(inv.customerName) }
    var editCustPhone by remember(inv.id, inv.customerPhone) { mutableStateOf(inv.customerPhone) }
    var editDoctor by remember(inv.id, inv.doctorName) { mutableStateOf(inv.doctorName) }
    var editPayMode by remember(inv.id, inv.paymentMode) { mutableStateOf(inv.paymentMode) }
    var editPaidText by remember(inv.id, inv.paidAmount) { mutableStateOf("%.2f".format(inv.paidAmount)) }
    var editNotes by remember(inv.id, inv.notes) { mutableStateOf(inv.notes) }

    val qrBitmap by produceState<android.graphics.Bitmap?>(
        initialValue = null,
        key1 = showQr,
        key2 = storeProfile.upiId,
        key3 = inv.totalAmount
    ) {
        value = if (showQr && storeProfile.upiId.isNotBlank()) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                runCatching {
                    val uri = UpiQrGenerator.buildUpiUri(
                        upiId = storeProfile.upiId,
                        payeeName = storeProfile.storeName,
                        amount = inv.totalAmount,
                        note = "Bill ${inv.invoiceNumber}"
                    )
                    UpiQrGenerator.generateQrBitmap(uri, 420)
                }.getOrNull()
            }
        } else null
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (isEditing) "Edit Bill" else "Invoice ${inv.invoiceNumber}",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
                if (!isEditing) {
                    StatusBadge(
                        "Profit ${FormatUtils.formatInr(inv.grossProfitAmount)}",
                        ProfitGreen,
                        ProfitGreenBg
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isEditing) {
                    OutlinedTextField(
                        value = editInvNo,
                        onValueChange = { editInvNo = it.uppercase() },
                        label = { Text("Bill / Invoice Number") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    InvoiceDatePickerField(
                        dateMillis = editDateMillis,
                        onDateSelected = { editDateMillis = it }
                    )
                    OutlinedTextField(
                        value = editCustName,
                        onValueChange = { editCustName = it },
                        label = { Text("Patient / Customer Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editCustPhone,
                        onValueChange = { editCustPhone = it.filter { ch -> ch.isDigit() || ch == '+' }.take(13) },
                        label = { Text("Mobile / WhatsApp Number") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editDoctor,
                        onValueChange = { editDoctor = it },
                        label = { Text("Doctor Name (leave blank to hide)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf("CASH", "UPI", "CARD", "CREDIT").forEach { mode ->
                            FilterChip(
                                selected = editPayMode == mode,
                                onClick = {
                                    editPayMode = mode
                                    editPaidText = if (mode == "CREDIT") "0" else "%.2f".format(inv.totalAmount)
                                },
                                label = { Text(mode, fontSize = 11.sp) }
                            )
                        }
                    }
                    OutlinedTextField(
                        value = editPaidText,
                        onValueChange = { editPaidText = it.filter { ch -> ch.isDigit() || ch == '.' } },
                        label = { Text("Paid Amount (₹) • Total ${FormatUtils.formatInr(inv.totalAmount)}") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editNotes,
                        onValueChange = { editNotes = it },
                        label = { Text("Remarks / Notes (Optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    if (showQr) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color.White,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                val bmp = qrBitmap
                                if (bmp != null) {
                                    val imageBitmap = remember(bmp) { bmp.asImageBitmap() }
                                    Image(
                                        bitmap = imageBitmap,
                                        contentDescription = "UPI QR",
                                        modifier = Modifier.size(180.dp)
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    Text("Scan to Pay ${FormatUtils.formatInr(inv.totalAmount)}", fontWeight = FontWeight.Bold, color = InkDark)
                                    Text(storeProfile.upiId, fontSize = 11.sp, color = InkMuted)
                                } else if (storeProfile.upiId.isNotBlank()) {
                                    CircularProgressIndicator(modifier = Modifier.size(28.dp), color = TealPrimary, strokeWidth = 2.5.dp)
                                    Spacer(Modifier.height(6.dp))
                                    Text("Generating UPI QR...", fontSize = 12.sp, color = InkMuted)
                                } else {
                                    Text("Set your UPI ID in Settings → Store Profile to show a scannable payment QR.", fontSize = 12.sp, color = InkMuted)
                                }
                            }
                        }
                    } else {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = AppBg,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = receiptText,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 9.sp,
                                lineHeight = 12.sp,
                                color = InkDark,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }

                    // Explicit Edit Bill & Return / Credit Note buttons
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { isEditing = true },
                            modifier = Modifier.weight(1.3f),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                        ) {
                            Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Edit Bill", fontWeight = FontWeight.SemiBold, fontSize = 12.sp, maxLines = 1)
                        }
                        if (!inv.invoiceNumber.startsWith("CN-", ignoreCase = true) && preview.items.any { it.qtyUnits > 0 }) {
                            OutlinedButton(
                                onClick = { showReturnDialog = true },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = DangerRed)
                            ) {
                                Icon(Icons.Default.AssignmentReturn, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Return", fontWeight = FontWeight.SemiBold, fontSize = 12.sp, maxLines = 1)
                            }
                        }
                    }

                    // Explicit Share buttons — only share when the user taps!
                    Button(
                        onClick = onShareWhatsAppDirect,
                        colors = ButtonDefaults.buttonColors(containerColor = ProfitGreen),
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (inv.customerPhone.isNotBlank()) "Share WhatsApp → ${inv.customerPhone}"
                            else "Share on WhatsApp",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(onClick = onShareA3Pdf, modifier = Modifier.weight(1.1f), contentPadding = PaddingValues(6.dp)) {
                            Text("A3 Land.", fontSize = 11.sp, maxLines = 1)
                        }
                        OutlinedButton(onClick = onShareA4Pdf, modifier = Modifier.weight(0.95f), contentPadding = PaddingValues(6.dp)) {
                            Text("A4 PDF", fontSize = 11.sp, maxLines = 1)
                        }
                        OutlinedButton(onClick = onPrintA4, modifier = Modifier.weight(0.85f), contentPadding = PaddingValues(6.dp)) {
                            Text("Print", fontSize = 11.sp, maxLines = 1)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(onClick = { showQr = !showQr }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(6.dp)) {
                            Text(if (showQr) "Receipt" else "UPI QR", fontSize = 11.sp)
                        }
                        OutlinedButton(onClick = onShareThermal58, modifier = Modifier.weight(0.8f), contentPadding = PaddingValues(6.dp)) {
                            Text("58mm", fontSize = 11.sp)
                        }
                        OutlinedButton(onClick = onShareThermal80, modifier = Modifier.weight(0.8f), contentPadding = PaddingValues(6.dp)) {
                            Text("80mm", fontSize = 11.sp)
                        }
                        OutlinedButton(onClick = onRepeatBill, modifier = Modifier.weight(1f), contentPadding = PaddingValues(6.dp)) {
                            Text("Repeat", fontSize = 11.sp)
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (isEditing) {
                Button(onClick = {
                    onUpdateInvoice(
                        editInvNo,
                        editDateMillis,
                        editCustName,
                        editCustPhone,
                        editDoctor,
                        editPayMode,
                        (editPaidText.toDoubleOrNull() ?: inv.paidAmount).coerceIn(0.0, inv.totalAmount),
                        editNotes
                    )
                    isEditing = false
                }) { Text("Save Changes") }
            } else {
                TextButton(onClick = onDismiss) { Text("Done") }
            }
        },
        dismissButton = {
            if (isEditing) {
                TextButton(onClick = { isEditing = false }) { Text("Cancel") }
            }
        }
    )

    if (showReturnDialog) {
        val retMap = remember(inv.id) { mutableStateMapOf<Long, Int>() }
        var refundMode by remember(inv.id) { mutableStateOf(if (inv.paymentMode == "CREDIT") "CREDIT" else inv.paymentMode) }
        var retNotes by remember(inv.id) { mutableStateOf("") }

        AlertDialog(
            onDismissRequest = { showReturnDialog = false },
            title = { Text("Sale Return / Credit Note", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "Select units returned against ${inv.invoiceNumber}. Stock goes back to the batch & Daybook/Profit adjust automatically.",
                        fontSize = 11.sp,
                        color = InkMuted
                    )
                    preview.items.filter { it.qtyUnits > 0 }.forEach { item ->
                        val cur = retMap[item.id] ?: 0
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(item.productName, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                                Text("Sold: ${item.qtyUnits} units • B:${item.batchNumber}", fontSize = 10.sp, color = InkMuted)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(
                                    onClick = { retMap[item.id] = (cur - 1).coerceAtLeast(0) },
                                    contentPadding = PaddingValues(0.dp),
                                    modifier = Modifier.size(30.dp)
                                ) { Text("-", fontWeight = FontWeight.Bold, color = DangerRed) }
                                Text("$cur", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                TextButton(
                                    onClick = { retMap[item.id] = (cur + 1).coerceAtMost(item.qtyUnits) },
                                    contentPadding = PaddingValues(0.dp),
                                    modifier = Modifier.size(30.dp)
                                ) { Text("+", fontWeight = FontWeight.Bold, color = TealPrimary) }
                            }
                        }
                        HorizontalDivider(color = BorderLight)
                    }
                    Text("Refund Mode:", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                        listOf("CASH", "UPI", "CARD", "CREDIT").forEach { mode ->
                            FilterChip(
                                selected = refundMode == mode,
                                onClick = { refundMode = mode },
                                label = { Text(mode, fontSize = 11.sp) }
                            )
                        }
                    }
                    OutlinedTextField(
                        value = retNotes,
                        onValueChange = { retNotes = it },
                        label = { Text("Return Reason (Optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = retMap.values.any { it > 0 },
                    colors = ButtonDefaults.buttonColors(containerColor = DangerRed),
                    onClick = {
                        showReturnDialog = false
                        onCreateSaleReturn(retMap.toMap(), refundMode, retNotes.trim())
                    }
                ) { Text("Create Credit Note") }
            },
            dismissButton = {
                TextButton(onClick = { showReturnDialog = false }) { Text("Cancel") }
            }
        )
    }
}

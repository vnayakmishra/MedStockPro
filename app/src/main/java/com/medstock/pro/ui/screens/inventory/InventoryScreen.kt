package com.medstock.pro.ui.screens.inventory

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.medstock.pro.data.model.ProductWithBatches
import com.medstock.pro.domain.util.ExpiryBucket
import com.medstock.pro.domain.util.FormatUtils
import com.medstock.pro.ui.components.EmptyState
import com.medstock.pro.ui.components.ExpiryBadge
import com.medstock.pro.ui.components.MedCard
import com.medstock.pro.ui.components.StatusBadge
import com.medstock.pro.ui.theme.*

private enum class StockFilter(val label: String) {
    ALL("All"),
    MEDICINES("Medicines"),
    COSMETICS("Cosmetics"),
    LOW("Low Stock"),
    EXPIRING("Expiring Soon"),
    EXPIRED("Expired"),
    OUT("Out of Stock")
}

private val cosmeticCategories = setOf(
    "Cosmetics", "Skincare", "Haircare", "Personal Care", "Baby Care", "Perfume / Deo"
)

@Composable
fun InventoryScreen(
    inventory: List<ProductWithBatches>,
    catalogueCount: Int = 0,
    onOpenLiveScan: () -> Unit,
    onScanBarcode: () -> Unit,
    onScanBill: () -> Unit,
    onOpenCatalogue: () -> Unit = {},
    onAddProduct: () -> Unit,
    onEditProduct: (Long) -> Unit,
    onAddToBill: (ProductWithBatches) -> Unit,
    onOpenExpiry: () -> Unit
) {
    var search by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(StockFilter.ALL) }
    var showMoreMenu by remember { mutableStateOf(false) }
    val pageSize = 60
    var visibleLimit by remember { mutableIntStateOf(pageSize) }

    var substitutesTarget by remember { mutableStateOf<ProductWithBatches?>(null) }

    LaunchedEffect(search, filter) {
        visibleLimit = pageSize
    }

    substitutesTarget?.let { target ->
        val matches = remember(target, inventory) {
            com.medstock.pro.domain.util.PharmacyProUtils.findSubstitutes(target.product, inventory)
        }
        AlertDialog(
            onDismissRequest = { substitutesTarget = null },
            title = {
                Column {
                    Text("Substitutes — ${target.product.name}", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Text(target.product.genericName, fontSize = 11.sp, color = TealDark)
                }
            },
            text = {
                if (matches.isEmpty()) {
                    Text("No other products with matching salt/composition found in your stock.", fontSize = 13.sp, color = InkMuted)
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(matches, key = { it.pwb.product.id }) { m ->
                            val inStock = m.pwb.totalUnits > 0
                            Surface(
                                color = if (inStock) MintSurface else DangerRedBg,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(m.pwb.product.name, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = InkDark)
                                        Text(
                                            "Salt: ${m.matchedSalts} (${m.matchScore}% match)",
                                            fontSize = 10.sp,
                                            color = TealDark
                                        )
                                        Text(
                                            buildList {
                                                if (m.mrpPerPack > 0) add("MRP ₹${"%.2f".format(m.mrpPerPack)}")
                                                if (m.marginPercent > 0) add("Margin ${FormatUtils.formatPercent(m.marginPercent)}")
                                                add(
                                                    if (inStock) FormatUtils.formatPackQty(m.pwb.totalUnits, m.pwb.product.unitsPerPack, m.pwb.product.packUnit)
                                                    else "Out of Stock"
                                                )
                                            }.joinToString(" • "),
                                            fontSize = 10.5.sp,
                                            color = if (inStock) ProfitGreen else DangerRed
                                        )
                                    }
                                    if (inStock) {
                                        Spacer(Modifier.width(6.dp))
                                        Button(
                                            onClick = {
                                                onAddToBill(m.pwb)
                                                substitutesTarget = null
                                            },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                            modifier = Modifier.height(30.dp),
                                            colors = ButtonDefaults.buttonColors(containerColor = ProfitGreen)
                                        ) {
                                            Text("+ Bill", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { substitutesTarget = null }) { Text("Close") }
            }
        )
    }

    val filtered by produceState(initialValue = inventory, key1 = inventory, key2 = search, key3 = filter) {
        val q = search.trim().lowercase()
        value = if (q.isEmpty() && filter == StockFilter.ALL) {
            inventory
        } else {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                inventory.filter { pwb ->
                    val matchesSearch = q.isEmpty() ||
                        pwb.product.name.lowercase().contains(q) ||
                        pwb.product.genericName.lowercase().contains(q) ||
                        pwb.product.manufacturer.lowercase().contains(q) ||
                        pwb.product.category.lowercase().contains(q) ||
                        (pwb.product.barcode?.contains(q) == true) ||
                        pwb.batches.any { it.batchNumber.lowercase().contains(q) }

                    val matchesFilter = when (filter) {
                        StockFilter.ALL -> true
                        StockFilter.MEDICINES -> pwb.product.category !in cosmeticCategories
                        StockFilter.COSMETICS -> pwb.product.category in cosmeticCategories
                        StockFilter.LOW -> pwb.isLowStock
                        StockFilter.EXPIRING -> pwb.worstExpiryBucket in listOf(ExpiryBucket.DAYS_30, ExpiryBucket.DAYS_60, ExpiryBucket.DAYS_90)
                        StockFilter.EXPIRED -> pwb.worstExpiryBucket == ExpiryBucket.EXPIRED && pwb.totalUnits > 0
                        StockFilter.OUT -> pwb.isOutOfStock
                    }
                    matchesSearch && matchesFilter
                }
            }
        }
    }

    val visibleItems = remember(filtered, visibleLimit) {
        if (filtered.size <= visibleLimit) filtered else filtered.take(visibleLimit)
    }

    Scaffold(
        containerColor = AppBg,
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onAddProduct,
                containerColor = TealPrimary,
                contentColor = androidx.compose.ui.graphics.Color.White,
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text("Add Item") }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Medical & Cosmetics Stock", style = MaterialTheme.typography.titleLarge)
                    Text("${inventory.size} items • ${inventory.sumOf { it.activeBatches.size }} active batches", style = MaterialTheme.typography.bodySmall)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalIconButton(onClick = onOpenLiveScan) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = "Smart Scan", tint = TealDark)
                    }
                    Box {
                        IconButton(onClick = { showMoreMenu = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = "More stock actions", tint = InkDark)
                        }
                        DropdownMenu(expanded = showMoreMenu, onDismissRequest = { showMoreMenu = false }) {
                            DropdownMenuItem(
                                text = { Text(if (catalogueCount > 0) "Preloaded Catalogue ($catalogueCount)" else "Preloaded Catalogue") },
                                leadingIcon = { Icon(Icons.AutoMirrored.Filled.MenuBook, contentDescription = null, tint = TealPrimary) },
                                onClick = { showMoreMenu = false; onOpenCatalogue() }
                            )
                            DropdownMenuItem(
                                text = { Text("Import Bill (Photo/PDF/CSV)") },
                                leadingIcon = { Icon(Icons.Default.DocumentScanner, contentDescription = null, tint = InfoBlue) },
                                onClick = { showMoreMenu = false; onScanBill() }
                            )
                            DropdownMenuItem(
                                text = { Text("Barcode-Only Scan") },
                                leadingIcon = { Icon(Icons.Default.QrCodeScanner, contentDescription = null, tint = TealPrimary) },
                                onClick = { showMoreMenu = false; onScanBarcode() }
                            )
                            DropdownMenuItem(
                                text = { Text("Expiry Tracker") },
                                leadingIcon = { Icon(Icons.Default.EventBusy, contentDescription = null, tint = WarnAmber) },
                                onClick = { showMoreMenu = false; onOpenExpiry() }
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text("Search name, salt, batch, barcode...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (search.isNotEmpty()) {
                        IconButton(onClick = { search = "" }) {
                            Icon(Icons.Default.Clear, contentDescription = "Clear")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = CardBg,
                    unfocusedContainerColor = CardBg,
                    focusedBorderColor = TealPrimary,
                    unfocusedBorderColor = BorderLight
                )
            )

            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                StockFilter.entries.forEach { f ->
                    FilterChip(
                        selected = filter == f,
                        onClick = { filter = f },
                        label = { Text(f.label, fontSize = 12.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MintSurface,
                            selectedLabelColor = TealDark
                        )
                    )
                }
                AssistChip(
                    onClick = onOpenCatalogue,
                    label = { Text(if (catalogueCount > 0) "Catalogue ($catalogueCount)" else "Catalogue / List", fontSize = 12.sp) },
                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.MenuBook, contentDescription = null, modifier = Modifier.size(16.dp), tint = TealPrimary) }
                )
                AssistChip(
                    onClick = onOpenExpiry,
                    label = { Text("Expiry View", fontSize = 12.sp) },
                    leadingIcon = { Icon(Icons.Default.EventBusy, contentDescription = null, modifier = Modifier.size(16.dp), tint = WarnAmber) }
                )
            }

            Spacer(Modifier.height(8.dp))
            if (filtered.isEmpty()) {
                EmptyState(
                    icon = Icons.Default.Medication,
                    title = "No medicines found",
                    subtitle = "Scan a medicine barcode or scan a wholesale bill to stock items quickly.",
                    actionLabel = "Scan Barcode",
                    onAction = onScanBarcode
                )
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 84.dp)
                ) {
                    items(visibleItems, key = { it.product.id }) { pwb ->
                        InventoryProductCard(
                            pwb = pwb,
                            onEdit = { onEditProduct(pwb.product.id) },
                            onAddToBill = { onAddToBill(pwb) },
                            onFindSubstitutes = { substitutesTarget = pwb }
                        )
                    }
                    if (filtered.size > visibleItems.size) {
                        item(key = "load_more_inventory") {
                            OutlinedButton(
                                onClick = { visibleLimit += pageSize },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Load More (showing ${visibleItems.size} of ${filtered.size})")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InventoryProductCard(
    pwb: ProductWithBatches,
    onEdit: () -> Unit,
    onAddToBill: () -> Unit,
    onFindSubstitutes: () -> Unit
) {
    val p = pwb.product
    val fefo = pwb.fefoBatch
    MedCard(onClick = onEdit) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(p.name, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = InkDark)
                    if (p.scheduleType != "OTC") {
                        Spacer(Modifier.width(6.dp))
                        StatusBadge("Sch ${p.scheduleType}", WarnAmber, WarnAmberBg)
                    }
                }
                if (p.genericName.isNotBlank()) {
                    Text(p.genericName, fontSize = 12.sp, color = InkMuted)
                }
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${p.manufacturer.ifBlank { p.category }} • GST ${FormatUtils.formatPercent(p.gstPercent)}",
                        fontSize = 11.sp,
                        color = InkMuted
                    )
                    if (p.rackLocation.isNotBlank()) {
                        StatusBadge("Rack ${p.rackLocation}", InfoBlue, InfoBlueBg)
                    }
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    FormatUtils.formatPackQty(pwb.totalUnits, p.unitsPerPack, p.packUnit),
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = when {
                        pwb.isOutOfStock -> DangerRed
                        pwb.isLowStock -> WarnAmber
                        else -> TealDark
                    }
                )
                if (pwb.totalUnits > 0) {
                    Spacer(Modifier.height(4.dp))
                    ExpiryBadge(
                        bucket = pwb.worstExpiryBucket,
                        label = "Exp ${pwb.earliestExpiryLabel}"
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        HorizontalDivider(color = BorderLight)
        Spacer(Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            if (fefo != null) {
                val effCost = fefo.purchaseRatePerPack * (1.0 + fefo.gstPercent / 100.0)
                val marginPct = if (fefo.mrpPerPack > 0) ((fefo.mrpPerPack - effCost) / fefo.mrpPerPack) * 100.0 else 0.0
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "PTR ₹${"%.2f".format(fefo.purchaseRatePerPack)} • MRP ₹${"%.2f".format(fefo.mrpPerPack)}",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = InkDark
                    )
                    Text(
                        "Batch ${fefo.batchNumber} • Margin ${FormatUtils.formatPercent(marginPct)} (${pwb.activeBatches.size} batch${if (pwb.activeBatches.size == 1) "" else "es"})",
                        fontSize = 11.sp,
                        color = ProfitGreen
                    )
                }
            } else {
                Text("No active stock batch", fontSize = 12.sp, color = DangerRed, modifier = Modifier.weight(1f))
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (p.genericName.isNotBlank()) {
                    OutlinedButton(
                        onClick = onFindSubstitutes,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Icon(Icons.Default.SwapHoriz, contentDescription = "Find Substitutes", modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(3.dp))
                        Text("Alt", fontSize = 11.sp)
                    }
                }
                if (pwb.totalUnits > 0) {
                    FilledTonalButton(
                        onClick = onAddToBill,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier.height(34.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = MintSurface,
                            contentColor = TealDark
                        )
                    ) {
                        Icon(Icons.Default.AddShoppingCart, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Bill", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

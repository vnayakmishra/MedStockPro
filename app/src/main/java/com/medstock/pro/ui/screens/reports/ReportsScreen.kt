package com.medstock.pro.ui.screens.reports

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.medstock.pro.data.local.entity.PurchaseInvoiceEntity
import com.medstock.pro.data.local.entity.SaleInvoiceEntity
import com.medstock.pro.data.local.entity.SaleItemEntity
import com.medstock.pro.data.model.DailyProfitPoint
import com.medstock.pro.data.model.TopProductStat
import com.medstock.pro.domain.util.FormatUtils
import com.medstock.pro.ui.components.EmptyState
import com.medstock.pro.ui.components.MedCard
import com.medstock.pro.ui.components.MetricCard
import com.medstock.pro.ui.theme.*

private enum class ReportRange(val label: String, val days: Int?) {
    TODAY("Today", 0),
    WEEK("7 Days", 7),
    MONTH("30 Days", 30),
    ALL("All Time", null)
}

@Composable
fun ReportsScreen(
    sales: List<SaleInvoiceEntity>,
    saleItems: List<SaleItemEntity>,
    purchases: List<PurchaseInvoiceEntity>,
    inventory: List<com.medstock.pro.data.model.ProductWithBatches> = emptyList(),
    onExportSalesCsv: () -> Unit,
    onExportInventoryCsv: () -> Unit,
    onExportGstr1: (List<SaleInvoiceEntity>) -> Unit = {},
    onExportScheduleRegister: (List<SaleInvoiceEntity>) -> Unit = {},
    onOpenInvoice: (SaleInvoiceEntity) -> Unit
) {
    var range by remember { mutableStateOf(ReportRange.TODAY) }
    var showScheduleDialog by remember { mutableStateOf(false) }

    val cutoff = remember(range) {
        when (val d = range.days) {
            null -> 0L
            0 -> FormatUtils.startOfDayMillis(0)
            else -> FormatUtils.startOfDayMillis(-d)
        }
    }

    val filteredSales = remember(sales, cutoff) { sales.filter { it.invoiceDateMillis >= cutoff } }
    val filteredSaleIds = remember(filteredSales) { filteredSales.map { it.id }.toSet() }
    val filteredPurchases = remember(purchases, cutoff) { purchases.filter { it.invoiceDateMillis >= cutoff } }
    val daybook = remember(filteredSales) { com.medstock.pro.domain.util.PharmacyProUtils.computeDaybook(filteredSales) }
    val gstSlabs = remember(saleItems, filteredSaleIds) {
        com.medstock.pro.domain.util.PharmacyProUtils.computeGstSlabs(saleItems, filteredSaleIds)
    }
    val scheduleRows = remember(filteredSales, saleItems, inventory) {
        val byId = inventory.associate { it.product.id to it.product }
        com.medstock.pro.domain.util.PharmacyProUtils.buildScheduleRegister(filteredSales, saleItems, byId)
    }

    val summary = remember(filteredSales, filteredPurchases) {
        val totalSales = filteredSales.sumOf { it.totalAmount }
        val totalProfit = filteredSales.sumOf { it.grossProfitAmount }
        val totalCost = filteredSales.sumOf { it.totalCostAmount }
        val totalDisc = filteredSales.sumOf { it.discountAmount }
        val outputGst = filteredSales.sumOf { it.gstAmount }
        val inputGst = filteredPurchases.sumOf { it.gstAmount }
        val marginPct = if (totalSales > 0) (totalProfit / totalSales) * 100.0 else 0.0
        arrayOf(totalSales, totalProfit, totalCost, totalDisc, outputGst, inputGst, marginPct)
    }
    val totalSales = summary[0]
    val totalProfit = summary[1]
    val totalCost = summary[2]
    val totalDisc = summary[3]
    val outputGst = summary[4]
    val inputGst = summary[5]
    val marginPct = summary[6]

    val chartPoints = remember(filteredSales) {
        filteredSales
            .groupBy { FormatUtils.formatIsoDayKey(it.invoiceDateMillis) }
            .entries
            .sortedBy { it.key }
            .takeLast(7)
            .map { (_, list) ->
                DailyProfitPoint(
                    label = FormatUtils.formatDayKey(list.first().invoiceDateMillis),
                    sales = list.sumOf { it.totalAmount },
                    profit = list.sumOf { it.grossProfitAmount }
                )
            }
    }

    val topProducts = remember(saleItems, filteredSaleIds) {
        saleItems.filter { it.saleInvoiceId in filteredSaleIds }
            .groupBy { it.productName }
            .map { (name, items) ->
                TopProductStat(
                    productName = name,
                    revenue = items.sumOf { it.lineTotal },
                    profit = items.sumOf { it.lineProfit },
                    unitsSold = items.sumOf { it.qtyUnits }
                )
            }
            .sortedByDescending { it.profit }
            .take(6)
    }

    if (showScheduleDialog) {
        AlertDialog(
            onDismissRequest = { showScheduleDialog = false },
            title = { Text("Schedule H / H1 / X Register (${scheduleRows.size})", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = {
                if (scheduleRows.isEmpty()) {
                    Text("No Schedule H / H1 / X medicines sold in ${range.label}.", fontSize = 13.sp, color = InkMuted)
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(scheduleRows.take(50)) { row ->
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Text("${row.productName} (Sch ${row.scheduleType})", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                Text("Pt: ${row.patientName} • Dr: ${row.doctorName}", fontSize = 11.sp, color = InkDark)
                                Text("${FormatUtils.formatShortDate(row.dateMillis)} • ${row.invoiceNumber} • B:${row.batchNumber} • Qty ${row.qtyUnits}", fontSize = 10.sp, color = InkMuted)
                                HorizontalDivider(modifier = Modifier.padding(top = 6.dp), color = BorderLight)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(enabled = scheduleRows.isNotEmpty(), onClick = {
                    showScheduleDialog = false
                    onExportScheduleRegister(filteredSales)
                }) { Text("Export CSV") }
            },
            dismissButton = {
                TextButton(onClick = { showScheduleDialog = false }) { Text("Close") }
            }
        )
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(AppBg),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Profit, Daybook & GST", style = MaterialTheme.typography.titleLarge)
                    Text("Galla closing, GSTR-1 & Schedule H register", style = MaterialTheme.typography.bodySmall)
                }
                IconButton(onClick = onExportSalesCsv) {
                    Icon(Icons.Default.Download, contentDescription = "Export Sales CSV", tint = TealPrimary)
                }
            }
        }

        item {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ReportRange.entries.forEach { r ->
                    FilterChip(
                        selected = range == r,
                        onClick = { range = r },
                        label = { Text(r.label, fontSize = 12.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MintSurface,
                            selectedLabelColor = TealDark
                        )
                    )
                }
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricCard(
                    title = "Net Sales",
                    value = FormatUtils.formatInrCompact(totalSales),
                    subtitle = "${daybook.invoiceCount} bills" + if (daybook.returnCount > 0) " • ${daybook.returnCount} ret" else "",
                    icon = Icons.Default.Payments,
                    iconTint = TealPrimary,
                    iconBg = MintSurface,
                    modifier = Modifier.weight(1f)
                )
                MetricCard(
                    title = "Gross Profit",
                    value = FormatUtils.formatInrCompact(totalProfit),
                    subtitle = "Margin ${FormatUtils.formatPercent(marginPct)}",
                    icon = Icons.AutoMirrored.Filled.TrendingUp,
                    iconTint = ProfitGreen,
                    iconBg = ProfitGreenBg,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Daily Cash / UPI / Card / Credit Daybook ("Galla Closing")
        item {
            MedCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Daybook / Galla Closing (${range.label})", fontWeight = FontWeight.Bold, color = InkDark)
                    Icon(Icons.Default.AccountBalanceWallet, contentDescription = null, tint = TealPrimary, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.height(8.dp))
                SummaryRow("Cash in Drawer (Net)", FormatUtils.formatInr(daybook.cashCollected), ProfitGreen, bold = true)
                SummaryRow("UPI Collected", FormatUtils.formatInr(daybook.upiCollected), InfoBlue)
                SummaryRow("Card Collected", FormatUtils.formatInr(daybook.cardCollected), TealPrimary)
                SummaryRow("Credit / Udhaar Due", FormatUtils.formatInr(daybook.creditPending), WarnAmber)
                if (daybook.returnsAmount > 0.0) {
                    SummaryRow("Sale Returns (CN-)", "-${FormatUtils.formatInr(daybook.returnsAmount)}", DangerRed)
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp), color = BorderLight)
                SummaryRow("Total Collected (Cash+UPI+Card)", FormatUtils.formatInr(daybook.totalCollected), TealDark, bold = true)
            }
        }

        if (filteredSales.isEmpty() && filteredPurchases.isEmpty()) {
            item {
                EmptyState(
                    icon = Icons.Default.BarChart,
                    title = "No bills in ${range.label}",
                    subtitle = "Create a sale or scan a purchase bill to see profit, daybook and GST insights."
                )
            }
        }

        item {
            MedCard {
                Text("Profit & Loss Summary", fontWeight = FontWeight.Bold, color = InkDark)
                Spacer(Modifier.height(8.dp))
                SummaryRow("Net Revenue", FormatUtils.formatInr(totalSales), InkDark)
                SummaryRow("Cost of Goods Sold (COGS)", "-${FormatUtils.formatInr(totalCost)}", InkMuted)
                SummaryRow("Discounts Given", FormatUtils.formatInr(totalDisc), WarnAmber)
                HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp), color = BorderLight)
                SummaryRow("Net Gross Profit", FormatUtils.formatInr(totalProfit), ProfitGreen, bold = true)
            }
        }

        item {
            MedCard {
                Text("GST Summary (Input vs Output)", fontWeight = FontWeight.Bold, color = InkDark)
                Spacer(Modifier.height(8.dp))
                SummaryRow("Output GST Collected (Sales)", FormatUtils.formatInr(outputGst), InfoBlue)
                SummaryRow("Input GST Paid (Purchases)", FormatUtils.formatInr(inputGst), TealPrimary)
                if (gstSlabs.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    gstSlabs.forEach { s ->
                        SummaryRow(
                            "  Slab ${FormatUtils.formatPercent(s.gstPercent)} (Taxable ${FormatUtils.formatInrCompact(s.taxableAmount)})",
                            "GST ${FormatUtils.formatInr(s.totalGst)}",
                            InkMuted
                        )
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp), color = BorderLight)
                val netGst = outputGst - inputGst
                SummaryRow(
                    if (netGst >= 0) "Net GST Payable" else "GST Input Credit",
                    FormatUtils.formatInr(kotlin.math.abs(netGst)),
                    if (netGst >= 0) DangerRed else ProfitGreen,
                    bold = true
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { onExportGstr1(filteredSales) },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("GSTR-1 / HSN", fontSize = 11.sp, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = { showScheduleDialog = true },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Default.FactCheck, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Sch H (${scheduleRows.size})", fontSize = 11.sp, maxLines = 1)
                    }
                }
            }
        }

        if (chartPoints.isNotEmpty()) {
            item {
                MedCard {
                    Text("Sales vs Profit Trend", fontWeight = FontWeight.Bold, color = InkDark)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        LegendDot("Sales", TealPrimary)
                        LegendDot("Profit", ProfitGreen)
                    }
                    Spacer(Modifier.height(10.dp))
                    SalesProfitBarChart(chartPoints)
                }
            }
        }

        if (topProducts.isNotEmpty()) {
            item {
                Text("Top Profit Medicines", style = MaterialTheme.typography.titleMedium)
            }
            items(topProducts, key = { it.productName }) { stat ->
                MedCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stat.productName, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text("${stat.unitsSold} units sold • Sales ${FormatUtils.formatInr(stat.revenue)}", fontSize = 12.sp, color = InkMuted)
                        }
                        Text(
                            "+${FormatUtils.formatInr(stat.profit)}",
                            fontWeight = FontWeight.Bold,
                            color = ProfitGreen,
                            fontSize = 14.sp
                        )
                    }
                }
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = onExportSalesCsv, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Sales CSV", fontSize = 12.sp)
                }
                OutlinedButton(onClick = onExportInventoryCsv, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Stock CSV", fontSize = 12.sp)
                }
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun SummaryRow(label: String, value: String, color: androidx.compose.ui.graphics.Color, bold: Boolean = false) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, fontSize = 13.sp, color = if (bold) InkDark else InkMuted, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)
        Text(value, fontSize = 13.sp, color = color, fontWeight = if (bold) FontWeight.Bold else FontWeight.SemiBold)
    }
}

@Composable
private fun LegendDot(label: String, color: androidx.compose.ui.graphics.Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .background(color, RoundedCornerShape(3.dp))
        )
        Spacer(Modifier.width(5.dp))
        Text(label, fontSize = 11.sp, color = InkMuted)
    }
}

@Composable
private fun SalesProfitBarChart(points: List<DailyProfitPoint>) {
    val maxVal = (points.maxOfOrNull { maxOf(it.sales, it.profit) } ?: 1.0).coerceAtLeast(1.0)
    Column {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(140.dp)
        ) {
            val count = points.size.coerceAtLeast(1)
            val groupWidth = size.width / count
            val barWidth = (groupWidth * 0.28f).coerceAtLeast(8f)
            val baseHeight = size.height - 6f

            points.forEachIndexed { idx, pt ->
                val centerX = groupWidth * idx + groupWidth / 2f
                val sHeight = ((pt.sales / maxVal) * baseHeight).toFloat().coerceAtLeast(4f)
                val pHeight = ((pt.profit / maxVal) * baseHeight).toFloat().coerceAtLeast(4f)

                drawRoundRect(
                    color = TealPrimary,
                    topLeft = Offset(centerX - barWidth - 2f, baseHeight - sHeight),
                    size = Size(barWidth, sHeight),
                    cornerRadius = CornerRadius(6f, 6f)
                )
                drawRoundRect(
                    color = ProfitGreen,
                    topLeft = Offset(centerX + 2f, baseHeight - pHeight),
                    size = Size(barWidth, pHeight),
                    cornerRadius = CornerRadius(6f, 6f)
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            points.forEach { pt ->
                Text(
                    pt.label,
                    fontSize = 10.sp,
                    color = InkMuted,
                    modifier = Modifier.weight(1f),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
            }
        }
    }
}

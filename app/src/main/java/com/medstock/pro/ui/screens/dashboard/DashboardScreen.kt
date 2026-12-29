package com.medstock.pro.ui.screens.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAddCheck
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.medstock.pro.data.local.entity.SaleInvoiceEntity
import com.medstock.pro.data.model.DashboardMetrics
import com.medstock.pro.data.model.StoreProfile
import com.medstock.pro.domain.util.FormatUtils
import com.medstock.pro.ui.components.MedCard
import com.medstock.pro.ui.components.MetricCard
import com.medstock.pro.ui.components.SectionHeader
import com.medstock.pro.ui.components.StatusBadge
import com.medstock.pro.ui.theme.*

@Composable
fun DashboardScreen(
    storeProfile: StoreProfile,
    metrics: DashboardMetrics,
    recentSales: List<SaleInvoiceEntity>,
    onQuickSaleScan: () -> Unit,
    onOpenLiveScan: () -> Unit,
    onScanBill: () -> Unit,
    onOpenExpiry: () -> Unit,
    onOpenShortbook: () -> Unit,
    onOpenInventoryLow: () -> Unit,
    onOpenParties: () -> Unit,
    onOpenReports: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenInvoice: (SaleInvoiceEntity) -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(AppBg),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Hero Header Banner
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(Brush.linearGradient(listOf(TealPrimary, TealDark)))
                    .padding(18.dp)
            ) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "MEDSTOCK PRO • 100% FREE & OFFLINE",
                                color = MintAccent,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.sp
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                storeProfile.storeName,
                                color = Color.White,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        IconButton(
                            onClick = onOpenSettings,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.16f))
                        ) {
                            Icon(Icons.Default.Settings, contentDescription = "Settings", tint = Color.White)
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text("Today's Sales", color = Color.White.copy(alpha = 0.8f), fontSize = 12.sp)
                            Text(
                                FormatUtils.formatInr(metrics.todaySales),
                                color = Color.White,
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text("${metrics.todayBills} bills today", color = MintAccent, fontSize = 11.sp)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("Today's Profit", color = Color.White.copy(alpha = 0.8f), fontSize = 12.sp)
                            Text(
                                FormatUtils.formatInr(metrics.todayProfit),
                                color = Color(0xFF9AF5C6),
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold
                            )
                            val margin = if (metrics.todaySales > 0) (metrics.todayProfit / metrics.todaySales) * 100 else 0.0
                            Text("Margin ${FormatUtils.formatPercent(margin)}", color = MintAccent, fontSize = 11.sp)
                        }
                    }
                }
            }
        }

        // Clean Non-Overlapping Primary Actions: Quick Sale (Bill) & Smart Scan (Stock-In)
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    onClick = onQuickSaleScan,
                    modifier = Modifier.weight(1.1f),
                    shape = RoundedCornerShape(16.dp),
                    color = ProfitGreen
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.QrCodeScanner, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text("Quick Sale", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1)
                            Text("Scan → Bill", color = Color.White.copy(alpha = 0.9f), fontSize = 11.sp, maxLines = 1)
                        }
                    }
                }
                Surface(
                    onClick = onOpenLiveScan,
                    modifier = Modifier.weight(1.1f),
                    shape = RoundedCornerShape(16.dp),
                    color = InkDark
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = MintAccent, modifier = Modifier.size(24.dp))
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text("Smart Scan", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1)
                            Text("AI Stock-In", color = MintAccent, fontSize = 11.sp, maxLines = 1)
                        }
                    }
                }
            }
        }

        // Secondary Actions (no duplicate Bill / Barcode tiles — Bill lives in bottom nav!)
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                QuickActionTile(
                    title = "Import Bill",
                    subtitle = "Photo / PDF / CSV / XL",
                    icon = Icons.Default.DocumentScanner,
                    tint = InfoBlue,
                    bg = InfoBlueBg,
                    modifier = Modifier.weight(1f),
                    onClick = onScanBill
                )
                QuickActionTile(
                    title = "Shortbook",
                    subtitle = "${metrics.lowStockCount + metrics.outOfStockCount} items short",
                    icon = Icons.AutoMirrored.Filled.PlaylistAddCheck,
                    tint = WarnAmber,
                    bg = WarnAmberBg,
                    modifier = Modifier.weight(1f),
                    onClick = onOpenShortbook
                )
            }
        }

        // Alert Banner if Expired / Expiring / Low Stock
        if (metrics.expiredBatchCount > 0 || metrics.expiringSoonCount > 0 || metrics.lowStockCount > 0) {
            item {
                MedCard(
                    containerColor = if (metrics.expiredBatchCount > 0) DangerRedBg else WarnAmberBg,
                    borderColor = if (metrics.expiredBatchCount > 0) DangerRed.copy(alpha = 0.28f) else WarnAmber.copy(alpha = 0.3f),
                    onClick = onOpenExpiry
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.WarningAmber,
                            contentDescription = null,
                            tint = if (metrics.expiredBatchCount > 0) DangerRed else WarnAmber,
                            modifier = Modifier.size(26.dp)
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Action Needed on Stock",
                                fontWeight = FontWeight.Bold,
                                color = InkDark,
                                fontSize = 14.sp
                            )
                            val parts = buildList {
                                if (metrics.expiredBatchCount > 0) add("${metrics.expiredBatchCount} expired")
                                if (metrics.expiringSoonCount > 0) add("${metrics.expiringSoonCount} expiring soon")
                                if (metrics.lowStockCount > 0) add("${metrics.lowStockCount} low stock")
                            }
                            Text(parts.joinToString(" • "), color = InkMuted, fontSize = 12.sp)
                        }
                        Icon(Icons.Default.ChevronRight, contentDescription = null, tint = InkMuted)
                    }
                }
            }
        }

        // KPI Grid
        item {
            SectionHeader("Business Snapshot", "Full Report", onOpenReports)
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricCard(
                    title = "Stock Value (Cost)",
                    value = FormatUtils.formatInrCompact(metrics.totalStockCost),
                    subtitle = "${metrics.totalProducts} SKUs • MRP ${FormatUtils.formatInrCompact(metrics.totalStockMrp)}",
                    icon = Icons.Default.Inventory2,
                    iconTint = TealPrimary,
                    iconBg = MintSurface,
                    modifier = Modifier.weight(1f),
                    onClick = onOpenInventoryLow
                )
                MetricCard(
                    title = "Month Profit",
                    value = FormatUtils.formatInrCompact(metrics.monthProfit),
                    subtitle = "Sales ${FormatUtils.formatInrCompact(metrics.monthSales)}",
                    icon = Icons.AutoMirrored.Filled.TrendingUp,
                    iconTint = ProfitGreen,
                    iconBg = ProfitGreenBg,
                    modifier = Modifier.weight(1f),
                    onClick = onOpenReports
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricCard(
                    title = "To Pay Suppliers",
                    value = FormatUtils.formatInrCompact(metrics.supplierPayable),
                    subtitle = "Party Payables",
                    icon = Icons.Default.ArrowUpward,
                    iconTint = DangerRed,
                    iconBg = DangerRedBg,
                    modifier = Modifier.weight(1f),
                    onClick = onOpenParties
                )
                MetricCard(
                    title = "To Receive",
                    value = FormatUtils.formatInrCompact(metrics.customerReceivable),
                    subtitle = "Customer Dues",
                    icon = Icons.Default.ArrowDownward,
                    iconTint = InfoBlue,
                    iconBg = InfoBlueBg,
                    modifier = Modifier.weight(1f),
                    onClick = onOpenParties
                )
            }
        }

        // Recent Sales
        item {
            SectionHeader("Recent Bills", "Profit & GST", onOpenReports)
        }

        if (recentSales.isEmpty()) {
            item {
                MedCard {
                    Text("No bills created yet. Tap POS Billing or scan a medicine barcode to start.", color = InkMuted, fontSize = 13.sp)
                }
            }
        } else {
            items(recentSales.take(5), key = { it.id }) { sale ->
                MedCard(onClick = { onOpenInvoice(sale) }) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(sale.invoiceNumber, fontWeight = FontWeight.Bold, color = InkDark, fontSize = 14.sp)
                                Spacer(Modifier.width(8.dp))
                                StatusBadge(
                                    text = sale.paymentStatus,
                                    textColor = when (sale.paymentStatus) {
                                        "PAID" -> ProfitGreen
                                        "PARTIAL" -> WarnAmber
                                        else -> DangerRed
                                    },
                                    bgColor = when (sale.paymentStatus) {
                                        "PAID" -> ProfitGreenBg
                                        "PARTIAL" -> WarnAmberBg
                                        else -> DangerRedBg
                                    }
                                )
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "${sale.customerName} • ${FormatUtils.formatDate(sale.invoiceDateMillis)}",
                                color = InkMuted,
                                fontSize = 12.sp
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(FormatUtils.formatInr(sale.totalAmount), fontWeight = FontWeight.Bold, color = InkDark, fontSize = 15.sp)
                            Text(
                                "Profit ${FormatUtils.formatInr(sale.grossProfitAmount)}",
                                color = ProfitGreen,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun QuickActionTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    tint: Color,
    bg: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = CardBg,
        border = androidx.compose.foundation.BorderStroke(1.dp, BorderLight)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(bg),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column {
                Text(title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = InkDark, maxLines = 1)
                Text(subtitle, fontSize = 11.sp, color = InkMuted, maxLines = 1)
            }
        }
    }
}

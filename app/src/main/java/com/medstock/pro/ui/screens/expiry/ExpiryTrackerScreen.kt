package com.medstock.pro.ui.screens.expiry

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.AssignmentReturn
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.medstock.pro.data.local.entity.PartyEntity
import com.medstock.pro.data.model.ExpiringBatchRow
import com.medstock.pro.data.model.PartyWithBalance
import com.medstock.pro.domain.util.ExpiryBucket
import com.medstock.pro.domain.util.FormatUtils
import com.medstock.pro.ui.components.EmptyState
import com.medstock.pro.ui.components.ExpiryBadge
import com.medstock.pro.ui.components.MedCard
import com.medstock.pro.ui.theme.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExpiryTrackerScreen(
    rows: List<ExpiringBatchRow>,
    suppliers: List<PartyWithBalance>,
    onBack: () -> Unit,
    onExpiryAction: (ExpiringBatchRow, String, Double, Long?, String) -> Unit
) {
    var selectedBucket by remember { mutableStateOf<ExpiryBucket?>(null) }
    var actionTarget by remember { mutableStateOf<Pair<ExpiringBatchRow, String>?>(null) }

    val filtered = remember(rows, selectedBucket) {
        if (selectedBucket == null) rows.filter { it.bucket != ExpiryBucket.SAFE }
        else rows.filter { it.bucket == selectedBucket }
    }

    val riskStats = remember(rows) {
        val atRisk = rows.filter { it.bucket != ExpiryBucket.SAFE }
        Triple(
            rows.count { it.bucket == ExpiryBucket.EXPIRED },
            atRisk.sumOf { it.costValue },
            atRisk.sumOf { it.mrpValue }
        )
    }
    val expiredCount = riskStats.first
    val riskValue = riskStats.second
    val mrpRisk = riskStats.third

    Scaffold(
        containerColor = AppBg,
        topBar = {
            TopAppBar(
                title = { Text("Expiry Tracker") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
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
                .padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(12.dp))
            MedCard(
                containerColor = if (expiredCount > 0) DangerRedBg else WarnAmberBg,
                borderColor = if (expiredCount > 0) DangerRed.copy(alpha = 0.25f) else WarnAmber.copy(alpha = 0.3f)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("Stock Value at Risk (≤ 90 days)", fontSize = 12.sp, color = InkMuted)
                        Text(
                            FormatUtils.formatInr(riskValue),
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (expiredCount > 0) DangerRed else WarnAmber
                        )
                        Text("MRP value: ${FormatUtils.formatInr(mrpRisk)}", fontSize = 11.sp, color = InkMuted)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("$expiredCount Expired", fontWeight = FontWeight.Bold, color = DangerRed, fontSize = 14.sp)
                        Text("${rows.count { it.bucket == ExpiryBucket.DAYS_30 }} ≤ 30d", color = WarnAmber, fontSize = 12.sp)
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = selectedBucket == null,
                    onClick = { selectedBucket = null },
                    label = { Text("All At-Risk") }
                )
                ExpiryBucket.entries.forEach { b ->
                    val count = rows.count { it.bucket == b }
                    FilterChip(
                        selected = selectedBucket == b,
                        onClick = { selectedBucket = b },
                        label = { Text("${b.label} ($count)") }
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            if (filtered.isEmpty()) {
                EmptyState(
                    icon = Icons.Default.Verified,
                    title = "No batches in this expiry bucket",
                    subtitle = "Great! Your pharmacy inventory looks fresh and safe."
                )
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    items(filtered, key = { it.batch.id }, contentType = { "expiry_row" }) { row ->
                        MedCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Top
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(row.product.name, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = InkDark)
                                    Text(
                                        "Batch: ${row.batch.batchNumber} • ${FormatUtils.formatPackQty(row.batch.quantityUnits, row.product.unitsPerPack, row.product.packUnit)}",
                                        fontSize = 12.sp,
                                        color = InkMuted
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        "Cost Value: ${FormatUtils.formatInr(row.costValue)} • MRP: ${FormatUtils.formatInr(row.mrpValue)}",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = InkDark
                                    )
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    ExpiryBadge(row.bucket, "Exp ${row.batch.expiryLabel}")
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        if (row.daysLeft < 0) "${-row.daysLeft}d overdue" else "${row.daysLeft}d left",
                                        fontSize = 11.sp,
                                        color = if (row.daysLeft < 0) DangerRed else WarnAmber,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = { actionTarget = row to "RETURN_TO_SUPPLIER" },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.AssignmentReturn, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Return to Party", fontSize = 12.sp)
                                }
                                OutlinedButton(
                                    onClick = { actionTarget = row to "WRITE_OFF" },
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = DangerRed)
                                ) {
                                    Icon(Icons.Default.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Write Off", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    actionTarget?.let { (row, type) ->
        var recoveryText by remember { mutableStateOf(if (type == "RETURN_TO_SUPPLIER") "%.2f".format(row.costValue) else "0") }
        var selectedSupplier by remember {
            mutableStateOf<PartyEntity?>(
                suppliers.firstOrNull { it.party.id == row.batch.supplierId }?.party ?: suppliers.firstOrNull()?.party
            )
        }
        var notes by remember { mutableStateOf("") }
        var expanded by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { actionTarget = null },
            title = {
                Text(if (type == "RETURN_TO_SUPPLIER") "Return Expired Stock" else "Write Off / Damage Stock")
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${row.product.name} (Batch ${row.batch.batchNumber}, Exp ${row.batch.expiryLabel})", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    if (type == "RETURN_TO_SUPPLIER") {
                        ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = !expanded }) {
                            OutlinedTextField(
                                value = selectedSupplier?.name ?: "Select supplier",
                                onValueChange = {},
                                readOnly = true,
                                label = { Text("Supplier Party") },
                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
                                modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable, enabled = true).fillMaxWidth()
                            )
                            ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                                suppliers.forEach { s ->
                                    DropdownMenuItem(
                                        text = { Text(s.party.name) },
                                        onClick = {
                                            selectedSupplier = s.party
                                            expanded = false
                                        }
                                    )
                                }
                            }
                        }
                        OutlinedTextField(
                            value = recoveryText,
                            onValueChange = { recoveryText = it },
                            label = { Text("Debit Note / Credit Amount (₹)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        Text("This will remove remaining stock from batch ${row.batch.batchNumber} and log a loss of ${FormatUtils.formatInr(row.costValue)}.", fontSize = 12.sp, color = InkMuted)
                    }
                    OutlinedTextField(
                        value = notes,
                        onValueChange = { notes = it },
                        label = { Text("Notes (optional)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onExpiryAction(
                            row,
                            type,
                            recoveryText.toDoubleOrNull() ?: 0.0,
                            if (type == "RETURN_TO_SUPPLIER") selectedSupplier?.id else null,
                            notes
                        )
                        actionTarget = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = if (type == "WRITE_OFF") DangerRed else TealPrimary)
                ) {
                    Text("Confirm")
                }
            },
            dismissButton = {
                TextButton(onClick = { actionTarget = null }) { Text("Cancel") }
            }
        )
    }
}

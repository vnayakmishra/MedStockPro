package com.medstock.pro.ui.screens.parties

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.medstock.pro.data.local.entity.PartyEntity
import com.medstock.pro.data.local.entity.PartyTransactionEntity
import com.medstock.pro.data.model.PartyWithBalance
import com.medstock.pro.domain.util.FormatUtils
import com.medstock.pro.domain.util.PdfInvoiceGenerator
import com.medstock.pro.ui.components.EmptyState
import com.medstock.pro.ui.components.MedCard
import com.medstock.pro.ui.components.StatusBadge
import com.medstock.pro.ui.theme.*

@Composable
fun PartiesScreen(
    parties: List<PartyWithBalance>,
    storeName: String = "MedStock Pro",
    onOpenParty: (Long) -> Unit,
    onSaveParty: (PartyEntity) -> Unit,
    onDeleteParty: (PartyEntity) -> Unit
) {
    var tabIndex by remember { mutableIntStateOf(0) } // 0 = Suppliers, 1 = Customers
    var showAddDialog by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<PartyEntity?>(null) }

    val targetType = if (tabIndex == 0) PartyEntity.TYPE_SUPPLIER else PartyEntity.TYPE_CUSTOMER
    val filtered = remember(parties, targetType) { parties.filter { it.party.type == targetType } }
    val totalDue = remember(filtered) { filtered.filter { it.currentBalance > 0 }.sumOf { it.currentBalance } }

    Scaffold(
        containerColor = AppBg,
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showAddDialog = true },
                containerColor = TealPrimary,
                contentColor = androidx.compose.ui.graphics.Color.White,
                icon = { Icon(Icons.Default.PersonAdd, contentDescription = null) },
                text = { Text(if (tabIndex == 0) "Add Supplier" else "Add Customer") }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .imePadding()
                .padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(12.dp))
            Text("Parties & Payments", style = MaterialTheme.typography.titleLarge)
            Text(
                if (tabIndex == 0) "Total Payable to Suppliers: ${FormatUtils.formatInr(totalDue)}"
                else "Total Receivable from Customers: ${FormatUtils.formatInr(totalDue)}",
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (tabIndex == 0) DangerRed else InfoBlue
            )
            Spacer(Modifier.height(10.dp))

            TabRow(
                selectedTabIndex = tabIndex,
                containerColor = CardBg,
                contentColor = TealPrimary
            ) {
                Tab(selected = tabIndex == 0, onClick = { tabIndex = 0 }, text = { Text("Suppliers (${parties.count { it.party.type == PartyEntity.TYPE_SUPPLIER }})") })
                Tab(selected = tabIndex == 1, onClick = { tabIndex = 1 }, text = { Text("Customers (${parties.count { it.party.type == PartyEntity.TYPE_CUSTOMER }})") })
            }

            Spacer(Modifier.height(10.dp))
            if (filtered.isEmpty()) {
                EmptyState(
                    icon = Icons.Default.Groups,
                    title = "No ${if (tabIndex == 0) "suppliers" else "customers"} yet",
                    subtitle = "Add distributors or regular patient/clinic accounts to track credit and payments."
                )
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 84.dp)
                ) {
                    items(filtered, key = { it.party.id }) { pwb ->
                        MedCard(onClick = { onOpenParty(pwb.party.id) }) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(pwb.party.name, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = InkDark)
                                    val sub = buildList {
                                        if (pwb.party.phone.isNotBlank()) add(pwb.party.phone)
                                        if (pwb.party.gstin.isNotBlank()) add("GST: ${pwb.party.gstin}")
                                    }.joinToString(" • ").ifBlank { pwb.party.address.ifBlank { "No phone added" } }
                                    Text(sub, fontSize = 12.sp, color = InkMuted)
                                    if (pwb.lastTxMillis != null) {
                                        Text("Last entry: ${FormatUtils.formatDate(pwb.lastTxMillis)}", fontSize = 11.sp, color = InkMuted)
                                    }
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text(
                                            FormatUtils.formatInr(kotlin.math.abs(pwb.currentBalance)),
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 15.sp,
                                            color = when {
                                                pwb.currentBalance > 0.01 && targetType == PartyEntity.TYPE_SUPPLIER -> DangerRed
                                                pwb.currentBalance > 0.01 -> InfoBlue
                                                else -> ProfitGreen
                                            }
                                        )
                                        StatusBadge(
                                            text = when {
                                                pwb.currentBalance <= 0.01 -> "Settled"
                                                targetType == PartyEntity.TYPE_SUPPLIER -> "To Pay"
                                                else -> "To Receive"
                                            },
                                            textColor = when {
                                                pwb.currentBalance <= 0.01 -> ProfitGreen
                                                targetType == PartyEntity.TYPE_SUPPLIER -> DangerRed
                                                else -> InfoBlue
                                            },
                                            bgColor = when {
                                                pwb.currentBalance <= 0.01 -> ProfitGreenBg
                                                targetType == PartyEntity.TYPE_SUPPLIER -> DangerRedBg
                                                else -> InfoBlueBg
                                            }
                                        )
                                    }
                                    IconButton(onClick = { deleteTarget = pwb.party }) {
                                        Icon(Icons.Default.DeleteOutline, contentDescription = "Delete Party", tint = DangerRed.copy(alpha = 0.78f))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    deleteTarget?.let { party ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete Party?") },
            text = { Text("Remove ${party.name} from your ${if (party.type == PartyEntity.TYPE_SUPPLIER) "suppliers" else "customers"} list?") },
            confirmButton = {
                TextButton(onClick = {
                    deleteTarget = null
                    onDeleteParty(party)
                }) { Text("Delete", color = DangerRed, fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("Cancel") } }
        )
    }

    if (showAddDialog) {
        var name by remember { mutableStateOf("") }
        var phone by remember { mutableStateOf("") }
        var address by remember { mutableStateOf("") }
        var gstin by remember { mutableStateOf("") }
        var dlNo by remember { mutableStateOf("") }
        var opening by remember { mutableStateOf("0") }

        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            title = { Text(if (tabIndex == 0) "Add Supplier / Wholesaler" else "Add Customer / Clinic") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Party Name *") }, singleLine = true)
                    OutlinedTextField(value = phone, onValueChange = { phone = it }, label = { Text("Phone (for WhatsApp)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), singleLine = true)
                    OutlinedTextField(value = address, onValueChange = { address = it }, label = { Text("Address") }, singleLine = true)
                    if (tabIndex == 0) {
                        OutlinedTextField(value = gstin, onValueChange = { gstin = it.uppercase() }, label = { Text("GSTIN") }, singleLine = true)
                        OutlinedTextField(value = dlNo, onValueChange = { dlNo = it.uppercase() }, label = { Text("Drug License No.") }, singleLine = true)
                    }
                    OutlinedTextField(value = opening, onValueChange = { opening = it }, label = { Text("Opening Due Balance (₹)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
                }
            },
            confirmButton = {
                Button(
                    enabled = name.isNotBlank(),
                    onClick = {
                        onSaveParty(
                            PartyEntity(
                                name = name.trim(),
                                type = targetType,
                                phone = phone.trim(),
                                address = address.trim(),
                                gstin = gstin.trim(),
                                drugLicenseNo = dlNo.trim(),
                                openingBalance = opening.toDoubleOrNull() ?: 0.0
                            )
                        )
                        showAddDialog = false
                    }
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showAddDialog = false }) { Text("Cancel") } }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PartyDetailScreen(
    partyWithBalance: PartyWithBalance,
    transactions: List<PartyTransactionEntity>,
    storeName: String,
    onBack: () -> Unit,
    onRecordPayment: (PartyEntity, Double, String, String, String) -> Unit,
    onDeleteParty: (PartyEntity) -> Unit
) {
    val context = LocalContext.current
    val party = partyWithBalance.party
    val isSupplier = party.type == PartyEntity.TYPE_SUPPLIER
    var showPayDialog by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = AppBg,
        topBar = {
            TopAppBar(
                title = { Text(party.name) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                actions = {
                    IconButton(onClick = {
                        val reminder = buildString {
                            appendLine("Ledger Statement from $storeName")
                            appendLine("Party: ${party.name}")
                            appendLine("Current Balance: ${FormatUtils.formatInr(partyWithBalance.currentBalance)} (${if (isSupplier) "Payable" else "Receivable"})")
                            appendLine("---")
                            transactions.take(10).forEach { tx ->
                                appendLine("${FormatUtils.formatShortDate(tx.dateMillis)} | ${tx.txType} | ${FormatUtils.formatInr(tx.amount)}")
                            }
                        }
                        PdfInvoiceGenerator.shareWhatsAppDirect(context, party.phone, reminder)
                    }) {
                        Icon(Icons.Default.Share, contentDescription = "Send on WhatsApp", tint = ProfitGreen)
                    }
                    IconButton(onClick = { showDeleteConfirm = true }) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = "Delete Party", tint = DangerRed)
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
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            MedCard(containerColor = if (isSupplier) DangerRedBg else InfoBlueBg) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(if (isSupplier) "Balance Payable" else "Balance Receivable", fontSize = 12.sp, color = InkMuted)
                        Text(
                            FormatUtils.formatInr(kotlin.math.abs(partyWithBalance.currentBalance)),
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (partyWithBalance.currentBalance > 0) (if (isSupplier) DangerRed else InfoBlue) else ProfitGreen
                        )
                        if (party.phone.isNotBlank()) Text("Ph: ${party.phone}", fontSize = 12.sp, color = InkMuted)
                        if (party.gstin.isNotBlank()) Text("GSTIN: ${party.gstin}", fontSize = 11.sp, color = InkMuted)
                    }
                    Button(onClick = { showPayDialog = true }) {
                        Text(if (isSupplier) "Pay Out" else "Receive")
                    }
                }
            }

            Text("Transaction Ledger (${transactions.size})", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = InkDark)
            if (transactions.isEmpty()) {
                EmptyState(
                    icon = Icons.Default.Receipt,
                    title = "No ledger entries yet",
                    subtitle = "Bills, credit sales, expiry returns, and payments will appear here automatically."
                )
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(transactions, key = { it.id }) { tx ->
                        val isDebit = tx.amount > 0
                        MedCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(tx.txType.replace("_", " "), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                    Text(
                                        "${FormatUtils.formatDate(tx.dateMillis)} • ${tx.paymentMode}${if (tx.referenceNo.isNotBlank()) " • #${tx.referenceNo}" else ""}",
                                        fontSize = 11.sp,
                                        color = InkMuted
                                    )
                                    if (tx.notes.isNotBlank()) Text(tx.notes, fontSize = 11.sp, color = InkMuted)
                                }
                                Text(
                                    (if (isDebit) "+" else "") + FormatUtils.formatInr(tx.amount),
                                    fontWeight = FontWeight.Bold,
                                    color = if (isDebit) DangerRed else ProfitGreen,
                                    fontSize = 14.sp
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete Party?") },
            text = { Text("Remove ${party.name} from your parties list? Existing bills will keep their name safely.") },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteConfirm = false
                    onDeleteParty(party)
                }) { Text("Delete", color = DangerRed, fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") } }
        )
    }

    if (showPayDialog) {
        var amountText by remember {
            mutableStateOf(if (partyWithBalance.currentBalance > 0) "%.2f".format(partyWithBalance.currentBalance) else "")
        }
        var mode by remember { mutableStateOf("UPI") }
        var ref by remember { mutableStateOf("") }
        var notes by remember { mutableStateOf("") }

        AlertDialog(
            onDismissRequest = { showPayDialog = false },
            title = { Text(if (isSupplier) "Record Payment to Supplier" else "Record Payment Received") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = amountText,
                        onValueChange = { amountText = it },
                        label = { Text("Amount (₹)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("UPI", "CASH", "BANK", "CHEQUE").forEach { m ->
                            FilterChip(selected = mode == m, onClick = { mode = m }, label = { Text(m, fontSize = 11.sp) })
                        }
                    }
                    OutlinedTextField(value = ref, onValueChange = { ref = it }, label = { Text("UTR / Ref No.") }, singleLine = true)
                    OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Notes") }, singleLine = true)
                }
            },
            confirmButton = {
                Button(onClick = {
                    val amt = amountText.toDoubleOrNull() ?: 0.0
                    if (amt > 0) {
                        onRecordPayment(party, amt, mode, ref, notes)
                        showPayDialog = false
                    }
                }) { Text("Save Payment") }
            },
            dismissButton = { TextButton(onClick = { showPayDialog = false }) { Text("Cancel") } }
        )
    }
}

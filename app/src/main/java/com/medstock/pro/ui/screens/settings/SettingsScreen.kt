package com.medstock.pro.ui.screens.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import com.medstock.pro.data.model.StoreProfile
import com.medstock.pro.data.sync.SyncSummary
import com.medstock.pro.ui.components.MedCard
import com.medstock.pro.ui.theme.*
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    storeProfile: StoreProfile,
    syncSummary: SyncSummary?,
    onBack: () -> Unit,
    onSaveProfile: (StoreProfile) -> Unit,
    onExportJsonBackup: () -> Unit,
    onImportJsonBackup: (Uri) -> Unit,
    onExportInventoryCsv: () -> Unit,
    onExportSalesCsv: () -> Unit,
    onLoadDemoData: () -> Unit,
    onClearAllData: () -> Unit,
    geminiApiKey: String = "",
    onSaveGeminiApiKey: (String) -> Unit = {}
) {
    var name by remember(storeProfile) { mutableStateOf(storeProfile.storeName) }
    var address by remember(storeProfile) { mutableStateOf(storeProfile.address) }
    var phone by remember(storeProfile) { mutableStateOf(storeProfile.phone) }
    var gstin by remember(storeProfile) { mutableStateOf(storeProfile.gstin) }
    var dlNo by remember(storeProfile) { mutableStateOf(storeProfile.drugLicenseNo) }
    var upiId by remember(storeProfile) { mutableStateOf(storeProfile.upiId) }
    var prefix by remember(storeProfile) { mutableStateOf(storeProfile.invoicePrefix) }
    var alertDays by remember(storeProfile) { mutableStateOf(storeProfile.expiryAlertDays.toString()) }
    var showClearConfirm by remember { mutableStateOf(false) }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onImportJsonBackup(uri)
    }

    Scaffold(
        containerColor = AppBg,
        topBar = {
            TopAppBar(
                title = { Text("Store Settings & Backup") },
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
                .consumeWindowInsets(innerPadding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            MedCard {
                Text("Pharmacy / GST Invoice Header", fontWeight = FontWeight.Bold, color = InkDark)
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Medical Store Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = address, onValueChange = { address = it }, label = { Text("Address") }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = phone, onValueChange = { phone = it }, label = { Text("Phone") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = prefix, onValueChange = { prefix = it.uppercase() }, label = { Text("Bill Prefix") }, singleLine = true, modifier = Modifier.weight(0.7f))
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = gstin, onValueChange = { gstin = it.uppercase() }, label = { Text("GSTIN") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = dlNo, onValueChange = { dlNo = it.uppercase() }, label = { Text("Drug License (20B/21B)") }, singleLine = true, modifier = Modifier.weight(1.4f))
                    OutlinedTextField(value = alertDays, onValueChange = { alertDays = it.filter(Char::isDigit) }, label = { Text("Alert Days") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.weight(0.7f))
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = upiId,
                    onValueChange = { upiId = it.trim() },
                    label = { Text("UPI ID for Free Payment QR (e.g. store@upi)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = {
                        onSaveProfile(
                            storeProfile.copy(
                                storeName = name,
                                address = address,
                                phone = phone,
                                gstin = gstin,
                                drugLicenseNo = dlNo,
                                upiId = upiId,
                                invoicePrefix = prefix,
                                expiryAlertDays = alertDays.toIntOrNull() ?: 60
                            )
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Save Store Profile")
                }
            }

            // Free Offline Backup & Restore
            MedCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Backup, contentDescription = null, tint = TealPrimary)
                    Spacer(Modifier.width(8.dp))
                    Text("Free Offline Backup & Reports", fontWeight = FontWeight.Bold, color = InkDark)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "100% free forever — zero cloud fees or subscriptions. Save JSON backups to your phone, WhatsApp, or Google Drive anytime.",
                    fontSize = 12.sp,
                    color = InkMuted
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onExportJsonBackup, modifier = Modifier.weight(1f)) {
                        Text("Backup JSON", fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = { importLauncher.launch(arrayOf("application/json", "*/*")) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Restore JSON", fontSize = 12.sp)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onExportInventoryCsv, modifier = Modifier.weight(1f)) {
                        Text("Inventory CSV", fontSize = 12.sp)
                    }
                    OutlinedButton(onClick = onExportSalesCsv, modifier = Modifier.weight(1f)) {
                        Text("Sales/Profit CSV", fontSize = 12.sp)
                    }
                }
            }

            // Sync-Ready Architecture Info
            MedCard(containerColor = MintSurface) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.CloudOff, contentDescription = null, tint = TealDark)
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text("Storage Mode: Local SQLite (Free)", fontWeight = FontWeight.Bold, color = TealDark, fontSize = 13.sp)
                        Text(
                            syncSummary?.let { "${it.pendingUploads} records ready for optional future cloud sync." }
                                ?: "Schema includes UUID & timestamp metadata for future sync.",
                            fontSize = 11.sp,
                            color = InkMuted
                        )
                    }
                }
            }

            // In-App Product Intelligence & Learned Corrections
            val context = LocalContext.current
            val kbSnapshot by com.medstock.pro.data.intelligence.ProductIntelligenceStore.snapshot.collectAsState()
            val scope = rememberCoroutineScope()
            var showCorrectionsDialog by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                com.medstock.pro.data.intelligence.ProductIntelligenceStore.ensureLoaded(context)
            }
            MedCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = TealPrimary)
                    Spacer(Modifier.width(8.dp))
                    Text("Smart Scan Learning & Knowledge Cache", fontWeight = FontWeight.Bold, color = InkDark)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "${kbSnapshot.corrections.count { it.enabled }} active learned corrections • ${kbSnapshot.cachedProducts.size} cached products (100% local & reversible).",
                    fontSize = 12.sp,
                    color = InkMuted
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { showCorrectionsDialog = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Manage Learned Corrections (${kbSnapshot.corrections.size})", fontSize = 12.sp)
                }
            }

            // Optional Free AI Bill Scanner (BYO Free Google AI Studio Key — zero cost, falls back offline)
            var apiKeyInput by remember(geminiApiKey) { mutableStateOf(geminiApiKey) }
            MedCard(containerColor = if (geminiApiKey.length >= 15) MintSurface else CardBg) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Psychology, contentDescription = null, tint = TealPrimary)
                    Spacer(Modifier.width(8.dp))
                    Text("Free AI Bill Scanner (Optional)", fontWeight = FontWeight.Bold, color = InkDark)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "Built-in offline scanner works 100% free without internet. For extra accuracy on creased/faded wholesale bills, optionally paste a FREE Gemini API key from aistudio.google.com (stored only on your phone, ₹0 cost).",
                    fontSize = 11.sp,
                    color = InkMuted
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = apiKeyInput,
                    onValueChange = { apiKeyInput = it.trim() },
                    label = { Text("Free Gemini API Key (optional)") },
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { onSaveGeminiApiKey(apiKeyInput) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(if (geminiApiKey.length >= 15) "Update Key" else "Enable Free AI", fontSize = 12.sp)
                    }
                    if (geminiApiKey.isNotBlank() || apiKeyInput.isNotBlank()) {
                        OutlinedButton(
                            onClick = {
                                apiKeyInput = ""
                                onSaveGeminiApiKey("")
                            },
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Clear", fontSize = 12.sp)
                        }
                    }
                }
                if (geminiApiKey.length >= 15) {
                    Spacer(Modifier.height(4.dp))
                    Text("Status: Active (auto-falls back to offline engine if internet is off)", fontSize = 11.sp, color = TealDark, fontWeight = FontWeight.Medium)
                }
            }

            if (showCorrectionsDialog) {
                AlertDialog(
                    onDismissRequest = { showCorrectionsDialog = false },
                    title = { Text("Learned Scan Corrections") },
                    text = {
                        if (kbSnapshot.corrections.isEmpty()) {
                            Text("No corrections learned yet. Edit any OCR-filled field in Smart Scan or Product Editor to teach the scanner.", fontSize = 12.sp, color = InkMuted)
                        } else {
                            Column(
                                modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                kbSnapshot.corrections.forEach { corr ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("${corr.field.label} (×${corr.hitCount})", fontWeight = FontWeight.Bold, fontSize = 11.sp, color = TealDark)
                                            Text("${corr.originalOcr} → ${corr.correctedValue}", fontSize = 11.sp, color = InkDark)
                                            if (!corr.barcode.isNullOrBlank()) {
                                                Text("Barcode: ${corr.barcode}", fontSize = 10.sp, color = InkMuted)
                                            }
                                        }
                                        Switch(
                                            checked = corr.enabled,
                                            onCheckedChange = { checked ->
                                                scope.launch {
                                                    com.medstock.pro.data.intelligence.ProductIntelligenceStore.setCorrectionEnabled(context, corr.id, checked)
                                                }
                                            }
                                        )
                                        IconButton(onClick = {
                                            scope.launch {
                                                com.medstock.pro.data.intelligence.ProductIntelligenceStore.deleteCorrection(context, corr.id)
                                            }
                                        }) {
                                            Icon(Icons.Default.DeleteOutline, contentDescription = "Delete correction", tint = DangerRed, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                    HorizontalDivider(color = BorderLight)
                                }
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { showCorrectionsDialog = false }) { Text("Close") }
                    },
                    dismissButton = if (kbSnapshot.corrections.isNotEmpty()) {
                        {
                            TextButton(onClick = {
                                scope.launch {
                                    com.medstock.pro.data.intelligence.ProductIntelligenceStore.clearAllCorrections(context)
                                }
                            }) { Text("Clear All", color = DangerRed) }
                        }
                    } else null
                )
            }

            // Demo Data Controls
            MedCard {
                Text("Demo & Testing Data", fontWeight = FontWeight.Bold, color = InkDark)
                Spacer(Modifier.height(4.dp))
                Text("Load sample Indian pharmacy medicines, expiring batches, bills, and 7-day sales or wipe clean for real store use.", fontSize = 12.sp, color = InkMuted)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onLoadDemoData, modifier = Modifier.weight(1f)) {
                        Text("Reload Demo", fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = { showClearConfirm = true },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = DangerRed)
                    ) {
                        Text("Clear All Data", fontSize = 12.sp)
                    }
                }
            }
            Text(
                "MedStock Pro v${com.medstock.pro.BuildConfig.VERSION_NAME} • Offline SQLite • Zero Cloud Fees",
                fontSize = 11.sp,
                color = InkMuted,
                modifier = Modifier.align(Alignment.CenterHorizontally)
            )
            Spacer(Modifier.height(16.dp))
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("Clear All Store Data?") },
            text = { Text("This deletes all products, batches, parties, bills, and transactions. Export a JSON backup first if needed.") },
            confirmButton = {
                TextButton(onClick = {
                    showClearConfirm = false
                    onClearAllData()
                }) { Text("Clear Everything", color = DangerRed) }
            },
            dismissButton = { TextButton(onClick = { showClearConfirm = false }) { Text("Cancel") } }
        )
    }
}

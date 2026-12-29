package com.medstock.pro.ui.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.*
import androidx.compose.ui.graphics.vector.ImageVector

enum class BottomTab(val route: String, val label: String, val icon: ImageVector) {
    DASHBOARD("dashboard", "Home", Icons.Default.Dashboard),
    INVENTORY("inventory", "Stock", Icons.Default.Medication),
    BILLING("billing", "Bill", Icons.AutoMirrored.Filled.ReceiptLong),
    PARTIES("parties", "Parties", Icons.Default.Groups),
    REPORTS("reports", "Profit", Icons.Default.BarChart)
}

object Routes {
    const val DASHBOARD = "dashboard"
    const val INVENTORY = "inventory"
    const val BILLING = "billing"
    const val PARTIES = "parties"
    const val REPORTS = "reports"
    const val EXPIRY = "expiry"
    const val SETTINGS = "settings"
    const val BARCODE_SCANNER = "barcode_scanner/{mode}" // mode = INVENTORY | ADD_PRODUCT | BILLING
    const val LIVE_SCANNER = "live_scanner"
    const val SHORTBOOK = "shortbook"
    const val CATALOGUE = "catalogue"
    const val BILL_SCANNER = "bill_scanner"
    const val BILL_REVIEW = "bill_review"
    const val PRODUCT_EDITOR = "product_editor?productId={productId}&barcode={barcode}&batch={batch}&expiry={expiry}"
    const val PARTY_DETAIL = "party_detail/{partyId}"
    const val INVOICE_HISTORY = "invoice_history"

    fun barcodeScanner(mode: String) = "barcode_scanner/$mode"
    fun productEditor(
        productId: Long = 0L,
        barcode: String = "",
        batch: String = "",
        expiry: String = ""
    ): String = "product_editor?productId=$productId&barcode=${android.net.Uri.encode(barcode)}&batch=${android.net.Uri.encode(batch)}&expiry=${android.net.Uri.encode(expiry)}"

    fun partyDetail(partyId: Long) = "party_detail/$partyId"
}

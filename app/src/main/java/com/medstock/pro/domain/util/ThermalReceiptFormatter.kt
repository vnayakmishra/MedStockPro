package com.medstock.pro.domain.util

import com.medstock.pro.data.local.entity.SaleInvoiceEntity
import com.medstock.pro.data.local.entity.SaleItemEntity
import com.medstock.pro.data.model.StoreProfile
import java.util.Locale

/**
 * Generates fixed-width ESC/POS-style plain-text receipts for 58mm (32 cols)
 * and 80mm (48 cols) thermal printers as well as WhatsApp/SMS sharing.
 */
object ThermalReceiptFormatter {

    fun formatReceipt(
        store: StoreProfile,
        invoice: SaleInvoiceEntity,
        items: List<SaleItemEntity>,
        widthCols: Int = 32
    ): String {
        val sb = StringBuilder()
        val line = "-".repeat(widthCols)
        val dblLine = "=".repeat(widthCols)

        fun center(text: String): String {
            val t = text.take(widthCols)
            val pad = ((widthCols - t.length) / 2).coerceAtLeast(0)
            return " ".repeat(pad) + t
        }

        fun leftRight(left: String, right: String): String {
            val space = (widthCols - left.length - right.length).coerceAtLeast(1)
            return left.take((widthCols - right.length - 1).coerceAtLeast(1)) + " ".repeat(space) + right
        }

        sb.appendLine(center(store.storeName.uppercase(Locale.US)))
        if (store.address.isNotBlank()) sb.appendLine(center(store.address))
        if (store.phone.isNotBlank()) sb.appendLine(center("Ph: ${store.phone}"))
        if (store.gstin.isNotBlank()) sb.appendLine(center("GSTIN: ${store.gstin}"))
        if (store.drugLicenseNo.isNotBlank()) sb.appendLine(center("DL: ${store.drugLicenseNo}"))
        sb.appendLine(dblLine)
        sb.appendLine(center("TAX INVOICE / CASH MEMO"))
        sb.appendLine(line)
        sb.appendLine(leftRight("Bill: ${invoice.invoiceNumber}", FormatUtils.formatShortDate(invoice.invoiceDateMillis)))
        sb.appendLine("Pt: ${invoice.customerName.take(widthCols - 4)}")
        if (invoice.customerPhone.isNotBlank()) sb.appendLine("Ph: ${invoice.customerPhone.take(widthCols - 4)}")
        if (invoice.doctorName.isNotBlank()) sb.appendLine("Dr: ${invoice.doctorName.take(widthCols - 4)}")
        sb.appendLine(line)
        sb.appendLine(leftRight("ITEM / BATCH / EXP", "AMOUNT"))
        sb.appendLine(line)

        for (item in items) {
            val qtyLabel = FormatUtils.formatPackQty(item.qtyUnits, item.unitsPerPack, item.packUnit)
            sb.appendLine(item.productName.take(widthCols))
            val meta = "B:${item.batchNumber} E:${item.expiryLabel} $qtyLabel"
            val amt = String.format(Locale.US, "%.2f", item.lineTotal)
            sb.appendLine(leftRight(meta, amt))
        }

        sb.appendLine(line)
        sb.appendLine(leftRight("Sub Total", String.format(Locale.US, "%.2f", invoice.subTotal)))
        if (invoice.discountAmount > 0.0) {
            sb.appendLine(leftRight("Discount", "-${String.format(Locale.US, "%.2f", invoice.discountAmount)}"))
        }
        sb.appendLine(leftRight("Taxable Amt", String.format(Locale.US, "%.2f", invoice.taxableAmount)))
        sb.appendLine(leftRight("CGST", String.format(Locale.US, "%.2f", invoice.cgstAmount)))
        sb.appendLine(leftRight("SGST", String.format(Locale.US, "%.2f", invoice.sgstAmount)))
        if (invoice.roundOff != 0.0) {
            sb.appendLine(leftRight("Round Off", String.format(Locale.US, "%+.2f", invoice.roundOff)))
        }
        sb.appendLine(dblLine)
        sb.appendLine(leftRight("GRAND TOTAL (INR)", String.format(Locale.US, "%.2f", invoice.totalAmount)))
        sb.appendLine(leftRight("Paid (${invoice.paymentMode})", String.format(Locale.US, "%.2f", invoice.paidAmount)))
        val due = invoice.totalAmount - invoice.paidAmount
        if (due > 0.01) {
            sb.appendLine(leftRight("BALANCE DUE", String.format(Locale.US, "%.2f", due)))
        }
        if (invoice.notes.isNotBlank()) {
            sb.appendLine(line)
            sb.appendLine("Note: ${invoice.notes.take(widthCols - 6)}")
        }
        sb.appendLine(dblLine)
        sb.appendLine(center("Get well soon!"))
        sb.appendLine(center("Powered by MedStock Pro"))
        return sb.toString()
    }
}

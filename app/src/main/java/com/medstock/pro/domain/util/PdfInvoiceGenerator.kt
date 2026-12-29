package com.medstock.pro.domain.util

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import androidx.core.content.FileProvider
import com.medstock.pro.data.local.entity.SaleInvoiceEntity
import com.medstock.pro.data.local.entity.SaleItemEntity
import com.medstock.pro.data.model.StoreProfile
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

object PdfInvoiceGenerator {

    private val billDateFmt: ThreadLocal<SimpleDateFormat> = ThreadLocal.withInitial {
        SimpleDateFormat("dd-MMM-yyyy", Locale.ENGLISH)
    }

    /** Ellipsizes text strictly by pixel width so adjacent PDF columns never overlap. */
    private fun fitText(text: String, maxWidth: Float, paint: Paint): String {
        if (text.isEmpty() || maxWidth <= 4f) return ""
        if (paint.measureText(text) <= maxWidth) return text
        val ellipsis = "…"
        val ellW = paint.measureText(ellipsis)
        var end = text.length
        while (end > 0 && paint.measureText(text, 0, end) + ellW > maxWidth) {
            end--
        }
        return if (end > 0) text.substring(0, end).trimEnd() + ellipsis else ""
    }

    /** Pure helper: "BILL OF SUPPLY" when store has no GSTIN or zero GST, else "TAX INVOICE". */
    fun invoiceTitle(storeGstin: String, gstAmount: Double): String =
        if (storeGstin.isBlank() || gstAmount <= 0.004) "BILL OF SUPPLY" else "TAX INVOICE"

    /** Pure helper: clean pack column like "1'S", "10'S", "15'S". */
    fun formatPackLabel(unitsPerPack: Int, packUnit: String): String {
        val u = unitsPerPack.coerceAtLeast(1)
        return when {
            packUnit.equals("Strip", ignoreCase = true) || u > 1 -> "${u}'S"
            packUnit.isNotBlank() -> "1'S"
            else -> "1'S"
        }
    }

    /** Pure helper: clean simple Qty column ("1" for 1 full pack, "2 Tabs" for loose tablets). */
    fun formatSimpleQty(qtyUnits: Int, unitsPerPack: Int, packUnit: String): String {
        val perPack = unitsPerPack.coerceAtLeast(1)
        val full = qtyUnits / perPack
        val loose = qtyUnits % perPack
        return when {
            perPack <= 1 -> "$qtyUnits"
            loose == 0 -> "$full"
            full == 0 -> "$loose Tab${if (loose == 1) "" else "s"}"
            else -> "$full+${loose}T"
        }
    }

    /** Pure helper: "-" when discount is 0%, otherwise "15%". */
    fun formatSimpleDisc(discountPercent: Double): String =
        if (discountPercent <= 0.01) "-" else {
            if (abs(discountPercent - discountPercent.toInt()) < 0.01) "${discountPercent.toInt()}%"
            else String.format(Locale.US, "%.1f%%", discountPercent)
        }

    /** Pure helper: "950.00/0.00" (Paid / Due). */
    fun formatPaidDue(total: Double, paid: Double): String {
        val due = (total - paid).coerceAtLeast(0.0)
        return String.format(Locale.US, "%.2f/%.2f", paid, due)
    }

    /**
     * Generates a clean, crisp LocalWell-style A4 Invoice PDF (no confusing Rate/Unit column).
     */
    fun generateA4InvoicePdf(
        context: Context,
        store: StoreProfile,
        invoice: SaleInvoiceEntity,
        items: List<SaleItemEntity>
    ): File {
        val dir = File(context.cacheDir, "invoices").apply { mkdirs() }
        val safeNo = invoice.invoiceNumber.replace(Regex("""[^A-Za-z0-9_\-]"""), "_")
        val file = File(dir, "INV_${safeNo}_A4.pdf")
        renderCleanBoxedInvoicePdf(
            file = file,
            pageWidth = 595,
            pageHeight = 842,
            isWide = false,
            store = store,
            invoice = invoice,
            items = items
        )
        return file
    }

    /**
     * Generates a spacious ISO A3 Landscape (1191 × 842 pt) LocalWell-style Invoice PDF:
     * Simple bordered box columns: #, DESCRIPTION, PACK, HSN, BATCH, EXP, QTY, MRP, DIS %, AMT.
     * Optional Doctor name, free UPI QR code, exact Round Off, TO PAY, and PAID/DUE.
     */
    fun generateA3LandscapeInvoicePdf(
        context: Context,
        store: StoreProfile,
        invoice: SaleInvoiceEntity,
        items: List<SaleItemEntity>
    ): File {
        val dir = File(context.cacheDir, "invoices").apply { mkdirs() }
        val safeNo = invoice.invoiceNumber.replace(Regex("""[^A-Za-z0-9_\-]"""), "_")
        val file = File(dir, "INV_${safeNo}_A3_Landscape.pdf")
        renderCleanBoxedInvoicePdf(
            file = file,
            pageWidth = 1191,
            pageHeight = 842,
            isWide = true,
            store = store,
            invoice = invoice,
            items = items
        )
        return file
    }

    private fun renderCleanBoxedInvoicePdf(
        file: File,
        pageWidth: Int,
        pageHeight: Int,
        isWide: Boolean,
        store: StoreProfile,
        invoice: SaleInvoiceEntity,
        items: List<SaleItemEntity>
    ) {
        val pdf = PdfDocument()
        val page = pdf.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, 1).create())
        val canvas = page.canvas
        canvas.drawColor(Color.WHITE)

        val border = Color.rgb(25, 25, 25)
        val dark = Color.rgb(15, 23, 30)
        val muted = Color.rgb(80, 90, 100)
        val teal = Color.rgb(13, 124, 102)
        val softHeaderBg = Color.rgb(245, 248, 247)
        val payBarBg = Color.rgb(238, 245, 243)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val m = if (isWide) 28f else 18f
        val left = m
        val right = pageWidth - m
        val contentW = right - left
        val top = m
        val bottom = pageHeight - m

        // Scale typography smoothly between A4 portrait (595) and A3 landscape (1191)
        val s = if (isWide) 1.28f else 0.90f

        // 1. Outer crisp black frame
        paint.color = border
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = if (isWide) 1.4f else 1.1f
        canvas.drawRect(left, top, right, bottom, paint)
        paint.style = Paint.Style.FILL

        // 2. Top 3-Column Header Box
        val headerH = if (isWide) 128f else 108f
        val col1End = left + contentW * (if (isWide) 0.17f else 0.21f)
        val col2End = left + contentW * (if (isWide) 0.62f else 0.63f)
        val headerBottom = top + headerH

        // Title strip inside top-left cell
        val titleStripH = if (isWide) 26f else 20f
        paint.color = softHeaderBg
        canvas.drawRect(left + 1f, top + 1f, col1End, top + titleStripH, paint)
        paint.color = dark
        paint.textSize = 9.0f * s
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        paint.textAlign = Paint.Align.CENTER
        val title = invoiceTitle(store.gstin, invoice.gstAmount)
        canvas.drawText(title, (left + col1End) / 2f, top + titleStripH - (if (isWide) 7f else 5.5f), paint)

        // Clean pharmacy emblem in col1
        val badgeSize = if (isWide) 52f else 38f
        val cx = (left + col1End) / 2f
        val cy = top + titleStripH + (headerH - titleStripH) / 2f
        paint.color = teal
        canvas.drawRoundRect(
            RectF(cx - badgeSize / 2f, cy - badgeSize / 2f, cx + badgeSize / 2f, cy + badgeSize / 2f),
            10f, 10f, paint
        )
        paint.color = Color.WHITE
        paint.textSize = (if (isWide) 24f else 18f)
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText("Rx", cx, cy + (if (isWide) 8f else 6f), paint)
        paint.textAlign = Paint.Align.LEFT

        // Middle column: Store Details
        val storeX = col1End + (if (isWide) 14f else 8f)
        val storeMaxW = col2End - storeX - 8f
        var sy = top + (if (isWide) 24f else 18f)
        paint.color = dark
        paint.textSize = (if (isWide) 18f else 12.2f)
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText(fitText(store.storeName.uppercase(Locale.US), storeMaxW, paint), storeX, sy, paint)
        sy += if (isWide) 18f else 13f

        paint.typeface = Typeface.DEFAULT
        paint.textSize = (if (isWide) 10.5f else 7.8f)
        paint.color = muted
        if (store.address.isNotBlank()) {
            canvas.drawText(fitText(store.address, storeMaxW, paint), storeX, sy, paint)
            sy += if (isWide) 16f else 11.5f
        }
        val infoLabelW = if (isWide) 84f else 54f
        fun storeInfoLine(label: String, value: String) {
            if (value.isBlank()) return
            paint.color = dark
            paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            canvas.drawText(label, storeX, sy, paint)
            paint.typeface = Typeface.DEFAULT
            canvas.drawText(fitText(value, storeMaxW - infoLabelW, paint), storeX + infoLabelW, sy, paint)
            sy += if (isWide) 16f else 11.5f
        }
        storeInfoLine("CONTACT", store.phone)
        storeInfoLine("DRUG LIC", store.drugLicenseNo)
        if (store.gstin.isNotBlank()) storeInfoLine("GSTIN", store.gstin)

        // Right column: Invoice No, Date, Patient, Contact, Doctor (optional)
        val rTopH = if (isWide) 28f else 22f
        paint.color = softHeaderBg
        canvas.drawRect(col2End, top + 1f, right - 1f, top + rTopH, paint)
        paint.color = dark
        paint.textSize = (if (isWide) 12.5f else 9.2f)
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText(
            fitText("Invoice/${invoice.invoiceNumber}", (right - col2End) * 0.62f, paint),
            col2End + (if (isWide) 12f else 7f), top + rTopH - (if (isWide) 8f else 6f), paint
        )
        paint.textAlign = Paint.Align.RIGHT
        paint.fontFeatureSettings = null
        canvas.drawText(
            billDateFmt.get()!!.format(Date(invoice.invoiceDateMillis)),
            right - (if (isWide) 12f else 7f), top + rTopH - (if (isWide) 8f else 6f), paint
        )
        paint.textAlign = Paint.Align.LEFT

        val pX = col2End + (if (isWide) 12f else 7f)
        val pLabelW = if (isWide) 78f else 50f
        val pMaxW = right - pX - 8f
        var py = top + rTopH + (if (isWide) 21f else 15f)
        paint.textSize = (if (isWide) 10.5f else 7.8f)

        fun patientRow(label: String, value: String, boldVal: Boolean = false) {
            paint.color = muted
            paint.typeface = Typeface.DEFAULT
            canvas.drawText(label, pX, py, paint)
            paint.color = dark
            paint.typeface = if (boldVal) Typeface.create(Typeface.DEFAULT, Typeface.BOLD) else Typeface.DEFAULT
            canvas.drawText(fitText(value, pMaxW - pLabelW, paint), pX + pLabelW, py, paint)
            py += if (isWide) 18f else 13f
        }
        patientRow("PATIENT", invoice.customerName.uppercase(Locale.US), boldVal = true)
        patientRow("CONTACT", invoice.customerPhone.ifBlank { "-" })
        if (invoice.doctorName.isNotBlank()) {
            patientRow("DOCTOR", "Dr. ${invoice.doctorName}", boldVal = true)
        }
        patientRow("PAYMENT", "${invoice.paymentMode} (${invoice.paymentStatus})")

        // Header divider lines
        paint.color = border
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1f
        canvas.drawLine(left, headerBottom, right, headerBottom, paint)
        canvas.drawLine(col1End, top, col1End, headerBottom, paint)
        canvas.drawLine(col2End, top, col2End, headerBottom, paint)
        canvas.drawLine(left, top + titleStripH, col1End, top + titleStripH, paint)
        canvas.drawLine(col2End, top + rTopH, right, top + rTopH, paint)
        paint.style = Paint.Style.FILL

        // 3. Clean Item Table Columns — NO confusing Rate/Unit column!
        // Fractions sum cleanly to 1.00
        val colFracs = if (isWide) {
            floatArrayOf(
                0.032f, // #
                0.318f, // DESCRIPTION
                0.065f, // PACK
                0.090f, // HSN
                0.115f, // BATCH
                0.070f, // EXP
                0.075f, // QTY
                0.080f, // MRP
                0.060f, // DIS %
                0.095f  // AMT
            )
        } else {
            floatArrayOf(
                0.045f, // #
                0.295f, // DESCRIPTION
                0.070f, // PACK
                0.100f, // HSN
                0.110f, // BATCH
                0.075f, // EXP
                0.065f, // QTY
                0.085f, // MRP
                0.060f, // DIS %
                0.095f  // AMT
            )
        }
        val headers = arrayOf("#", "DESCRIPTION", "PACK", "HSN", "BATCH", "EXP", "QTY", "MRP", "DIS %", "AMT")
        val colX = FloatArray(colFracs.size + 1)
        colX[0] = left
        for (i in colFracs.indices) colX[i + 1] = colX[i] + contentW * colFracs[i]
        colX[colFracs.size] = right

        val tblHeaderH = if (isWide) 28f else 22f
        val tblHeaderTop = headerBottom + (if (isWide) 4f else 3f)
        val tblHeaderBottom = tblHeaderTop + tblHeaderH

        // Footer box geometry (fixed crisp LocalWell proportions)
        val footerStripH = if (isWide) 24f else 19f
        val summaryH = if (isWide) 136f else 112f
        val footerStripTop = bottom - footerStripH
        val summaryTop = footerStripTop - summaryH
        val tblBottom = summaryTop

        // Table Header background + labels
        paint.color = softHeaderBg
        canvas.drawRect(left + 1f, tblHeaderTop, right - 1f, tblHeaderBottom, paint)
        paint.color = dark
        paint.textSize = (if (isWide) 10.2f else 7.1f)
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        for (i in headers.indices) {
            val cellMid = (colX[i] + colX[i + 1]) / 2f
            val isRight = i >= 7
            val isCenter = i == 0 || i == 2 || i == 5 || i == 6
            val ty = tblHeaderTop + tblHeaderH - (if (isWide) 9f else 7f)
            when {
                isRight -> {
                    paint.textAlign = Paint.Align.RIGHT
                    canvas.drawText(headers[i], colX[i + 1] - (if (isWide) 8f else 4f), ty, paint)
                }
                isCenter -> {
                    paint.textAlign = Paint.Align.CENTER
                    canvas.drawText(headers[i], cellMid, ty, paint)
                }
                else -> {
                    paint.textAlign = Paint.Align.LEFT
                    canvas.drawText(headers[i], colX[i] + (if (isWide) 7f else 3.5f), ty, paint)
                }
            }
        }
        paint.textAlign = Paint.Align.LEFT

        // Draw table rows
        val rowH = if (isWide) 26f else 21f
        var ry = tblHeaderBottom + (if (isWide) 18f else 14f)
        val maxRowY = tblBottom - (if (isWide) 10f else 8f)
        paint.textSize = (if (isWide) 10.5f else 7.2f)

        items.forEachIndexed { idx, item ->
            if (ry > maxRowY) return@forEachIndexed
            val pad = if (isWide) 7f else 3.5f
            val rPad = if (isWide) 8f else 4f
            val perPack = item.unitsPerPack.coerceAtLeast(1)

            paint.color = dark
            paint.typeface = Typeface.DEFAULT
            paint.textAlign = Paint.Align.CENTER
            canvas.drawText("${idx + 1}", (colX[0] + colX[1]) / 2f, ry, paint)

            paint.textAlign = Paint.Align.LEFT
            paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            canvas.drawText(fitText(item.productName.uppercase(Locale.US), colX[2] - colX[1] - pad * 2f, paint), colX[1] + pad, ry, paint)

            paint.typeface = Typeface.DEFAULT
            paint.textAlign = Paint.Align.CENTER
            canvas.drawText(fitText(formatPackLabel(perPack, item.packUnit), colX[3] - colX[2] - 4f, paint), (colX[2] + colX[3]) / 2f, ry, paint)

            paint.textAlign = Paint.Align.LEFT
            canvas.drawText(fitText(item.hsnCode, colX[4] - colX[3] - pad * 1.5f, paint), colX[3] + pad, ry, paint)
            canvas.drawText(fitText(item.batchNumber, colX[5] - colX[4] - pad * 1.5f, paint), colX[4] + pad, ry, paint)

            paint.textAlign = Paint.Align.CENTER
            canvas.drawText(fitText(item.expiryLabel, colX[6] - colX[5] - 2f, paint), (colX[5] + colX[6]) / 2f, ry, paint)
            paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            canvas.drawText(fitText(formatSimpleQty(item.qtyUnits, perPack, item.packUnit), colX[7] - colX[6] - 2f, paint), (colX[6] + colX[7]) / 2f, ry, paint)

            paint.typeface = Typeface.DEFAULT
            paint.textAlign = Paint.Align.RIGHT
            // Show pack MRP cleanly (for loose-only tabs, note per-unit MRP isn't confused with pack MRP)
            val mrpText = String.format(Locale.US, "%.2f", item.mrpPerPack)
            canvas.drawText(fitText(mrpText, colX[8] - colX[7] - rPad, paint), colX[8] - rPad, ry, paint)
            canvas.drawText(formatSimpleDisc(item.discountPercent), colX[9] - rPad, ry, paint)
            paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            canvas.drawText(String.format(Locale.US, "%.2f", item.lineTotal), colX[10] - rPad, ry, paint)
            paint.textAlign = Paint.Align.LEFT

            ry += rowH
        }

        // Crisp continuous vertical column lines from table header down to summary box!
        paint.color = border
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 0.8f
        canvas.drawLine(left, tblHeaderTop, right, tblHeaderTop, paint)
        canvas.drawLine(left, tblHeaderBottom, right, tblHeaderBottom, paint)
        for (i in 1 until colX.size - 1) {
            canvas.drawLine(colX[i], tblHeaderTop, colX[i], tblBottom, paint)
        }
        canvas.drawLine(left, summaryTop, right, summaryTop, paint)
        paint.style = Paint.Style.FILL

        // 4. Bottom 3-Column Summary Box (LocalWell layout!)
        val sumCol1End = left + contentW * (if (isWide) 0.56f else 0.46f)
        val sumCol2End = left + contentW * (if (isWide) 0.74f else 0.67f)

        // Left: Remarks, E&OE, optional GST note, PRODUCTS & TOTAL QTY
        val remX = left + (if (isWide) 12f else 7f)
        val remMaxW = sumCol1End - remX - 8f
        var remY = summaryTop + (if (isWide) 20f else 15f)
        paint.color = dark
        paint.textSize = (if (isWide) 10.5f else 7.6f)
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText("REMARKS", remX, remY, paint)
        paint.textAlign = Paint.Align.RIGHT
        canvas.drawText("E&OE", sumCol1End - (if (isWide) 10f else 6f), remY, paint)
        paint.textAlign = Paint.Align.LEFT

        paint.typeface = Typeface.DEFAULT
        paint.color = muted
        paint.textSize = (if (isWide) 9.8f else 6.9f)
        remY += if (isWide) 18f else 13f
        canvas.drawText(fitText("We wish for your Speedy Recovery", remMaxW, paint), remX, remY, paint)
        remY += if (isWide) 15f else 11f
        canvas.drawText(fitText("We only accept whole medicine strip for exchange.", remMaxW, paint), remX, remY, paint)
        if (invoice.notes.isNotBlank()) {
            remY += if (isWide) 15f else 11f
            paint.color = dark
            canvas.drawText(fitText("Note: ${invoice.notes}", remMaxW, paint), remX, remY, paint)
            paint.color = muted
        }
        // Compact 1-line GST summary ONLY on Tax Invoices with GST > 0
        if (store.gstin.isNotBlank() && invoice.gstAmount > 0.004) {
            remY += if (isWide) 16f else 12f
            canvas.drawText(
                fitText(
                    String.format(
                        Locale.US,
                        "GST (incl.): Taxable ₹%.2f | CGST ₹%.2f | SGST ₹%.2f",
                        invoice.taxableAmount, invoice.cgstAmount, invoice.sgstAmount
                    ),
                    remMaxW, paint
                ),
                remX, remY, paint
            )
        }
        val totalPacksApprox = items.sumOf {
            val perPack = it.unitsPerPack.coerceAtLeast(1)
            val full = it.qtyUnits / perPack
            if (it.qtyUnits % perPack == 0) full else full + 1
        }
        paint.color = dark
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        paint.textSize = (if (isWide) 10.5f else 7.4f)
        canvas.drawText("PRODUCTS: ${items.size}, TOTAL QTY: $totalPacksApprox", remX, footerStripTop - (if (isWide) 10f else 8f), paint)

        // Middle: Free UPI QR Code (if configured) + AUTH SIGN
        val midCenter = (sumCol1End + sumCol2End) / 2f
        if (store.upiId.isNotBlank() && invoice.totalAmount > 0.0) {
            val qrSize = if (isWide) 78f else 56f
            val qrUri = UpiQrGenerator.buildUpiUri(store.upiId, store.storeName, invoice.totalAmount, "Bill ${invoice.invoiceNumber}")
            val qrBmp = UpiQrGenerator.generateQrBitmap(qrUri, 256)
            if (qrBmp != null) {
                try {
                    val dst = Rect(
                        (midCenter - qrSize / 2f).toInt(),
                        (summaryTop + (if (isWide) 10f else 8f)).toInt(),
                        (midCenter + qrSize / 2f).toInt(),
                        (summaryTop + (if (isWide) 10f else 8f) + qrSize).toInt()
                    )
                    canvas.drawBitmap(qrBmp, null, dst, null)
                } finally {
                    qrBmp.recycle()
                }
            }
        }
        paint.textAlign = Paint.Align.CENTER
        paint.color = dark
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        paint.textSize = (if (isWide) 10f else 7.2f)
        canvas.drawText("AUTH SIGN", midCenter, footerStripTop - (if (isWide) 10f else 8f), paint)
        paint.textAlign = Paint.Align.LEFT

        // Right: Simple Totals (SUBTOTAL, optional DISCOUNT, optional ROUND OFF, TO PAY, PAID/DUE)
        val tX = sumCol2End + (if (isWide) 12f else 7f)
        val tRight = right - (if (isWide) 12f else 7f)
        var ty = summaryTop + (if (isWide) 24f else 18f)
        paint.textSize = (if (isWide) 11f else 8f)

        fun totRow(label: String, value: String, bold: Boolean = false) {
            paint.color = dark
            paint.typeface = if (bold) Typeface.create(Typeface.DEFAULT, Typeface.BOLD) else Typeface.DEFAULT
            canvas.drawText(label, tX, ty, paint)
            paint.textAlign = Paint.Align.RIGHT
            canvas.drawText(value, tRight, ty, paint)
            paint.textAlign = Paint.Align.LEFT
        }
        totRow("SUBTOTAL", String.format(Locale.US, "%.2f", invoice.subTotal))
        ty += if (isWide) 20f else 15f
        if (invoice.discountAmount > 0.004) {
            totRow("DISCOUNT", String.format(Locale.US, "-%.2f", invoice.discountAmount))
            ty += if (isWide) 19f else 14f
        }
        if (abs(invoice.roundOff) > 0.004) {
            totRow("ROUND OFF", String.format(Locale.US, "%+.2f", invoice.roundOff))
        }

        // Highlighted TO PAY strip
        val payBarTop = footerStripTop - (if (isWide) 58f else 44f)
        val payBarBottom = footerStripTop - (if (isWide) 28f else 22f)
        paint.color = payBarBg
        canvas.drawRect(sumCol2End + 1f, payBarTop, right - 1f, payBarBottom, paint)
        paint.color = border
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 0.8f
        canvas.drawLine(sumCol2End, payBarTop, right, payBarTop, paint)
        canvas.drawLine(sumCol2End, payBarBottom, right, payBarBottom, paint)
        paint.style = Paint.Style.FILL

        paint.color = dark
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        paint.textSize = (if (isWide) 13.5f else 9.6f)
        val payTextY = payBarBottom - (if (isWide) 9f else 7f)
        canvas.drawText("TO PAY", tX, payTextY, paint)
        paint.textAlign = Paint.Align.RIGHT
        canvas.drawText(String.format(Locale.US, "Rs %.2f", invoice.totalAmount), tRight, payTextY, paint)
        paint.textAlign = Paint.Align.LEFT

        paint.textSize = (if (isWide) 10.5f else 7.6f)
        paint.typeface = Typeface.DEFAULT
        val pdY = footerStripTop - (if (isWide) 10f else 8f)
        canvas.drawText("PAID/DUE", tX, pdY, paint)
        paint.textAlign = Paint.Align.RIGHT
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText(formatPaidDue(invoice.totalAmount, invoice.paidAmount), tRight, pdY, paint)
        paint.textAlign = Paint.Align.LEFT

        // Summary box vertical dividers & footer divider
        paint.color = border
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1f
        canvas.drawLine(sumCol1End, summaryTop, sumCol1End, footerStripTop, paint)
        canvas.drawLine(sumCol2End, summaryTop, sumCol2End, footerStripTop, paint)
        canvas.drawLine(left, footerStripTop, right, footerStripTop, paint)
        paint.style = Paint.Style.FILL

        // 5. Thin bottom footer strip
        val footY = bottom - (if (isWide) 8f else 6f)
        paint.color = muted
        paint.textSize = (if (isWide) 9.5f else 6.8f)
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText("ORIGINAL / DUPLICATE / TRIPLICATE", left + (if (isWide) 12f else 6f), footY, paint)
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText("THANK YOU • GET WELL SOON", (left + right) / 2f, footY, paint)
        paint.textAlign = Paint.Align.RIGHT
        canvas.drawText("GENERATED BY MEDSTOCK PRO", right - (if (isWide) 12f else 6f), footY, paint)
        paint.textAlign = Paint.Align.LEFT

        pdf.finishPage(page)
        FileOutputStream(file).use { pdf.writeTo(it) }
        pdf.close()
    }

    /**
     * Creates a thermal-width PDF (58mm = ~164pt or 80mm = ~226pt) for direct
     * printing or sharing to thermal print apps.
     */
    fun generateThermalPdf(
        context: Context,
        store: StoreProfile,
        invoice: SaleInvoiceEntity,
        items: List<SaleItemEntity>,
        is80mm: Boolean = false
    ): File {
        val dir = File(context.cacheDir, "invoices").apply { mkdirs() }
        val safeNo = invoice.invoiceNumber.replace(Regex("""[^A-Za-z0-9_\-]"""), "_")
        val file = File(dir, "INV_${safeNo}_${if (is80mm) "80mm" else "58mm"}.pdf")

        val cols = if (is80mm) 44 else 32
        val text = ThermalReceiptFormatter.formatReceipt(store, invoice, items, widthCols = cols)
        val lines = text.lines()

        val pageWidth = if (is80mm) 226 else 164
        val lineHeight = 9.5f
        val pageHeight = (lines.size * lineHeight + 28f).toInt().coerceAtLeast(220)

        val pdf = PdfDocument()
        val page = pdf.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, 1).create())
        val canvas = page.canvas
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = if (is80mm) 7.4f else 6.6f
            typeface = Typeface.MONOSPACE
        }

        var y = 16f
        for (l in lines) {
            canvas.drawText(l, 6f, y, paint)
            y += lineHeight
        }
        pdf.finishPage(page)
        FileOutputStream(file).use { pdf.writeTo(it) }
        pdf.close()
        return file
    }

    fun shareFile(context: Context, file: File, mimeType: String, title: String) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, title))
    }

    fun shareText(context: Context, text: String, title: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(intent, title))
    }

    /**
     * Opens the customer's exact WhatsApp chat with the bill pre-filled using wa.me link.
     * Falls back seamlessly to WhatsApp Business or standard Android Share Sheet if unavailable.
     */
    fun shareWhatsAppDirect(context: Context, phoneRaw: String, message: String) {
        val normalized = FormatUtils.normalizeIndianPhone(phoneRaw)
        if (normalized != null) {
            val encoded = java.net.URLEncoder.encode(message, "UTF-8")
            val waUri = android.net.Uri.parse("https://wa.me/$normalized?text=$encoded")
            val directIntent = Intent(Intent.ACTION_VIEW, waUri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val opened = runCatching {
                context.startActivity(directIntent)
                true
            }.getOrDefault(false)
            if (opened) return
        }
        val pkgIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, message)
            setPackage("com.whatsapp")
        }
        if (runCatching { context.startActivity(pkgIntent) }.isFailure) {
            shareText(context, message, "Share Bill on WhatsApp")
        }
    }

    /** Shares a generated PDF directly into WhatsApp (falls back to Share Sheet). */
    fun shareFileToWhatsApp(context: Context, file: File, mimeType: String, caption: String = "") {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val waIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            if (caption.isNotBlank()) putExtra(Intent.EXTRA_TEXT, caption)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            setPackage("com.whatsapp")
        }
        if (runCatching { context.startActivity(waIntent) }.isFailure) {
            shareFile(context, file, mimeType, "Share Bill PDF on WhatsApp")
        }
    }

    fun printPdfFile(context: Context, file: File, jobName: String) {
        val printManager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager ?: return
        val adapter = object : PrintDocumentAdapter() {
            override fun onLayout(
                oldAttributes: PrintAttributes?,
                newAttributes: PrintAttributes?,
                cancellationSignal: android.os.CancellationSignal?,
                callback: LayoutResultCallback?,
                extras: android.os.Bundle?
            ) {
                if (cancellationSignal?.isCanceled == true) {
                    callback?.onLayoutCancelled()
                    return
                }
                val info = PrintDocumentInfo.Builder(file.name)
                    .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                    .build()
                callback?.onLayoutFinished(info, true)
            }

            override fun onWrite(
                pages: Array<out android.print.PageRange>?,
                destination: android.os.ParcelFileDescriptor?,
                cancellationSignal: android.os.CancellationSignal?,
                callback: WriteResultCallback?
            ) {
                try {
                    FileInputStream(file).use { input ->
                        FileOutputStream(destination?.fileDescriptor).use { output ->
                            input.copyTo(output)
                        }
                    }
                    callback?.onWriteFinished(arrayOf(android.print.PageRange.ALL_PAGES))
                } catch (e: Exception) {
                    callback?.onWriteFailed(e.message)
                }
            }
        }
        printManager.print(jobName, adapter, null)
    }
}

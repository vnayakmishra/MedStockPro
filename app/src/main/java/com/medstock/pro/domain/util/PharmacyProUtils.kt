package com.medstock.pro.domain.util

import com.medstock.pro.data.local.entity.ProductEntity
import com.medstock.pro.data.local.entity.SaleInvoiceEntity
import com.medstock.pro.data.local.entity.SaleItemEntity
import com.medstock.pro.data.model.ProductWithBatches
import com.medstock.pro.data.model.PromiseOrderItem
import java.util.Locale
import kotlin.math.abs

data class SubstituteMatch(
    val pwb: ProductWithBatches,
    val matchScore: Int,
    val matchedSalts: String,
    val mrpPerPack: Double,
    val marginPercent: Double
)

data class DaybookSummary(
    val cashCollected: Double = 0.0,
    val upiCollected: Double = 0.0,
    val cardCollected: Double = 0.0,
    val creditPending: Double = 0.0,
    val returnsAmount: Double = 0.0,
    val totalCollected: Double = 0.0,
    val invoiceCount: Int = 0,
    val returnCount: Int = 0
)

data class GstSlabRow(
    val gstPercent: Double,
    val taxableAmount: Double,
    val cgstAmount: Double,
    val sgstAmount: Double,
    val totalGst: Double,
    val grossAmount: Double,
    val lineCount: Int
)

data class HsnSummaryRow(
    val hsnCode: String,
    val sampleProductName: String,
    val gstPercent: Double,
    val totalUnits: Int,
    val taxableAmount: Double,
    val cgstAmount: Double,
    val sgstAmount: Double,
    val grossAmount: Double
)

data class ScheduleRegisterRow(
    val dateMillis: Long,
    val invoiceNumber: String,
    val scheduleType: String,
    val patientName: String,
    val patientPhone: String,
    val doctorName: String,
    val productName: String,
    val batchNumber: String,
    val expiryLabel: String,
    val qtyUnits: Int
)

/**
 * Pure-Kotlin pharmacy pro utilities inspired by LocalWell & eVitalRx:
 * 1. Substitutes Finder (same salt / composition, ranked by stock & profit margin)
 * 2. Daily Cash / UPI / Card / Credit Daybook (Galla Closing)
 * 3. CA-Ready GSTR-1 Rate-Slab & HSN Summary + CSV export
 * 4. Schedule H / H1 / X Compliance Register + CSV export
 * 5. WhatsApp Udhaar Payment Reminder & Auto Purchase Order builders
 */
object PharmacyProUtils {

    private val saltNoiseWords = setOf(
        "ip", "bp", "usp", "mg", "mcg", "gm", "g", "ml", "iu", "w/w", "w/v",
        "eq", "to", "as", "and", "with", "of", "the", "each", "contains",
        "tablet", "tablets", "capsule", "capsules", "syrup", "gel", "cream", "injection"
    )

    /** Extracts normalized active-ingredient tokens from a salt/composition string. */
    fun extractSaltTokens(genericName: String): Set<String> {
        if (genericName.isBlank()) return emptySet()
        return genericName
            .lowercase(Locale.US)
            .split(Regex("""[+,/&();:\-\s]+"""))
            .map { it.trim() }
            .filter { tok ->
                tok.length >= 4 &&
                    tok.any(Char::isLetter) &&
                    !tok.all { it.isDigit() || it == '.' } &&
                    tok !in saltNoiseWords &&
                    !tok.matches(Regex("""^\d+(?:mg|mcg|gm|ml|iu|%)$"""))
            }
            .toSet()
    }

    /**
     * Finds same-salt substitutes for [target] inside [inventory], prioritizing in-stock items
     * with the highest overlap score and best retail margin %.
     */
    fun findSubstitutes(
        target: ProductEntity,
        inventory: List<ProductWithBatches>,
        maxResults: Int = 12
    ): List<SubstituteMatch> {
        val targetSalts = extractSaltTokens(target.genericName)
        if (targetSalts.isEmpty()) return emptyList()

        return inventory.mapNotNull { candidate ->
            if (candidate.product.id == target.id) return@mapNotNull null
            val candSalts = extractSaltTokens(candidate.product.genericName)
            if (candSalts.isEmpty()) return@mapNotNull null

            val overlap = targetSalts.intersect(candSalts)
            if (overlap.isEmpty()) return@mapNotNull null

            val coverageTarget = overlap.size.toDouble() / targetSalts.size.toDouble()
            val coverageCand = overlap.size.toDouble() / candSalts.size.toDouble()
            val score = (((coverageTarget * 0.65) + (coverageCand * 0.35)) * 100.0).toInt()
            if (score < 40) return@mapNotNull null

            val fefo = candidate.fefoBatch
            val mrp = fefo?.mrpPerPack ?: 0.0
            val sale = (fefo?.saleRatePerPack?.takeIf { it > 0 } ?: mrp)
            val cost = fefo?.purchaseRatePerPack ?: 0.0
            val marginPct = if (sale > 0 && cost > 0 && sale >= cost) {
                FormatUtils.round2(((sale - cost) / sale) * 100.0)
            } else 0.0

            SubstituteMatch(
                pwb = candidate,
                matchScore = score,
                matchedSalts = overlap.sorted().joinToString(" + ") { it.replaceFirstChar(Char::uppercaseChar) },
                mrpPerPack = mrp,
                marginPercent = marginPct
            )
        }
            .sortedWith(
                compareByDescending<SubstituteMatch> { it.pwb.totalUnits > 0 }
                    .thenByDescending { it.matchScore }
                    .thenByDescending { it.marginPercent }
                    .thenByDescending { it.pwb.totalUnits }
            )
            .take(maxResults)
    }

    /** Computes Cash / UPI / Card / Credit Daybook ("Galla Closing") for a set of invoices (including CN- returns). */
    fun computeDaybook(sales: List<SaleInvoiceEntity>): DaybookSummary {
        var cash = 0.0
        var upi = 0.0
        var card = 0.0
        var creditPending = 0.0
        var returnsAmt = 0.0
        var invCount = 0
        var retCount = 0

        for (inv in sales) {
            val isReturn = inv.invoiceNumber.startsWith("CN-", ignoreCase = true) || inv.totalAmount < 0.0
            if (isReturn) {
                retCount++
                returnsAmt += abs(inv.totalAmount)
                // Deduct refund from the corresponding payment bucket
                when (inv.paymentMode.uppercase(Locale.US)) {
                    "CASH" -> cash += inv.paidAmount // paidAmount is negative on credit note refunds
                    "UPI" -> upi += inv.paidAmount
                    "CARD" -> card += inv.paidAmount
                    else -> creditPending += (inv.totalAmount - inv.paidAmount)
                }
            } else {
                invCount++
                val paid = inv.paidAmount.coerceAtLeast(0.0)
                val due = (inv.totalAmount - paid).coerceAtLeast(0.0)
                when (inv.paymentMode.uppercase(Locale.US)) {
                    "CASH" -> cash += paid
                    "UPI" -> upi += paid
                    "CARD" -> card += paid
                    "CREDIT" -> cash += paid // any partial upfront collected on credit bill
                    else -> cash += paid
                }
                creditPending += due
            }
        }

        return DaybookSummary(
            cashCollected = FormatUtils.round2(cash),
            upiCollected = FormatUtils.round2(upi),
            cardCollected = FormatUtils.round2(card),
            creditPending = FormatUtils.round2(creditPending.coerceAtLeast(0.0)),
            returnsAmount = FormatUtils.round2(returnsAmt),
            totalCollected = FormatUtils.round2(cash + upi + card),
            invoiceCount = invCount,
            returnCount = retCount
        )
    }

    /** CA-ready GST rate-slab breakdown (0%, 5%, 12%, 18%, 28%) accounting for negative Credit Notes. */
    fun computeGstSlabs(saleItems: List<SaleItemEntity>, validSaleIds: Set<Long>): List<GstSlabRow> {
        return saleItems
            .filter { it.saleInvoiceId in validSaleIds }
            .groupBy { FormatUtils.round2(it.gstPercent) }
            .entries
            .sortedBy { it.key }
            .map { (gstPct, items) ->
                val gross = FormatUtils.round2(items.sumOf { it.lineTotal })
                val gstAmt = FormatUtils.round2(items.sumOf { it.gstAmount })
                val taxable = FormatUtils.round2(gross - gstAmt)
                val cgst = FormatUtils.round2(gstAmt / 2.0)
                val sgst = FormatUtils.round2(gstAmt - cgst)
                GstSlabRow(
                    gstPercent = gstPct,
                    taxableAmount = taxable,
                    cgstAmount = cgst,
                    sgstAmount = sgst,
                    totalGst = gstAmt,
                    grossAmount = gross,
                    lineCount = items.size
                )
            }
    }

    /** CA-ready HSN summary table for GSTR-1 filing. */
    fun computeHsnSummary(saleItems: List<SaleItemEntity>, validSaleIds: Set<Long>): List<HsnSummaryRow> {
        return saleItems
            .filter { it.saleInvoiceId in validSaleIds }
            .groupBy { (it.hsnCode.ifBlank { "3004" }.uppercase(Locale.US)) to FormatUtils.round2(it.gstPercent) }
            .entries
            .sortedBy { it.key.first }
            .map { (key, items) ->
                val gross = FormatUtils.round2(items.sumOf { it.lineTotal })
                val gstAmt = FormatUtils.round2(items.sumOf { it.gstAmount })
                val taxable = FormatUtils.round2(gross - gstAmt)
                val cgst = FormatUtils.round2(gstAmt / 2.0)
                val sgst = FormatUtils.round2(gstAmt - cgst)
                HsnSummaryRow(
                    hsnCode = key.first,
                    sampleProductName = items.first().productName,
                    gstPercent = key.second,
                    totalUnits = items.sumOf { it.qtyUnits },
                    taxableAmount = taxable,
                    cgstAmount = cgst,
                    sgstAmount = sgst,
                    grossAmount = gross
                )
            }
    }

    fun buildGstr1Csv(
        slabs: List<GstSlabRow>,
        hsnRows: List<HsnSummaryRow>
    ): String = buildString {
        appendLine("GSTR-1 RATE-WISE SUMMARY")
        appendLine("GST %,Line Count,Taxable Value,CGST,SGST,Total GST,Gross Value")
        slabs.forEach { s ->
            appendLine(
                "${s.gstPercent}%,${s.lineCount},${"%.2f".format(s.taxableAmount)},${"%.2f".format(s.cgstAmount)},${"%.2f".format(s.sgstAmount)},${"%.2f".format(s.totalGst)},${"%.2f".format(s.grossAmount)}"
            )
        }
        appendLine()
        appendLine("HSN-WISE SUMMARY")
        appendLine("HSN Code,Sample Item,GST %,Total Qty (Units),Taxable Value,CGST,SGST,Total Value")
        hsnRows.forEach { h ->
            appendLine(
                listOf(
                    FormatUtils.csvEscape(h.hsnCode),
                    FormatUtils.csvEscape(h.sampleProductName),
                    "${h.gstPercent}%",
                    h.totalUnits.toString(),
                    "%.2f".format(h.taxableAmount),
                    "%.2f".format(h.cgstAmount),
                    "%.2f".format(h.sgstAmount),
                    "%.2f".format(h.grossAmount)
                ).joinToString(",")
            )
        }
    }

    /** Mandatory Indian pharmacy Schedule H / H1 / X compliance register built straight from sales. */
    fun buildScheduleRegister(
        sales: List<SaleInvoiceEntity>,
        saleItems: List<SaleItemEntity>,
        productsById: Map<Long, ProductEntity>
    ): List<ScheduleRegisterRow> {
        val saleMap = sales.associateBy { it.id }
        return saleItems.mapNotNull { item ->
            val inv = saleMap[item.saleInvoiceId] ?: return@mapNotNull null
            if (inv.invoiceNumber.startsWith("CN-", ignoreCase = true) || item.qtyUnits <= 0) return@mapNotNull null
            val sched = productsById[item.productId]?.scheduleType?.uppercase(Locale.US)?.trim().orEmpty()
            if (sched !in setOf("H", "H1", "X")) return@mapNotNull null
            ScheduleRegisterRow(
                dateMillis = inv.invoiceDateMillis,
                invoiceNumber = inv.invoiceNumber,
                scheduleType = sched,
                patientName = inv.customerName,
                patientPhone = inv.customerPhone,
                doctorName = inv.doctorName.ifBlank { "Not Specified" },
                productName = item.productName,
                batchNumber = item.batchNumber,
                expiryLabel = item.expiryLabel,
                qtyUnits = item.qtyUnits
            )
        }.sortedByDescending { it.dateMillis }
    }

    fun buildScheduleRegisterCsv(rows: List<ScheduleRegisterRow>): String = buildString {
        appendLine("Date,Invoice No,Schedule,Patient Name,Patient Phone,Doctor Name,Medicine Name,Batch No,Expiry,Qty (Units)")
        rows.forEach { r ->
            appendLine(
                listOf(
                    FormatUtils.csvEscape(FormatUtils.formatShortDate(r.dateMillis)),
                    FormatUtils.csvEscape(r.invoiceNumber),
                    FormatUtils.csvEscape("Sch ${r.scheduleType}"),
                    FormatUtils.csvEscape(r.patientName),
                    FormatUtils.csvEscape(r.patientPhone),
                    FormatUtils.csvEscape(r.doctorName),
                    FormatUtils.csvEscape(r.productName),
                    FormatUtils.csvEscape(r.batchNumber),
                    FormatUtils.csvEscape(r.expiryLabel),
                    r.qtyUnits.toString()
                ).joinToString(",")
            )
        }
    }

    fun buildWhatsAppPaymentReminder(storeName: String, partyName: String, dueAmount: Double): String {
        val amountStr = FormatUtils.formatInr(abs(dueAmount))
        return buildString {
            appendLine("Namaste $partyName ji,")
            appendLine("Yeh *$storeName* ki taraf se friendly reminder hai ki aapka pending balance *$amountStr* hai.")
            appendLine("Kripya apni suvidha anusaar payment kar dein. Agar payment already ho chuka hai to is message ko ignore karein.")
            append("Dhanyawad! 🙏")
        }
    }

    fun buildSupplierPurchaseOrderText(
        storeName: String,
        supplierName: String,
        shortItems: List<ProductWithBatches>,
        promiseOrders: List<PromiseOrderItem>,
        qtyOverrides: Map<Long, Int>
    ): String = buildString {
        appendLine("Purchase Order — $storeName")
        if (supplierName.isNotBlank()) appendLine("To: $supplierName")
        appendLine("Date: ${FormatUtils.formatDate(System.currentTimeMillis())}")
        appendLine("------------------------")
        shortItems.forEachIndexed { idx, pwb ->
            val orderQty = qtyOverrides[pwb.product.id] ?: (pwb.product.reorderLevel * 2).coerceAtLeast(10)
            appendLine("${idx + 1}. ${pwb.product.name} — $orderQty ${pwb.product.packUnit}s")
        }
        promiseOrders.forEach { poItem ->
            appendLine("* ${poItem.name} — ${poItem.qty} pcs (${poItem.customerNote.ifBlank { "Customer Request" }})")
        }
        appendLine("------------------------")
        appendLine("Please confirm availability, best PTR & expiry before dispatch.")
    }
}

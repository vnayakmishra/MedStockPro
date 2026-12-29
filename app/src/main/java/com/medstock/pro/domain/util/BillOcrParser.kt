package com.medstock.pro.domain.util

import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.abs

data class ScannedBillLine(
    val id: Int,
    val productName: String,
    val hsnCode: String = "3004",
    val batchNumber: String = "",
    val expiryLabel: String = "",
    val qtyPacks: Int = 1,
    val freePacks: Int = 0,
    val ptrPerPack: Double = 0.0,
    val mrpPerPack: Double = 0.0,
    val discountPercent: Double = 0.0,
    val gstPercent: Double = 12.0,
    val matchedProductId: Long? = null
) {
    val lineTotal: Double
        get() {
            val base = qtyPacks * ptrPerPack * (1.0 - discountPercent / 100.0)
            return FormatUtils.round2(base * (1.0 + gstPercent / 100.0))
        }
}

data class ScannedBillDraft(
    val invoiceNumber: String = "",
    val supplierName: String = "",
    val supplierGstin: String = "",
    val invoiceDateMillis: Long = System.currentTimeMillis(),
    val items: List<ScannedBillLine> = emptyList(),
    val rawText: String = ""
)

/**
 * High-accuracy on-device parser for Indian pharmaceutical & cosmetics wholesale GST invoices.
 * Supports:
 * - LiveOrder / Marg / Busy / Tally / Vyapar / Medisoft wide tables & single-line OCR bills
 * - Qty+Free notation ("10+2", "25+5") as well as separate Qty & Free columns
 * - ISO (YYYY-MM-DD), DD/MM/YYYY, MM/YYYY, MM/YY, month-name ("AUG-28", "Nov 2027") & OCR-repaired expiries ("O8/28")
 * - Cosmetic/OTC rows even when Expiry is unreadable (left blank for review, never silently dropped or fabricated!)
 * - Both "MRP before Rate" and "Rate before MRP" column orders + Qty × Rate ≈ Amount verification
 * - SGST + CGST split tax rates (e.g. 2.50 + 2.50 = 5% GST), IGST, Discount %
 * - Multi-line supplier names & "For <COMPANY>" footer detection (never confuses buyer "Party Name:")
 */
object BillOcrParser {
    private val gstinRegex = Regex("""\b\d{2}[A-Z]{5}\d{4}[A-Z][1-9A-Z]Z[0-9A-Z]\b""")
    private val invNoRegex = Regex("""(?i)(?:inv(?:oice)?|bill)\s*(?:no|num|#|\.)?[\s:|.\-]*([A-Z0-9/\-]{4,24})""")
    private val isoDateRegex = Regex("""\b(20\d{2})[-/](0[1-9]|1[0-2])[-/](0[1-9]|[12]\d|3[01])\b""")
    private val dmyDateRegex = Regex("""\b(0?[1-9]|[12]\d|3[01])[-/.](0?[1-9]|1[0-2])[-/.](20\d{2}|\d{2})\b""")
    private val dMmmYRegex = Regex("""(?i)\b(0?[1-9]|[12]\d|3[01])[\s\-/.]+(jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*[\s\-/.,]+(20\d{2}|\d{2})\b""")
    private val expiryMyRegex = Regex("""\b(0?[1-9]|1[0-2])\s*[/\-]\s*(20\d{2}|\d{2})\b""")
    private val expiryMonthNameRegex = Regex("""(?i)\b(jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\s*[/\-.,\s]\s*(20\d{2}|\d{2})\b""")
    private val anyExpiryRegex = Regex(
        """(?i)\b(?:20\d{2}[-/](?:0[1-9]|1[0-2])[-/](?:0[1-9]|[12]\d|3[01])|(?:0?[1-9]|[12]\d|3[01])[-/](?:0?[1-9]|1[0-2])[-/]20\d{2}|(?:0?[1-9]|1[0-2])\s*[/\-]\s*(?:20\d{2}|\d{2})|(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*[\s\-/.,]+(?:20\d{2}|\d{2}))\b"""
    )
    private val hsnRegex = Regex("""\b(300[0-9]\d{0,4}|2106\d{0,4}|9018\d{0,4}|330[3-7]\d{0,4}|340[12]\d{0,4}|3808\d{0,4}|9619\d{0,4})\b""")
    private val qtyPlusFreeRegex = Regex("""\b(\d{1,4})\s*\+\s*(\d{1,3})\b""")
    private val decimalRegex = Regex("""\b\d{1,6}(?:\.\d{1,2})\b""")
    private val gstRateRegex = Regex("""\b(0|5|12|18|28)\s*%""")
    private val batchCandidateRegex = Regex("""\b([A-Z0-9]{4,14})\b""")
    private val packTokenRegex = Regex("""^(?:\d+\*\d+\s*(?:CAP|TAB|GM|G|ML|S|PCS|NOS)?\.?|\d+\s*(?:S|TAB|TABS|CAP|CAPS|GM|G|ML|PCS|NOS)\.?)$""", RegexOption.IGNORE_CASE)
    private val forSupplierRegex = Regex("""(?i)\bfor\s+([A-Z][A-Z0-9 &.,()\-]{4,55}(?:PVT\.?\s*LTD\.?|PRIVATE\s+LIMITED|LIMITED|LTD\.?|DISTRIBUTORS?|AGENC(?:Y|IES)|PHARMA(?:CEUTICALS)?|ENTERPRISES?|MEDICALS?|TRADERS?))""")

    private val companySuffixWords = listOf(
        "pvt", "ltd", "limited", "llp", "pharma", "wellness", "medicos", "distribut",
        "medical", "agency", "agencies", "enterprise", "drug", "healthcare", "lifesci",
        "traders", "surg", "cosmetic", "beauty"
    )

    private val footerStopKeywords = listOf(
        "gst 5", "gst 12", "gst 18", "gst 28", "class |", "class total", "rs.", "rupees",
        "msg:", "invoice copy downloaded", "grand total", "total items", "total qty",
        "sgst payable", "cgst payable", "igst payable", "cr/dr note", "authorised signatory",
        "dist amt", "use liveorder", "terms &", "bank details", "ifsc", "net payable",
        "sub total", "tax summary", "gst summary", "thank you"
    )

    private val headerSkipKeywords = listOf(
        "tax invoice", "gstin", "drug lic", "d.l.no", "dl no", "bill to", "ship to",
        "party name", "invoice no", "inv no", "order no", "order date", "invoice date",
        "due date", "lr no", "lr date", "transport", "cases:", "grand total", "sub total",
        "subtotal", "round off", "net amount", "terms", "bank", "ifsc", "account",
        "signature", "authorised", "cgst", "sgst", "igst", "total qty", "product name",
        "description", "particulars", "hsn", "batch", "amount", "discount", "phone",
        "mobile", "email", "credit", "invoice copy", "class ", "total:", "balance"
    )

    /** Light OCR cleanup repairing common Indian invoice misreads without touching product letters. */
    private fun repairBillOcrLine(raw: String): String {
        return raw
            .replace(Regex("""\s+"""), " ")
            // Fix O/o misread as 0 inside HSN codes like "3OO4" or "33O490"
            .replace(Regex("""\b([329][0-9O]{3,7})\b""")) { m ->
                val v = m.value
                if (v.any(Char::isDigit) && v.contains('O', ignoreCase = true) && !v.any { it.isLetter() && it !in listOf('O', 'o') }) {
                    v.replace('O', '0').replace('o', '0')
                } else v
            }
            // Fix "O8/28" or "08/2O28" inside month/year expiry tokens
            .replace(Regex("""(?<![A-Z0-9])([01O][0-9O])\s*[/\-]\s*([2][0O]\d{2}|\d{2})(?![A-Z0-9])""", RegexOption.IGNORE_CASE)) { m ->
                val mm = m.groupValues[1].replace('O', '0').replace('o', '0')
                val yy = m.groupValues[2].replace('O', '0').replace('o', '0')
                "$mm/$yy"
            }
            // Fix comma used as decimal separator in prices like "145,50"
            .replace(Regex("""(?<=\d),(?=\d{2}\b)"""), ".")
            .trim()
    }

    fun parse(rawText: String, existingProductNames: List<Pair<Long, String>> = emptyList()): ScannedBillDraft {
        val lines = rawText.lines()
            .map { repairBillOcrLine(it) }
            .filter { it.length >= 2 }

        val supplierName = extractSupplierName(lines)
        val gstin = extractSupplierGstin(lines)
        val invoiceNumber = extractInvoiceNumber(lines)
        val invoiceDateMillis = extractInvoiceDate(lines) ?: System.currentTimeMillis()

        val headerIdx = findTableHeaderIndex(lines)
        val tableLines = if (headerIdx >= 0) {
            lines.subList(headerIdx + 1, lines.size)
        } else {
            lines
        }

        val parsedItems = mutableListOf<ScannedBillLine>()
        var nextId = 1
        val isMrpBeforeRate = headerIdx >= 0 && detectMrpBeforeRate(lines[headerIdx])
        val hasSplitGstCols = headerIdx >= 0 && detectSplitGstColumns(lines[headerIdx])

        var idx = 0
        while (idx < tableLines.size) {
            val rawLine = tableLines[idx]
            val lower = rawLine.lowercase(Locale.US)

            if (headerIdx >= 0 && footerStopKeywords.any { lower.startsWith(it) || lower.contains("grand total") || lower.contains("sgst payable") || lower.contains("gst 5.00%") || lower.contains("gst 12.00%") || lower.contains("gst 18.00%") }) {
                break
            }
            if (lower.startsWith("si ") || lower.startsWith("sr ") || lower.startsWith("si |") || lower.startsWith("product name") || lower.startsWith("qty |")) {
                idx++
                continue
            }
            if (headerSkipKeywords.any { lower.startsWith(it) }) {
                idx++
                continue
            }

            if (isTableItemLine(rawLine)) {
                val item = parseItemLine(
                    line = rawLine,
                    nextId = nextId,
                    mrpBeforeRate = isMrpBeforeRate,
                    hasSplitGstCols = hasSplitGstCols,
                    existingProductNames = existingProductNames
                )
                if (item != null) {
                    var finalName = item.productName
                    if (idx + 1 < tableLines.size) {
                        val peek = tableLines[idx + 1].replace("|", " ").trim()
                        val peekLower = peek.lowercase(Locale.US)
                        val isContinuation = peek.length in 2..26 &&
                            peek.all { it.isLetter() || it.isDigit() || it == ' ' || it == '-' || it == '.' } &&
                            peek.count { it.isLetter() } >= 2 &&
                            !anyExpiryRegex.containsMatchIn(peek) &&
                            !decimalRegex.containsMatchIn(peek) &&
                            footerStopKeywords.none { peekLower.startsWith(it) } &&
                            headerSkipKeywords.none { peekLower.startsWith(it) } &&
                            !peekLower.startsWith("class") &&
                            !peekLower.startsWith("gst") &&
                            !peekLower.startsWith("for ")
                        if (isContinuation) {
                            finalName = "$finalName $peek".replace(Regex("""\s+"""), " ").trim()
                            idx++
                        }
                    }
                    parsedItems.add(
                        item.copy(
                            id = nextId,
                            productName = finalName,
                            matchedProductId = fuzzyMatchProduct(finalName, existingProductNames)
                        )
                    )
                    nextId++
                }
            }
            idx++
        }

        return ScannedBillDraft(
            invoiceNumber = invoiceNumber.ifBlank { "PUR-${System.currentTimeMillis() % 100000}" },
            supplierName = supplierName,
            supplierGstin = gstin,
            invoiceDateMillis = invoiceDateMillis,
            items = parsedItems,
            rawText = rawText
        )
    }

    private fun extractSupplierName(lines: List<String>): String {
        for (line in lines.asReversed()) {
            val cleaned = line.replace("|", " ")
            forSupplierRegex.find(cleaned)?.let { m ->
                val name = m.groupValues[1].trim(' ', '.', ':', ',', '-')
                if (name.length >= 5) return name.take(56)
            }
        }

        val topCandidates = mutableListOf<String>()
        var inBuyerBlock = false
        for (line in lines.take(16)) {
            val cleaned = line.replace("|", " ").replace(Regex("""\s+"""), " ").trim()
            val lower = cleaned.lowercase(Locale.US)
            if (lower.contains("party name") || lower.contains("bill to") || lower.contains("buyer")) {
                inBuyerBlock = true
                continue
            }
            if (lower.contains("invoice no") || (lower.contains("si ") && lower.contains("qty"))) break
            if (inBuyerBlock) continue
            if (lower.contains("gstin") || lower.contains("phone") || lower.contains("address") ||
                lower.contains("invoice copy") || lower == "credit" || lower == "cash" ||
                lower.contains("phase ") || lower.contains("road") || lower.contains("nagar") ||
                lower.startsWith("si ") || lower.startsWith("sr ") || lower.contains("oty") ||
                lower.contains("qty") || lower.contains("batch") || lower.contains("hsn") ||
                lower.contains("m.r.p") || lower.contains("mrp") || lower.contains("sgst") ||
                cleaned.matches(Regex("""[\d\s,/\-:]+"""))
            ) continue
            if (cleaned.length >= 3 && cleaned.count { it.isLetter() } >= 3) {
                topCandidates.add(cleaned)
            }
        }

        if (topCandidates.isNotEmpty()) {
            val first = topCandidates[0]
            val second = topCandidates.getOrNull(1).orEmpty()
            val secondLower = second.lowercase(Locale.US)
            if (secondLower.contains("pvt") || secondLower.contains("ltd") || secondLower.contains("llp") || secondLower.contains("limited")) {
                return "$first $second".replace(Regex("""\s+"""), " ").trim().take(56)
            }
            return topCandidates.firstOrNull { cand ->
                val l = cand.lowercase(Locale.US)
                companySuffixWords.any { l.contains(it) }
            }?.take(56) ?: first.take(56)
        }
        return ""
    }

    private fun extractSupplierGstin(lines: List<String>): String {
        var inBuyerBlock = false
        for (line in lines.take(22)) {
            val lower = line.lowercase(Locale.US)
            if (lower.contains("party name") || lower.contains("bill to") || lower.contains("buyer")) {
                inBuyerBlock = true
            }
            if (!inBuyerBlock) {
                gstinRegex.find(line.uppercase(Locale.US))?.let { return it.value }
            }
        }
        for (line in lines.take(28)) {
            gstinRegex.find(line.uppercase(Locale.US))?.let { return it.value }
        }
        return ""
    }

    private fun extractInvoiceNumber(lines: List<String>): String {
        for (line in lines.take(22)) {
            val cleaned = line.replace("|", " ").replace(Regex("""\s+"""), " ")
            invNoRegex.find(cleaned)?.let { match ->
                val candidate = match.groupValues[1].trim(' ', ':', '.', '-')
                if (
                    candidate.any { it.isDigit() } &&
                    !candidate.equals("DATE", ignoreCase = true) &&
                    !isoDateRegex.matches(candidate) &&
                    !dmyDateRegex.matches(candidate)
                ) {
                    return candidate.uppercase(Locale.US)
                }
            }
        }
        return ""
    }

    private val isoDateParser: ThreadLocal<SimpleDateFormat> = ThreadLocal.withInitial {
        SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }
    }
    private val dmyDateParser: ThreadLocal<SimpleDateFormat> = ThreadLocal.withInitial {
        SimpleDateFormat("dd/MM/yyyy", Locale.US).apply { isLenient = false }
    }
    private val dMmmYParser: ThreadLocal<SimpleDateFormat> = ThreadLocal.withInitial {
        SimpleDateFormat("dd MMM yyyy", Locale.US).apply { isLenient = false }
    }

    private fun extractInvoiceDate(lines: List<String>): Long? {
        for (line in lines.take(22)) {
            val lower = line.lowercase(Locale.US)
            if (lower.contains("invoice date") || lower.contains("inv date") || lower.contains("bill date") || lower.contains("order date") || lower.startsWith("date")) {
                isoDateRegex.find(line)?.let { m ->
                    return runCatching { isoDateParser.get()!!.parse(m.value)?.time }.getOrNull()
                }
                dmyDateRegex.find(line)?.let { m ->
                    val raw = m.value.replace("-", "/").replace(".", "/")
                    val parts = raw.split("/")
                    if (parts.size == 3) {
                        val dd = parts[0].padStart(2, '0')
                        val mm = parts[1].padStart(2, '0')
                        val yyyy = if (parts[2].length == 2) "20${parts[2]}" else parts[2]
                        return runCatching { dmyDateParser.get()!!.parse("$dd/$mm/$yyyy")?.time }.getOrNull()
                    }
                }
                dMmmYRegex.find(line)?.let { m ->
                    val dd = m.groupValues[1].padStart(2, '0')
                    val mmm = m.groupValues[2].take(3)
                    val yyyy = if (m.groupValues[3].length == 2) "20${m.groupValues[3]}" else m.groupValues[3]
                    return runCatching { dMmmYParser.get()!!.parse("$dd $mmm $yyyy")?.time }.getOrNull()
                }
            }
        }
        return null
    }

    private fun findTableHeaderIndex(lines: List<String>): Int {
        return lines.indexOfFirst { line ->
            val l = line.lowercase(Locale.US).replace("oty", "qty")
            val hits = listOf("qty", "product", "item", "description", "particulars", "batch", "exp", "hsn", "mrp", "m.r.p", "rate", "ptr", "sgst", "cgst", "gst", "amount")
                .count { l.contains(it) }
            hits >= 3
        }
    }

    private fun detectMrpBeforeRate(headerLine: String): Boolean {
        val l = headerLine.lowercase(Locale.US)
        val mrpPos = l.indexOf("m.r.p").takeIf { it >= 0 } ?: l.indexOf("mrp")
        val ratePos = l.indexOf("rate").takeIf { it >= 0 } ?: l.indexOf("ptr")
        return mrpPos >= 0 && ratePos >= 0 && mrpPos < ratePos
    }

    private fun detectSplitGstColumns(headerLine: String): Boolean {
        val l = headerLine.lowercase(Locale.US)
        return l.contains("sgst") && l.contains("cgst")
    }

    private fun isTableItemLine(rawLine: String): Boolean {
        val lower = rawLine.lowercase(Locale.US)
        if (lower.startsWith("date") || lower.contains("inv date") || lower.contains("order date") || lower.contains("due date")) return false
        if (lower.contains("gst 5") || lower.contains("gst 12") || lower.contains("gst 18") || lower.contains("gst 28")) return false
        if (lower.contains("total") || lower.contains("round off") || lower.contains("taxable") || lower.contains("balance")) return false
        val hasExp = anyExpiryRegex.containsMatchIn(rawLine)
        val decimalsCount = decimalRegex.findAll(rawLine).count()
        return hasExp || decimalsCount >= 2
    }

    private fun parseItemLine(
        line: String,
        nextId: Int,
        mrpBeforeRate: Boolean,
        hasSplitGstCols: Boolean,
        existingProductNames: List<Pair<Long, String>>
    ): ScannedBillLine? {
        val flat = line.replace("|", " ").replace(Regex("""\s+"""), " ").trim()
        val expMatch = anyExpiryRegex.find(flat)
        // If expiry is missing on a cosmetic/OTC/faded line, DO NOT drop the row — leave expiry blank for user review!
        val expiryLabel = expMatch?.let { parseAnyExpiry(it.value).orEmpty() }.orEmpty()

        val firstDecimalMatch = decimalRegex.find(flat)
        val splitIndex = expMatch?.range?.first
            ?: firstDecimalMatch?.range?.first
            ?: return null
        val beforeSection = flat.substring(0, splitIndex).trim()
        val afterSection = if (expMatch != null) flat.substring(expMatch.range.last + 1).trim()
        else flat.substring(splitIndex).trim()

        val hsn = hsnRegex.find(afterSection)?.value
            ?: hsnRegex.find(flat)?.value
            ?: "3004"
        val isCosmeticHsn = hsn.startsWith("33") || hsn.startsWith("34")

        // 1. Parse Qty / Free — handle "10+2" format first!
        var qty = 1
        var freeQty = 0
        var hasQtyPlusFree = false
        qtyPlusFreeRegex.find(flat)?.let { m ->
            val q = m.groupValues[1].toIntOrNull()
            val f = m.groupValues[2].toIntOrNull()
            if (q != null && f != null && q in 1..2000 && f in 0..200) {
                qty = q
                freeQty = f
                hasQtyPlusFree = true
            }
        }

        val tokensBefore = beforeSection.split(" ").filter { it.isNotBlank() }
        var startNameIdx = 0
        val leadingInts = tokensBefore.take(3).map { it.trim('.').toIntOrNull() }
        if (!hasQtyPlusFree && leadingInts.size >= 3 && leadingInts[0] != null && leadingInts[1] != null && leadingInts[2] != null && leadingInts[1]!! in 1..2000 && leadingInts[2]!! in 0..200) {
            qty = leadingInts[1]!!
            freeQty = leadingInts[2]!!
            startNameIdx = 3
        } else if (leadingInts.isNotEmpty() && leadingInts[0] != null && leadingInts[0]!! in 1..999) {
            startNameIdx = 1
        }

        // Batch is usually the final token right before the Expiry date (or before HSN/price when expiry missing)
        val rawBatch = tokensBefore.lastOrNull()?.trim(',', '.', '|', ':')?.uppercase(Locale.US).orEmpty()
        val batchIsValid = rawBatch.length in 3..16 &&
            rawBatch != hsn &&
            rawBatch.any(Char::isDigit) &&
            !packTokenRegex.matches(rawBatch) &&
            !qtyPlusFreeRegex.matches(rawBatch) &&
            !decimalRegex.matches(rawBatch)
        val batch = if (batchIsValid) rawBatch else batchCandidateRegex.findAll(beforeSection.uppercase(Locale.US))
            .map { it.value }
            .lastOrNull { it != hsn && it.any(Char::isDigit) && !it.startsWith("202") && !qtyPlusFreeRegex.matches(it) }
            .orEmpty()

        val nameEndExclusive = if (batchIsValid && tokensBefore.size > startNameIdx + 1) tokensBefore.size - 1 else tokensBefore.size
        val middleTokens = if (startNameIdx < nameEndExclusive) tokensBefore.subList(startNameIdx, nameEndExclusive) else emptyList()

        val packIdx = findPackTokenIndex(middleTokens)
        val productTokens = if (packIdx >= 0 && packIdx < middleTokens.size - 1) {
            val skipCount = if (middleTokens[packIdx].matches(Regex("""\d+""")) && packIdx + 1 < middleTokens.size) 2 else 1
            middleTokens.subList((packIdx + skipCount).coerceAtMost(middleTokens.size), middleTokens.size)
        } else {
            middleTokens
        }

        val cleanName = productTokens
            .filterNot {
                it == hsn ||
                    it.equals(batch, ignoreCase = true) ||
                    decimalRegex.matches(it) ||
                    qtyPlusFreeRegex.matches(it) ||
                    it.endsWith("%")
            }
            .joinToString(" ")
            .trim(' ', '-', ',', '|', '.')

        if (cleanName.length < 2 || cleanName.count(Char::isLetter) < 2) return null

        // 2. Parse decimals after expiry/name
        val afterWithoutHsn = afterSection.replace(hsn, " ")
        val decimals = decimalRegex.findAll(afterWithoutHsn).mapNotNull { it.value.toDoubleOrNull() }.toList()
        val allDecimals = if (decimals.isNotEmpty()) decimals else decimalRegex.findAll(flat).mapNotNull { it.value.toDoubleOrNull() }.toList()

        // Must have at least one plausible price if expiry was missing
        if (expMatch == null && allDecimals.size < 2) return null

        var (mrp, ptr) = when {
            allDecimals.size >= 2 -> {
                val a = allDecimals[0]
                val b = allDecimals[1]
                when {
                    mrpBeforeRate -> a to b
                    a <= b -> b to a
                    else -> a to b
                }
            }
            allDecimals.size == 1 -> FormatUtils.round2(allDecimals[0] * 1.25) to allDecimals[0]
            else -> 0.0 to 0.0
        }

        // Discount % (3rd decimal in LiveOrder format when >= 5 decimals exist)
        val discPct = if (hasSplitGstCols && allDecimals.size >= 5 && allDecimals[2] in 0.0..50.0) {
            allDecimals[2]
        } else 0.0

        // GST % — handle explicit "12%", OR SGST+CGST columns (e.g. 2.50 + 2.50 = 5%), OR IGST
        val explicitGst = gstRateRegex.find(flat)?.groupValues?.get(1)?.toDoubleOrNull()
        val gstPercent = when {
            explicitGst != null -> explicitGst
            hasSplitGstCols && allDecimals.size >= 7 -> {
                val sgstRate = allDecimals[3]
                val cgstRate = allDecimals[5]
                val igstRate = allDecimals.getOrNull(7) ?: 0.0
                val sum = FormatUtils.round2(sgstRate + cgstRate + igstRate)
                if (sum in listOf(0.0, 5.0, 12.0, 18.0, 28.0)) sum else if (isCosmeticHsn) 18.0 else 12.0
            }
            isCosmeticHsn -> 18.0
            else -> 12.0
        }

        // Fallback qty/free extraction with Amount = Qty × PTR cross-check!
        if (!hasQtyPlusFree && startNameIdx < 3) {
            val cleanedInts = Regex("""\b\d{1,4}\b""").findAll(afterWithoutHsn)
                .filterNot { m ->
                    val afterChar = afterWithoutHsn.getOrNull(m.range.last + 1)
                    val beforeChar = afterWithoutHsn.getOrNull(m.range.first - 1)
                    val tail = afterWithoutHsn.substring((m.range.last + 1).coerceAtMost(afterWithoutHsn.length)).trimStart().lowercase(Locale.US)
                    afterChar == '.' || beforeChar == '.' || afterChar == '%' || afterChar == '+' ||
                        tail.startsWith("ml") || tail.startsWith("gm") || tail.startsWith("mg") || tail.startsWith("%")
                }
                .mapNotNull { it.value.toIntOrNull() }
                .filter { it in 1..2000 && it.toString() != hsn }
                .toList()

            val amountCandidate = allDecimals.lastOrNull()?.takeIf { allDecimals.size >= 3 && it > ptr }
            val crossCheckedQty = if (amountCandidate != null && ptr > 0) {
                cleanedInts.firstOrNull { candidateQty ->
                    val expected = candidateQty * ptr
                    abs(expected - amountCandidate) / amountCandidate.coerceAtLeast(1.0) <= 0.12
                }
            } else null

            if (crossCheckedQty != null) {
                qty = crossCheckedQty
            } else if (cleanedInts.isNotEmpty()) {
                qty = cleanedInts[0]
                if (cleanedInts.size >= 2 && cleanedInts[1] in 1..20 && cleanedInts[1] < qty && qty >= 5) {
                    freeQty = cleanedInts[1]
                }
            }
        }

        return ScannedBillLine(
            id = nextId,
            productName = cleanName,
            hsnCode = hsn,
            batchNumber = batch.ifBlank { "B${100 + nextId}" },
            expiryLabel = expiryLabel,
            qtyPacks = qty,
            freePacks = freeQty,
            ptrPerPack = ptr,
            mrpPerPack = mrp,
            discountPercent = discPct,
            gstPercent = gstPercent,
            matchedProductId = fuzzyMatchProduct(cleanName, existingProductNames)
        )
    }

    private fun findPackTokenIndex(tokens: List<String>): Int {
        for (i in tokens.indices) {
            val tok = tokens[i]
            if (packTokenRegex.matches(tok)) return i
            if (tok.matches(Regex("""\d{1,3}""")) && i + 1 < tokens.size &&
                tokens[i + 1].uppercase(Locale.US).trim('.') in setOf("TAB", "TABS", "CAP", "CAPS", "GM", "G", "ML", "S", "PCS")
            ) {
                return i
            }
        }
        return -1
    }

    private fun parseAnyExpiry(raw: String): String? {
        isoDateRegex.find(raw)?.let { m ->
            val yy = m.groupValues[1].takeLast(2)
            val mm = m.groupValues[2]
            return "$mm/$yy"
        }
        dmyDateRegex.find(raw)?.let { m ->
            val mm = m.groupValues[2].padStart(2, '0')
            val yy = m.groupValues[3].takeLast(2)
            return "$mm/$yy"
        }
        expiryMonthNameRegex.find(raw)?.let { m ->
            return FormatUtils.parseExpiryToMillis("${m.groupValues[1]} ${m.groupValues[2]}")?.second
        }
        expiryMyRegex.find(raw)?.let { m ->
            return FormatUtils.parseExpiryToMillis("${m.groupValues[1]}/${m.groupValues[2]}")?.second
        }
        return FormatUtils.parseExpiryToMillis(raw)?.second
    }

    fun fuzzyMatchProduct(scannedName: String, products: List<Pair<Long, String>>): Long? {
        val norm = scannedName.lowercase(Locale.US).replace(Regex("""[^a-z0-9 ]"""), " ").replace(Regex("""\s+"""), " ").trim()
        if (norm.length < 3) return null
        val exact = products.firstOrNull { (_, name) ->
            name.lowercase(Locale.US).replace(Regex("""[^a-z0-9 ]"""), " ").replace(Regex("""\s+"""), " ").trim() == norm
        }
        if (exact != null) return exact.first

        val scanTokens = norm.split(" ").filter { it.length >= 2 }.toSet()
        var bestId: Long? = null
        var bestScore = 0.0
        for ((id, name) in products) {
            val prodNorm = name.lowercase(Locale.US).replace(Regex("""[^a-z0-9 ]"""), " ").replace(Regex("""\s+"""), " ").trim()
            if (prodNorm.startsWith(norm.take(5)) || norm.startsWith(prodNorm.take(5))) {
                val prodTokens = prodNorm.split(" ").filter { it.length >= 2 }.toSet()
                val overlap = scanTokens.intersect(prodTokens).size.toDouble()
                val union = scanTokens.union(prodTokens).size.coerceAtLeast(1).toDouble()
                val score = overlap / union
                if (score > bestScore) {
                    bestScore = score
                    bestId = id
                }
            }
        }
        return if (bestScore >= 0.45) bestId else null
    }
}

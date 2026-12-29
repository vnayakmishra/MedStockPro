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
    private val packTokenRegex = Regex("""^(?:\d+[*xX×]\d+\s*(?:CAP|TAB|GM|G|ML|S|PCS|NOS)?\.?|\d+\s*(?:S|TAB|TABS|CAP|CAPS|GM|G|ML|PCS|NOS)\.?)$""", RegexOption.IGNORE_CASE)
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
        "dist amt", "use liveorder", "terms &", "bank details", "bank detail", "ifsc",
        "net payable", "sub total", "tax summary", "gst summary", "thank you"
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
            // Split glued Batch + single-digit-month Expiry after a letter (e.g. "KVB0126109AS9/28" -> "KVB0126109AS 9/28")
            .replace(Regex("""(?<=[A-Z0-9]{3,14}[A-Z])(?=(?:0?[1-9]|1[0-2])/(?:2[4-9]|3[0-5])\b)"""), " ")
            // Split glued Batch + two-digit-month Expiry (e.g. "ABC1209/28" or "S2596803K10/27")
            .replace(Regex("""(?<=[A-Z][A-Z0-9]{4,12})(?=(?:0[1-9]|1[0-2])/(?:2[4-9]|3[0-5])\b)"""), " ")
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
        val rawTableLines = if (headerIdx >= 0) {
            lines.subList(headerIdx + 1, lines.size)
        } else {
            lines
        }

        // Isolate table body up to footer stop keywords (open-source region-isolation pattern)
        val tableBodyLines = mutableListOf<String>()
        for (rawLine in rawTableLines) {
            val lower = rawLine.lowercase(Locale.US)
            if (headerIdx >= 0 && footerStopKeywords.any { lower.startsWith(it) || lower.contains("grand total") || lower.contains("sgst payable") || lower.contains("gst 5.00%") || lower.contains("gst 12.00%") || lower.contains("gst 18.00%") }) {
                break
            }
            if (lower.startsWith("si ") || lower.startsWith("sr ") || lower.startsWith("si |") || lower.startsWith("product name") || lower.startsWith("qty |")) {
                continue
            }
            if (headerSkipKeywords.any { lower.startsWith(it) }) {
                continue
            }
            tableBodyLines.add(rawLine)
        }

        val isMrpBeforeRate = headerIdx >= 0 && detectMrpBeforeRate(lines[headerIdx])
        val hasSplitGstCols = headerIdx >= 0 && detectSplitGstColumns(lines[headerIdx])

        val directParsed = parseTableLines(tableBodyLines, isMrpBeforeRate, hasSplitGstCols, existingProductNames)
        val finalItems = if (directParsed.size < 2 && headerIdx >= 0) {
            val stitched = stitchSplitTableRows(tableBodyLines)
            val stitchedParsed = if (stitched.size != tableBodyLines.size) {
                parseTableLines(stitched, isMrpBeforeRate, hasSplitGstCols, existingProductNames)
            } else emptyList()
            if (stitchedParsed.size > directParsed.size) stitchedParsed else directParsed
        } else {
            directParsed
        }

        return ScannedBillDraft(
            invoiceNumber = invoiceNumber.ifBlank { "PUR-${System.currentTimeMillis() % 100000}" },
            supplierName = supplierName,
            supplierGstin = gstin,
            invoiceDateMillis = invoiceDateMillis,
            items = finalItems,
            rawText = rawText
        )
    }

    private fun parseTableLines(
        tableLines: List<String>,
        isMrpBeforeRate: Boolean,
        hasSplitGstCols: Boolean,
        existingProductNames: List<Pair<Long, String>>
    ): List<ScannedBillLine> {
        val parsedItems = mutableListOf<ScannedBillLine>()
        var nextId = 1
        var idx = 0
        while (idx < tableLines.size) {
            val rawLine = tableLines[idx]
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
        return parsedItems
    }

    /**
     * Repairs creased/tilted wide GST bills where ML Kit splits left columns
     * ("1. 10 1*20 AVIL 50") and right columns ("6P1566A 5/29 30049099 1208.00 ...")
     * into separate lines (either interleaved or in two separate vertical blocks).
     */
    private fun stitchSplitTableRows(lines: List<String>): List<String> {
        fun isRightOnly(s: String): Boolean {
            val l = s.lowercase(Locale.US)
            if (l.contains("total") || l.contains("gst 5") || l.contains("gst 12")) return false
            val hasExp = anyExpiryRegex.containsMatchIn(s)
            val decs = decimalRegex.findAll(s).count()
            val flat = s.replace("|", " ").trim()
            val tokens = flat.split(Regex("""\s+""")).filter { it.isNotBlank() }
            val alphaWords = tokens.count { tok -> tok.length >= 3 && tok.all(Char::isLetter) }
            return (hasExp || decs >= 2) && alphaWords == 0
        }

        fun isLeftOnly(s: String): Boolean {
            val l = s.lowercase(Locale.US)
            if (footerStopKeywords.any { l.startsWith(it) } || headerSkipKeywords.any { l.startsWith(it) }) return false
            val hasExp = anyExpiryRegex.containsMatchIn(s)
            val decs = decimalRegex.findAll(s).count()
            val alphaCount = s.count(Char::isLetter)
            return !hasExp && decs <= 1 && alphaCount >= 3
        }

        // Case 1: contiguous left-only block followed by right-only block (very common on creased 13-col bills)
        val leftLines = lines.filter { isLeftOnly(it) }
        val rightLines = lines.filter { isRightOnly(it) }
        if (leftLines.size >= 2 && rightLines.size >= 2 && kotlin.math.abs(leftLines.size - rightLines.size) <= 2) {
            val pairCount = minOf(leftLines.size, rightLines.size)
            val zipped = mutableListOf<String>()
            for (i in 0 until pairCount) {
                zipped.add("${leftLines[i]} | ${rightLines[i]}")
            }
            return zipped
        }

        // Case 2: interleaved adjacent pairs (left row immediately followed by right row)
        val out = mutableListOf<String>()
        var i = 0
        while (i < lines.size) {
            if (i + 1 < lines.size && isLeftOnly(lines[i]) && isRightOnly(lines[i + 1])) {
                out.add("${lines[i]} | ${lines[i + 1]}")
                i += 2
            } else {
                out.add(lines[i])
                i++
            }
        }
        return out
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

    private fun parseDateInSubstring(text: String): Long? {
        isoDateRegex.find(text)?.let { m ->
            return runCatching { isoDateParser.get()!!.parse(m.value)?.time }.getOrNull()
        }
        dmyDateRegex.find(text)?.let { m ->
            val raw = m.value.replace("-", "/").replace(".", "/")
            val parts = raw.split("/")
            if (parts.size == 3) {
                val dd = parts[0].padStart(2, '0')
                val mm = parts[1].padStart(2, '0')
                val yyyy = if (parts[2].length == 2) "20${parts[2]}" else parts[2]
                return runCatching { dmyDateParser.get()!!.parse("$dd/$mm/$yyyy")?.time }.getOrNull()
            }
        }
        dMmmYRegex.find(text)?.let { m ->
            val dd = m.groupValues[1].padStart(2, '0')
            val mmm = m.groupValues[2].take(3)
            val yyyy = if (m.groupValues[3].length == 2) "20${m.groupValues[3]}" else m.groupValues[3]
            return runCatching { dMmmYParser.get()!!.parse("$dd $mmm $yyyy")?.time }.getOrNull()
        }
        return null
    }

    private fun extractInvoiceDate(lines: List<String>): Long? {
        val explicitLabel = Regex("""(?i)(?:invoice\s*date|inv\.?\s*date|bill\s*date|order\s*date)""")
        val inlineDateLabel = Regex("""(?i)(?<!due\s)\bdate\s*[:\-]""")
        val headerLines = lines.take(24)

        for (line in headerLines) {
            explicitLabel.find(line)?.let { m ->
                parseDateInSubstring(line.substring(m.range.first))?.let { return it }
            }
        }
        for (line in headerLines) {
            inlineDateLabel.find(line)?.let { m ->
                parseDateInSubstring(line.substring(m.range.first))?.let { return it }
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
        } else if (!hasQtyPlusFree && leadingInts.size >= 2 && leadingInts[0] != null && leadingInts[0]!! in 1..999 && leadingInts[1] != null && leadingInts[1]!! in 1..2000) {
            // Standard Indian pharma format: "Sn. | Qty | Pack | Product ..." or "Sn. | Qty | Product ..." (e.g. Get Well Medicals)
            qty = leadingInts[1]!!
            startNameIdx = 2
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
            val afterPack = (packIdx + skipCount).coerceAtMost(middleTokens.size)
            if (afterPack < middleTokens.size) middleTokens.subList(afterPack, middleTokens.size) else middleTokens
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

        // Discount % (3rd decimal in LiveOrder/GetWell/Marg format when >= 5 decimals exist)
        val discPct = if (hasSplitGstCols && allDecimals.size >= 5 && allDecimals[2] in 0.0..50.0) {
            allDecimals[2]
        } else 0.0

        // GST % — handle explicit "12%", 7+ decimal (SGST% SGST_AMT CGST% CGST_AMT),
        // AND 6-decimal format ([MRP, Rate, Dis, SGST%, CGST%, Amount] like Get Well Medicals!)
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
            hasSplitGstCols && allDecimals.size == 6 -> {
                val sum = FormatUtils.round2(allDecimals[3] + allDecimals[4])
                if (sum in listOf(0.0, 5.0, 12.0, 18.0, 28.0)) sum else if (isCosmeticHsn) 18.0 else 12.0
            }
            allDecimals.size == 6 && abs(allDecimals[3] - allDecimals[4]) <= 0.01 -> {
                val sum = FormatUtils.round2(allDecimals[3] + allDecimals[4])
                if (sum in listOf(0.0, 5.0, 12.0, 18.0, 28.0)) sum else if (isCosmeticHsn) 18.0 else 12.0
            }
            isCosmeticHsn -> 18.0
            else -> 12.0
        }

        // Cross-check Qty against Amount = Qty × PTR (handles OCR-missed Qty column cleanly!)
        val amountCandidate = allDecimals.lastOrNull()?.takeIf { allDecimals.size >= 3 && it > ptr }
        if (!hasQtyPlusFree && startNameIdx < 2) {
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
        } else if (amountCandidate != null && ptr > 0 && abs(qty * ptr - amountCandidate) / amountCandidate.coerceAtLeast(1.0) > 0.20) {
            // If leading qty looks wrong against Amount, double-check implied Qty from Amount / PTR
            val implied = Math.round(amountCandidate / ptr).toInt()
            if (implied in 1..500 && abs(implied * ptr - amountCandidate) / amountCandidate.coerceAtLeast(1.0) <= 0.10) {
                qty = implied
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

    // ---- Open-Source-Inspired 2D Header X-Coordinate Column Extraction Engine ----
    // (Pattern from gautam132002/Invoice-OCR, AlanAAG/invoice-extraction-mcp & invoice2data)

    private enum class BillColumnKind {
        SN, QTY, FREE, PACK, PRODUCT, BATCH, EXP, HSN, MRP, RATE, DIS, SGST, CGST, IGST, AMOUNT
    }

    private data class ColumnBand(
        val kind: BillColumnKind,
        val centerX: Float,
        val xStart: Float,
        val xEnd: Float
    )

    data class BillLineAudit(
        val lineId: Int,
        val warnings: List<String>
    )

    /**
     * Hybrid cascading parser:
     * 1. Strategy A: Header X-coordinate column alignment using 2D OCR bounding boxes (elementTokens/tokens).
     * 2. Strategy B: Deskewed row-text + split-row stitching parser (`parse(rowText)`).
     * Picks whichever draft produces MORE valid priced items, expiries & supplier metadata!
     */
    fun parseFromLayout(
        tokens: List<OcrToken>,
        rowText: String,
        elementTokens: List<OcrToken> = emptyList(),
        existingProductNames: List<Pair<Long, String>> = emptyList(),
        skewSlope: Float = 0f
    ): ScannedBillDraft {
        val textDraft = parse(rowText, existingProductNames)
        val boxSource = if (elementTokens.size >= 8) elementTokens else tokens
        val colDraft = if (boxSource.size >= 8) {
            runCatching {
                parseByColumnCoordinates(boxSource, rowText, textDraft, existingProductNames, skewSlope)
            }.getOrNull()
        } else null

        if (colDraft == null || colDraft.items.isEmpty()) return textDraft
        return if (draftQualityScore(colDraft) >= draftQualityScore(textDraft)) colDraft else textDraft
    }

    private fun draftQualityScore(draft: ScannedBillDraft): Int {
        val n = draft.items.size
        val priced = draft.items.count { it.mrpPerPack > 0.0 && it.ptrPerPack > 0.0 }
        val exp = draft.items.count { it.expiryLabel.isNotBlank() }
        val validBatch = draft.items.count { it.batchNumber.isNotBlank() && !it.batchNumber.matches(Regex("""B10\d""")) }
        val cleanNames = draft.items.count { it.productName.count(Char::isLetter) >= 3 && !it.productName.contains("3004") }
        val supplier = if (draft.supplierName.isNotBlank()) 35 else 0
        return (n * 100) + (priced * 55) + (exp * 35) + (validBatch * 25) + (cleanNames * 20) + supplier
    }

    private fun classifyHeaderToken(raw: String): BillColumnKind? {
        val norm = raw.lowercase(Locale.US).replace(Regex("""[^a-z0-9+]"""), "")
        return when {
            norm in setOf("sn", "sno", "sr", "srno", "sl", "slno", "si") -> BillColumnKind.SN
            norm.startsWith("qty") || norm.startsWith("qnty") || norm == "oty" || norm.startsWith("oty+") -> BillColumnKind.QTY
            norm == "free" || norm == "fr" || norm == "sch" || norm == "scheme" -> BillColumnKind.FREE
            norm == "pack" || norm == "pkg" || norm == "packing" -> BillColumnKind.PACK
            norm in setOf("product", "item", "description", "particulars", "medicine", "name") || norm.startsWith("productname") -> BillColumnKind.PRODUCT
            norm.startsWith("batch") || norm == "bno" -> BillColumnKind.BATCH
            norm == "exp" || norm == "expiry" || norm == "expdt" -> BillColumnKind.EXP
            norm == "hsn" || norm == "hsncode" || norm == "sac" -> BillColumnKind.HSN
            norm == "mrp" || norm == "mrtp" -> BillColumnKind.MRP
            norm == "rate" || norm == "ptr" || norm == "prate" || norm == "netrate" -> BillColumnKind.RATE
            norm in setOf("dis", "disc", "discount", "cd") -> BillColumnKind.DIS
            norm.startsWith("sgst") -> BillColumnKind.SGST
            norm.startsWith("cgst") -> BillColumnKind.CGST
            norm.startsWith("igst") -> BillColumnKind.IGST
            norm in setOf("amount", "amt", "total", "value", "netamt") -> BillColumnKind.AMOUNT
            else -> null
        }
    }

    private fun groupTokensIntoDeskewedRows(tokens: List<OcrToken>, skewSlope: Float): List<List<OcrToken>> {
        if (tokens.isEmpty()) return emptyList()
        val deskewY: (OcrToken) -> Float = { t -> t.centerY - t.centerX * skewSlope }
        val sorted = tokens.sortedBy(deskewY)
        val heights = sorted.map { it.height }.sorted()
        val medianHeight = heights[heights.size / 2].toFloat().coerceAtLeast(8f)
        val yTol = (medianHeight * 0.70f).coerceAtLeast(6f)

        val rows = mutableListOf<MutableList<OcrToken>>()
        for (tok in sorted) {
            val ty = deskewY(tok)
            val target = rows.lastOrNull { r ->
                val avgY = r.map(deskewY).average().toFloat()
                kotlin.math.abs(ty - avgY) <= yTol
            }
            if (target != null) target.add(tok) else rows.add(mutableListOf(tok))
        }
        return rows.map { it.sortedBy { t -> t.left } }
    }

    private fun parseByColumnCoordinates(
        tokens: List<OcrToken>,
        rawText: String,
        metaSource: ScannedBillDraft,
        existingProductNames: List<Pair<Long, String>>,
        skewSlope: Float
    ): ScannedBillDraft? {
        val rows = groupTokensIntoDeskewedRows(tokens, skewSlope)
        if (rows.size < 3) return null

        // Locate the header row with the most recognized invoice column labels (need >= 4)
        var headerRowIdx = -1
        var bestCols = emptyList<Pair<BillColumnKind, OcrToken>>()
        for (i in rows.indices) {
            val matched = mutableListOf<Pair<BillColumnKind, OcrToken>>()
            val seen = mutableSetOf<BillColumnKind>()
            for (tok in rows[i]) {
                val kind = classifyHeaderToken(tok.text) ?: continue
                if (kind !in seen) {
                    matched.add(kind to tok)
                    seen.add(kind)
                }
            }
            if (matched.size > bestCols.size) {
                bestCols = matched
                headerRowIdx = i
            }
        }
        if (headerRowIdx < 0 || bestCols.size < 4) return null
        val kinds = bestCols.map { it.first }.toSet()
        if (BillColumnKind.PRODUCT !in kinds && BillColumnKind.BATCH !in kinds) return null
        if (BillColumnKind.MRP !in kinds && BillColumnKind.RATE !in kinds && BillColumnKind.AMOUNT !in kinds) return null

        // Build non-overlapping X bands using midpoints between sorted header column centers
        val sortedHeaders = bestCols.sortedBy { it.second.centerX }
        val bands = sortedHeaders.mapIndexed { idx, (kind, tok) ->
            val xStart = if (idx == 0) Float.NEGATIVE_INFINITY else (sortedHeaders[idx - 1].second.centerX + tok.centerX) / 2f
            val xEnd = if (idx == sortedHeaders.lastIndex) Float.POSITIVE_INFINITY else (tok.centerX + sortedHeaders[idx + 1].second.centerX) / 2f
            ColumnBand(kind, tok.centerX, xStart, xEnd)
        }

        val items = mutableListOf<ScannedBillLine>()
        var nextId = 1
        val hasSplitGst = BillColumnKind.SGST in kinds && BillColumnKind.CGST in kinds

        for (rIdx in (headerRowIdx + 1) until rows.size) {
            val rowTokens = rows[rIdx]
            val joined = rowTokens.joinToString(" ") { it.text }
            val lower = joined.lowercase(Locale.US)
            if (footerStopKeywords.any { lower.startsWith(it) || lower.contains("grand total") || lower.contains("sgst payable") || lower.contains("class total") || lower.contains("gst 5.00") || lower.contains("gst 12.00") || lower.contains("gst 18.00") }) {
                break
            }
            if (lower.startsWith("class ") || lower.contains("sub total") || lower.contains("total gst")) break

            // Assign each token into the exact column band containing its horizontal center
            val cells = mutableMapOf<BillColumnKind, MutableList<String>>()
            for (tok in rowTokens) {
                val band = bands.firstOrNull { tok.centerX >= it.xStart && tok.centerX < it.xEnd } ?: continue
                cells.getOrPut(band.kind) { mutableListOf() }.add(tok.text)
            }

            val rawProd = cells[BillColumnKind.PRODUCT]?.joinToString(" ").orEmpty().trim()
            val rawBatchCell = repairBillOcrLine(cells[BillColumnKind.BATCH]?.joinToString(" ").orEmpty())
            val rawExpCell = repairBillOcrLine(cells[BillColumnKind.EXP]?.joinToString(" ").orEmpty())
            val rawQtyCell = cells[BillColumnKind.QTY]?.joinToString(" ").orEmpty()
            val rawFreeCell = cells[BillColumnKind.FREE]?.joinToString(" ").orEmpty()
            val rawHsnCell = repairBillOcrLine(cells[BillColumnKind.HSN]?.joinToString(" ").orEmpty())

            // Handle glued "KVB0126109AS 9/28" inside Batch or Exp cell
            val combinedBatchExp = "$rawBatchCell $rawExpCell".trim()
            val expMatch = anyExpiryRegex.find(combinedBatchExp) ?: anyExpiryRegex.find(repairBillOcrLine(joined))
            val expiryLabel = expMatch?.let { parseAnyExpiry(it.value).orEmpty() }.orEmpty()

            val batchCandidate = combinedBatchExp.let { text ->
                if (expMatch != null && text.contains(expMatch.value)) text.replace(expMatch.value, " ").trim() else text
            }.split(Regex("""\s+""")).firstOrNull { tok ->
                tok.length in 3..16 && tok.any(Char::isDigit) && !decimalRegex.matches(tok)
            }.orEmpty().uppercase(Locale.US)

            val mrp = cells[BillColumnKind.MRP]?.joinToString(" ")?.let { firstNumber(it) } ?: 0.0
            val rate = cells[BillColumnKind.RATE]?.joinToString(" ")?.let { firstNumber(it) } ?: 0.0
            val dis = cells[BillColumnKind.DIS]?.joinToString(" ")?.let { firstNumber(it) } ?: 0.0
            val sgst = cells[BillColumnKind.SGST]?.joinToString(" ")?.let { firstNumber(it) } ?: 0.0
            val cgst = cells[BillColumnKind.CGST]?.joinToString(" ")?.let { firstNumber(it) } ?: 0.0
            val igst = cells[BillColumnKind.IGST]?.joinToString(" ")?.let { firstNumber(it) } ?: 0.0
            val amount = cells[BillColumnKind.AMOUNT]?.joinToString(" ")?.let { firstNumber(it) } ?: 0.0

            val hsn = hsnRegex.find(rawHsnCell)?.value
                ?: hsnRegex.find(joined)?.value
                ?: "3004"
            val isCosmeticHsn = hsn.startsWith("33") || hsn.startsWith("34")

            // Skip empty/noise/subtotal rows
            val cleanName = rawProd.replace(Regex("""\s+"""), " ").trim(' ', '-', ',', '|', '.')
            if (cleanName.length < 2 || cleanName.count(Char::isLetter) < 2) continue
            if (mrp <= 0.0 && rate <= 0.0 && amount <= 0.0 && expiryLabel.isBlank()) continue

            var qty = 1
            var freeQty = 0
            qtyPlusFreeRegex.find(rawQtyCell)?.let { m ->
                qty = m.groupValues[1].toIntOrNull()?.coerceIn(1, 2000) ?: 1
                freeQty = m.groupValues[2].toIntOrNull()?.coerceIn(0, 200) ?: 0
            } ?: run {
                val qMatch = Regex("""\b(\d{1,4})\b""").find(rawQtyCell)
                if (qMatch != null) qty = qMatch.groupValues[1].toIntOrNull()?.coerceIn(1, 2000) ?: 1
                val fMatch = Regex("""\b(\d{1,3})\b""").find(rawFreeCell)
                if (fMatch != null) freeQty = fMatch.groupValues[1].toIntOrNull()?.coerceIn(0, 200) ?: 0
            }

            // Arithmetic sanity check: if Qty × Rate disagrees with Amount, trust clean integer Amount / Rate
            if (amount > 0 && rate > 0 && abs(qty * rate - amount) / amount.coerceAtLeast(1.0) > 0.20) {
                val implied = Math.round(amount / rate).toInt()
                if (implied in 1..500 && abs(implied * rate - amount) / amount.coerceAtLeast(1.0) <= 0.10) {
                    qty = implied
                }
            }

            val finalPtr = when {
                rate > 0 -> rate
                amount > 0 && qty > 0 -> FormatUtils.round2(amount / qty)
                else -> 0.0
            }
            val finalMrp = if (mrp > 0) mrp else if (finalPtr > 0) FormatUtils.round2(finalPtr * 1.25) else 0.0

            val taxSum = FormatUtils.round2(sgst + cgst + igst)
            val gstPercent = when {
                hasSplitGst && taxSum in listOf(0.0, 5.0, 12.0, 18.0, 28.0) -> taxSum
                igst in listOf(5.0, 12.0, 18.0, 28.0) -> igst
                taxSum in listOf(5.0, 12.0, 18.0, 28.0) -> taxSum
                isCosmeticHsn -> 18.0
                else -> 12.0
            }

            items.add(
                ScannedBillLine(
                    id = nextId,
                    productName = cleanName,
                    hsnCode = hsn,
                    batchNumber = batchCandidate.ifBlank { "B${100 + nextId}" },
                    expiryLabel = expiryLabel,
                    qtyPacks = qty,
                    freePacks = freeQty,
                    ptrPerPack = finalPtr,
                    mrpPerPack = finalMrp,
                    discountPercent = dis.takeIf { it in 0.0..50.0 } ?: 0.0,
                    gstPercent = gstPercent,
                    matchedProductId = fuzzyMatchProduct(cleanName, existingProductNames)
                )
            )
            nextId++
        }

        if (items.isEmpty()) return null
        return metaSource.copy(items = items, rawText = rawText)
    }

    private fun firstNumber(text: String): Double? {
        val repaired = text.replace(Regex("""(?<=\d),(?=\d{2}\b)"""), ".")
        return decimalRegex.find(repaired)?.value?.toDoubleOrNull()
            ?: Regex("""\b\d{1,6}\b""").find(repaired)?.value?.toDoubleOrNull()
    }

    /**
     * Built-in AI-style arithmetic & sanity auditor: flags suspicious rows BEFORE saving to stock
     * (missing expiry, zero rate/MRP, MRP < Rate, unusually high discount, placeholder batch).
     */
    fun auditBillItems(items: List<ScannedBillLine>): List<BillLineAudit> {
        return items.mapNotNull { line ->
            val w = mutableListOf<String>()
            if (line.productName.length < 3) w.add("Verify product name")
            if (line.expiryLabel.isBlank()) w.add("Missing expiry")
            if (line.batchNumber.isBlank() || line.batchNumber.matches(Regex("""B10\d"""))) w.add("Verify batch")
            if (line.ptrPerPack <= 0.0) w.add("Rate missing")
            if (line.mrpPerPack <= 0.0) w.add("MRP missing")
            if (line.mrpPerPack > 0.0 && line.ptrPerPack > line.mrpPerPack) w.add("Rate > MRP")
            if (line.discountPercent > 35.0) w.add("High discount (${line.discountPercent}%)")
            if (w.isEmpty()) null else BillLineAudit(line.id, w)
        }
    }
}

package com.medstock.pro.domain.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.provider.OpenableColumns
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.medstock.pro.data.local.entity.CatalogueProductEntity
import com.medstock.pro.domain.intelligence.ProductKnowledgeBase
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Locale
import kotlin.coroutines.resume

enum class CatalogueField(val label: String) {
    IGNORE("Ignore / Extra Info"),
    PRODUCT_NAME("Product Name"),
    BRAND("Brand Name"),
    COMPOSITION("Composition / Salt"),
    STRENGTH("Strength"),
    DOSAGE_FORM("Dosage Form"),
    PACK_SIZE("Pack Size"),
    MANUFACTURER("Manufacturer / Company"),
    CATEGORY("Category"),
    HSN("HSN Code"),
    GST("GST %"),
    MRP("MRP"),
    BARCODE("Barcode / EAN")
}

enum class DuplicatePolicy(val label: String) {
    SKIP("Skip Duplicates"),
    MERGE("Merge Missing Fields"),
    UPDATE("Update Existing")
}

enum class CatalogueRowStatus {
    NEW,
    DUPLICATE_CATALOGUE,
    ALREADY_IN_STOCK
}

data class CatalogueColumnMapping(
    /** Maps column index -> target CatalogueField. */
    val mapping: Map<Int, CatalogueField> = emptyMap()
) {
    fun fieldFor(colIdx: Int): CatalogueField = mapping[colIdx] ?: CatalogueField.IGNORE
    fun withColumn(colIdx: Int, field: CatalogueField): CatalogueColumnMapping {
        val next = mapping.toMutableMap()
        if (field != CatalogueField.IGNORE) {
            // Avoid two columns accidentally clobbering the same required field except IGNORE
            val prevKey = next.entries.firstOrNull { it.value == field && it.key != colIdx }?.key
            if (prevKey != null) next[prevKey] = CatalogueField.IGNORE
        }
        next[colIdx] = field
        return copy(mapping = next)
    }
}

data class CatalogueRawImport(
    val fileName: String,
    val fileType: String, // "PDF", "XLSX", "XLS", "CSV", "TSV"
    val headers: List<String>,
    val rows: List<List<String>>,
    val isTabular: Boolean,
    val isScannedPdf: Boolean = false,
    val warnings: List<String> = emptyList(),
    val errors: List<String> = emptyList()
)

data class CataloguePreviewRow(
    val index: Int,
    val name: String,
    val brandName: String = "",
    val genericName: String = "",
    val strength: String = "",
    val dosageForm: String = "",
    val packSize: String = "",
    val manufacturer: String = "",
    val category: String = "Tablet",
    val hsnCode: String = "3004",
    val gstPercent: Double = 12.0,
    val mrp: Double = 0.0,
    val barcode: String? = null,
    val extraInfo: String = "",
    val isIncomplete: Boolean = false,
    val status: CatalogueRowStatus = CatalogueRowStatus.NEW,
    val matchedCatalogueId: Long? = null,
    val matchedInventoryProductId: Long? = null
)

data class CataloguePreviewResult(
    val rows: List<CataloguePreviewRow>,
    val totalDetected: Int,
    val recognizedCount: Int,
    val duplicateCount: Int,
    val alreadyInStockCount: Int,
    val incompleteCount: Int,
    val unrecognizedHeaders: List<String>,
    val errors: List<String>
)

data class ExistingStockSignature(
    val productId: Long,
    val name: String,
    val genericName: String = "",
    val barcode: String? = null
)

/**
 * Multi-format Preloaded Medicine Catalogue importer (PDF digital + scanned OCR, XLSX, HTML-XLS, CSV, TSV).
 * Pure-Kotlin parsing, mapping, preview, and fast O(N) duplicate detection are JVM unit-testable.
 *
 * Strictly NEVER writes to physical stock, batches, purchases, or sales.
 */
object CatalogueFileImporter {

    private const val MAX_FILE_BYTES = 35 * 1024 * 1024
    private const val MAX_PDF_OCR_PAGES = 25

    @Volatile
    private var pdfBoxInitialized = false

    suspend fun loadRawFromUri(
        context: Context,
        uri: Uri,
        onProgress: ((String) -> Unit)? = null
    ): Result<CatalogueRawImport> = withContext(Dispatchers.IO) {
        runCatching {
            val mime = context.contentResolver.getType(uri).orEmpty().lowercase(Locale.US)
            val displayName = getDisplayName(context, uri).ifBlank { "catalogue_import" }
            val lowerName = displayName.lowercase(Locale.US)

            onProgress?.invoke("Reading $displayName...")
            val bytes = context.contentResolver.openInputStream(uri)?.use { readBounded(it, MAX_FILE_BYTES) }
                ?: error("Could not open selected file.")
            if (bytes.isEmpty()) error("Selected file is empty.")

            val isPdf = mime.contains("pdf") || lowerName.endsWith(".pdf") ||
                (bytes.size >= 4 && bytes[0] == '%'.code.toByte() && bytes[1] == 'P'.code.toByte() && bytes[2] == 'D'.code.toByte() && bytes[3] == 'F'.code.toByte())
            val isZipXlsx = lowerName.endsWith(".xlsx") || mime.contains("spreadsheetml") ||
                (bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte())
            val isBinaryOleXls = bytes.size >= 8 &&
                bytes[0] == 0xD0.toByte() && bytes[1] == 0xCF.toByte() &&
                bytes[2] == 0x11.toByte() && bytes[3] == 0xE0.toByte()

            when {
                isPdf -> {
                    onProgress?.invoke("Extracting text from PDF...")
                    val digitalText = extractDigitalPdfText(context, bytes)
                    val digitalRaw = if (digitalText.trim().length >= 16) {
                        parseFreeTextToRaw(digitalText, displayName, "PDF", isScanned = false)
                    } else null

                    if (digitalRaw != null && digitalRaw.rows.size >= 3) {
                        digitalRaw
                    } else {
                        onProgress?.invoke("Digital text sparse — running on-device OCR on PDF pages...")
                        val ocrText = extractScannedPdfTextWithOcr(context, uri, onProgress)
                        if (ocrText.isNotBlank()) {
                            val ocrRaw = parseFreeTextToRaw(ocrText, displayName, "PDF", isScanned = true)
                            if (digitalRaw != null && digitalRaw.rows.size > ocrRaw.rows.size) digitalRaw else ocrRaw
                        } else if (digitalRaw != null && digitalRaw.rows.isNotEmpty()) {
                            digitalRaw
                        } else {
                            error("No readable medicine rows found in PDF. If password-protected, unlock it first.")
                        }
                    }
                }
                isZipXlsx -> {
                    onProgress?.invoke("Parsing Excel (.xlsx)...")
                    val allRows = BillFileImporter.parseXlsxBytes(bytes)
                    if (allRows.isEmpty()) error("No rows found in Excel (.xlsx) file.")
                    buildTabularRaw(allRows, displayName, "XLSX")
                }
                isBinaryOleXls -> {
                    error("Old binary .xls format detected. Please Save As .xlsx, .csv, or PDF in Excel and retry.")
                }
                else -> {
                    val text = bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF")
                    if (text.contains("<tr", ignoreCase = true) && text.contains("<td", ignoreCase = true)) {
                        onProgress?.invoke("Parsing HTML table (.xls)...")
                        val rows = BillFileImporter.parseHtmlTable(text)
                        if (rows.isNotEmpty()) return@runCatching buildTabularRaw(rows, displayName, "XLS")
                    }
                    onProgress?.invoke("Parsing CSV / TSV rows...")
                    val fileType = if (lowerName.endsWith(".tsv")) "TSV" else "CSV"
                    val rows = BillFileImporter.parseDelimitedText(text)
                    if (rows.size >= 2 && rows.first().size >= 2) {
                        buildTabularRaw(rows, displayName, fileType)
                    } else {
                        parseFreeTextToRaw(text, displayName, fileType, isScanned = false)
                    }
                }
            }
        }
    }

    /** Builds tabular raw import, skipping blank preamble lines to locate the true header row. */
    fun buildTabularRaw(allRows: List<List<String>>, fileName: String, fileType: String): CatalogueRawImport {
        val cleaned = allRows.map { row -> row.map { it.trim() } }.filter { row -> row.any { it.isNotBlank() } }
        if (cleaned.isEmpty()) {
            return CatalogueRawImport(fileName, fileType, emptyList(), emptyList(), true, errors = listOf("File contains no non-empty rows."))
        }

        // Find the best header candidate among the first 8 rows
        val headerIdx = (0 until cleaned.size.coerceAtMost(8)).maxByOrNull { idx ->
            scoreHeaderRow(cleaned[idx])
        } ?: 0
        val headerScore = scoreHeaderRow(cleaned[headerIdx])

        val (headers, dataRows) = if (headerScore >= 2) {
            cleaned[headerIdx] to cleaned.drop(headerIdx + 1)
        } else {
            val maxCols = cleaned.maxOf { it.size }
            (1..maxCols).map { "Column $it" } to cleaned
        }

        val maxCols = maxOf(headers.size, dataRows.maxOfOrNull { it.size } ?: 0)
        val normalizedHeaders = (0 until maxCols).map { i -> headers.getOrElse(i) { "Column ${i + 1}" }.ifBlank { "Column ${i + 1}" } }
        val normalizedRows = dataRows.map { r -> (0 until maxCols).map { i -> r.getOrElse(i) { "" } } }
            .filter { r -> r.any { it.isNotBlank() } }

        val warnings = if (headerScore < 2) {
            listOf("Could not auto-detect header labels clearly. Please verify column mappings below.")
        } else emptyList()

        return CatalogueRawImport(
            fileName = fileName,
            fileType = fileType,
            headers = normalizedHeaders,
            rows = normalizedRows,
            isTabular = true,
            warnings = warnings
        )
    }

    private fun scoreHeaderRow(cells: List<String>): Int {
        var score = 0
        for (c in cells) {
            val field = guessFieldFromHeader(c)
            if (field != CatalogueField.IGNORE) score += 2
            else if (c.lowercase(Locale.US) in setOf("s.no", "sno", "sr", "sr.no", "sl", "sl.no", "#")) score += 1
        }
        return score
    }

    /** Automatically detects likely CatalogueField for a spreadsheet/CSV column header. */
    fun guessFieldFromHeader(rawHeader: String): CatalogueField {
        val h = rawHeader.trim().lowercase(Locale.US).replace(Regex("""[^a-z0-9%]+"""), " ").trim()
        if (h.isBlank()) return CatalogueField.IGNORE
        return when {
            h in setOf("sr", "sno", "s no", "sr no", "sl", "sl no", "serial", "id", "index", "code", "item code") -> CatalogueField.IGNORE
            h.contains("barcode") || h.contains("ean") || h.contains("gtin") || h.contains("upc") -> CatalogueField.BARCODE
            h.contains("mrp") || h.contains("max retail") || h == "price" || h == "rate" -> CatalogueField.MRP
            h.contains("hsn") -> CatalogueField.HSN
            h.contains("gst") || h.contains("tax") || h.contains("igst") -> CatalogueField.GST
            h.contains("salt") || h.contains("composition") || h.contains("generic") || h.contains("ingredient") || h.contains("molecule") || h.contains("formula") -> CatalogueField.COMPOSITION
            h.contains("strength") || h.contains("power") || h.contains("potency") -> CatalogueField.STRENGTH
            h.contains("dosage") || h.contains("form") || h == "type" -> CatalogueField.DOSAGE_FORM
            h.contains("pack") || h.contains("size") || h.contains("unit") || h.contains("net content") || h.contains("volume") || h.contains("wt") -> CatalogueField.PACK_SIZE
            h.contains("company") || h.contains("mfg") || h.contains("mfr") || h.contains("manufacturer") || h.contains("marketed") || h.contains("div") -> CatalogueField.MANUFACTURER
            h == "brand" || h.contains("brand name") -> CatalogueField.BRAND
            h.contains("category") || h.contains("group") || h.contains("class") || h.contains("segment") -> CatalogueField.CATEGORY
            h.contains("medicine") || h.contains("product") || h.contains("item") || h.contains("drug") || h == "name" || h.contains("particular") || h.contains("description") -> CatalogueField.PRODUCT_NAME
            else -> CatalogueField.IGNORE
        }
    }

    fun autoDetectMapping(headers: List<String>): CatalogueColumnMapping {
        val map = mutableMapOf<Int, CatalogueField>()
        val used = mutableSetOf<CatalogueField>()
        headers.forEachIndexed { idx, header ->
            val guessed = guessFieldFromHeader(header)
            if (guessed != CatalogueField.IGNORE && guessed !in used) {
                map[idx] = guessed
                used.add(guessed)
            } else {
                map[idx] = CatalogueField.IGNORE
            }
        }
        // Fallback: if nothing mapped to PRODUCT_NAME, pick first non-serial header
        if (CatalogueField.PRODUCT_NAME !in used && headers.isNotEmpty()) {
            val fallbackIdx = headers.indexOfFirst { h ->
                val l = h.lowercase(Locale.US)
                !l.contains("sr") && !l.contains("s.no") && !l.contains("sl") && !l.contains("no.") && l != "#"
            }.takeIf { it >= 0 } ?: 0
            map[fallbackIdx] = CatalogueField.PRODUCT_NAME
        }
        return CatalogueColumnMapping(map)
    }

    private val headerSkipRegex = Regex(
        """^(page\s+\d+|sr\.?\s*no|s\.?\s*no|sl\.?\s*no|medicine\s+name|product\s+list|price\s+list|catalogue|catalog|item\s+name|particulars|total\s+items|printed\s+on|date\s*:|continued|---)""",
        RegexOption.IGNORE_CASE
    )
    private val leadingSerialRegex = Regex("""^\s*\d{1,5}[.)\-]\s+""")
    private val trailingMrpRegex = Regex("""(?:₹|Rs\.?|INR|MRP\s*[:.]?\s*)\s*(\d+(?:[.,]\d{1,2})?)\s*$""", RegexOption.IGNORE_CASE)
    private val trailingPlainPriceRegex = Regex("""\s+(\d{1,5}\.\d{2})\s*$""")
    private val pipeOrMultiSpaceRegex = Regex("""\s*\|\s*|\t+|\s{2,}""")

    /** Parses digital PDF / OCR PDF / free-text medicine lists into structured raw rows. */
    fun parseFreeTextToRaw(
        text: String,
        fileName: String,
        fileType: String,
        isScanned: Boolean
    ): CatalogueRawImport {
        val rawLines = text.lines()
            .map { it.replace('\u00A0', ' ').trim() }
            .filter { it.length >= 3 && !headerSkipRegex.containsMatchIn(it) }

        if (rawLines.isEmpty()) {
            return CatalogueRawImport(fileName, fileType, emptyList(), emptyList(), false, isScanned, errors = listOf("No medicine lines detected."))
        }

        // Check if text lines are consistently pipe/tab/multi-space delimited tables
        val multiColLines = rawLines.count { pipeOrMultiSpaceRegex.split(it).size >= 3 }
        if (multiColLines >= (rawLines.size * 0.45).toInt().coerceAtLeast(3)) {
            val splitRows = rawLines.map { line ->
                pipeOrMultiSpaceRegex.split(line).map { it.trim() }.filter { it.isNotEmpty() }
            }.filter { it.size >= 2 }
            if (splitRows.size >= 2) {
                return buildTabularRaw(splitRows, fileName, fileType).copy(isScannedPdf = isScanned)
            }
        }

        // Otherwise treat each line as a medicine/cosmetic name with optional trailing MRP & pack info
        val parsedRows = mutableListOf<List<String>>()
        for (line in rawLines) {
            if (line.count { it.isLetter() } < 2) continue
            var work = leadingSerialRegex.replace(line, "").trim()
            var mrpStr = ""
            trailingMrpRegex.find(work)?.let { m ->
                mrpStr = m.groupValues[1].replace(",", ".")
                work = work.substring(0, m.range.first).trim().trimEnd('-', '|', ',', ':')
            } ?: trailingPlainPriceRegex.find(work)?.let { m ->
                val v = m.groupValues[1].toDoubleOrNull()
                if (v != null && v in 1.0..99999.0) {
                    mrpStr = m.groupValues[1]
                    work = work.substring(0, m.range.first).trim().trimEnd('-', '|', ',', ':')
                }
            }

            if (work.length < 2 || work.count { it.isLetter() } < 2) continue
            // Skip pure address / phone / disclaimer lines
            val lower = work.lowercase(Locale.US)
            if (lower.startsWith("http") || lower.contains("gstin") || lower.contains("www.") ||
                lower.contains("terms & conditions") || lower.contains("e.&o.e") || lower.contains("phone:")
            ) continue

            val formInfo = ProductKnowledgeBase.detectForm(work)
            val pack = ProductKnowledgeBase.normalizeNetContent(work)
                ?: ProductKnowledgeBase.normalizePackSize(work, formInfo) ?: ""
            val strength = ProductKnowledgeBase.strengthRegex.find(work)?.groupValues?.get(1)?.trim() ?: ""
            val inferredMfr = ProductKnowledgeBase.knownBrands.firstOrNull { lower.contains(it) }
                ?.replaceFirstChar { it.uppercaseChar() } ?: ""

            parsedRows.add(
                listOf(
                    work.take(120),
                    inferredMfr,
                    formInfo?.canonicalForm.orEmpty(),
                    strength,
                    pack,
                    formInfo?.category ?: "Tablet",
                    mrpStr
                )
            )
        }

        val headers = listOf("Medicine", "Company", "Form", "Strength", "Packing", "Category", "MRP")
        return CatalogueRawImport(
            fileName = fileName,
            fileType = fileType,
            headers = headers,
            rows = parsedRows,
            isTabular = false,
            isScannedPdf = isScanned,
            warnings = if (isScanned) listOf("Extracted via on-device OCR from scanned PDF — please review names & MRP before saving.") else emptyList()
        )
    }

    /**
     * Converts raw rows + chosen column mapping into a full preview with fast O(N) duplicate detection
     * against both existing catalogue records AND actual inventory products.
     */
    fun buildPreview(
        raw: CatalogueRawImport,
        mapping: CatalogueColumnMapping,
        existingCatalogue: List<CatalogueProductEntity>,
        existingInventory: List<ExistingStockSignature>
    ): CataloguePreviewResult {
        val unrecognizedHeaders = raw.headers.mapIndexedNotNull { idx, h ->
            if (mapping.fieldFor(idx) == CatalogueField.IGNORE && h.isNotBlank() &&
                !h.lowercase(Locale.US).matches(Regex("""^(sr\.?|s\.?|sl\.?|#).*"""))
            ) h else null
        }

        // Build O(1) lookup maps for existing catalogue & inventory
        val catByBarcode = HashMap<String, CatalogueProductEntity>(existingCatalogue.size)
        val catByKey = HashMap<String, CatalogueProductEntity>(existingCatalogue.size)
        val catByName = HashMap<String, CatalogueProductEntity>(existingCatalogue.size)
        for (c in existingCatalogue) {
            c.barcode?.trim()?.takeIf { it.isNotEmpty() }?.let { catByBarcode[it] = c }
            catByKey[duplicateKey(c.name, c.brandName, c.genericName, c.strength, c.packSize)] = c
            catByName[normalizeKey(c.name)] = c
        }

        val invByBarcode = HashMap<String, ExistingStockSignature>(existingInventory.size)
        val invByName = HashMap<String, ExistingStockSignature>(existingInventory.size)
        for (inv in existingInventory) {
            inv.barcode?.trim()?.takeIf { it.isNotEmpty() }?.let { invByBarcode[it] = inv }
            invByName[normalizeKey(inv.name)] = inv
        }

        val seenInFile = HashSet<String>(raw.rows.size)
        val previewRows = ArrayList<CataloguePreviewRow>(raw.rows.size)
        var dupCount = 0
        var inStockCount = 0
        var incompleteCount = 0
        val errors = raw.errors.toMutableList()

        raw.rows.forEachIndexed { rowIdx, cells ->
            var name = ""
            var brand = ""
            var generic = ""
            var strength = ""
            var form = ""
            var pack = ""
            var mfr = ""
            var category = ""
            var hsn = ""
            var gst: Double? = null
            var mrp = 0.0
            var barcode: String? = null
            val extras = mutableListOf<String>()

            cells.forEachIndexed { colIdx, rawVal ->
                val v = rawVal.trim()
                if (v.isEmpty()) return@forEachIndexed
                when (mapping.fieldFor(colIdx)) {
                    CatalogueField.PRODUCT_NAME -> name = if (name.isBlank()) v else "$name $v"
                    CatalogueField.BRAND -> brand = v
                    CatalogueField.COMPOSITION -> generic = if (generic.isBlank()) v else "$generic + $v"
                    CatalogueField.STRENGTH -> strength = v
                    CatalogueField.DOSAGE_FORM -> form = v
                    CatalogueField.PACK_SIZE -> pack = v
                    CatalogueField.MANUFACTURER -> mfr = v
                    CatalogueField.CATEGORY -> category = v
                    CatalogueField.HSN -> hsn = v
                    CatalogueField.GST -> gst = parseNumber(v)
                    CatalogueField.MRP -> mrp = parseNumber(v) ?: mrp
                    CatalogueField.BARCODE -> barcode = v.replace(Regex("""\s+"""), "").takeIf { it.isNotBlank() }
                    CatalogueField.IGNORE -> {
                        val headerLabel = raw.headers.getOrElse(colIdx) { "" }
                        if (headerLabel.isNotBlank() && !headerLabel.lowercase(Locale.US).matches(Regex("""^(sr\.?|s\.?|sl\.?|#).*"""))) {
                            extras.add("$headerLabel: $v")
                        }
                    }
                }
            }

            if (name.isBlank()) {
                if (brand.isNotBlank()) {
                    name = brand
                } else {
                    return@forEachIndexed
                }
            }
            if (name.length < 2) return@forEachIndexed

            // Infer pharmaceutical metadata locally without inventing stock/batch/expiry
            val formInfo = if (form.isNotBlank()) ProductKnowledgeBase.detectForm(form) ?: ProductKnowledgeBase.detectForm(name)
            else ProductKnowledgeBase.detectForm(name)

            val resolvedForm = form.ifBlank { formInfo?.canonicalForm.orEmpty() }
            val resolvedStrength = strength.ifBlank {
                ProductKnowledgeBase.strengthRegex.find(name)?.groupValues?.get(1)?.trim().orEmpty()
            }
            val resolvedPack = pack.ifBlank {
                ProductKnowledgeBase.normalizeNetContent(name)
                    ?: ProductKnowledgeBase.normalizePackSize(name, formInfo).orEmpty()
            }
            val resolvedCategory = category.ifBlank { formInfo?.category ?: "Tablet" }
            val resolvedHsn = hsn.ifBlank { formInfo?.hsnCode ?: "3004" }
            val resolvedGst = gst ?: formInfo?.gstPercent ?: 12.0

            val normName = normalizeKey(name)
            val dupKey = duplicateKey(name, brand, generic, resolvedStrength, resolvedPack)

            val catHit = barcode?.let { catByBarcode[it] } ?: catByKey[dupKey] ?: catByName[normName]
            val isIntraFileDup = !seenInFile.add(dupKey)
            val invHit = barcode?.let { invByBarcode[it] } ?: invByName[normName]

            val status = when {
                catHit != null || isIntraFileDup -> {
                    dupCount++
                    CatalogueRowStatus.DUPLICATE_CATALOGUE
                }
                invHit != null -> {
                    inStockCount++
                    CatalogueRowStatus.ALREADY_IN_STOCK
                }
                else -> CatalogueRowStatus.NEW
            }

            val incomplete = mfr.isBlank() && generic.isBlank() && mrp <= 0.0
            if (incomplete) incompleteCount++

            previewRows.add(
                CataloguePreviewRow(
                    index = rowIdx,
                    name = name.trim(),
                    brandName = brand.trim(),
                    genericName = generic.trim(),
                    strength = resolvedStrength,
                    dosageForm = resolvedForm,
                    packSize = resolvedPack,
                    manufacturer = mfr.trim(),
                    category = resolvedCategory,
                    hsnCode = resolvedHsn,
                    gstPercent = resolvedGst,
                    mrp = mrp.coerceAtLeast(0.0),
                    barcode = barcode,
                    extraInfo = extras.joinToString(" | "),
                    isIncomplete = incomplete,
                    status = status,
                    matchedCatalogueId = catHit?.id,
                    matchedInventoryProductId = invHit?.productId
                )
            )
        }

        val recognized = previewRows.count { !it.isIncomplete }
        return CataloguePreviewResult(
            rows = previewRows,
            totalDetected = previewRows.size,
            recognizedCount = recognized,
            duplicateCount = dupCount,
            alreadyInStockCount = inStockCount,
            incompleteCount = incompleteCount,
            unrecognizedHeaders = unrecognizedHeaders,
            errors = errors
        )
    }

    fun normalizeKey(value: String): String =
        value.lowercase(Locale.US).replace(Regex("""[^a-z0-9]+"""), "")

    fun duplicateKey(
        name: String,
        brand: String,
        composition: String,
        strength: String,
        packSize: String
    ): String {
        val n = normalizeKey(name)
        val b = normalizeKey(brand)
        val c = normalizeKey(composition).take(24)
        val s = normalizeKey(strength)
        val p = normalizeKey(packSize)
        return "$n|$b|$c|$s|$p"
    }

    private fun parseNumber(raw: String): Double? {
        val cleaned = raw.replace("₹", "")
            .replace("Rs.", "", ignoreCase = true)
            .replace("Rs", "", ignoreCase = true)
            .replace("%", "")
            .replace(",", "")
            .trim()
        return Regex("""\d+(?:\.\d+)?""").find(cleaned)?.value?.toDoubleOrNull()
    }

    private fun extractDigitalPdfText(context: Context, bytes: ByteArray): String {
        return runCatching {
            if (!pdfBoxInitialized) {
                PDFBoxResourceLoader.init(context.applicationContext)
                pdfBoxInitialized = true
            }
            PDDocument.load(ByteArrayInputStream(bytes)).use { doc ->
                val stripper = PDFTextStripper().apply {
                    sortByPosition = true
                    addMoreFormatting = false
                }
                stripper.getText(doc).orEmpty()
            }
        }.getOrDefault("")
    }

    private suspend fun extractScannedPdfTextWithOcr(
        context: Context,
        uri: Uri,
        onProgress: ((String) -> Unit)?
    ): String {
        val pfd = try {
            context.contentResolver.openFileDescriptor(uri, "r")
        } catch (_: SecurityException) {
            error("Permission denied while opening PDF. Please select the file again.")
        } ?: error("Could not open PDF.")
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val combined = StringBuilder()
        try {
            PdfRenderer(pfd).use { renderer ->
                val maxPages = renderer.pageCount.coerceAtMost(MAX_PDF_OCR_PAGES)
                for (i in 0 until maxPages) {
                    onProgress?.invoke("Scanning PDF page ${i + 1} of $maxPages...")
                    renderer.openPage(i).use { page ->
                        val isLandscape = page.width > page.height
                        val targetWidth = if (isLandscape) 2400 else 1800
                        val scale = (targetWidth.toFloat() / page.width.coerceAtLeast(1)).coerceIn(1.0f, 3.2f)
                        val width = (page.width * scale).toInt().coerceAtMost(2500)
                        val height = (page.height * scale).toInt().coerceAtMost(2600)
                        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        try {
                            var pageText = suspendCancellableCoroutine<String> { cont ->
                                recognizer.process(InputImage.fromBitmap(bmp, 0))
                                    .addOnSuccessListener { vt ->
                                        cont.resume(ImageOcrHelper.reconstructRowsFromVisionText(vt))
                                    }
                                    .addOnFailureListener { cont.resume("") }
                            }
                            if (pageText.length < 80) {
                                val enhanced = ImageOcrHelper.createHighContrastBitmap(bmp, contrast = 1.48f, brightness = -18f)
                                if (enhanced != null) {
                                    try {
                                        val alt = suspendCancellableCoroutine<String> { cont ->
                                            recognizer.process(InputImage.fromBitmap(enhanced, 0))
                                                .addOnSuccessListener { vt ->
                                                    cont.resume(ImageOcrHelper.reconstructRowsFromVisionText(vt))
                                                }
                                                .addOnFailureListener { cont.resume("") }
                                        }
                                        if (alt.length > pageText.length) pageText = alt
                                    } finally {
                                        enhanced.recycle()
                                    }
                                }
                            }
                            if (pageText.isNotBlank()) combined.appendLine(pageText)
                        } finally {
                            bmp.recycle()
                        }
                    }
                }
            }
        } catch (_: SecurityException) {
            error("This PDF is password-protected. Please unlock it first.")
        } finally {
            recognizer.close()
            pfd.close()
        }
        return combined.toString()
    }

    private fun readBounded(input: java.io.InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n == -1) break
            total += n
            if (total > maxBytes) error("File is too large (max ${maxBytes / (1024 * 1024)} MB).")
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun getDisplayName(context: Context, uri: Uri): String {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else ""
            }.orEmpty()
        }.getOrDefault("")
    }
}

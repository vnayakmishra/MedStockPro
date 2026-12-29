package com.medstock.pro.domain.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Xml
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.zip.ZipInputStream
import kotlin.coroutines.resume

/**
 * Zero-compromise universal bill importer (Image, Digital PDF via PDFBox,
 * Scanned PDF via PdfRenderer + row-sorted ML Kit OCR, CSV, TSV, XLSX, HTML-XLS).
 * Runs 100% free & on-device.
 */
object BillFileImporter {

    @Volatile
    private var pdfBoxInitialized = false

    private fun extractDigitalTextWithPdfBox(context: Context, bytes: ByteArray): String {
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

    private const val MAX_FILE_BYTES = 25 * 1024 * 1024
    private const val MAX_ZIP_ENTRY_BYTES = 20 * 1024 * 1024

    suspend fun importFromUri(
        context: Context,
        uri: Uri,
        existingProducts: List<Pair<Long, String>> = emptyList(),
        geminiApiKey: String = ""
    ): Result<ScannedBillDraft> = withContext(Dispatchers.IO) {
        runCatching {
            val mime = context.contentResolver.getType(uri).orEmpty().lowercase(Locale.US)
            val fileName = getDisplayName(context, uri).lowercase(Locale.US)

            val bytes = context.contentResolver.openInputStream(uri)?.use { readBounded(it, MAX_FILE_BYTES) }
                ?: error("Could not open selected file.")
            if (bytes.isEmpty()) error("Selected file is empty.")

            val isPdf = mime.contains("pdf") || fileName.endsWith(".pdf") ||
                (bytes.size >= 4 && bytes[0] == '%'.code.toByte() && bytes[1] == 'P'.code.toByte() && bytes[2] == 'D'.code.toByte() && bytes[3] == 'F'.code.toByte())

            val isZipXlsx = fileName.endsWith(".xlsx") || mime.contains("spreadsheetml") ||
                (bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte())

            val isBinaryOleXls = bytes.size >= 8 &&
                bytes[0] == 0xD0.toByte() && bytes[1] == 0xCF.toByte() &&
                bytes[2] == 0x11.toByte() && bytes[3] == 0xE0.toByte()

            val isImage = mime.startsWith("image/") ||
                fileName.endsWith(".jpg") || fileName.endsWith(".jpeg") ||
                fileName.endsWith(".png") || fileName.endsWith(".webp") ||
                (bytes.size >= 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()) ||
                (bytes.size >= 4 && bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() && bytes[2] == 0x4E.toByte())

            when {
                isPdf -> {
                    // 1. Try exact digital PDF text-layer first (0% OCR typos on LiveOrder/Marg/Tally/Busy PDFs!)
                    val digitalText = extractDigitalTextWithPdfBox(context, bytes)
                    val digitalDraft = if (digitalText.trim().length >= 20) {
                        BillOcrParser.parse(digitalText, existingProducts)
                    } else null
                    val digitalPricedCount = digitalDraft?.items?.count { it.mrpPerPack > 0 || it.ptrPerPack > 0 } ?: 0
                    if (digitalDraft != null && digitalPricedCount >= 2) {
                        digitalDraft
                    } else {
                        // 2. Fallback / compare against high-res 10-page contrast-enhanced OCR for scanned or watermarked PDFs
                        val ocrText = extractTextFromPdfWithOcr(context, uri)
                        if (ocrText.isNotBlank()) {
                            val ocrDraft = BillOcrParser.parse(ocrText, existingProducts)
                            val ocrPricedCount = ocrDraft.items.count { it.mrpPerPack > 0 || it.ptrPerPack > 0 }
                            when {
                                digitalDraft == null -> ocrDraft
                                ocrPricedCount > digitalPricedCount -> ocrDraft
                                ocrDraft.items.size > digitalDraft.items.size -> ocrDraft
                                digitalDraft.items.isNotEmpty() -> digitalDraft
                                else -> ocrDraft
                            }
                        } else if (digitalDraft != null) {
                            digitalDraft
                        } else {
                            error("No readable text found in PDF. If password-protected, unlock it first.")
                        }
                    }
                }
                isImage -> {
                    val aiDraft = if (geminiApiKey.trim().length >= 15) {
                        GeminiBillAiHelper.parseBillImage(context, uri, geminiApiKey, existingProducts)
                    } else null
                    if (aiDraft != null && aiDraft.items.isNotEmpty()) {
                        aiDraft
                    } else {
                        val layout = ImageOcrHelper.recognizeBillLayoutFromUri(context, uri).getOrThrow()
                        if (layout.rowText.isBlank() && layout.tokens.isEmpty()) {
                            error("No readable text found in image.")
                        }
                        BillOcrParser.parseFromLayout(
                            tokens = layout.tokens,
                            rowText = layout.rowText,
                            elementTokens = layout.elementTokens,
                            existingProductNames = existingProducts,
                            skewSlope = layout.skewSlope
                        )
                    }
                }
                isZipXlsx -> {
                    val rows = parseXlsxBytes(bytes)
                    if (rows.isEmpty()) error("No rows found in Excel (.xlsx) sheet.")
                    rowsToDraft(rows, fileName, existingProducts)
                }
                isBinaryOleXls -> {
                    error("Old binary .xls format detected. Please Save As .xlsx, .csv, or PDF in Excel/Tally/Marg and upload again.")
                }
                else -> {
                    val text = bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF")
                    if (text.contains("<tr", ignoreCase = true) && text.contains("<td", ignoreCase = true)) {
                        val rows = parseHtmlTable(text)
                        if (rows.isNotEmpty()) return@runCatching rowsToDraft(rows, fileName, existingProducts)
                    }
                    if (fileName.endsWith(".csv") || fileName.endsWith(".tsv") || fileName.endsWith(".xls") || mime.contains("csv") || looksDelimited(text)) {
                        val rows = parseDelimitedText(text)
                        if (rows.isNotEmpty()) {
                            val draft = rowsToDraft(rows, fileName, existingProducts)
                            if (draft.items.isNotEmpty()) return@runCatching draft
                        }
                    }
                    BillOcrParser.parse(text, existingProducts)
                }
            }
        }
    }

    private fun readBounded(input: java.io.InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n == -1) break
            total += n
            if (total > maxBytes) {
                error("File is too large (max ${maxBytes / (1024 * 1024)} MB).")
            }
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

    private fun looksDelimited(text: String): Boolean {
        val sampleLines = text.lines().filter { it.isNotBlank() }.take(5)
        if (sampleLines.size < 2) return false
        val firstCommas = sampleLines.first().count { it == ',' }
        val firstTabs = sampleLines.first().count { it == '\t' }
        return firstCommas >= 3 || firstTabs >= 3
    }

    private suspend fun extractTextFromPdfWithOcr(context: Context, uri: Uri): String {
        val pfd = try {
            context.contentResolver.openFileDescriptor(uri, "r")
        } catch (_: SecurityException) {
            error("Permission denied while opening PDF. Please pick the file again.")
        } ?: error("Could not open PDF descriptor.")
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val combined = StringBuilder()
        try {
            PdfRenderer(pfd).use { renderer ->
                val maxPages = renderer.pageCount.coerceAtMost(10)
                for (i in 0 until maxPages) {
                    renderer.openPage(i).use { page ->
                        val isLandscape = page.width > page.height
                        val targetWidth = if (isLandscape) 2600 else 2000
                        val scale = (targetWidth.toFloat() / page.width.coerceAtLeast(1)).coerceIn(1.0f, 3.8f)
                        val width = (page.width * scale).toInt().coerceAtMost(2700)
                        val height = (page.height * scale).toInt().coerceAtMost(2800)
                        val bmp = try {
                            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                        } catch (_: OutOfMemoryError) {
                            error("PDF page is too large for memory. Try taking a screenshot or photo of the bill.")
                        }
                        bmp.eraseColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        try {
                            var pageText = suspendCancellableCoroutine<String> { cont ->
                                recognizer.process(InputImage.fromBitmap(bmp, 0))
                                    .addOnSuccessListener { visionText ->
                                        cont.resume(ImageOcrHelper.reconstructRowsFromVisionText(visionText))
                                    }
                                    .addOnFailureListener { cont.resume("") }
                            }
                            if (pageText.length < 120) {
                                val enhanced = ImageOcrHelper.createHighContrastBitmap(bmp, contrast = 1.48f, brightness = -20f)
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
                            if (pageText.isNotBlank()) {
                                combined.appendLine(pageText)
                            }
                        } finally {
                            bmp.recycle()
                        }
                    }
                }
            }
        } catch (e: SecurityException) {
            error("This PDF appears to be password-protected. Please unlock it and try again.")
        } finally {
            recognizer.close()
            pfd.close()
        }
        return combined.toString()
    }

    /** Parses CSV, TSV, or semicolon-delimited text into rows of trimmed cells. */
    fun parseDelimitedText(text: String): List<List<String>> {
        val nonBlankLines = text.lines().filter { it.isNotBlank() }
        if (nonBlankLines.isEmpty()) return emptyList()

        val firstLine = nonBlankLines.take(10).maxByOrNull { l ->
            l.count { it == ',' || it == '\t' || it == ';' }
        } ?: nonBlankLines.first()
        val delimiter = when {
            firstLine.count { it == '\t' } >= firstLine.count { it == ',' } && firstLine.count { it == '\t' } >= 2 -> '\t'
            firstLine.count { it == ';' } > firstLine.count { it == ',' } && firstLine.count { it == ';' } >= 2 -> ';'
            else -> ','
        }

        return nonBlankLines.map { splitCsvLine(it, delimiter) }
            .filter { row -> row.any { it.isNotBlank() } }
    }

    private fun splitCsvLine(line: String, delimiter: Char): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                c == '"' -> {
                    if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                        current.append('"')
                        i++
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                c == delimiter && !inQuotes -> {
                    result.add(current.toString().trim())
                    current.clear()
                }
                else -> current.append(c)
            }
            i++
        }
        result.add(current.toString().trim())
        return result
    }

    /** Extracts rows from HTML table exports (used by Marg/Tally/Busy ".xls" files). */
    fun parseHtmlTable(html: String): List<List<String>> {
        val rowRegex = Regex("""(?is)<tr[^>]*>(.*?)</tr>""")
        val cellRegex = Regex("""(?is)<t[hd][^>]*>(.*?)</t[hd]>""")
        val tagStrip = Regex("""<[^>]+>""")
        return rowRegex.findAll(html).map { rowMatch ->
            cellRegex.findAll(rowMatch.groupValues[1]).map { cellMatch ->
                decodeHtmlEntities(cellMatch.groupValues[1].replace(tagStrip, " "))
                    .replace(Regex("""\s+"""), " ")
                    .trim()
            }.toList()
        }.filter { row -> row.any { it.isNotBlank() } }.toList()
    }

    /** Decodes common named and numeric HTML entities cleanly without android.text.Html (JVM-testable). */
    fun decodeHtmlEntities(input: String): String {
        val numericDecoded = Regex("""&#(x?[0-9a-fA-F]+);""").replace(input) { m ->
            val raw = m.groupValues[1]
            val code = if (raw.startsWith("x", ignoreCase = true)) raw.drop(1).toIntOrNull(16) else raw.toIntOrNull(10)
            if (code != null && code in 32..0x10FFFF) String(Character.toChars(code)) else m.value
        }
        return numericDecoded
            .replace("&nbsp;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&amp;", "&")
    }

    /** Minimal zero-dependency XLSX parser using ZipInputStream + Android XmlPullParser. */
    fun parseXlsxBytes(bytes: ByteArray): List<List<String>> {
        val sharedStrings = mutableListOf<String>()
        var sheetXml: ByteArray? = null

        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val entryName = entry.name.replace("\\", "/")
                when {
                    entryName.equals("xl/sharedStrings.xml", ignoreCase = true) -> {
                        val ssBytes = readBounded(zis, MAX_ZIP_ENTRY_BYTES)
                        sharedStrings.addAll(parseSharedStrings(ssBytes))
                    }
                    entryName.equals("xl/worksheets/sheet1.xml", ignoreCase = true) -> {
                        sheetXml = readBounded(zis, MAX_ZIP_ENTRY_BYTES)
                    }
                    sheetXml == null && entryName.startsWith("xl/worksheets/sheet", ignoreCase = true) && entryName.endsWith(".xml", ignoreCase = true) -> {
                        sheetXml = readBounded(zis, MAX_ZIP_ENTRY_BYTES)
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        val targetSheet = sheetXml ?: return emptyList()
        return parseSheetXml(targetSheet, sharedStrings)
    }

    private fun parseSharedStrings(xmlBytes: ByteArray): List<String> {
        val list = mutableListOf<String>()
        val parser = Xml.newPullParser()
        parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")
        var inSi = false
        var inT = false
        val current = StringBuilder()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    when (parser.name) {
                        "si" -> { inSi = true; current.clear() }
                        "t" -> if (inSi) inT = true
                    }
                }
                XmlPullParser.TEXT -> if (inSi && inT) current.append(parser.text)
                XmlPullParser.END_TAG -> {
                    when (parser.name) {
                        "t" -> inT = false
                        "si" -> { inSi = false; list.add(current.toString().trim()) }
                    }
                }
            }
            event = parser.next()
        }
        return list
    }

    private fun parseSheetXml(xmlBytes: ByteArray, sharedStrings: List<String>): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val parser = Xml.newPullParser()
        parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")

        var currentRow = mutableMapOf<Int, String>()
        var currentColIdx = -1
        var currentType: String? = null
        var inValue = false
        var inInlineT = false
        val textBuf = StringBuilder()

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "row" -> currentRow = mutableMapOf()
                    "c" -> {
                        val ref = parser.getAttributeValue(null, "r")
                        currentColIdx = ref?.let { cellRefToColIndex(it) } ?: (currentRow.keys.maxOrNull()?.plus(1) ?: 0)
                        currentType = parser.getAttributeValue(null, "t")
                        textBuf.clear()
                    }
                    "v" -> { inValue = true; textBuf.clear() }
                    "t" -> if (currentType == "inlineStr") { inInlineT = true }
                }
                XmlPullParser.TEXT -> {
                    if (inValue || inInlineT) textBuf.append(parser.text)
                }
                XmlPullParser.END_TAG -> when (parser.name) {
                    "v" -> {
                        inValue = false
                        val raw = textBuf.toString().trim()
                        val resolved = if (currentType == "s") {
                            raw.toIntOrNull()?.let { sharedStrings.getOrNull(it) }.orEmpty()
                        } else raw
                        currentRow[currentColIdx] = resolved
                    }
                    "t" -> {
                        if (inInlineT) {
                            inInlineT = false
                            currentRow[currentColIdx] = textBuf.toString().trim()
                        }
                    }
                    "row" -> {
                        val maxCol = currentRow.keys.maxOrNull() ?: -1
                        if (maxCol >= 0) {
                            val rowList = (0..maxCol).map { currentRow[it].orEmpty().trim() }
                            if (rowList.any { it.isNotBlank() }) rows.add(rowList)
                        }
                    }
                }
            }
            event = parser.next()
        }
        return rows
    }

    private fun cellRefToColIndex(ref: String): Int {
        var col = 0
        for (ch in ref) {
            if (ch in 'A'..'Z') {
                col = col * 26 + (ch - 'A' + 1)
            } else if (ch in 'a'..'z') {
                col = col * 26 + (ch - 'a' + 1)
            } else break
        }
        return (col - 1).coerceAtLeast(0)
    }

    /** Maps flexible spreadsheet headers into a reviewable [ScannedBillDraft]. */
    fun rowsToDraft(
        rows: List<List<String>>,
        sourceName: String = "",
        existingProducts: List<Pair<Long, String>> = emptyList()
    ): ScannedBillDraft {
        var headerRowIdx = -1
        var colName = -1
        var colBatch = -1
        var colExp = -1
        var colQty = -1
        var colFree = -1
        var colPtr = -1
        var colMrp = -1
        var colGst = -1
        var colDisc = -1
        var colHsn = -1
        var colSupplier = -1
        var colInv = -1

        // Find metadata in top rows and locate header row
        var detectedSupplier = ""
        var detectedInvoice = ""
        var detectedGstin = ""

        for (i in 0 until minOf(rows.size, 15)) {
            val row = rows[i]
            val joined = row.joinToString(" ").trim()
            if (detectedGstin.isEmpty()) {
                Regex("""\b\d{2}[A-Z]{5}\d{4}[A-Z][1-9A-Z]Z[0-9A-Z]\b""").find(joined.uppercase(Locale.US))?.let {
                    detectedGstin = it.value
                }
            }
            if (detectedInvoice.isEmpty()) {
                Regex("""(?i)(?:inv(?:oice)?|bill)\s*(?:no|num|#|\.)?[\s:.\-]*([A-Z0-9/\-]{3,20})""").find(joined)?.let {
                    if (it.groupValues[1].any(Char::isDigit)) detectedInvoice = it.groupValues[1].uppercase(Locale.US)
                }
            }

            val lowerCols = row.map { it.lowercase(Locale.US).trim() }
            val nameIdx = lowerCols.indexOfFirst { it.contains("product") || it.contains("item") || it.contains("medicine") || it.contains("description") || it.contains("particular") || it == "name" }
            val numericHeaderHits = lowerCols.count {
                it.contains("qty") || it.contains("quantity") || it.contains("mrp") ||
                    it.contains("ptr") || it.contains("rate") || it.contains("batch") ||
                    it.contains("exp") || it.contains("gst") || it.contains("hsn")
            }
            if (nameIdx >= 0 && numericHeaderHits >= 2) {
                headerRowIdx = i
                colName = nameIdx
                colBatch = lowerCols.indexOfFirst { it.contains("batch") || it == "lot" || it.contains("b.no") }
                colExp = lowerCols.indexOfFirst { it.contains("exp") || it.contains("best before") }
                colQty = lowerCols.indexOfFirst { (it.contains("qty") || it.contains("quantity") || it.contains("pack")) && !it.contains("free") }
                colFree = lowerCols.indexOfFirst { it.contains("free") || it.contains("scheme") || it == "sch" }
                colPtr = lowerCols.indexOfFirst { it.contains("ptr") || it.contains("rate") || it.contains("cost") || it.contains("purchase") || it.contains("price") }
                colMrp = lowerCols.indexOfFirst { it.contains("mrp") }
                colGst = lowerCols.indexOfFirst { it.contains("gst") || it.contains("tax") }
                colDisc = lowerCols.indexOfFirst { it.contains("disc") }
                colHsn = lowerCols.indexOfFirst { it.contains("hsn") }
                colSupplier = lowerCols.indexOfFirst { it.contains("supplier") || it.contains("party") || it.contains("vendor") }
                colInv = lowerCols.indexOfFirst { it.contains("inv") || it.contains("bill no") }
                break
            } else if (detectedSupplier.isEmpty() && i < 4 && joined.length in 4..48 && joined.count(Char::isLetter) >= 4) {
                detectedSupplier = joined
            }
        }

        val items = mutableListOf<ScannedBillLine>()
        val startIdx = if (headerRowIdx >= 0) headerRowIdx + 1 else 0
        var nextId = 1

        for (r in startIdx until rows.size) {
            val row = rows[r]
            if (row.all { it.isBlank() }) continue

            val name = if (colName >= 0) row.getOrNull(colName).orEmpty().trim() else row.firstOrNull { it.count(Char::isLetter) >= 3 }.orEmpty()
            if (name.length < 2 || name.lowercase(Locale.US).startsWith("total") || name.lowercase(Locale.US).contains("grand total")) continue

            if (detectedSupplier.isEmpty() && colSupplier >= 0) {
                detectedSupplier = row.getOrNull(colSupplier).orEmpty().trim()
            }
            if (detectedInvoice.isEmpty() && colInv >= 0) {
                detectedInvoice = row.getOrNull(colInv).orEmpty().trim().uppercase(Locale.US)
            }

            val rawExp = if (colExp >= 0) row.getOrNull(colExp).orEmpty() else ""
            val expLabel = FormatUtils.parseExpiryToMillis(rawExp)?.second
                ?: FormatUtils.monthsFromNowExpiry(12).second
            val hsn = (if (colHsn >= 0) row.getOrNull(colHsn).orEmpty() else "").ifBlank { "3004" }
            val isCosmeticHsn = hsn.startsWith("33") || hsn.startsWith("34") || hsn.startsWith("9619")
            val qty = (if (colQty >= 0) parseNumber(row.getOrNull(colQty))?.toInt() else null)?.coerceAtLeast(1) ?: 1
            val free = (if (colFree >= 0) parseNumber(row.getOrNull(colFree))?.toInt() else null)?.coerceAtLeast(0) ?: 0
            val ptr = (if (colPtr >= 0) parseNumber(row.getOrNull(colPtr)) else null) ?: 0.0
            val mrp = (if (colMrp >= 0) parseNumber(row.getOrNull(colMrp)) else null)
                ?: if (ptr > 0) FormatUtils.round2(ptr * 1.25) else 0.0
            val gst = (if (colGst >= 0) parseNumber(row.getOrNull(colGst)) else null)
                ?: if (isCosmeticHsn) 18.0 else 12.0
            val disc = (if (colDisc >= 0) parseNumber(row.getOrNull(colDisc)) else null) ?: 0.0
            val batch = (if (colBatch >= 0) row.getOrNull(colBatch).orEmpty().uppercase(Locale.US) else "")
                .ifBlank { "B${100 + nextId}" }

            items.add(
                ScannedBillLine(
                    id = nextId++,
                    productName = name,
                    hsnCode = hsn,
                    batchNumber = batch,
                    expiryLabel = expLabel,
                    qtyPacks = qty,
                    freePacks = free,
                    ptrPerPack = ptr,
                    mrpPerPack = mrp,
                    discountPercent = disc,
                    gstPercent = gst,
                    matchedProductId = BillOcrParser.fuzzyMatchProduct(name, existingProducts)
                )
            )
        }

        val cleanSource = sourceName.substringBeforeLast(".").take(24)
        return ScannedBillDraft(
            invoiceNumber = detectedInvoice.ifBlank { "IMP-${System.currentTimeMillis() % 100000}" },
            supplierName = detectedSupplier.ifBlank { if (cleanSource.isNotBlank()) "Import ($cleanSource)" else "" },
            supplierGstin = detectedGstin,
            items = items,
            rawText = rows.take(40).joinToString("\n") { it.joinToString(" | ") }
        )
    }

    private fun parseNumber(raw: String?): Double? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw.replace("₹", "")
            .replace("Rs.", "", ignoreCase = true)
            .replace("Rs", "", ignoreCase = true)
            .replace("%", "")
            .replace(",", "")
            .trim()
        return cleaned.toDoubleOrNull()
    }
}

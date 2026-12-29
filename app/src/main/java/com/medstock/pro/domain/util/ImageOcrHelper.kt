package com.medstock.pro.domain.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.media.ExifInterface
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume

/** Positioned OCR line with bounding box coordinates for spatial layout analysis. */
data class OcrToken(
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val blockIndex: Int = 0
) {
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
    val height: Int get() = (bottom - top).coerceAtLeast(1)
    val width: Int get() = (right - left).coerceAtLeast(1)
}

data class OcrLayoutResult(
    val tokens: List<OcrToken>,
    val rowText: String,
    val rawText: String,
    val elementTokens: List<OcrToken> = emptyList(),
    val skewSlope: Float = 0f
)

/**
 * High-accuracy on-device OCR helper (100% free bundled ML Kit):
 * - Higher-resolution decoding (up to 2600px) for tiny batch codes & wide GST invoices
 * - Native ColorMatrix grayscale + contrast enhancement pass for faded bills & glossy packs
 * - Automatic 90°/180°/270° rotated fallback scored by parsed bill items (never raw char count)
 * - Tilt/skew angle estimation from cornerPoints so wide 13-col bills stay aligned row-by-row
 * - Word-level element bounding boxes for X-coordinate column mapping in BillOcrParser
 */
object ImageOcrHelper {

    fun extractTokensFromVisionText(visionText: Text): List<OcrToken> {
        val out = mutableListOf<OcrToken>()
        visionText.textBlocks.forEachIndexed { blockIdx, block ->
            block.lines.forEach { line ->
                val box = line.boundingBox ?: return@forEach
                val txt = line.text.replace(Regex("""\s+"""), " ").trim()
                if (txt.isNotEmpty()) {
                    out.add(
                        OcrToken(
                            text = txt,
                            left = box.left,
                            top = box.top,
                            right = box.right,
                            bottom = box.bottom,
                            blockIndex = blockIdx
                        )
                    )
                }
            }
        }
        return out
    }

    /** Extracts word/cell-level bounding boxes so BillOcrParser can align cells by header X-range. */
    fun extractElementTokensFromVisionText(visionText: Text): List<OcrToken> {
        val out = mutableListOf<OcrToken>()
        visionText.textBlocks.forEachIndexed { blockIdx, block ->
            block.lines.forEach { line ->
                val elems = line.elements
                if (elems.isNotEmpty()) {
                    elems.forEach { el ->
                        val box = el.boundingBox ?: return@forEach
                        val txt = el.text.trim()
                        if (txt.isNotEmpty()) {
                            out.add(
                                OcrToken(
                                    text = txt,
                                    left = box.left,
                                    top = box.top,
                                    right = box.right,
                                    bottom = box.bottom,
                                    blockIndex = blockIdx
                                )
                            )
                        }
                    }
                } else {
                    val box = line.boundingBox ?: return@forEach
                    val txt = line.text.trim()
                    if (txt.isNotEmpty()) {
                        out.add(OcrToken(txt, box.left, box.top, box.right, box.bottom, blockIdx))
                    }
                }
            }
        }
        return out
    }

    /**
     * Estimates median horizontal tilt slope (dy/dx) from wide ML Kit text lines' cornerPoints.
     * Safely clamped to ±18° (|slope| <= 0.32f) so vertical/noisy lines never corrupt deskewing.
     */
    private fun estimateSkewSlope(visionText: Text): Float {
        val slopes = mutableListOf<Float>()
        for (block in visionText.textBlocks) {
            for (line in block.lines) {
                val pts = line.cornerPoints ?: continue
                if (pts.size < 2) continue
                val dx = (pts[1].x - pts[0].x).toFloat()
                val dy = (pts[1].y - pts[0].y).toFloat()
                if (dx >= 60f && kotlin.math.abs(dy / dx) <= 0.32f) {
                    slopes.add(dy / dx)
                }
            }
        }
        if (slopes.size < 3) return 0f
        slopes.sort()
        val median = slopes[slopes.size / 2]
        return if (kotlin.math.abs(median) < 0.008f) 0f else median
    }

    /**
     * Reconstructs reading order row-by-row using each OCR line's bounding box.
     * Prevents ML Kit from scrambling multi-column invoice tables column-by-column.
     */
    fun reconstructRowsFromVisionText(visionText: Text): String {
        val allLines = extractTokensFromVisionText(visionText)
        if (allLines.isEmpty()) return visionText.text
        return reconstructRowsFromTokens(allLines, estimateSkewSlope(visionText))
    }

    fun reconstructRowsFromTokens(tokens: List<OcrToken>, skewSlope: Float = 0f): String {
        if (tokens.isEmpty()) return ""
        val deskewY: (OcrToken) -> Float = { t -> t.centerY - t.centerX * skewSlope }
        val sorted = tokens.sortedBy(deskewY)

        val heights = sorted.map { it.height }.sorted()
        val medianHeight = heights[heights.size / 2].toFloat().coerceAtLeast(8f)
        val yTolerance = (medianHeight * 0.68f).coerceAtLeast(6f)

        val rows = mutableListOf<MutableList<OcrToken>>()
        for (line in sorted) {
            val ly = deskewY(line)
            val matchingRow = rows.lastOrNull { row ->
                val rowAvgY = row.map(deskewY).average().toFloat()
                kotlin.math.abs(ly - rowAvgY) <= yTolerance
            }
            if (matchingRow != null) {
                matchingRow.add(line)
            } else {
                rows.add(mutableListOf(line))
            }
        }

        return rows.joinToString("\n") { row ->
            row.sortedBy { it.left }.joinToString(" | ") { it.text }
        }
    }

    /**
     * Fast hardware-friendly grayscale + contrast boost for faded thermal bills,
     * glossy medicine strips, and dot-matrix black ink on colored packaging.
     */
    fun createHighContrastBitmap(src: Bitmap, contrast: Float = 1.42f, brightness: Float = -18f): Bitmap? {
        return runCatching {
            val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val satMatrix = ColorMatrix().apply { setSaturation(0f) }
            val contrastMatrix = ColorMatrix(
                floatArrayOf(
                    contrast, 0f, 0f, 0f, brightness,
                    0f, contrast, 0f, 0f, brightness,
                    0f, 0f, contrast, 0f, brightness,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            satMatrix.postConcat(contrastMatrix)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                colorFilter = ColorMatrixColorFilter(satMatrix)
            }
            canvas.drawBitmap(src, 0f, 0f, paint)
            out
        }.getOrNull()
    }

    fun decodeDownscaledBitmap(context: Context, uri: Uri, maxDim: Int = 2600): Bitmap? {
        return runCatching {
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, boundsOpts)
            }
            if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) return null

            var inSampleSize = 1
            val largest = maxOf(boundsOpts.outWidth, boundsOpts.outHeight)
            while (largest / inSampleSize > maxDim * 2) {
                inSampleSize *= 2
            }

            val decodeOpts = BitmapFactory.Options().apply {
                this.inSampleSize = inSampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, decodeOpts)
            } ?: return null

            val orientation = runCatching {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    ExifInterface(stream).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL
                    )
                } ?: ExifInterface.ORIENTATION_NORMAL
            }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

            val rotation = when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
            val curMax = maxOf(decoded.width, decoded.height)
            val scale = if (curMax > maxDim) maxDim.toFloat() / curMax.toFloat() else 1f

            if (rotation == 0f && scale == 1f) {
                decoded
            } else {
                val matrix = Matrix().apply {
                    if (scale != 1f) postScale(scale, scale)
                    if (rotation != 0f) postRotate(rotation)
                }
                val result = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
                if (result !== decoded) decoded.recycle()
                result
            }
        }.getOrNull()
    }

    private suspend fun runRecognizer(
        recognizer: com.google.mlkit.vision.text.TextRecognizer,
        bitmap: Bitmap
    ): OcrLayoutResult = suspendCancellableCoroutine { cont ->
        recognizer.process(InputImage.fromBitmap(bitmap, 0))
            .addOnSuccessListener { visionText ->
                val tokens = extractTokensFromVisionText(visionText)
                val elements = extractElementTokensFromVisionText(visionText)
                val slope = estimateSkewSlope(visionText)
                val rowText = reconstructRowsFromTokens(tokens, slope).ifBlank { visionText.text }
                cont.resume(
                    OcrLayoutResult(
                        tokens = tokens,
                        rowText = rowText,
                        rawText = visionText.text,
                        elementTokens = elements,
                        skewSlope = slope
                    )
                )
            }
            .addOnFailureListener {
                cont.resume(OcrLayoutResult(emptyList(), "", ""))
            }
    }

    private fun ocrQualityScore(res: OcrLayoutResult): Int {
        val text = res.rowText
        val charCount = text.count { it.isLetterOrDigit() }
        val digitMatches = Regex("""\b\d{1,5}[.,]\d{2}\b""").findAll(text).count() * 25
        val unitSlashMatches = Regex("""(?i)\b\d{1,5}\s*/\s*(?:test|strip|pack|tab|cap|card|kit|pc|pcs|unit|bottle|tube|vial|box|-)\b""").findAll(text).count() * 28
        val dateMatches = Regex("""\b(?:0?[1-9]|1[0-2])[/\-.](?:20\d{2}|\d{2})\b""").findAll(text).count() * 22
        val keywordHits = Regex("""(?i)\b(?:mrp|batch|lot|mfg|mfd|exp|gst|qty|rate|hsn|net|gel|tab|cap|syp|cream|wash)\b""").findAll(text).count() * 14
        return charCount + digitMatches + unitSlashMatches + dateMatches + keywordHits
    }

    /**
     * Connects separated dots in dot-matrix inkjet stamps (like "HP C2505088", "05-2025", "60/Test")
     * using a fast grayscale 3x3 min-filter (morphological dilation of dark ink) + contrast boost.
     * Runs only on photo fallback passes so live preview battery stays untouched.
     */
    fun createDotMatrixEnhancedBitmap(src: Bitmap, maxDim: Int = 1400): Bitmap? {
        return runCatching {
            val scale = (maxDim.toFloat() / maxOf(src.width, src.height).coerceAtLeast(1)).coerceAtMost(1f)
            val w = (src.width * scale).toInt().coerceAtLeast(16)
            val h = (src.height * scale).toInt().coerceAtLeast(16)
            val scaled = if (scale < 1f) Bitmap.createScaledBitmap(src, w, h, true) else src
            val grayBmp = createHighContrastBitmap(scaled, contrast = 1.65f, brightness = -25f) ?: run {
                if (scaled !== src) scaled.recycle()
                return@runCatching null
            }
            if (scaled !== src) scaled.recycle()

            val pixels = IntArray(w * h)
            val outPixels = IntArray(w * h)
            grayBmp.getPixels(pixels, 0, w, 0, 0, w, h)
            grayBmp.recycle()

            // 3x3 cross min-filter darkens gaps between adjacent ink dots to form solid strokes
            for (y in 0 until h) {
                val rowOff = y * w
                val upOff = (y - 1).coerceAtLeast(0) * w
                val dnOff = (y + 1).coerceAtMost(h - 1) * w
                for (x in 0 until w) {
                    val l = (x - 1).coerceAtLeast(0)
                    val r = (x + 1).coerceAtMost(w - 1)
                    var minLum = pixels[rowOff + x] and 0xFF
                    val u = pixels[upOff + x] and 0xFF
                    val d = pixels[dnOff + x] and 0xFF
                    val lf = pixels[rowOff + l] and 0xFF
                    val rt = pixels[rowOff + r] and 0xFF
                    if (u < minLum) minLum = u
                    if (d < minLum) minLum = d
                    if (lf < minLum) minLum = lf
                    if (rt < minLum) minLum = rt
                    val v = minLum
                    outPixels[rowOff + x] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
                }
            }
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
                setPixels(outPixels, 0, w, 0, 0, w, h)
            }
        }.getOrNull()
    }

    /**
     * Full multi-pass layout-aware OCR pass for product packaging:
     * 1. Original high-res image (up to 2600px)
     * 2. High-contrast grayscale enhancement (recovers faded prints & glossy blister packs)
     * 3. Dot-matrix ink-bridging pass (joins dots in "HP C2505088", "05-2025", "60/Test")
     * 4. Automatic 90°/270° rotated fallback for sideways/vertical packaging
     */
    suspend fun recognizeLayoutFromUri(
        context: Context,
        uri: Uri,
        tempFileToDelete: File? = null
    ): Result<OcrLayoutResult> {
        val bitmap = withContext(Dispatchers.IO) { decodeDownscaledBitmap(context, uri, 2600) }
        if (bitmap == null) {
            tempFileToDelete?.delete()
            return Result.failure(IllegalStateException("Could not decode image."))
        }
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        return try {
            var best = runRecognizer(recognizer, bitmap)
            var bestScore = ocrQualityScore(best)

            // Pass 2: high-contrast grayscale pass improves faded prints & glossy blister packs
            val enhanced = withContext(Dispatchers.IO) { createHighContrastBitmap(bitmap, contrast = 1.42f, brightness = -18f) }
            if (enhanced != null) {
                try {
                    val cand = runRecognizer(recognizer, enhanced)
                    val candScore = ocrQualityScore(cand)
                    if (candScore > bestScore) {
                        best = cand
                        bestScore = candScore
                    }
                } finally {
                    enhanced.recycle()
                }
            }

            // Pass 3: dot-matrix ink-bridging pass for embossed/inkjet LOT, MFG, EXP & MRP stamps
            val hasDotMatrixLabel = Regex("""(?i)\b(?:lot|batch|b\.?no|mfg|mfd|exp|mrp)\b""").containsMatchIn(best.rowText)
            val parsedSoFar = ProductLabelOcrParser.parseTokens(best.tokens, best.rowText)
            val missingCoreStamp = parsedSoFar.batchNumber == null || parsedSoFar.mrp == null || parsedSoFar.expiryLabel == null
            if (hasDotMatrixLabel && missingCoreStamp) {
                val bridged = withContext(Dispatchers.IO) { createDotMatrixEnhancedBitmap(bitmap, maxDim = 1400) }
                if (bridged != null) {
                    try {
                        val cand = runRecognizer(recognizer, bridged)
                        val candParsed = ProductLabelOcrParser.parseTokens(cand.tokens, cand.rowText)
                        val gainedField = (parsedSoFar.batchNumber == null && candParsed.batchNumber != null) ||
                            (parsedSoFar.mrp == null && candParsed.mrp != null) ||
                            (parsedSoFar.expiryLabel == null && candParsed.expiryLabel != null)
                        val candScore = ocrQualityScore(cand)
                        if (gainedField || candScore > bestScore) {
                            best = cand
                            bestScore = candScore
                        }
                    } finally {
                        bridged.recycle()
                    }
                }
            }

            // Pass 4: rotation fallback ONLY if still weak/sparse (vertical/sideways photos)
            if (best.tokens.sumOf { it.text.length } < 28) {
                for (angle in floatArrayOf(90f, 270f)) {
                    val rotated = runCatching {
                        val m = Matrix().apply { postRotate(angle) }
                        Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, m, true)
                    }.getOrNull() ?: continue
                    try {
                        val cand = runRecognizer(recognizer, rotated)
                        val candScore = ocrQualityScore(cand)
                        if (candScore > bestScore) {
                            best = cand
                            bestScore = candScore
                        }
                    } finally {
                        if (rotated !== bitmap) rotated.recycle()
                    }
                    if (best.tokens.sumOf { it.text.length } >= 36) break
                }
            }

            if (best.rawText.isBlank() && best.tokens.isEmpty()) {
                Result.failure(IllegalStateException("No readable text found in photo."))
            } else {
                Result.success(best)
            }
        } catch (e: Throwable) {
            Result.failure(e)
        } finally {
            recognizer.close()
            bitmap.recycle()
            tempFileToDelete?.delete()
        }
    }

    /**
     * Scores OCR output specifically for wholesale GST bills:
     * strongly rewards actual parsed line items with prices/batches so a sideways (90°/270°)
     * photo can NEVER beat the upright orientation just by having >60 scrambled chars!
     */
    private fun billOcrQualityScore(res: OcrLayoutResult): Int {
        val parsed = runCatching {
            BillOcrParser.parseFromLayout(
                tokens = res.tokens,
                rowText = res.rowText,
                elementTokens = res.elementTokens,
                skewSlope = res.skewSlope
            )
        }.getOrNull()
        val itemCount = parsed?.items?.size ?: 0
        val pricedCount = parsed?.items?.count { it.mrpPerPack > 0.0 || it.ptrPerPack > 0.0 } ?: 0
        val expiryCount = parsed?.items?.count { it.expiryLabel.isNotBlank() } ?: 0
        val supplierHit = if (!parsed?.supplierName.isNullOrBlank()) 40 else 0
        return (itemCount * 160) + (pricedCount * 120) + (expiryCount * 60) + supplierHit + ocrQualityScore(res)
    }

    /**
     * Full layout-preserving multi-pass bill-image OCR:
     * 1. Tests high-res original (up to 2600px) with tilt/skew angle deskewing
     * 2. Automatically tries 270° and 90° (and 180° if still sparse) whenever fewer than 3 bill
     *    items were parsed — fixes sideways portrait photos of landscape GST bills like Marg/Busy/Tally!
     * 3. Runs high-contrast grayscale pass on the winning upright orientation for faded thermal/carbon bills
     * Returns full OcrLayoutResult (tokens + elementTokens + skewSlope + rowText) for X-coordinate column parsing!
     */
    suspend fun recognizeBillLayoutFromUri(
        context: Context,
        uri: Uri,
        tempFileToDelete: File? = null
    ): Result<OcrLayoutResult> {
        val bitmap = withContext(Dispatchers.IO) { decodeDownscaledBitmap(context, uri, 2600) }
        if (bitmap == null) {
            tempFileToDelete?.delete()
            return Result.failure(IllegalStateException("Could not decode image."))
        }
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        return try {
            var best = runRecognizer(recognizer, bitmap)
            var bestScore = billOcrQualityScore(best)
            var bestAngle = 0f

            // Detect sideways/upside-down bill photos using actual parsed item count, NOT raw char count!
            val initialItems = runCatching {
                BillOcrParser.parseFromLayout(best.tokens, best.rowText, best.elementTokens, skewSlope = best.skewSlope).items.size
            }.getOrDefault(0)
            val verticalRatio = if (best.tokens.isNotEmpty()) {
                best.tokens.count { it.height > it.width * 1.15f }.toFloat() / best.tokens.size.toFloat()
            } else 0f

            if (initialItems < 3 || verticalRatio > 0.35f) {
                // Try 270° (most common Android clockwise-saved landscape bill) and 90° first, then 180° if still weak
                for (angle in floatArrayOf(270f, 90f, 180f)) {
                    val currentItems = runCatching {
                        BillOcrParser.parseFromLayout(best.tokens, best.rowText, best.elementTokens, skewSlope = best.skewSlope).items.size
                    }.getOrDefault(0)
                    if (angle == 180f && currentItems >= 3) break
                    val rotated = runCatching {
                        val m = Matrix().apply { postRotate(angle) }
                        Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, m, true)
                    }.getOrNull() ?: continue
                    try {
                        val cand = runRecognizer(recognizer, rotated)
                        val candScore = billOcrQualityScore(cand)
                        if (candScore > bestScore) {
                            best = cand
                            bestScore = candScore
                            bestAngle = angle
                        }
                    } finally {
                        if (rotated !== bitmap) rotated.recycle()
                    }
                }
            }

            // Contrast enhancement pass on the WINNING upright orientation for faded bills / low item count
            val bestItems = runCatching {
                BillOcrParser.parseFromLayout(best.tokens, best.rowText, best.elementTokens, skewSlope = best.skewSlope).items.size
            }.getOrDefault(0)
            val decimalCount = Regex("""\b\d{1,5}[.,]\d{2}\b""").findAll(best.rowText).count()
            if (bestItems < 4 || decimalCount < 10) {
                val upright = if (bestAngle != 0f) {
                    runCatching {
                        val m = Matrix().apply { postRotate(bestAngle) }
                        Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, m, true)
                    }.getOrNull() ?: bitmap
                } else bitmap
                try {
                    val enhanced = withContext(Dispatchers.IO) { createHighContrastBitmap(upright, contrast = 1.48f, brightness = -20f) }
                    if (enhanced != null) {
                        try {
                            val cand = runRecognizer(recognizer, enhanced)
                            val candScore = billOcrQualityScore(cand)
                            if (candScore > bestScore) {
                                best = cand
                                bestScore = candScore
                            }
                        } finally {
                            enhanced.recycle()
                        }
                    }
                } finally {
                    if (upright !== bitmap) upright.recycle()
                }
            }

            if (best.rawText.isBlank() && best.tokens.isEmpty()) {
                Result.failure(IllegalStateException("No readable text found in bill image."))
            } else {
                Result.success(best)
            }
        } catch (e: Throwable) {
            Result.failure(e)
        } finally {
            recognizer.close()
            bitmap.recycle()
            tempFileToDelete?.delete()
        }
    }

    /** Text-only wrapper delegating to recognizeBillLayoutFromUri. */
    suspend fun recognizeTextFromUri(
        context: Context,
        uri: Uri,
        tempFileToDelete: File? = null,
        preserveRows: Boolean = true
    ): Result<String> {
        return recognizeBillLayoutFromUri(context, uri, tempFileToDelete).map { res ->
            if (preserveRows) res.rowText else res.rawText
        }
    }
}

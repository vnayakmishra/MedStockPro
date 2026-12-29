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
    val rawText: String
)

/**
 * High-accuracy on-device OCR helper (100% free Play Services ML Kit):
 * - Higher-resolution decoding (up to 2600px) for tiny batch codes & wide GST invoices
 * - Native ColorMatrix grayscale + contrast enhancement pass for faded bills & glossy packs
 * - Automatic 90°/270° rotated fallback when orientation metadata is missing or text is vertical
 * - Geometric row reconstruction preventing multi-column table scrambling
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

    /**
     * Reconstructs reading order row-by-row using each OCR line's bounding box.
     * Prevents ML Kit from scrambling multi-column invoice tables column-by-column.
     */
    fun reconstructRowsFromVisionText(visionText: Text): String {
        val allLines = extractTokensFromVisionText(visionText).sortedBy { it.centerY }
        if (allLines.isEmpty()) return visionText.text
        return reconstructRowsFromTokens(allLines)
    }

    fun reconstructRowsFromTokens(tokens: List<OcrToken>): String {
        val sorted = tokens.sortedBy { it.centerY }
        if (sorted.isEmpty()) return ""

        val heights = sorted.map { it.height }.sorted()
        val medianHeight = heights[heights.size / 2].toFloat().coerceAtLeast(8f)
        val yTolerance = (medianHeight * 0.62f).coerceAtLeast(6f)

        val rows = mutableListOf<MutableList<OcrToken>>()
        for (line in sorted) {
            val matchingRow = rows.lastOrNull { row ->
                val rowAvgY = row.map { it.centerY }.average().toFloat()
                kotlin.math.abs(line.centerY - rowAvgY) <= yTolerance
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
                val rowText = reconstructRowsFromTokens(tokens).ifBlank { visionText.text }
                cont.resume(OcrLayoutResult(tokens = tokens, rowText = rowText, rawText = visionText.text))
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
     * Multi-pass bill-image OCR: tries high-res original, then high-contrast grayscale,
     * keeping whichever yields richer invoice structure (prices, dates, headers).
     */
    suspend fun recognizeTextFromUri(
        context: Context,
        uri: Uri,
        tempFileToDelete: File? = null,
        preserveRows: Boolean = true
    ): Result<String> {
        val bitmap = withContext(Dispatchers.IO) { decodeDownscaledBitmap(context, uri, 2600) }
        if (bitmap == null) {
            tempFileToDelete?.delete()
            return Result.failure(IllegalStateException("Could not decode image."))
        }
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        return try {
            var best = runRecognizer(recognizer, bitmap)
            var bestScore = ocrQualityScore(best)

            // Always try contrast enhancement for bill photos with sparse decimals or low text
            val decimalCount = Regex("""\b\d{1,5}[.,]\d{2}\b""").findAll(best.rowText).count()
            if (decimalCount < 6 || best.rowText.length < 240) {
                val enhanced = withContext(Dispatchers.IO) { createHighContrastBitmap(bitmap, contrast = 1.48f, brightness = -20f) }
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
            }

            if (best.rowText.length < 60) {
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
                    if (best.rowText.length >= 120) break
                }
            }

            val out = if (preserveRows) best.rowText else best.rawText
            Result.success(out)
        } catch (e: Throwable) {
            Result.failure(e)
        } finally {
            recognizer.close()
            bitmap.recycle()
            tempFileToDelete?.delete()
        }
    }
}

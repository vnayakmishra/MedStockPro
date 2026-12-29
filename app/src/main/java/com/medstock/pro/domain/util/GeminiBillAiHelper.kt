package com.medstock.pro.domain.util

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Base64
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Optional FREE-tier AI vision bill parser (BYO free Google AI Studio key stored locally on device).
 * - Zero hardcoded secrets, zero mandatory internet, zero cost.
 * - Inspired by open-source KinetiRx's hybrid design: runs ONLY when the user configures their own
 *   free Gemini API key in Settings; otherwise the app seamlessly uses the 100% offline X-coordinate
 *   layout + ML Kit OCR engine.
 */
object GeminiBillAiHelper {

    private val candidateModels = listOf(
        "gemini-3.5-flash-lite",
        "gemini-3.8-flash",
        "gemini-2.5-flash-lite"
    )

    private val promptText = """
        You are an expert Indian pharmaceutical & cosmetics wholesale GST invoice extractor.
        The image may be rotated sideways (90/270 deg), tilted, creased, or faded.
        Extract ALL line items accurately (do NOT skip any row, do NOT include totals/GST summary rows).
        Return ONLY valid JSON matching this exact schema (no markdown fences):
        {
          "supplierName": "string",
          "supplierGstin": "string",
          "invoiceNumber": "string",
          "invoiceDate": "DD/MM/YYYY or empty",
          "items": [
            {
              "productName": "string (do NOT include Sn or Pack prefix like 1*20)",
              "batchNumber": "string (separate cleanly from expiry)",
              "expiryLabel": "MM/YY (e.g. 05/29)",
              "hsnCode": "string",
              "qtyPacks": 1,
              "freePacks": 0,
              "mrpPerPack": 0.0,
              "ptrPerPack": 0.0,
              "discountPercent": 0.0,
              "gstPercent": 5.0
            }
          ]
        }
        Rules:
        - If SGST and CGST are split (e.g. 2.50 and 2.50), sum them into gstPercent (5.0).
        - Verify qtyPacks * ptrPerPack ≈ row Amount before discount.
        - Never invent a row or confuse Due Date with Invoice Date.
        - Keep supplierName as the seller company, NOT the buyer ("M/s ...").
    """.trimIndent()

    suspend fun parseBillImage(
        context: Context,
        uri: Uri,
        apiKey: String,
        existingProducts: List<Pair<Long, String>> = emptyList()
    ): ScannedBillDraft? = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.length < 15) return@withContext null

        val jpegBytes = runCatching {
            val bmp = ImageOcrHelper.decodeDownscaledBitmap(context, uri, maxDim = 1800) ?: return@runCatching null
            try {
                ByteArrayOutputStream().use { out ->
                    bmp.compress(Bitmap.CompressFormat.JPEG, 82, out)
                    out.toByteArray()
                }
            } finally {
                bmp.recycle()
            }
        }.getOrNull() ?: return@withContext null

        val base64Img = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)

        val payload = JsonObject().apply {
            add(
                "contents",
                JsonArray().apply {
                    add(
                        JsonObject().apply {
                            add(
                                "parts",
                                JsonArray().apply {
                                    add(JsonObject().apply { addProperty("text", promptText) })
                                    add(
                                        JsonObject().apply {
                                            add(
                                                "inline_data",
                                                JsonObject().apply {
                                                    addProperty("mime_type", "image/jpeg")
                                                    addProperty("data", base64Img)
                                                }
                                            )
                                        }
                                    )
                                }
                            )
                        }
                    )
                }
            )
            add(
                "generationConfig",
                JsonObject().apply {
                    addProperty("temperature", 0.1)
                    addProperty("responseMimeType", "application/json")
                }
            )
        }.toString()

        for (model in candidateModels) {
            val draft = runCatching {
                callModel(model, cleanKey, payload, existingProducts)
            }.getOrNull()
            if (draft != null && draft.items.isNotEmpty()) return@withContext draft
        }
        null
    }

    private fun callModel(
        model: String,
        apiKey: String,
        payload: String,
        existingProducts: List<Pair<Long, String>>
    ): ScannedBillDraft? {
        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = 28_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("x-goog-api-key", apiKey)
        }
        return try {
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) return null
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val root = JsonParser.parseString(body).asJsonObject
            val rawJsonText = root.getAsJsonArray("candidates")
                ?.get(0)?.asJsonObject
                ?.getAsJsonObject("content")
                ?.getAsJsonArray("parts")
                ?.get(0)?.asJsonObject
                ?.get("text")?.asString
                ?.trim()
                ?.removePrefix("```json")
                ?.removePrefix("```")
                ?.removeSuffix("```")
                ?.trim()
                ?: return null

            parseBillJson(rawJsonText, existingProducts)
        } finally {
            conn.disconnect()
        }
    }

    private fun JsonObject.str(key: String): String =
        get(key)?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()

    private fun JsonObject.dbl(key: String, default: Double): Double =
        runCatching { get(key)?.takeIf { !it.isJsonNull }?.asDouble }.getOrNull() ?: default

    private fun JsonObject.int(key: String, default: Int): Int =
        runCatching { get(key)?.takeIf { !it.isJsonNull }?.asInt }.getOrNull() ?: default

    /** Pure JSON -> ScannedBillDraft mapper (Gson-backed, works identically on Android & JVM tests). */
    fun parseBillJson(
        jsonText: String,
        existingProducts: List<Pair<Long, String>> = emptyList()
    ): ScannedBillDraft? {
        val cleaned = jsonText.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val obj = runCatching { JsonParser.parseString(cleaned).asJsonObject }.getOrNull() ?: return null
        val arr = obj.getAsJsonArray("items") ?: return null
        val items = mutableListOf<ScannedBillLine>()
        for (i in 0 until arr.size()) {
            val row = arr.get(i)?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
            val name = row.str("productName")
            if (name.length < 2) continue
            val rawExp = row.str("expiryLabel")
            val expLabel = if (rawExp.isNotBlank()) {
                FormatUtils.parseExpiryToMillis(rawExp)?.second ?: rawExp
            } else ""
            val mrp = row.dbl("mrpPerPack", 0.0).takeIf { !it.isNaN() && it >= 0.0 } ?: 0.0
            val ptr = row.dbl("ptrPerPack", 0.0).takeIf { !it.isNaN() && it >= 0.0 } ?: 0.0
            val qty = row.int("qtyPacks", 1).coerceIn(1, 5000)
            val free = row.int("freePacks", 0).coerceIn(0, 500)
            val disc = row.dbl("discountPercent", 0.0).takeIf { !it.isNaN() && it in 0.0..60.0 } ?: 0.0
            val gst = row.dbl("gstPercent", 12.0).takeIf { !it.isNaN() && it in listOf(0.0, 5.0, 12.0, 18.0, 28.0) } ?: 12.0
            items.add(
                ScannedBillLine(
                    id = i + 1,
                    productName = name,
                    hsnCode = row.str("hsnCode").ifBlank { "3004" },
                    batchNumber = row.str("batchNumber").uppercase(Locale.US),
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
        if (items.isEmpty()) return null
        val dateStr = obj.str("invoiceDate")
        val dateMillis = if (dateStr.isNotBlank()) {
            runCatching {
                SimpleDateFormat("dd/MM/yyyy", Locale.US).apply { isLenient = false }
                    .parse(dateStr.replace("-", "/"))?.time
            }.getOrNull() ?: System.currentTimeMillis()
        } else System.currentTimeMillis()

        return ScannedBillDraft(
            invoiceNumber = obj.str("invoiceNumber").ifBlank { "PUR-${System.currentTimeMillis() % 100000}" },
            supplierName = obj.str("supplierName"),
            supplierGstin = obj.str("supplierGstin").uppercase(Locale.US),
            invoiceDateMillis = dateMillis,
            items = items,
            rawText = "Analyzed by Free Gemini AI Vision"
        )
    }
}

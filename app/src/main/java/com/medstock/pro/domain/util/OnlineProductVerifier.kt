package com.medstock.pro.domain.util

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class OnlineVerificationResult(
    val sourceName: String,
    val productName: String? = null,
    val brandName: String? = null,
    val genericName: String? = null,
    val manufacturer: String? = null,
    val strength: String? = null,
    val dosageForm: String? = null,
    val netQty: String? = null,
    val categoryHint: String? = null
)

/**
 * 100% free, zero-API-key background product verifier using public open databases:
 * 1. OpenBeautyFacts / OpenFoodFacts (for barcode lookups of cosmetics & OTC packs)
 * 2. US NLM RxNorm public drug API (for generic composition, strength & dosage form)
 * 3. Wikipedia REST summary / DuckDuckGo Instant Answer (for brand/product confirmation)
 *
 * Packaging OCR always takes priority — online data ONLY fills missing or LOW-confidence
 * catalog fields and never overwrites printed Batch, MFG, EXP, or MRP.
 */
object OnlineProductVerifier {

    private const val TIMEOUT_MS = 4500

    suspend fun verifyIfNeeded(
        parsed: ParsedProductLabel,
        barcode: String? = null
    ): OnlineVerificationResult? = withContext(Dispatchers.IO) {
        if (!parsed.shouldVerifyOnline() && barcode.isNullOrBlank()) return@withContext null

        val cleanBarcode = barcode?.trim().orEmpty()
        if (cleanBarcode.length >= 8 && cleanBarcode.all(Char::isDigit)) {
            lookupOpenFactsByBarcode(cleanBarcode)?.let { return@withContext it }
        }

        val queryName = parsed.suggestedName?.takeIf { it.length >= 3 }
            ?: parsed.brandName?.takeIf { it.length >= 3 }
            ?: parsed.genericName?.takeIf { it.length >= 4 }
            ?: return@withContext null

        // 1. Free NLM RxNorm lookup for medicine ingredients / dosage form / strength
        lookupRxNorm(queryName)?.let { return@withContext it }

        // 2. Free Wikipedia summary confirmation for brands/products/salts
        lookupWikipediaSummary(queryName)?.let { return@withContext it }

        // 3. Free DuckDuckGo Instant Answer fallback
        lookupDuckDuckGo(queryName)
    }

    /** Merges online result into packaging parse WITHOUT overwriting physical pack fields (MRP/Batch/MFG/EXP). */
    fun mergePackagingFirst(
        packaging: ParsedProductLabel,
        online: OnlineVerificationResult?
    ): ParsedProductLabel {
        if (online == null) return packaging
        val updatedName = if (packaging.suggestedName.isNullOrBlank() || packaging.nameConfidence == FieldConfidence.LOW) {
            online.productName
        } else packaging.suggestedName
        val updatedNameConf = if (updatedName != packaging.suggestedName && !updatedName.isNullOrBlank()) {
            FieldConfidence.MEDIUM
        } else packaging.nameConfidence

        val updatedGeneric = packaging.genericName?.takeIf { it.isNotBlank() } ?: online.genericName
        val updatedGenericConf = if (packaging.genericName.isNullOrBlank() && !online.genericName.isNullOrBlank()) {
            FieldConfidence.MEDIUM
        } else packaging.genericConfidence

        val updatedMfr = packaging.manufacturer?.takeIf { it.isNotBlank() } ?: online.manufacturer
        val updatedMfrConf = if (packaging.manufacturer.isNullOrBlank() && !online.manufacturer.isNullOrBlank()) {
            FieldConfidence.MEDIUM
        } else packaging.manufacturerConfidence

        return packaging.copy(
            suggestedName = updatedName,
            nameConfidence = updatedNameConf,
            nameSource = if (updatedName != packaging.suggestedName) "Online (${online.sourceName}) — verify" else packaging.nameSource,
            brandName = packaging.brandName ?: online.brandName,
            genericName = updatedGeneric,
            genericConfidence = updatedGenericConf,
            manufacturer = updatedMfr,
            manufacturerConfidence = updatedMfrConf,
            strength = packaging.strength ?: online.strength,
            dosageForm = packaging.dosageForm ?: online.dosageForm,
            netQty = packaging.netQty ?: online.netQty,
            suggestedCategory = packaging.suggestedCategory ?: online.categoryHint,
            onlineVerifiedSource = online.sourceName
        )
    }

    private fun lookupOpenFactsByBarcode(barcode: String): OnlineVerificationResult? {
        val hosts = listOf(
            "world.openbeautyfacts.org" to "OpenBeautyFacts",
            "world.openfoodfacts.org" to "OpenFoodFacts"
        )
        for ((host, sourceLabel) in hosts) {
            val body = httpGetJson("https://$host/api/v2/product/$barcode.json") ?: continue
            val result = runCatching {
                val root = JSONObject(body)
                if (root.optInt("status", 0) != 1) return@runCatching null
                val p = root.optJSONObject("product") ?: return@runCatching null
                val pName = p.optString("product_name").trim().ifBlank { null }
                val brand = p.optString("brands").split(",").firstOrNull()?.trim()?.ifBlank { null }
                val qty = p.optString("quantity").trim().ifBlank { null }
                val ingredients = p.optString("ingredients_text").trim().take(120).ifBlank { null }
                if (pName == null && brand == null) null
                else OnlineVerificationResult(
                    sourceName = sourceLabel,
                    productName = pName,
                    brandName = brand,
                    manufacturer = brand,
                    genericName = ingredients,
                    netQty = qty,
                    categoryHint = if (host.contains("beauty")) "Cosmetics" else null
                )
            }.getOrNull()
            if (result != null) return result
        }
        return null
    }

    private fun lookupRxNorm(name: String): OnlineVerificationResult? {
        val encoded = URLEncoder.encode(name, "UTF-8")
        val body = httpGetJson("https://rxnav.nlm.nih.gov/REST/drugs.json?name=$encoded") ?: return null
        return runCatching {
            val drugGroup = JSONObject(body).optJSONObject("drugGroup") ?: return@runCatching null
            val conceptGroups = drugGroup.optJSONArray("conceptGroup") ?: return@runCatching null
            for (i in 0 until conceptGroups.length()) {
                val cg = conceptGroups.getJSONObject(i)
                val props = cg.optJSONArray("conceptProperties") ?: continue
                if (props.length() == 0) continue
                val first = props.getJSONObject(0)
                val rxName = first.optString("name").trim()
                if (rxName.isBlank()) continue
                val parsedRx = ProductLabelOcrParser.parse(rxName)
                return@runCatching OnlineVerificationResult(
                    sourceName = "RxNorm",
                    productName = null, // Keep physical Indian brand name on packaging
                    genericName = parsedRx.genericName ?: rxName.take(80),
                    strength = parsedRx.strength,
                    dosageForm = parsedRx.dosageForm,
                    categoryHint = parsedRx.suggestedCategory
                )
            }
            null
        }.getOrNull()
    }

    private fun lookupWikipediaSummary(query: String): OnlineVerificationResult? {
        val cleanSlug = URLEncoder.encode(query.trim().replace(" ", "_"), "UTF-8")
        val body = httpGetJson("https://en.wikipedia.org/api/rest_v1/page/summary/$cleanSlug") ?: return null
        return runCatching {
            val root = JSONObject(body)
            val title = root.optString("title").trim()
            val extract = root.optString("extract").trim()
            if (title.isBlank() || extract.length < 25) return@runCatching null
            val low = extract.lowercase()
            val relevant = low.contains("medication") || low.contains("medicine") ||
                low.contains("drug") || low.contains("pharmaceutical") ||
                low.contains("cosmetic") || low.contains("skincare") ||
                low.contains("cream") || low.contains("gel") || low.contains("tablet")
            if (!relevant) return@runCatching null
            val parsedExt = ProductLabelOcrParser.parse(extract)
            OnlineVerificationResult(
                sourceName = "Wikipedia",
                brandName = parsedExt.brandName,
                genericName = parsedExt.genericName,
                dosageForm = parsedExt.dosageForm,
                categoryHint = parsedExt.suggestedCategory
            )
        }.getOrNull()
    }

    private fun lookupDuckDuckGo(query: String): OnlineVerificationResult? {
        val encoded = URLEncoder.encode("$query medicine", "UTF-8")
        val body = httpGetJson("https://api.duckduckgo.com/?q=$encoded&format=json&no_html=1&skip_disambig=1")
            ?: return null
        return runCatching {
            val root = JSONObject(body)
            val abs = root.optString("AbstractText").trim()
            if (abs.length < 20) return@runCatching null
            val parsedAbs = ProductLabelOcrParser.parse(abs)
            if (parsedAbs.genericName == null && parsedAbs.dosageForm == null && parsedAbs.manufacturer == null) {
                return@runCatching null
            }
            OnlineVerificationResult(
                sourceName = "Web Lookup",
                genericName = parsedAbs.genericName,
                manufacturer = parsedAbs.manufacturer,
                dosageForm = parsedAbs.dosageForm,
                categoryHint = parsedAbs.suggestedCategory
            )
        }.getOrNull()
    }

    private fun httpGetJson(urlString: String): String? {
        return runCatching {
            val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                setRequestProperty("User-Agent", "MedStockPro/6.0 (Android pharmacy helper)")
                setRequestProperty("Accept", "application/json")
            }
            try {
                if (conn.responseCode !in 200..299) return@runCatching null
                conn.inputStream.bufferedReader().use { it.readText() }
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }
}

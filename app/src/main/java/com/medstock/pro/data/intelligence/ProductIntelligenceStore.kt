package com.medstock.pro.data.intelligence

import android.content.Context
import com.google.gson.Gson
import com.medstock.pro.domain.intelligence.ProductField
import com.medstock.pro.domain.util.OnlineVerificationResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID

/**
 * A single user-approved correction stored locally so future scans of the same
 * product or OCR mistake improve automatically (reversible & editable).
 */
data class LearnedCorrection(
    val id: String = UUID.randomUUID().toString(),
    val field: ProductField,
    val originalOcr: String,
    val correctedValue: String,
    val barcode: String? = null,
    val contextKey: String = "", // lowercase normalized signature (e.g. brand/salt clue or product key)
    val hitCount: Int = 1,
    val enabled: Boolean = true,
    val updatedAtMillis: Long = System.currentTimeMillis()
)

/**
 * Locally cached online verification result (zero repeated network hits offline).
 */
data class CachedProductPattern(
    val key: String, // barcode OR normalized product name
    val barcode: String? = null,
    val productName: String? = null,
    val brandName: String? = null,
    val genericName: String? = null,
    val manufacturer: String? = null,
    val strength: String? = null,
    val dosageForm: String? = null,
    val netContent: String? = null,
    val categoryHint: String? = null,
    val sourceName: String = "Cache",
    val updatedAtMillis: Long = System.currentTimeMillis()
)

data class ProductIntelligenceSnapshot(
    val corrections: List<LearnedCorrection> = emptyList(),
    val cachedProducts: List<CachedProductPattern> = emptyList()
)

/**
 * Thread-safe, zero-migration JSON-backed local intelligence store.
 * Persists learned user corrections & cached verified product metadata
 * in app-private storage (100% free & offline, zero Room schema migration risk).
 */
object ProductIntelligenceStore {
    private const val FILE_NAME = "product_intelligence_kb.json"
    private const val MAX_CORRECTIONS = 300
    private const val MAX_CACHE = 500
    private val gson = Gson()

    private val _snapshot = MutableStateFlow(ProductIntelligenceSnapshot())
    val snapshot: StateFlow<ProductIntelligenceSnapshot> = _snapshot.asStateFlow()

    @Volatile
    private var loaded = false

    suspend fun ensureLoaded(context: Context) = withContext(Dispatchers.IO) {
        if (loaded) return@withContext
        val file = File(context.filesDir, FILE_NAME)
        if (file.exists()) {
            val parsed = runCatching {
                gson.fromJson(file.readText(), ProductIntelligenceSnapshot::class.java)
            }.getOrNull()
            if (parsed != null) {
                _snapshot.value = parsed
            }
        }
        loaded = true
    }

    private suspend fun persist(context: Context, next: ProductIntelligenceSnapshot) = withContext(Dispatchers.IO) {
        _snapshot.value = next
        runCatching {
            val tmp = File(context.filesDir, "$FILE_NAME.tmp")
            val target = File(context.filesDir, FILE_NAME)
            tmp.writeText(gson.toJson(next))
            if (!tmp.renameTo(target)) {
                target.writeText(gson.toJson(next))
                tmp.delete()
            }
        }
    }

    suspend fun recordCorrection(
        context: Context,
        field: ProductField,
        originalOcr: String,
        correctedValue: String,
        barcode: String? = null,
        contextKey: String = ""
    ) {
        ensureLoaded(context)
        val cleanOrig = originalOcr.trim()
        val cleanNew = correctedValue.trim()
        if (cleanNew.isBlank() || cleanOrig.equals(cleanNew, ignoreCase = true)) return
        // Avoid storing empty-original universal overrides unless tied to a specific barcode or context
        if (cleanOrig.isBlank() && barcode.isNullOrBlank() && contextKey.isBlank()) return

        val normOrig = cleanOrig.lowercase(Locale.US)
        val normCtx = contextKey.trim().lowercase(Locale.US).take(60)
        val normBarcode = barcode?.trim()?.ifBlank { null }

        val current = _snapshot.value
        val existingIdx = current.corrections.indexOfFirst { c ->
            c.field == field &&
                c.originalOcr.trim().lowercase(Locale.US) == normOrig &&
                c.barcode == normBarcode &&
                c.contextKey == normCtx
        }

        val updatedList = if (existingIdx >= 0) {
            current.corrections.toMutableList().also { list ->
                val old = list[existingIdx]
                list[existingIdx] = old.copy(
                    correctedValue = cleanNew,
                    hitCount = old.hitCount + 1,
                    enabled = true,
                    updatedAtMillis = System.currentTimeMillis()
                )
            }
        } else {
            (listOf(
                LearnedCorrection(
                    field = field,
                    originalOcr = cleanOrig,
                    correctedValue = cleanNew,
                    barcode = normBarcode,
                    contextKey = normCtx
                )
            ) + current.corrections).take(MAX_CORRECTIONS)
        }

        persist(context, current.copy(corrections = updatedList))
    }

    suspend fun setCorrectionEnabled(context: Context, id: String, enabled: Boolean) {
        ensureLoaded(context)
        val current = _snapshot.value
        val next = current.corrections.map { if (it.id == id) it.copy(enabled = enabled) else it }
        persist(context, current.copy(corrections = next))
    }

    suspend fun updateCorrectionValue(context: Context, id: String, newValue: String) {
        ensureLoaded(context)
        val clean = newValue.trim()
        if (clean.isBlank()) return
        val current = _snapshot.value
        val next = current.corrections.map {
            if (it.id == id) it.copy(correctedValue = clean, updatedAtMillis = System.currentTimeMillis()) else it
        }
        persist(context, current.copy(corrections = next))
    }

    suspend fun deleteCorrection(context: Context, id: String) {
        ensureLoaded(context)
        val current = _snapshot.value
        persist(context, current.copy(corrections = current.corrections.filterNot { it.id == id }))
    }

    suspend fun clearAllCorrections(context: Context) {
        ensureLoaded(context)
        persist(context, _snapshot.value.copy(corrections = emptyList()))
    }

    suspend fun cacheOnlineResult(
        context: Context,
        barcode: String?,
        queryKey: String?,
        online: OnlineVerificationResult
    ) {
        ensureLoaded(context)
        val cleanBarcode = barcode?.trim()?.ifBlank { null }
        val key = cleanBarcode ?: queryKey?.trim()?.lowercase(Locale.US)?.take(64) ?: return
        val entry = CachedProductPattern(
            key = key,
            barcode = cleanBarcode,
            productName = online.productName,
            brandName = online.brandName,
            genericName = online.genericName,
            manufacturer = online.manufacturer,
            strength = online.strength,
            dosageForm = online.dosageForm,
            netContent = online.netQty,
            categoryHint = online.categoryHint,
            sourceName = online.sourceName
        )
        val current = _snapshot.value
        val deduped = (listOf(entry) + current.cachedProducts.filterNot { it.key == key }).take(MAX_CACHE)
        persist(context, current.copy(cachedProducts = deduped))
    }

    fun lookupCached(barcode: String?, nameHint: String?): CachedProductPattern? {
        val list = _snapshot.value.cachedProducts
        if (list.isEmpty()) return null
        val bc = barcode?.trim().orEmpty()
        if (bc.isNotBlank()) {
            list.firstOrNull { it.barcode == bc }?.let { return it }
        }
        val nameKey = nameHint?.trim()?.lowercase(Locale.US).orEmpty()
        if (nameKey.length >= 3) {
            return list.firstOrNull {
                it.key == nameKey ||
                    it.productName?.lowercase(Locale.US) == nameKey
            }
        }
        return null
    }
}

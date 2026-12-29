package com.medstock.pro.domain.intelligence

import java.util.Locale

data class StockCandidate(
    val id: Long,
    val name: String,
    val genericName: String = "",
    val manufacturer: String = "",
    val barcode: String? = null,
    val category: String = "",
    val batchNumbers: List<String> = emptyList(),
    val inStock: Boolean = true
)

data class StockMatchResult(
    val productId: Long,
    val productName: String,
    val score: Int,
    val reason: String,
    val inStock: Boolean
)

/**
 * Matches a scanned product photo or live camera OCR analysis against the store's
 * existing stock inventory — so billing works even when no barcode is visible
 * (just show the product or upload a photo of the pack!).
 */
object InventoryVisualMatcher {

    private val stopWords = setOf(
        "and", "for", "the", "with", "only", "use", "from", "all", "incl", "taxes",
        "mrp", "rs", "inr", "batch", "mfg", "exp", "date", "net", "wt", "vol", "qty",
        "contains", "each", "india", "ltd", "pvt", "pharma", "manufactured", "marketed",
        "store", "cool", "dry", "place", "keep", "out", "reach", "children", "external"
    )

    fun normalize(raw: String): String =
        raw.lowercase(Locale.US)
            .replace("®", "")
            .replace("™", "")
            .replace(Regex("""[^a-z0-9]+"""), " ")
            .trim()

    private fun tokenize(raw: String): Set<String> =
        normalize(raw)
            .split(" ")
            .filter { it.length >= 2 && it !in stopWords }
            .toSet()

    private fun compact(raw: String): String =
        raw.lowercase(Locale.US).replace(Regex("""[^a-z0-9]+"""), "")

    /**
     * Ranks matching store inventory items for a given [ProductAnalysis] and/or [barcode].
     * Always puts exact barcode / batch / product-name hits above fuzzy & salt matches,
     * and keeps in-stock items prioritized ahead of out-of-stock SKUs.
     */
    fun match(
        analysis: ProductAnalysis,
        inventory: List<StockCandidate>,
        barcode: String? = null,
        maxResults: Int = 3
    ): List<StockMatchResult> {
        if (inventory.isEmpty()) return emptyList()

        val cleanBc = barcode?.trim().orEmpty()
        val scanName = normalize(analysis.productName.orEmpty())
        val scanDisplay = normalize(analysis.displayName)
        val scanBrand = normalize(analysis.brandName.orEmpty())
        val scanStrength = compact(analysis.strength.orEmpty())
        val scanForm = normalize(analysis.dosageForm.orEmpty())
        val scanNet = compact(analysis.netContent.orEmpty())
        val scanPack = compact(analysis.packSize.orEmpty())
        val scanSalt = normalize(analysis.genericName.orEmpty())
        val scanBatch = analysis.batchNumber?.trim()?.uppercase(Locale.US).orEmpty()
        val rawNorm = normalize(analysis.rawText)
        val rawTokens = tokenize(analysis.rawText)
        val nameTokens = tokenize(listOf(scanName, scanDisplay, scanBrand).joinToString(" "))
        val saltTokens = tokenize(scanSalt)

        val results = mutableListOf<StockMatchResult>()

        for (item in inventory) {
            val itemNameNorm = normalize(item.name)
            val itemNameCompact = compact(item.name)
            val itemSaltNorm = normalize(item.genericName)
            val itemNameTokens = tokenize(item.name)
            val itemSaltTokens = tokenize(item.genericName)

            var score = 0
            val reasons = mutableListOf<String>()

            // 1. Exact Barcode match (instant certainty)
            if (cleanBc.isNotBlank() && item.barcode == cleanBc) {
                score = 100
                reasons.add("Barcode")
            }

            // 2. Exact Batch match (only when batch looks real, >= 4 chars)
            if (score < 95 && scanBatch.length >= 4 &&
                item.batchNumbers.any { it.trim().equals(scanBatch, ignoreCase = true) }
            ) {
                score = maxOf(score, 92)
                reasons.add("Batch $scanBatch")
            }

            // 3. Exact or substring Product / Display Name match
            if (score < 92 && itemNameNorm.length >= 3) {
                when {
                    scanDisplay.isNotBlank() && (scanDisplay == itemNameNorm || compact(scanDisplay) == itemNameCompact) -> {
                        score = maxOf(score, 94)
                        reasons.add("Exact Name")
                    }
                    scanName.isNotBlank() && (scanName == itemNameNorm || compact(scanName) == itemNameCompact) -> {
                        score = maxOf(score, 91)
                        reasons.add("Product Name")
                    }
                    scanName.length >= 4 && itemNameNorm.contains(scanName) -> {
                        score = maxOf(score, 78)
                        reasons.add("Name Match")
                    }
                    itemNameNorm.length >= 4 && (scanDisplay.contains(itemNameNorm) || rawNorm.contains(itemNameNorm)) -> {
                        // Guard against tiny generic words matching unrelated packs
                        if (itemNameNorm.length >= 5 || itemNameTokens.size >= 2) {
                            score = maxOf(score, 80)
                            reasons.add("Visible on Pack")
                        }
                    }
                }
            }

            // 4. Direct token overlap between OCR product name / visible text and store SKU name
            if (itemNameTokens.isNotEmpty()) {
                val activeTokens = if (nameTokens.isNotEmpty()) nameTokens else rawTokens
                val overlap = itemNameTokens.intersect(activeTokens)
                val ratio = overlap.size.toDouble() / itemNameTokens.size.toDouble()
                val rawOverlap = itemNameTokens.intersect(rawTokens)
                val rawRatio = rawOverlap.size.toDouble() / itemNameTokens.size.toDouble()

                val bestOverlap = if (overlap.size >= rawOverlap.size) overlap else rawOverlap
                val bestRatio = maxOf(ratio, rawRatio)

                val tokenScore = when {
                    bestRatio >= 0.80 && bestOverlap.size >= 2 -> 84
                    bestRatio >= 0.60 && bestOverlap.size >= 2 -> 72
                    bestOverlap.size >= 2 -> 60
                    bestOverlap.size == 1 && bestOverlap.first().length >= 5 &&
                        (bestOverlap.first() !in ProductKnowledgeBase.ingredientKeywords) &&
                        (bestOverlap.first() in scanName || bestOverlap.first() == scanBrand) -> 56
                    else -> 0
                }
                if (tokenScore > score) {
                    score = tokenScore
                    reasons.add("Smart Text Match")
                }

                // Bonuses for matching Strength / Form / Net Content / Pack Size!
                if (score >= 45) {
                    if (scanStrength.isNotBlank() && itemNameCompact.contains(scanStrength)) {
                        score = (score + 10).coerceAtMost(96)
                        reasons.add("Strength")
                    }
                    if (scanNet.isNotBlank() && itemNameCompact.contains(scanNet)) {
                        score = (score + 8).coerceAtMost(96)
                        reasons.add("Size")
                    } else if (scanPack.isNotBlank() && itemNameCompact.contains(scanPack)) {
                        score = (score + 6).coerceAtMost(96)
                        reasons.add("Pack")
                    }
                    if (scanForm.length >= 3 && itemNameNorm.contains(scanForm)) {
                        score = (score + 6).coerceAtMost(96)
                    }
                }
            }

            // 4b. Cross-verification bonus: if BOTH name/brand AND salt match the same SKU, boost confidence!
            if (score in 50..89 && itemSaltNorm.length >= 5 && (saltTokens.isNotEmpty() || rawTokens.isNotEmpty())) {
                val saltHit = itemSaltTokens.intersect(if (saltTokens.isNotEmpty()) saltTokens else rawTokens)
                    .filter { it.length >= 5 && it !in setOf("acid", "sodium", "tablets", "tablet", "capsule", "cream", "syrup") }
                if (saltHit.isNotEmpty()) {
                    score = (score + 8).coerceAtMost(95)
                    reasons.add("Salt Confirmed")
                }
            }

            // 5. Fallback: Salt / Generic Composition match (helpful for unbranded strips!)
            if (score < 45 && itemSaltNorm.length >= 5 && (saltTokens.isNotEmpty() || rawTokens.isNotEmpty())) {
                val saltHit = itemSaltTokens.intersect(if (saltTokens.isNotEmpty()) saltTokens else rawTokens)
                    .filter { it.length >= 5 && it !in setOf("acid", "sodium", "tablets", "tablet", "capsule", "cream", "syrup") }
                if (saltHit.size >= 2 || (saltHit.size == 1 && itemSaltNorm.length >= 6 && scanSalt.contains(saltHit.first()))) {
                    score = if (saltHit.size >= 2) 52 else 44
                    reasons.add("Salt Match")
                }
            }

            if (score >= 42) {
                // Prefer in-stock SKUs gently when scores tie
                val finalScore = if (item.inStock) score else (score - 6)
                results.add(
                    StockMatchResult(
                        productId = item.id,
                        productName = item.name,
                        score = finalScore,
                        reason = reasons.distinct().take(2).joinToString(" + ").ifBlank { "Match" },
                        inStock = item.inStock
                    )
                )
            }
        }

        return results
            .sortedWith(compareByDescending<StockMatchResult> { it.inStock }.thenByDescending { it.score })
            .take(maxResults)
    }
}

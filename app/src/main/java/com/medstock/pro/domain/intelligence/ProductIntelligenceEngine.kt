package com.medstock.pro.domain.intelligence

import com.medstock.pro.data.intelligence.CachedProductPattern
import com.medstock.pro.data.intelligence.LearnedCorrection
import com.medstock.pro.domain.util.FieldConfidence
import com.medstock.pro.domain.util.FormatUtils
import com.medstock.pro.domain.util.ImageOcrHelper
import com.medstock.pro.domain.util.OcrToken
import com.medstock.pro.domain.util.ParsedProductLabel
import com.medstock.pro.domain.util.ProductLabelOcrParser
import java.util.Locale

data class ClassifiedToken(
    val token: OcrToken,
    val role: SemanticRole,
    val reason: String
)

data class NameCandidate(
    val name: String,
    val brand: String?,
    val score: Int,
    val confidence: FieldConfidence,
    val reason: String
)

enum class IssueSeverity { ERROR, WARNING }

data class ValidationIssue(
    val field: ProductField,
    val severity: IssueSeverity,
    val message: String
)

data class ProductAnalysis(
    val productName: String? = null,
    val displayName: String = "",
    val nameConfidence: FieldConfidence = FieldConfidence.LOW,
    val nameSource: String = "",
    val nameCandidates: List<NameCandidate> = emptyList(),
    val brandName: String? = null,
    val brandConfidence: FieldConfidence = FieldConfidence.LOW,
    val genericName: String? = null,
    val genericConfidence: FieldConfidence = FieldConfidence.LOW,
    val strength: String? = null,
    val strengthConfidence: FieldConfidence = FieldConfidence.LOW,
    val dosageForm: String? = null,
    val formConfidence: FieldConfidence = FieldConfidence.LOW,
    val netContent: String? = null,
    val netContentConfidence: FieldConfidence = FieldConfidence.LOW,
    val packSize: String? = null,
    val packSizeConfidence: FieldConfidence = FieldConfidence.LOW,
    val manufacturer: String? = null,
    val manufacturerConfidence: FieldConfidence = FieldConfidence.LOW,
    val marketer: String? = null,
    val batchNumber: String? = null,
    val batchConfidence: FieldConfidence = FieldConfidence.LOW,
    val mfgLabel: String? = null,
    val mfgConfidence: FieldConfidence = FieldConfidence.LOW,
    val expiryLabel: String? = null,
    val expiryConfidence: FieldConfidence = FieldConfidence.LOW,
    val expiryIsCalculated: Boolean = false,
    val validityMonths: Int? = null,
    val validityDescription: String? = null,
    val mrp: Double? = null,
    val mrpConfidence: FieldConfidence = FieldConfidence.LOW,
    val category: String? = null,
    val hsnCode: String? = null,
    val gstPercent: Double? = null,
    val packUnit: String? = null,
    val unitsPerPack: Int? = null,
    val classifiedTokens: List<ClassifiedToken> = emptyList(),
    val validationIssues: List<ValidationIssue> = emptyList(),
    val appliedCorrections: List<String> = emptyList(),
    val onlineVerifiedSource: String? = null,
    val rawText: String = ""
) {
    val hasErrors: Boolean get() = validationIssues.any { it.severity == IssueSeverity.ERROR }

    fun shouldVerifyOnline(): Boolean {
        val weakName = productName.isNullOrBlank() || nameConfidence != FieldConfidence.HIGH
        val missingBrandOrSalt = brandName.isNullOrBlank() && genericName.isNullOrBlank()
        val missingMfr = manufacturer.isNullOrBlank() && marketer.isNullOrBlank()
        val missingForm = dosageForm.isNullOrBlank()
        return weakName || missingBrandOrSalt || (missingMfr && missingForm)
    }

    /** Builds a clean summary line for UI display. */
    fun summary(): String {
        val shownName = displayName.ifBlank { productName.orEmpty() }
        val parts = buildList {
            if (shownName.isNotBlank()) add(shownName)
            if (mrp != null) add("MRP ₹${"%.2f".format(mrp)}")
            if (!batchNumber.isNullOrBlank()) add("B:$batchNumber")
            if (!mfgLabel.isNullOrBlank()) add("MFG $mfgLabel")
            if (!expiryLabel.isNullOrBlank()) add("EXP $expiryLabel${if (expiryIsCalculated) " (calc)" else ""}")
            if (appliedCorrections.isNotEmpty()) add("✓ Learned")
            if (!onlineVerifiedSource.isNullOrBlank()) add("✓ $onlineVerifiedSource")
        }
        return if (parts.isEmpty()) "No reliable fields found — point closer or pick a field to target-scan"
        else parts.joinToString(" • ")
    }

    fun toParsedLabel(): ParsedProductLabel = ParsedProductLabel(
        mrp = mrp,
        mrpConfidence = mrpConfidence,
        batchNumber = batchNumber,
        batchConfidence = batchConfidence,
        mfgLabel = mfgLabel,
        mfgConfidence = mfgConfidence,
        expiryLabel = expiryLabel,
        expiryConfidence = expiryConfidence,
        expiryIsCalculated = expiryIsCalculated,
        validityMonths = validityMonths,
        validityDescription = validityDescription,
        suggestedName = displayName.ifBlank { productName },
        nameConfidence = nameConfidence,
        nameSource = nameSource,
        brandName = brandName,
        genericName = genericName,
        genericConfidence = genericConfidence,
        manufacturer = manufacturer ?: marketer,
        manufacturerConfidence = manufacturerConfidence,
        strength = strength,
        dosageForm = dosageForm,
        netQty = netContent ?: packSize,
        suggestedCategory = category,
        suggestedHsn = hsnCode,
        suggestedGst = gstPercent,
        suggestedPackUnit = packUnit,
        suggestedUnitsPerPack = unitsPerPack,
        onlineVerifiedSource = onlineVerifiedSource,
        rawText = rawText
    )

    fun withRebuiltDisplayName(): ProductAnalysis {
        val formSpec = dosageForm?.let { ProductKnowledgeBase.detectForm(it) }
        val rebuilt = if (!productName.isNullOrBlank()) {
            ProductKnowledgeBase.buildDisplayName(
                baseProductName = productName,
                dosageForm = dosageForm,
                netContent = netContent,
                packSize = packSize,
                formSpec = formSpec
            )
        } else ""
        return copy(displayName = rebuilt).also {}
    }

    fun mergeWith(incoming: ProductAnalysis): ProductAnalysis {
        fun rank(c: FieldConfidence) = when (c) {
            FieldConfidence.HIGH -> 3
            FieldConfidence.MEDIUM -> 2
            FieldConfidence.LOW -> 1
        }
        fun <T> pick(a: T?, ac: FieldConfidence, b: T?, bc: FieldConfidence): Pair<T?, FieldConfidence> = when {
            a == null && b == null -> null to FieldConfidence.LOW
            a == null -> b to bc
            b == null -> a to ac
            rank(bc) > rank(ac) -> b to bc
            else -> a to ac
        }

        val (pName, pNameConf) = pick(productName, nameConfidence, incoming.productName, incoming.nameConfidence)
        val (bName, bNameConf) = pick(brandName, brandConfidence, incoming.brandName, incoming.brandConfidence)
        val (gName, gNameConf) = pick(genericName, genericConfidence, incoming.genericName, incoming.genericConfidence)
        val (strVal, strConf) = pick(strength, strengthConfidence, incoming.strength, incoming.strengthConfidence)
        val (fVal, fConf) = pick(dosageForm, formConfidence, incoming.dosageForm, incoming.formConfidence)
        val (netVal, netConf) = pick(netContent, netContentConfidence, incoming.netContent, incoming.netContentConfidence)
        val (pkVal, pkConf) = pick(packSize, packSizeConfidence, incoming.packSize, incoming.packSizeConfidence)
        val (mfrVal, mfrConf) = pick(manufacturer, manufacturerConfidence, incoming.manufacturer, incoming.manufacturerConfidence)
        val (btVal, btConf) = pick(batchNumber, batchConfidence, incoming.batchNumber, incoming.batchConfidence)
        val (mfgVal, mfgConf) = pick(mfgLabel, mfgConfidence, incoming.mfgLabel, incoming.mfgConfidence)
        val (mrpVal, mrpConf) = pick(mrp, mrpConfidence, incoming.mrp, incoming.mrpConfidence)

        var expVal: String?
        var expConf: FieldConfidence
        var expCalc: Boolean
        when {
            expiryLabel == null && incoming.expiryLabel == null -> {
                expVal = null; expConf = FieldConfidence.LOW; expCalc = false
            }
            expiryLabel == null -> {
                expVal = incoming.expiryLabel; expConf = incoming.expiryConfidence; expCalc = incoming.expiryIsCalculated
            }
            incoming.expiryLabel == null -> {
                expVal = expiryLabel; expConf = expiryConfidence; expCalc = expiryIsCalculated
            }
            !incoming.expiryIsCalculated && expiryIsCalculated && rank(incoming.expiryConfidence) >= rank(expiryConfidence) -> {
                expVal = incoming.expiryLabel; expConf = incoming.expiryConfidence; expCalc = false
            }
            rank(incoming.expiryConfidence) > rank(expiryConfidence) -> {
                expVal = incoming.expiryLabel; expConf = incoming.expiryConfidence; expCalc = incoming.expiryIsCalculated
            }
            else -> {
                expVal = expiryLabel; expConf = expiryConfidence; expCalc = expiryIsCalculated
            }
        }
        val valMonths = incoming.validityMonths ?: validityMonths
        var valDesc = if (expCalc) (incoming.validityDescription ?: validityDescription) else null
        if (expVal == null && mfgVal != null && valMonths != null && valMonths in 1..120) {
            val calc = ProductLabelOcrParser.addMonthsToExpiry(mfgVal, valMonths)
            if (calc != null) {
                expVal = calc
                expConf = if (mfgConf == FieldConfidence.HIGH) FieldConfidence.HIGH else FieldConfidence.MEDIUM
                expCalc = true
                valDesc = "$valMonths months from MFG ($mfgVal → $calc)"
            }
        }

        val formSpec = fVal?.let { ProductKnowledgeBase.detectForm(it) }
        val mergedCandidates = (nameCandidates + incoming.nameCandidates)
            .distinctBy { it.name.lowercase(Locale.US) }
            .sortedByDescending { it.score }
            .take(4)

        val merged = ProductAnalysis(
            productName = pName,
            displayName = "",
            nameConfidence = pNameConf,
            nameSource = if (pName == incoming.productName && incoming.productName != null && rank(incoming.nameConfidence) > rank(nameConfidence) || productName == null) incoming.nameSource else nameSource,
            nameCandidates = mergedCandidates,
            brandName = bName,
            brandConfidence = bNameConf,
            genericName = gName,
            genericConfidence = gNameConf,
            strength = strVal,
            strengthConfidence = strConf,
            dosageForm = fVal,
            formConfidence = fConf,
            netContent = netVal,
            netContentConfidence = netConf,
            packSize = pkVal,
            packSizeConfidence = pkConf,
            manufacturer = mfrVal,
            manufacturerConfidence = mfrConf,
            marketer = marketer ?: incoming.marketer,
            batchNumber = btVal,
            batchConfidence = btConf,
            mfgLabel = mfgVal,
            mfgConfidence = mfgConf,
            expiryLabel = expVal,
            expiryConfidence = expConf,
            expiryIsCalculated = expCalc,
            validityMonths = valMonths,
            validityDescription = valDesc,
            mrp = mrpVal,
            mrpConfidence = mrpConf,
            category = category ?: incoming.category ?: formSpec?.category,
            hsnCode = hsnCode ?: incoming.hsnCode ?: formSpec?.hsnCode,
            gstPercent = gstPercent ?: incoming.gstPercent ?: formSpec?.gstPercent,
            packUnit = packUnit ?: incoming.packUnit ?: formSpec?.packUnit,
            unitsPerPack = unitsPerPack ?: incoming.unitsPerPack ?: formSpec?.defaultUnitsPerPack,
            classifiedTokens = (classifiedTokens + incoming.classifiedTokens).distinctBy { it.token.text + "@" + it.token.top },
            appliedCorrections = (appliedCorrections + incoming.appliedCorrections).distinct(),
            onlineVerifiedSource = incoming.onlineVerifiedSource ?: onlineVerifiedSource,
            rawText = listOf(rawText, incoming.rawText).filter { it.isNotBlank() }.distinct().joinToString("\n---\n")
        ).withRebuiltDisplayName()

        return merged.copy(validationIssues = ProductIntelligenceEngine.validate(merged))
    }
}

/**
 * Multi-stage offline-first Product Packaging Intelligence Engine for MedStock Pro.
 *
 * Stages:
 * 1. Semantic role classification of every OCR line (INCI / salt blocks, legal noise, labels, measurements, brands)
 * 2. Spatial two-column extraction (reusing ProductLabelOcrParser's shifted dot-matrix stamp matcher + validity calculator)
 * 3. Separate extraction of Strength vs Net Content vs Pack Size, Manufacturer vs Marketer, Form & Category
 * 4. Multi-candidate Brand & Product Name ranking (never blindly picks first/largest/ingredient/net-content/batch line!)
 * 5. Local correction-learning & cached-product application
 * 6. Cross-field validation & suspicious-similarity error detection
 * 7. Targeted single-field camera correction extraction
 */
object ProductIntelligenceEngine {

    private val batchCodeShapeRegex = Regex("""^[A-Z]{1,4}\d{2,}[A-Z0-9/\-]*$|^\d{2,}[A-Z]{1,3}\d+[A-Z0-9]*$|^[A-Z0-9]{2,4}[/\-]\d{3,}$""")
    private val batchLabelRegex = Regex("""(?i)\b(?:b\s*\.?\s*no\.?|batch\s*(?:no\.?|num|#)?|lot\s*(?:no\.?|num|#)?|b\s*/\s*no\.?|b\s*\.?\s*#)\b""")
    private val mfgLabelRegex = Regex("""(?i)\b(?:mfg|mfd|dom|pkd|packed|date\s+of\s+manufactur(?:e|ing))(?:\s*\.?\s*(?:dt|date))?\b(?!\s*\.?\s*lic)""")
    private val expLabelRegex = Regex("""(?i)\b(?:exp(?:iry)?(?:\s*\.?\s*(?:dt|date))?|use\s*(?:by|before|within)|best\s*before)\b|(?<![a-zA-Z])e\s*[:.]""")
    private val mrpLabelRegex = Regex("""(?i)\b(?:m\s*\.?\s*r\s*\.?\s*p\.?|max\.?\s*retail\s*price)\b""")
    private val validityPhraseRegex = Regex("""(?i)\b(?:best\s*before|use\s*within|valid\s*for|exp(?:iry)?\s*[:.\-]?\s*\d{1,3}\s*(?:mo|month|yr|year))""")
    private val pureDateOrNumberRegex = Regex("""^[\d\s./\-:₹,+]+$""")
    private val priceOnlyRegex = Regex("""^(?:₹|rs\.?|inr)?\s*\d{1,5}(?:[.,]\d{1,2})?\s*(?:/-)?$""", RegexOption.IGNORE_CASE)
    private val companySuffixRegex = Regex("""(?i)\b(?:pvt\.?\s*ltd\.?|private\s+limited|limited|ltd\.?|llp|laboratories|labs|pharmaceuticals?|pharma\s*\(india\)|healthcare|lifesciences?|wellness\s+company|unilever|palmolive|beiersdorf|cosmetics?\s+pvt)\b""")
    private val shortPharmaFooterRegex = Regex("""(?i)\b(?:pharma|biotech|meditech|therapeutics|remedies|formulations)\b""")

    /** Main entry point using layout tokens + optional local knowledge/corrections/barcode. */
    fun analyze(
        tokens: List<OcrToken>,
        rawTextFallback: String = "",
        barcode: String? = null,
        learnedCorrections: List<LearnedCorrection> = emptyList(),
        cachedPatterns: List<CachedProductPattern> = emptyList(),
        knownInventoryNames: List<String> = emptyList()
    ): ProductAnalysis {
        val rowText = if (tokens.isNotEmpty()) ImageOcrHelper.reconstructRowsFromTokens(tokens) else rawTextFallback
        val effectiveRaw = rowText.ifBlank { rawTextFallback }
        if (tokens.isEmpty() && effectiveRaw.isBlank()) {
            return ProductAnalysis(rawText = effectiveRaw)
        }

        // Convert plain lines into synthetic positioned tokens when caller only has text
        val workingTokens = if (tokens.isNotEmpty()) {
            tokens
        } else {
            effectiveRaw.lines()
                .map { it.replace(Regex("""\s+"""), " ").trim() }
                .filter { it.isNotBlank() }
                .mapIndexed { idx, line ->
                    OcrToken(line, left = 0, top = idx * 30, right = 300, bottom = idx * 30 + 22, blockIndex = idx)
                }
        }

        val lines = effectiveRaw.lines()
            .map { it.replace("|", " ").replace(Regex("""\s+"""), " ").trim() }
            .filter { it.isNotBlank() }
        val joined = lines.joinToString("\n")

        // Stage 1: Semantic Role Classification (with multi-line Ingredients/INCI block state)
        val classified = classifyTokens(workingTokens)

        // Stage 2: Reuse proven spatial dot-matrix parser for Batch / MFG / EXP / MRP / Validity
        val baseLabel = ProductLabelOcrParser.parseTokens(tokens, effectiveRaw)

        // Stage 3: Separate Strength vs Net Content vs Pack Size, Manufacturer vs Marketer, Form
        val formInfo = detectBestForm(classified, joined)
        val netContent = extractNetContent(classified, lines)
        val packSize = extractPackSize(classified, lines, formInfo?.first)
        val strength = extractStrength(classified, lines, netContent.first)
        val (manufacturer, mfrConf, marketer) = extractManufacturerAndMarketer(lines, baseLabel.manufacturer, baseLabel.manufacturerConfidence)
        val composition = extractComposition(classified, baseLabel.genericName, baseLabel.genericConfidence, formInfo?.first)

        // Stage 4: Multi-candidate Brand & Product Name Ranking
        val rankedCandidates = rankProductNameCandidates(
            classified = classified,
            dosageForm = formInfo?.first,
            composition = composition.first,
            manufacturer = manufacturer,
            marketer = marketer,
            knownInventoryNames = knownInventoryNames
        )

        val topCandidate = rankedCandidates.firstOrNull()
        val chosenProductName = topCandidate?.name?.takeIf { topCandidate.confidence != FieldConfidence.LOW }
        val chosenNameConf = if (chosenProductName != null) topCandidate!!.confidence else FieldConfidence.LOW
        val chosenBrand = topCandidate?.brand ?: detectBrandFromText(classified, joined)
        val chosenBrandConf = when {
            !chosenBrand.isNullOrBlank() && ProductKnowledgeBase.knownBrands.contains(chosenBrand.lowercase(Locale.US)) -> FieldConfidence.HIGH
            !chosenBrand.isNullOrBlank() -> FieldConfidence.MEDIUM
            else -> FieldConfidence.LOW
        }

        // Compose standardized display name (form + size / pack count)
        var result = ProductAnalysis(
            productName = chosenProductName,
            displayName = "",
            nameConfidence = chosenNameConf,
            nameSource = topCandidate?.reason ?: "",
            nameCandidates = rankedCandidates.take(4),
            brandName = chosenBrand,
            brandConfidence = chosenBrandConf,
            genericName = composition.first,
            genericConfidence = composition.second,
            strength = strength.first,
            strengthConfidence = strength.second,
            dosageForm = formInfo?.first?.canonicalForm ?: baseLabel.dosageForm,
            formConfidence = formInfo?.second ?: if (baseLabel.dosageForm != null) FieldConfidence.MEDIUM else FieldConfidence.LOW,
            netContent = netContent.first,
            netContentConfidence = netContent.second,
            packSize = packSize.first,
            packSizeConfidence = packSize.second,
            manufacturer = manufacturer,
            manufacturerConfidence = mfrConf,
            marketer = marketer,
            batchNumber = baseLabel.batchNumber,
            batchConfidence = baseLabel.batchConfidence,
            mfgLabel = baseLabel.mfgLabel,
            mfgConfidence = baseLabel.mfgConfidence,
            expiryLabel = baseLabel.expiryLabel,
            expiryConfidence = baseLabel.expiryConfidence,
            expiryIsCalculated = baseLabel.expiryIsCalculated,
            validityMonths = baseLabel.validityMonths,
            validityDescription = baseLabel.validityDescription,
            mrp = baseLabel.mrp,
            mrpConfidence = baseLabel.mrpConfidence,
            category = formInfo?.first?.category ?: baseLabel.suggestedCategory,
            hsnCode = formInfo?.first?.hsnCode ?: baseLabel.suggestedHsn,
            gstPercent = formInfo?.first?.gstPercent ?: baseLabel.suggestedGst,
            packUnit = formInfo?.first?.packUnit ?: baseLabel.suggestedPackUnit,
            unitsPerPack = formInfo?.first?.defaultUnitsPerPack ?: baseLabel.suggestedUnitsPerPack,
            classifiedTokens = classified,
            rawText = effectiveRaw
        ).withRebuiltDisplayName()

        // Stage 5: Apply Cached Verified Product Patterns & Learned User Corrections
        result = applyCachedPattern(result, barcode, cachedPatterns)
        result = applyLearnedCorrections(result, barcode, effectiveRaw, learnedCorrections)

        // Stage 6: Cross-Field Validation & Error Detection
        return result.copy(validationIssues = validate(result))
    }

    /**
     * Stage 1: Assigns each OCR token a SemanticRole so ingredients, net content, batch numbers,
     * legal disclaimers, and addresses are understood structurally before field assignment.
     */
    fun classifyTokens(tokens: List<OcrToken>): List<ClassifiedToken> {
        val sorted = tokens.sortedWith(compareBy({ it.top }, { it.left }))
        val out = mutableListOf<ClassifiedToken>()
        var inIngredientsBlock = false
        var ingredientBlockLines = 0
        var inCompanyFooter = false
        var footerLines = 0

        for (tok in sorted) {
            val clean = tok.text.replace("|", " ").replace(Regex("""\s+"""), " ").trim()
            val lower = clean.lowercase(Locale.US)
            val upper = clean.uppercase(Locale.US)
            val hasTrademark = clean.contains("®") || clean.contains("™")

            // Exit multi-line ingredient block when a new clear section starts
            if (inIngredientsBlock) {
                val exitsBlock = hasTrademark ||
                    batchLabelRegex.containsMatchIn(clean) ||
                    mfgLabelRegex.containsMatchIn(clean) ||
                    expLabelRegex.containsMatchIn(clean) ||
                    mrpLabelRegex.containsMatchIn(clean) ||
                    ProductKnowledgeBase.manufacturerLabelRegex.containsMatchIn(clean) ||
                    ProductKnowledgeBase.marketerLabelRegex.containsMatchIn(clean) ||
                    ProductKnowledgeBase.netContentLabelRegex.containsMatchIn(clean) ||
                    ProductKnowledgeBase.legalNoiseRegex.containsMatchIn(clean) ||
                    ingredientBlockLines >= 10
                if (exitsBlock) {
                    inIngredientsBlock = false
                    ingredientBlockLines = 0
                }
            }

            if (inCompanyFooter) {
                val exitsFooter = batchLabelRegex.containsMatchIn(clean) ||
                    mrpLabelRegex.containsMatchIn(clean) ||
                    ProductKnowledgeBase.compositionIntroRegex.containsMatchIn(clean) ||
                    footerLines >= 4
                if (exitsFooter) {
                    inCompanyFooter = false
                    footerLines = 0
                }
            }

            val (role, reason) = when {
                // Hard semantic markers
                ProductKnowledgeBase.marketerLabelRegex.containsMatchIn(clean) -> {
                    inCompanyFooter = true; footerLines = 1
                    SemanticRole.MARKETER to "Marketed-by header"
                }
                ProductKnowledgeBase.manufacturerLabelRegex.containsMatchIn(clean) -> {
                    inCompanyFooter = true; footerLines = 1
                    SemanticRole.MANUFACTURER to "Manufactured-by header"
                }
                ProductKnowledgeBase.legalNoiseRegex.containsMatchIn(clean) ||
                    ProductKnowledgeBase.phoneRegex.containsMatchIn(clean) -> {
                    SemanticRole.NOISE_LEGAL_INFO to "Legal/contact/instruction line"
                }
                validityPhraseRegex.containsMatchIn(clean) -> {
                    SemanticRole.VALIDITY_RULE to "Shelf-life validity phrase"
                }
                batchLabelRegex.containsMatchIn(clean) -> {
                    SemanticRole.BATCH_NUMBER to "Batch/Lot label"
                }
                mfgLabelRegex.containsMatchIn(clean) -> {
                    SemanticRole.MFG_DATE to "Manufacturing date label"
                }
                expLabelRegex.containsMatchIn(clean) -> {
                    SemanticRole.EXP_DATE to "Expiry date label"
                }
                mrpLabelRegex.containsMatchIn(clean) -> {
                    SemanticRole.MRP to "MRP/price label"
                }
                ProductKnowledgeBase.compositionIntroRegex.containsMatchIn(clean) -> {
                    inIngredientsBlock = true; ingredientBlockLines = 1
                    SemanticRole.COMPOSITION_INGREDIENT to "Composition/Ingredients intro"
                }
                inIngredientsBlock -> {
                    ingredientBlockLines++
                    SemanticRole.COMPOSITION_INGREDIENT to "Ingredient continuation line"
                }
                inCompanyFooter && (companySuffixRegex.containsMatchIn(clean) || shortPharmaFooterRegex.containsMatchIn(clean) ||
                    ProductKnowledgeBase.pincodeRegex.containsMatchIn(clean) || clean.count { it == ',' } >= 1) -> {
                    footerLines++
                    if (ProductKnowledgeBase.pincodeRegex.containsMatchIn(clean) || clean.count { it == ',' } >= 2) {
                        SemanticRole.NOISE_LEGAL_INFO to "Manufacturer address"
                    } else {
                        SemanticRole.MANUFACTURER to "Manufacturer name continuation"
                    }
                }
                ProductKnowledgeBase.netContentLabelRegex.containsMatchIn(clean) -> {
                    SemanticRole.NET_CONTENT to "Explicit Net Wt/Vol/Content label"
                }
                !hasTrademark && ProductKnowledgeBase.isIngredientLike(clean) -> {
                    SemanticRole.COMPOSITION_INGREDIENT to "Salt/INCI ingredient pattern"
                }
                !hasTrademark && out.lastOrNull()?.role == SemanticRole.COMPOSITION_INGREDIENT &&
                    clean.lowercase(Locale.US).replace(Regex("""[^a-z0-9 ]"""), " ").split(" ")
                        .any { it in ProductKnowledgeBase.ingredientKeywords } -> {
                    SemanticRole.COMPOSITION_INGREDIENT to "Salt/composition continuation"
                }
                !hasTrademark && ProductKnowledgeBase.isPureMeasurementLine(clean) -> {
                    when {
                        ProductKnowledgeBase.strengthRegex.containsMatchIn(clean) && !ProductKnowledgeBase.standaloneNetContentRegex.containsMatchIn(clean) ->
                            SemanticRole.STRENGTH to "Pure active strength"
                        ProductKnowledgeBase.packCountRegex.containsMatchIn(clean) && !ProductKnowledgeBase.standaloneNetContentRegex.containsMatchIn(clean) ->
                            SemanticRole.PACK_SIZE to "Pure pack count"
                        ProductKnowledgeBase.standaloneNetContentRegex.containsMatchIn(clean) ->
                            SemanticRole.NET_CONTENT to "Pure liquid/weight net content"
                        else -> SemanticRole.NOISE_LEGAL_INFO to "Pure numbers/punctuation"
                    }
                }
                !hasTrademark && isStandaloneBatchCode(upper) -> {
                    SemanticRole.BATCH_NUMBER to "Standalone batch-code shape"
                }
                !hasTrademark && (priceOnlyRegex.matches(clean) || pureDateOrNumberRegex.matches(clean)) -> {
                    SemanticRole.NOISE_LEGAL_INFO to "Numeric/date/price value"
                }
                !hasTrademark && companySuffixRegex.containsMatchIn(clean) -> {
                    SemanticRole.MANUFACTURER to "Company suffix line"
                }
                !hasTrademark && isShortCompanyFooter(clean) -> {
                    SemanticRole.MANUFACTURER to "Pharma/company footer"
                }
                hasTrademark -> {
                    SemanticRole.BRAND_MARK to "Registered trademark mark (®/™)"
                }
                ProductKnowledgeBase.detectForm(clean)?.let {
                    clean.lowercase(Locale.US).replace(Regex("""[^a-z ]"""), " ").trim() == it.canonicalForm.lowercase(Locale.US)
                } == true -> {
                    SemanticRole.DOSAGE_FORM to "Standalone dosage form"
                }
                else -> {
                    SemanticRole.PRODUCT_NAME_CANDIDATE to "Eligible title text"
                }
            }

            out.add(ClassifiedToken(tok, role, reason))
        }
        return out
    }

    private fun isStandaloneBatchCode(upper: String): Boolean {
        val trimmed = upper.trim().replace(" ", "")
        if (trimmed.length !in 4..16) return false
        if (trimmed.contains("MG") || trimmed.contains("ML") || trimmed.contains("GM") || trimmed.contains("KG") || trimmed.contains("SPF")) return false
        // Never misclassify well-known hyphenated brand+strength products (e.g. Dolo-650, Pan-40, Telma-40, Azee-500) as batch codes!
        val alphaPrefix = trimmed.substringBefore('-').takeWhile { it.isLetter() }.lowercase(Locale.US)
        val suffix = trimmed.drop(alphaPrefix.length).trimStart('-')
        if (alphaPrefix in ProductKnowledgeBase.knownBrands && suffix.matches(Regex("""^\d{2,4}$"""))) return false
        if (Regex("""^(?:DOLO|PAN|AZEE|CALPOL|CROCIN|TELMA|OMEZ|RANTAC|GLYC|AUGMENTIN|PANTOCID|ZIFI|SHELCAL)-?\d{2,4}$""").matches(trimmed)) return false
        return batchCodeShapeRegex.matches(trimmed)
    }

    private fun isShortCompanyFooter(clean: String): Boolean {
        val lower = clean.lowercase(Locale.US)
        if (lower in ProductKnowledgeBase.knownManufacturers) return true
        val words = clean.split(" ").filter { it.isNotBlank() }
        return words.size in 1..4 && shortPharmaFooterRegex.containsMatchIn(clean) && !lower.contains("pharmacy")
    }

    // ---- Stage 3: Attribute Extractors ----

    private fun detectBestForm(classified: List<ClassifiedToken>, joined: String): Pair<FormSpec, FieldConfidence>? {
        // Priority 1: standalone DOSAGE_FORM token or title candidate containing form word
        val titleText = classified
            .filter { it.role in setOf(SemanticRole.DOSAGE_FORM, SemanticRole.PRODUCT_NAME_CANDIDATE, SemanticRole.BRAND_MARK) }
            .joinToString(" ") { it.token.text }
        ProductKnowledgeBase.detectForm(titleText)?.let { return it to FieldConfidence.HIGH }

        // Priority 2: avoid matching "Each tablet contains" inside ingredient list unless nothing else found
        val nonNoise = classified
            .filter { it.role != SemanticRole.NOISE_LEGAL_INFO }
            .joinToString(" ") { it.token.text }
        ProductKnowledgeBase.detectForm(nonNoise)?.let { return it to FieldConfidence.MEDIUM }

        return ProductKnowledgeBase.detectForm(joined)?.let { it to FieldConfidence.MEDIUM }
    }

    private fun extractNetContent(
        classified: List<ClassifiedToken>,
        lines: List<String>
    ): Pair<String?, FieldConfidence> {
        // 1. Explicitly labeled ("Net Wt. 100g", "Net Vol 100 ml", "Net Content 30 ml")
        for (line in lines) {
            ProductKnowledgeBase.labeledNetContentRegex.find(line)?.let { m ->
                ProductKnowledgeBase.normalizeNetContent(m.groupValues[1])?.let {
                    return it to FieldConfidence.HIGH
                }
            }
        }
        // 2. Semantic NET_CONTENT tokens
        for (ct in classified) {
            if (ct.role == SemanticRole.NET_CONTENT) {
                ProductKnowledgeBase.normalizeNetContent(ct.token.text)?.let {
                    return it to FieldConfidence.HIGH
                }
            }
        }
        // 3. Standalone volume/weight inside non-ingredient, non-legal lines (e.g. "100 ml" on front of tube/bottle)
        for (ct in classified) {
            if (ct.role in setOf(SemanticRole.COMPOSITION_INGREDIENT, SemanticRole.NOISE_LEGAL_INFO, SemanticRole.MANUFACTURER, SemanticRole.MARKETER, SemanticRole.BATCH_NUMBER)) continue
            val txt = ct.token.text
            if (Regex("""(?i)\b(?:each|per|contains|dosage|take|5\s*ml\s+contains)\b""").containsMatchIn(txt)) continue
            ProductKnowledgeBase.normalizeNetContent(txt)?.let { norm ->
                // Guard against strength like "500 mg" (doesn't match g/ml/L) or tiny dose "0.5 g" in salt lines
                return norm to FieldConfidence.MEDIUM
            }
        }
        return null to FieldConfidence.LOW
    }

    private fun extractPackSize(
        classified: List<ClassifiedToken>,
        lines: List<String>,
        formSpec: FormSpec?
    ): Pair<String?, FieldConfidence> {
        for (ct in classified) {
            if (ct.role == SemanticRole.PACK_SIZE) {
                ProductKnowledgeBase.normalizePackSize(ct.token.text, formSpec)?.let {
                    return it to FieldConfidence.HIGH
                }
            }
        }
        for (line in lines) {
            if (ProductKnowledgeBase.legalNoiseRegex.containsMatchIn(line)) continue
            if (Regex("""(?i)\b(?:1\s*[x×*]\s*\d{1,3}|\d{1,3}\s*(?:'s|tabs?\.?|tablets?|caps?\.?|capsules?|sachets?))\b""").containsMatchIn(line)) {
                ProductKnowledgeBase.normalizePackSize(line, formSpec)?.let {
                    return it to FieldConfidence.HIGH
                }
            }
        }
        return null to FieldConfidence.LOW
    }

    private fun extractStrength(
        classified: List<ClassifiedToken>,
        lines: List<String>,
        netContent: String?
    ): Pair<String?, FieldConfidence> {
        val netNorm = netContent?.lowercase(Locale.US)?.replace(" ", "")
        // Prefer strength inside product title or composition lines
        val ordered = classified.sortedBy {
            when (it.role) {
                SemanticRole.STRENGTH -> 0
                SemanticRole.PRODUCT_NAME_CANDIDATE, SemanticRole.BRAND_MARK -> 1
                SemanticRole.COMPOSITION_INGREDIENT -> 2
                else -> 3
            }
        }
        for (ct in ordered) {
            if (ct.role in setOf(SemanticRole.NET_CONTENT, SemanticRole.NOISE_LEGAL_INFO, SemanticRole.MRP)) continue
            ProductKnowledgeBase.strengthRegex.find(ct.token.text)?.let { m ->
                val v = m.groupValues[1].replace(Regex("""\s+"""), " ").trim()
                if (v.lowercase(Locale.US).replace(" ", "") != netNorm) {
                    val conf = if (ct.role in setOf(SemanticRole.STRENGTH, SemanticRole.PRODUCT_NAME_CANDIDATE, SemanticRole.BRAND_MARK)) FieldConfidence.HIGH else FieldConfidence.MEDIUM
                    return v to conf
                }
            }
        }
        // Fallback: numeric suffix on well-known tablet strengths like "Dolo 650" or "Augmentin 625"
        for (line in lines) {
            val m = Regex("""(?i)\b(?:dolo|crocin|calpol|augmentin|pan|pantocid|taxim|azee|metrogyl|rantac|telma|glycomet|shelcal)\s*-?\s*(\d{2,4})\b""").find(line)
            if (m != null) {
                return "${m.groupValues[1]} mg" to FieldConfidence.MEDIUM
            }
        }
        return null to FieldConfidence.LOW
    }

    private fun extractManufacturerAndMarketer(
        lines: List<String>,
        fallbackMfr: String?,
        fallbackConf: FieldConfidence
    ): Triple<String?, FieldConfidence, String?> {
        var mfr: String? = null
        var mfrConf: FieldConfidence = FieldConfidence.LOW
        var marketer: String? = null

        for (i in lines.indices) {
            val line = lines[i]
            ProductKnowledgeBase.manufacturerLabelRegex.find(line)?.let { m ->
                val collected = collectCompanyLines(lines, i, m.groupValues[1])
                if (collected != null) {
                    mfr = collected; mfrConf = FieldConfidence.HIGH
                }
            }
            ProductKnowledgeBase.marketerLabelRegex.find(line)?.let { m ->
                val collected = collectCompanyLines(lines, i, m.groupValues[1])
                if (collected != null) {
                    marketer = collected
                }
            }
        }

        if (mfr == null && !fallbackMfr.isNullOrBlank()) {
            mfr = fallbackMfr
            mfrConf = fallbackConf
        }
        // Fallback: look for adjacent footer tokens like "ELAN" + "PHARMA"
        if (mfr == null) {
            for (i in lines.indices) {
                val cur = lines[i]
                val next = lines.getOrNull(i + 1)
                val pair = if (next != null) "$cur $next" else cur
                val hit = ProductKnowledgeBase.knownManufacturers.firstOrNull { km ->
                    pair.lowercase(Locale.US).contains(km) && !cur.contains("®")
                }
                if (hit != null) {
                    mfr = pair.take(40).trim()
                    mfrConf = FieldConfidence.MEDIUM
                    break
                }
            }
        }

        return Triple(mfr, mfrConf, marketer)
    }

    private fun collectCompanyLines(lines: List<String>, startIdx: Int, firstRest: String): String? {
        val parts = mutableListOf<String>()
        val cleanFirst = firstRest.trim(' ', ':', '.', ',')
        if (cleanFirst.length >= 3) parts.add(cleanFirst)
        var j = startIdx + 1
        while (j < lines.size && parts.joinToString(" ").length < 52) {
            val nxt = lines[j].trim()
            if (nxt.isEmpty() ||
                ProductKnowledgeBase.pincodeRegex.containsMatchIn(nxt) ||
                Regex("""^(?:\d{2,}|plot|at:|road|phase|sector|deonar|mumbai|delhi|malur|bengaluru|chennai|kolkata|hyderabad)""", RegexOption.IGNORE_CASE).containsMatchIn(nxt)
            ) break
            parts.add(nxt)
            if (companySuffixRegex.containsMatchIn(nxt)) break
            j++
        }
        val combined = parts.joinToString(" ").replace(Regex("""\s+"""), " ").trim(' ', ',', ':', '.')
        return combined.takeIf { it.length >= 3 }
    }

    private fun extractComposition(
        classified: List<ClassifiedToken>,
        fallbackGeneric: String?,
        fallbackConf: FieldConfidence,
        formSpec: FormSpec?
    ): Pair<String?, FieldConfidence> {
        val compTokens = classified.filter { it.role == SemanticRole.COMPOSITION_INGREDIENT }
        if (compTokens.isNotEmpty()) {
            val cleaned = compTokens
                .map { it.token.text.replace("|", " ").trim() }
                .joinToString(" ")
                .replace(Regex("""(?i)^(?:ingredients?|composition|active\s+ingredients?|key\s+ingredients?)\s*[:.\-]?\s*"""), "")
                .replace(Regex("""\s+"""), " ")
                .trim(' ', ',', '.', ':')
                .let { s ->
                    val form = formSpec?.canonicalForm
                    if (form != null) s.replace(Regex("""(?i)\s+\b${Regex.escape(form)}s?\b$"""), "").trim() else s
                }
                .take(140)
            if (cleaned.length >= 4) {
                val conf = if (compTokens.any { ProductKnowledgeBase.compositionIntroRegex.containsMatchIn(it.token.text) } ||
                    compTokens.any { ProductKnowledgeBase.isIngredientLike(it.token.text) }
                ) FieldConfidence.HIGH else FieldConfidence.MEDIUM
                return cleaned to conf
            }
        }
        return if (!fallbackGeneric.isNullOrBlank()) fallbackGeneric to fallbackConf else null to FieldConfidence.LOW
    }

    // ---- Stage 4: Multi-Candidate Smart Product Name & Brand Ranking ----

    private fun rankProductNameCandidates(
        classified: List<ClassifiedToken>,
        dosageForm: FormSpec?,
        composition: String?,
        manufacturer: String?,
        marketer: String?,
        knownInventoryNames: List<String>
    ): List<NameCandidate> {
        val eligible = classified.filter {
            it.role in setOf(SemanticRole.BRAND_MARK, SemanticRole.PRODUCT_NAME_CANDIDATE)
        }
        if (eligible.isEmpty()) return emptyList()

        val allHeights = classified.map { it.token.height }.sorted()
        val medianH = allHeights[allHeights.size / 2].toFloat().coerceAtLeast(10f)
        val totalHeight = (classified.maxOfOrNull { it.token.bottom } ?: 100).coerceAtLeast(100)
        val compLower = composition?.lowercase(Locale.US).orEmpty()
        val mfrLower = manufacturer?.lowercase(Locale.US).orEmpty()
        val mktLower = marketer?.lowercase(Locale.US).orEmpty()
        val formLower = dosageForm?.canonicalForm?.lowercase(Locale.US).orEmpty()

        val candidates = mutableListOf<NameCandidate>()

        fun stripSizeAndTrailingNoise(s: String): String {
            return s.replace("®", "")
                .replace("™", "")
                .replace(Regex("""(?i)\bnet\s*(?:wt\.?|weight|qty\.?|vol\.?|content[s]?)\b.*$"""), "")
                .replace(Regex("""(?i)\s+\b\d+(?:\.\d+)?\s*(?:ml|l|ltr|g|gm|gms|kg)\b\s*$"""), "")
                .replace(Regex("""(?i)\s+\b\d{1,3}\s*(?:'s|tabs?\.?|tablets?|caps?\.?|capsules?|sachets?)\b\s*$"""), "")
                .replace(Regex("""\s+"""), " ")
                .trim(' ', '-', ',', ':', '.', '|')
        }

        fun scoreCandidate(rawText: String, heightRatio: Float, yFraction: Float, hasTm: Boolean): NameCandidate? {
            val cleaned = stripSizeAndTrailingNoise(rawText)
            if (cleaned.length !in 3..46) return null
            if (cleaned.count(Char::isLetter) < 3) return null
            if (ProductKnowledgeBase.isIngredientLike(cleaned)) return null
            if (ProductKnowledgeBase.isPureMeasurementLine(cleaned)) return null
            if (ProductKnowledgeBase.legalNoiseRegex.containsMatchIn(cleaned)) return null
            if (isStandaloneBatchCode(cleaned.uppercase(Locale.US))) return null
            val lower = cleaned.lowercase(Locale.US)
            if (formLower.isNotBlank() && lower == formLower) return null
            if (cleaned.count { it == ',' } >= 2) return null
            if (compLower.length >= 8 && compLower.contains(lower) && lower.length >= 6) return null
            if (mfrLower.length >= 6 && (mfrLower.contains(lower) || lower == mfrLower)) return null
            if (mktLower.length >= 6 && mktLower.contains(lower)) return null
            if (cleaned.endsWith(".") && cleaned.split(" ").size > 3) return null
            if (shortPharmaFooterRegex.containsMatchIn(cleaned) && !hasTm) return null

            var score = 10
            val reasons = mutableListOf<String>()

            if (hasTm) {
                score += 48
                reasons.add("trademark mark")
            }

            // Font prominence bonus (capped so giant generic headers don't drown out brand+variant)
            when {
                heightRatio >= 1.45f -> { score += 22; reasons.add("prominent size") }
                heightRatio >= 1.18f -> { score += 12; reasons.add("large title") }
            }

            // Upper/middle carton placement preference (legal footers live at bottom)
            if (yFraction <= 0.65f) score += 8
            else if (yFraction >= 0.85f) score -= 12

            // Word count sweet spot: actual product names are typically 1–4 words
            val words = cleaned.split(" ").filter { it.isNotBlank() }
            if (words.size in 1..4) score += 10
            else if (words.size > 6) score -= 18

            // Known brand match in local offline knowledge base
            val matchedBrand = ProductKnowledgeBase.knownBrands.firstOrNull { b ->
                Regex("""\b${Regex.escape(b)}\b""", RegexOption.IGNORE_CASE).containsMatchIn(cleaned)
            }
            if (matchedBrand != null) {
                score += 24
                reasons.add("known brand")
            }

            // Variant / form inside candidate (e.g. "Purifying Neem Face Wash" or "Dolo 650" or "Augmentin 625 Duo")
            if (formLower.isNotBlank() && lower.contains(formLower)) {
                score += 12
                reasons.add("includes form")
            }
            if (Regex("""\b\d{2,4}\b""").containsMatchIn(cleaned) && !ProductKnowledgeBase.pincodeRegex.containsMatchIn(cleaned)) {
                score += 10
                reasons.add("variant/strength code")
            }

            // Boost if matches an existing item already in the store's Room inventory!
            if (knownInventoryNames.any { it.lowercase(Locale.US).startsWith(lower.take(10)) && lower.length >= 4 }) {
                score += 20
                reasons.add("matches store stock")
            }

            val conf = when {
                score >= 58 || (hasTm && score >= 45) -> FieldConfidence.HIGH
                score >= 30 -> FieldConfidence.MEDIUM
                else -> FieldConfidence.LOW
            }
            val brand = matchedBrand?.split(" ")?.joinToString(" ") { w ->
                w.replaceFirstChar { it.titlecase(Locale.US) }
            } ?: words.firstOrNull()

            return NameCandidate(
                name = cleaned,
                brand = brand,
                score = score,
                confidence = conf,
                reason = reasons.joinToString(", ").ifBlank { "Layout title candidate" }
            )
        }

        // 1. Score single eligible lines
        for (ct in eligible) {
            val hRatio = ct.token.height / medianH
            val yFrac = ct.token.centerY / totalHeight.toFloat()
            val hasTm = ct.token.text.contains("®") || ct.token.text.contains("™")
            scoreCandidate(ct.token.text, hRatio, yFrac, hasTm)?.let { candidates.add(it) }
        }

        // 2. Score combined adjacent Brand + Variant pairs (e.g. "Himalaya" + "Purifying Neem", "Nivea" + "Soft Moisturizing")
        for (i in 0 until eligible.size - 1) {
            val a = eligible[i]
            val b = eligible[i + 1]
            // Never prepend an unrelated line in front of a registered trademark brand logo!
            if (b.role == SemanticRole.BRAND_MARK && a.role != SemanticRole.BRAND_MARK) continue
            val gapY = b.token.top - a.token.bottom
            val reasonableGap = gapY in (-medianH.toInt())..(medianH * 2.2f).toInt()
            if (!reasonableGap) continue
            val aClean = stripSizeAndTrailingNoise(a.token.text)
            val bClean = stripSizeAndTrailingNoise(b.token.text)
            if (aClean.split(" ").size + bClean.split(" ").size > 5) continue
            if (aClean.equals(bClean, ignoreCase = true)) continue
            val combined = "$aClean $bClean"
            val maxH = maxOf(a.token.height, b.token.height) / medianH
            val avgY = (a.token.centerY + b.token.centerY) / (2f * totalHeight.toFloat())
            val hasTm = a.token.text.contains("®") || a.token.text.contains("™") || b.token.text.contains("®") || b.token.text.contains("™")
            scoreCandidate(combined, maxH, avgY, hasTm)?.let { cand ->
                val aIsKnownBrand = ProductKnowledgeBase.knownBrands.any { aClean.lowercase(Locale.US).contains(it) }
                val bonus = if (aIsKnownBrand && bClean.length >= 3) 18 else 6
                candidates.add(
                    cand.copy(
                        score = cand.score + bonus,
                        confidence = if (cand.score + bonus >= 58) FieldConfidence.HIGH else cand.confidence,
                        reason = if (aIsKnownBrand) "Brand + product variant" else cand.reason
                    )
                )
            }
        }

        // Deduplicate & keep highest score per normalized candidate
        return candidates
            .groupBy { it.name.lowercase(Locale.US).replace(Regex("""\s+"""), " ") }
            .map { (_, group) -> group.maxBy { it.score } }
            .sortedByDescending { it.score }
            .take(5)
    }

    private fun detectBrandFromText(classified: List<ClassifiedToken>, joined: String): String? {
        val tmTok = classified.firstOrNull { it.role == SemanticRole.BRAND_MARK }?.token?.text
        if (!tmTok.isNullOrBlank()) {
            return tmTok.replace("®", "").replace("™", "").trim().split(" ").firstOrNull()
        }
        val lower = joined.lowercase(Locale.US)
        return ProductKnowledgeBase.knownBrands.firstOrNull { b ->
            Regex("""\b${Regex.escape(b)}\b""").containsMatchIn(lower)
        }?.split(" ")?.joinToString(" ") { w -> w.replaceFirstChar { it.titlecase(Locale.US) } }
    }

    // ---- Stage 5: Cached Patterns & Learned User Corrections ----

    private fun applyCachedPattern(
        analysis: ProductAnalysis,
        barcode: String?,
        cached: List<CachedProductPattern>
    ): ProductAnalysis {
        if (cached.isEmpty()) return analysis
        val bc = barcode?.trim().orEmpty()
        val nameKey = analysis.productName?.lowercase(Locale.US).orEmpty()
        val hit = (if (bc.isNotBlank()) cached.firstOrNull { it.barcode == bc } else null)
            ?: (if (nameKey.length >= 4) cached.firstOrNull { it.key == nameKey || it.productName?.lowercase(Locale.US) == nameKey } else null)
            ?: return analysis

        return analysis.copy(
            productName = if (analysis.productName.isNullOrBlank() || analysis.nameConfidence == FieldConfidence.LOW) hit.productName else analysis.productName,
            nameConfidence = if (analysis.productName.isNullOrBlank() && !hit.productName.isNullOrBlank()) FieldConfidence.MEDIUM else analysis.nameConfidence,
            brandName = analysis.brandName ?: hit.brandName,
            genericName = analysis.genericName ?: hit.genericName,
            manufacturer = analysis.manufacturer ?: hit.manufacturer,
            strength = analysis.strength ?: hit.strength,
            dosageForm = analysis.dosageForm ?: hit.dosageForm,
            netContent = analysis.netContent ?: hit.netContent,
            category = analysis.category ?: hit.categoryHint,
            onlineVerifiedSource = "Local Cache (${hit.sourceName})"
        ).withRebuiltDisplayName()
    }

    private fun applyLearnedCorrections(
        analysis: ProductAnalysis,
        barcode: String?,
        rawText: String,
        corrections: List<LearnedCorrection>
    ): ProductAnalysis {
        val active = corrections.filter { it.enabled }
        if (active.isEmpty()) return analysis

        val bc = barcode?.trim().orEmpty()
        val rawLower = rawText.lowercase(Locale.US)
        var cur = analysis
        val applied = mutableListOf<String>()

        fun findCorrection(field: ProductField, currentValue: String?): LearnedCorrection? {
            val curNorm = currentValue?.trim()?.lowercase(Locale.US).orEmpty()
            // 1. Exact barcode match (most specific!)
            if (bc.isNotBlank()) {
                active.firstOrNull { it.field == field && it.barcode == bc }?.let { return it }
            }
            // 2. Matching OCR mistake + context hint overlap (safe scoped rule!)
            if (curNorm.isNotBlank()) {
                active.firstOrNull { c ->
                    c.field == field &&
                        c.originalOcr.trim().lowercase(Locale.US) == curNorm &&
                        (c.contextKey.isBlank() || rawLower.contains(c.contextKey))
                }?.let { return it }
            }
            // 3. Context-key hit when the OCR mistake text appears in raw OCR (repeated >= 2 times)
            active.firstOrNull { c ->
                c.field == field &&
                    c.hitCount >= 2 &&
                    c.originalOcr.length >= 4 &&
                    rawLower.contains(c.originalOcr.lowercase(Locale.US)) &&
                    (c.contextKey.isBlank() || rawLower.contains(c.contextKey))
            }?.let { return it }
            return null
        }

        findCorrection(ProductField.PRODUCT_NAME, cur.productName)?.let { c ->
            cur = cur.copy(productName = c.correctedValue, nameConfidence = FieldConfidence.HIGH, nameSource = "Learned correction")
            applied.add("Product Name")
        }
        findCorrection(ProductField.BRAND, cur.brandName)?.let { c ->
            cur = cur.copy(brandName = c.correctedValue, brandConfidence = FieldConfidence.HIGH)
            applied.add("Brand")
        }
        findCorrection(ProductField.COMPOSITION, cur.genericName)?.let { c ->
            cur = cur.copy(genericName = c.correctedValue, genericConfidence = FieldConfidence.HIGH)
            applied.add("Composition")
        }
        findCorrection(ProductField.MANUFACTURER, cur.manufacturer)?.let { c ->
            cur = cur.copy(manufacturer = c.correctedValue, manufacturerConfidence = FieldConfidence.HIGH)
            applied.add("Manufacturer")
        }
        findCorrection(ProductField.NET_CONTENT, cur.netContent)?.let { c ->
            cur = cur.copy(netContent = c.correctedValue, netContentConfidence = FieldConfidence.HIGH)
            applied.add("Net Content")
        }
        findCorrection(ProductField.DOSAGE_FORM, cur.dosageForm)?.let { c ->
            cur = cur.copy(dosageForm = c.correctedValue, formConfidence = FieldConfidence.HIGH)
            applied.add("Form")
        }

        return if (applied.isEmpty()) cur
        else cur.copy(appliedCorrections = applied).withRebuiltDisplayName()
    }

    // ---- Stage 6: Intelligent Cross-Field Validation ----

    fun validate(a: ProductAnalysis): List<ValidationIssue> {
        val issues = mutableListOf<ValidationIssue>()

        // 1. Batch number masquerading as Product Name
        if (!a.productName.isNullOrBlank()) {
            val pnUpper = a.productName.trim().uppercase(Locale.US)
            if (isStandaloneBatchCode(pnUpper) || (!a.batchNumber.isNullOrBlank() && pnUpper.equals(a.batchNumber.trim(), ignoreCase = true))) {
                issues.add(ValidationIssue(ProductField.PRODUCT_NAME, IssueSeverity.ERROR, "Product Name looks like a Batch Number — please correct."))
            }
            // 2. Net Content masquerading as Product Name
            if (ProductKnowledgeBase.isPureMeasurementLine(a.productName)) {
                issues.add(ValidationIssue(ProductField.PRODUCT_NAME, IssueSeverity.ERROR, "Product Name cannot be only Net Content / Pack Size."))
            }
            // 3. Ingredient list masquerading as Product Name
            if (ProductKnowledgeBase.isIngredientLike(a.productName)) {
                issues.add(ValidationIssue(ProductField.PRODUCT_NAME, IssueSeverity.ERROR, "Product Name looks like an ingredient list — select actual product name."))
            }
            // 4. Suspicious similarity between Product Name and Composition / Manufacturer
            if (!a.genericName.isNullOrBlank() && a.productName.trim().equals(a.genericName.trim(), ignoreCase = true)) {
                issues.add(ValidationIssue(ProductField.PRODUCT_NAME, IssueSeverity.WARNING, "Product Name matches Composition identically — verify actual brand name."))
            }
            if (!a.manufacturer.isNullOrBlank() && a.productName.trim().equals(a.manufacturer.trim(), ignoreCase = true)) {
                issues.add(ValidationIssue(ProductField.PRODUCT_NAME, IssueSeverity.WARNING, "Product Name matches Manufacturer — enter the marketable product name."))
            }
        }

        // 5. Ingredient list inside Brand Name
        if (!a.brandName.isNullOrBlank() && ProductKnowledgeBase.isIngredientLike(a.brandName)) {
            issues.add(ValidationIssue(ProductField.BRAND, IssueSeverity.WARNING, "Brand looks like an ingredient name — please verify."))
        }

        // 6. MFG vs EXP chronological validation
        if (!a.mfgLabel.isNullOrBlank() && !a.expiryLabel.isNullOrBlank()) {
            val mfgMs = FormatUtils.parseExpiryToMillis(a.mfgLabel)?.first
            val expMs = FormatUtils.parseExpiryToMillis(a.expiryLabel)?.first
            if (mfgMs != null && expMs != null && expMs < mfgMs) {
                issues.add(ValidationIssue(ProductField.EXP, IssueSeverity.ERROR, "Expiry (${a.expiryLabel}) precedes MFG (${a.mfgLabel}) — dates may be swapped!"))
            }
            if (mfgMs != null && expMs != null && mfgMs == expMs) {
                issues.add(ValidationIssue(ProductField.EXP, IssueSeverity.WARNING, "MFG and EXP are identical (${a.mfgLabel}) — please verify."))
            }
        }

        // 7. MRP sanity
        if (a.mrp != null && a.mrp <= 0.0) {
            issues.add(ValidationIssue(ProductField.MRP, IssueSeverity.ERROR, "MRP must be greater than ₹0."))
        } else if (a.mrp != null && a.mrp > 100000.0) {
            issues.add(ValidationIssue(ProductField.MRP, IssueSeverity.WARNING, "MRP ₹${"%.2f".format(a.mrp)} looks unusually high — please verify."))
        }

        // 8. Strength vs Net Content overlap check
        if (!a.strength.isNullOrBlank() && !a.netContent.isNullOrBlank()) {
            val sNorm = a.strength.lowercase(Locale.US).replace(" ", "")
            val nNorm = a.netContent.lowercase(Locale.US).replace(" ", "")
            if (sNorm == nNorm) {
                issues.add(ValidationIssue(ProductField.STRENGTH, IssueSeverity.WARNING, "Strength and Net Content look identical — confirm potency vs pack size."))
            }
        }

        // 9. Form vs Display Name mismatch note
        if (!a.dosageForm.isNullOrBlank() && !a.manufacturer.isNullOrBlank() && !a.marketer.isNullOrBlank() &&
            !a.manufacturer.equals(a.marketer, ignoreCase = true)
        ) {
            issues.add(ValidationIssue(ProductField.MANUFACTURER, IssueSeverity.WARNING, "Manufacturer differs from Marketer (${a.marketer})."))
        }

        return issues
    }

    // ---- Stage 7: Smart Camera-Based Targeted Single-Field Extraction ----

    /**
     * Extracts ONLY the requested targetField from a camera capture region, preserving
     * every other field on [current] untouched and rebuilding displayName & validation!
     */
    fun extractForTargetField(
        targetField: ProductField,
        tokens: List<OcrToken>,
        rawText: String,
        current: ProductAnalysis
    ): ProductAnalysis {
        val text = rawText.replace("|", " ").replace(Regex("""\s+"""), " ").trim()
        val lines = rawText.lines().map { it.replace("|", " ").trim() }.filter { it.isNotBlank() }
        if (text.isBlank()) return current

        val updated = when (targetField) {
            ProductField.PRODUCT_NAME -> {
                val clean = lines.maxByOrNull { tokLen ->
                    val stripped = tokLen.replace("®", "").replace("™", "").trim()
                    if (ProductKnowledgeBase.legalNoiseRegex.containsMatchIn(stripped) ||
                        ProductKnowledgeBase.isPureMeasurementLine(stripped)
                    ) 0 else stripped.length
                }?.replace("®", "")?.replace("™", "")?.trim().orEmpty()
                if (clean.isNotBlank()) current.copy(productName = clean, nameConfidence = FieldConfidence.HIGH, nameSource = "Camera field capture")
                else current
            }
            ProductField.BRAND -> {
                val clean = lines.firstOrNull { it.length >= 2 }?.replace("®", "")?.replace("™", "")?.trim()
                if (!clean.isNullOrBlank()) current.copy(brandName = clean, brandConfidence = FieldConfidence.HIGH) else current
            }
            ProductField.COMPOSITION -> {
                val clean = text.replace(Regex("""(?i)^(?:ingredients?|composition)\s*[:.\-]?\s*"""), "").take(140)
                if (clean.isNotBlank()) current.copy(genericName = clean, genericConfidence = FieldConfidence.HIGH) else current
            }
            ProductField.STRENGTH -> {
                val hit = ProductKnowledgeBase.strengthRegex.find(text)?.groupValues?.get(1)?.trim() ?: text.take(20)
                current.copy(strength = hit, strengthConfidence = FieldConfidence.HIGH)
            }
            ProductField.DOSAGE_FORM -> {
                val spec = ProductKnowledgeBase.detectForm(text)
                if (spec != null) current.copy(
                    dosageForm = spec.canonicalForm,
                    formConfidence = FieldConfidence.HIGH,
                    category = spec.category,
                    hsnCode = spec.hsnCode,
                    gstPercent = spec.gstPercent,
                    packUnit = spec.packUnit,
                    unitsPerPack = spec.defaultUnitsPerPack
                ) else current.copy(dosageForm = text.take(20), formConfidence = FieldConfidence.MEDIUM)
            }
            ProductField.NET_CONTENT -> {
                val norm = ProductKnowledgeBase.normalizeNetContent(text)
                if (norm != null) current.copy(netContent = norm, netContentConfidence = FieldConfidence.HIGH)
                else {
                    val pk = ProductKnowledgeBase.normalizePackSize(text, current.dosageForm?.let { ProductKnowledgeBase.detectForm(it) })
                    if (pk != null) current.copy(packSize = pk, packSizeConfidence = FieldConfidence.HIGH) else current
                }
            }
            ProductField.PACK_SIZE -> {
                val pk = ProductKnowledgeBase.normalizePackSize(text, current.dosageForm?.let { ProductKnowledgeBase.detectForm(it) }) ?: text.take(12)
                current.copy(packSize = pk, packSizeConfidence = FieldConfidence.HIGH)
            }
            ProductField.MANUFACTURER -> {
                val clean = collectCompanyLines(lines, 0, lines.firstOrNull().orEmpty()) ?: text.take(60)
                current.copy(manufacturer = clean, manufacturerConfidence = FieldConfidence.HIGH)
            }
            ProductField.BATCH -> {
                val sub = ProductLabelOcrParser.parseTokens(tokens, rawText)
                val code = sub.batchNumber ?: Regex("""[A-Z]{1,3}\s+[A-Z0-9]{4,14}|[A-Z0-9][A-Z0-9\-/]{2,16}""")
                    .find(text.uppercase(Locale.US))?.value?.replace(" ", "")
                if (!code.isNullOrBlank()) {
                    current.copy(
                        batchNumber = code.uppercase(Locale.US),
                        batchConfidence = if (sub.batchNumber != null) sub.batchConfidence else FieldConfidence.MEDIUM
                    )
                } else current
            }
            ProductField.MFG -> {
                val sub = ProductLabelOcrParser.parseTokens(tokens, rawText)
                val date = sub.mfgLabel ?: sub.expiryLabel ?: Regex("""\b((?:0?[1-9]|1[0-2])\s*[/\-.]\s*(?:20\d{2}|\d{2}))\b""")
                    .find(text)?.groupValues?.get(1)?.let { FormatUtils.parseExpiryToMillis(it)?.second }
                if (!date.isNullOrBlank()) current.copy(mfgLabel = date, mfgConfidence = FieldConfidence.HIGH) else current
            }
            ProductField.EXP -> {
                val sub = ProductLabelOcrParser.parseTokens(tokens, rawText)
                val date = sub.expiryLabel ?: sub.mfgLabel ?: Regex("""\b((?:0?[1-9]|1[0-2])\s*[/\-.]\s*(?:20\d{2}|\d{2}))\b""")
                    .find(text)?.groupValues?.get(1)?.let { FormatUtils.parseExpiryToMillis(it)?.second }
                if (!date.isNullOrBlank()) current.copy(expiryLabel = date, expiryConfidence = FieldConfidence.HIGH, expiryIsCalculated = false) else current
            }
            ProductField.MRP -> {
                val sub = ProductLabelOcrParser.parseTokens(tokens, rawText)
                val dm = ProductLabelOcrParser.parseDotMatrixPrice(text)
                val price = sub.mrp ?: dm?.first
                    ?: Regex("""(\d{1,5}(?:[.,]\d{1,2})?)""").find(text)?.groupValues?.get(1)?.replace(",", ".")?.toDoubleOrNull()
                val conf = when {
                    sub.mrp != null -> sub.mrpConfidence
                    dm != null && !dm.second -> FieldConfidence.HIGH
                    else -> FieldConfidence.MEDIUM
                }
                if (price != null && price > 0) current.copy(mrp = FormatUtils.round2(price), mrpConfidence = conf) else current
            }
            ProductField.BARCODE -> current
        }.withRebuiltDisplayName()

        return updated.copy(validationIssues = validate(updated))
    }
}

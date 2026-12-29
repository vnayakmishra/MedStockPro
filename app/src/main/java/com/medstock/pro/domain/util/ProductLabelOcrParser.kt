package com.medstock.pro.domain.util

import java.util.Calendar
import java.util.Locale
import kotlin.math.abs

enum class FieldConfidence(val label: String) {
    HIGH("High"),
    MEDIUM("Verify"),
    LOW("Manual")
}

data class ParsedProductLabel(
    val mrp: Double? = null,
    val mrpConfidence: FieldConfidence = FieldConfidence.LOW,
    val mrpSource: String = "",
    val batchNumber: String? = null,
    val batchConfidence: FieldConfidence = FieldConfidence.LOW,
    val batchSource: String = "",
    val mfgLabel: String? = null,
    val mfgConfidence: FieldConfidence = FieldConfidence.LOW,
    val mfgSource: String = "",
    val expiryLabel: String? = null,
    val expiryConfidence: FieldConfidence = FieldConfidence.LOW,
    val expirySource: String = "",
    val expiryIsCalculated: Boolean = false,
    val validityMonths: Int? = null,
    val validityDescription: String? = null,
    val suggestedName: String? = null,
    val nameConfidence: FieldConfidence = FieldConfidence.LOW,
    val nameSource: String = "",
    val brandName: String? = null,
    val genericName: String? = null,
    val genericConfidence: FieldConfidence = FieldConfidence.LOW,
    val manufacturer: String? = null,
    val manufacturerConfidence: FieldConfidence = FieldConfidence.LOW,
    val strength: String? = null,
    val dosageForm: String? = null,
    val netQty: String? = null,
    val suggestedCategory: String? = null,
    val suggestedHsn: String? = null,
    val suggestedGst: Double? = null,
    val suggestedPackUnit: String? = null,
    val suggestedUnitsPerPack: Int? = null,
    val onlineVerifiedSource: String? = null,
    val rawText: String = ""
) {
    fun shouldVerifyOnline(): Boolean {
        val nameWeak = suggestedName.isNullOrBlank() || nameConfidence != FieldConfidence.HIGH
        val saltMissing = genericName.isNullOrBlank()
        val mfrMissing = manufacturer.isNullOrBlank()
        val formMissing = dosageForm.isNullOrBlank() && suggestedCategory.isNullOrBlank()
        return nameWeak || saltMissing || mfrMissing || formMissing
    }

    /**
     * Merges a second scan (e.g. back/side of the same medicine box) into this result.
     * Higher-confidence values always win; existing high-confidence values are preserved.
     */
    fun mergeWith(incoming: ParsedProductLabel): ParsedProductLabel {
        fun rank(c: FieldConfidence) = when (c) {
            FieldConfidence.HIGH -> 3
            FieldConfidence.MEDIUM -> 2
            FieldConfidence.LOW -> 1
        }

        fun <T> pick(a: T?, ac: FieldConfidence, b: T?, bc: FieldConfidence): Pair<T?, FieldConfidence> {
            return when {
                a == null && b == null -> null to FieldConfidence.LOW
                a == null -> b to bc
                b == null -> a to ac
                rank(bc) > rank(ac) -> b to bc
                else -> a to ac
            }
        }

        val (mVal, mConf) = pick(mrp, mrpConfidence, incoming.mrp, incoming.mrpConfidence)
        val (bVal, bConf) = pick(batchNumber, batchConfidence, incoming.batchNumber, incoming.batchConfidence)
        val (mfgVal, mfgConf) = pick(mfgLabel, mfgConfidence, incoming.mfgLabel, incoming.mfgConfidence)
        val (expVal, expConf) = when {
            expiryLabel == null && incoming.expiryLabel == null -> null to FieldConfidence.LOW
            expiryLabel == null -> incoming.expiryLabel to incoming.expiryConfidence
            incoming.expiryLabel == null -> expiryLabel to expiryConfidence
            // Prefer directly printed EXP over calculated EXP when confidence is similar
            !incoming.expiryIsCalculated && expiryIsCalculated && rank(incoming.expiryConfidence) >= rank(expiryConfidence) ->
                incoming.expiryLabel to incoming.expiryConfidence
            rank(incoming.expiryConfidence) > rank(expiryConfidence) -> incoming.expiryLabel to incoming.expiryConfidence
            else -> expiryLabel to expiryConfidence
        }
        val chosenExpIsCalc = if (expVal == incoming.expiryLabel && incoming.expiryLabel != expiryLabel) {
            incoming.expiryIsCalculated
        } else if (expVal == expiryLabel) {
            expiryIsCalculated
        } else {
            incoming.expiryIsCalculated
        }
        val chosenValidityMonths = incoming.validityMonths ?: validityMonths
        val chosenValidityDesc = if (chosenExpIsCalc) (incoming.validityDescription ?: validityDescription) else null

        val (nVal, nConf) = pick(suggestedName, nameConfidence, incoming.suggestedName, incoming.nameConfidence)
        val (gVal, gConf) = pick(genericName, genericConfidence, incoming.genericName, incoming.genericConfidence)
        val (mfrVal, mfrConf) = pick(manufacturer, manufacturerConfidence, incoming.manufacturer, incoming.manufacturerConfidence)

        // If after merging we now have MFG + validity period (e.g. MFG on back, "Best before 24 mo" on front), auto-calculate EXP!
        var finalExp = expVal
        var finalExpConf = expConf
        var finalExpIsCalc = chosenExpIsCalc
        var finalExpSource = if (expVal == incoming.expiryLabel && incoming.expiryLabel != null && rank(incoming.expiryConfidence) >= rank(expiryConfidence)) {
            incoming.expirySource
        } else expirySource
        var finalValidityDesc = chosenValidityDesc

        if (finalExp == null && mfgVal != null && chosenValidityMonths != null && chosenValidityMonths in 1..120) {
            val calc = ProductLabelOcrParser.addMonthsToExpiry(mfgVal, chosenValidityMonths)
            if (calc != null) {
                finalExp = calc
                finalExpConf = if (mfgConf == FieldConfidence.HIGH) FieldConfidence.HIGH else FieldConfidence.MEDIUM
                finalExpIsCalc = true
                finalExpSource = "Calculated from MFG ($mfgVal) + $chosenValidityMonths mo"
                finalValidityDesc = "$chosenValidityMonths months from MFG ($mfgVal → $calc)"
            }
        }

        val combinedRaw = listOf(rawText, incoming.rawText).filter { it.isNotBlank() }.distinct().joinToString("\n---\n")

        return ParsedProductLabel(
            mrp = mVal,
            mrpConfidence = mConf,
            mrpSource = if (mVal == incoming.mrp && rank(incoming.mrpConfidence) > rank(mrpConfidence) || mrp == null) incoming.mrpSource else mrpSource,
            batchNumber = bVal,
            batchConfidence = bConf,
            batchSource = if (bVal == incoming.batchNumber && rank(incoming.batchConfidence) > rank(batchConfidence) || batchNumber == null) incoming.batchSource else batchSource,
            mfgLabel = mfgVal,
            mfgConfidence = mfgConf,
            mfgSource = if (mfgVal == incoming.mfgLabel && rank(incoming.mfgConfidence) > rank(mfgConfidence) || mfgLabel == null) incoming.mfgSource else mfgSource,
            expiryLabel = finalExp,
            expiryConfidence = finalExpConf,
            expirySource = finalExpSource,
            expiryIsCalculated = finalExpIsCalc,
            validityMonths = chosenValidityMonths,
            validityDescription = finalValidityDesc,
            suggestedName = nVal,
            nameConfidence = nConf,
            nameSource = if (nVal == incoming.suggestedName && rank(incoming.nameConfidence) > rank(nameConfidence) || suggestedName == null) incoming.nameSource else nameSource,
            brandName = brandName ?: incoming.brandName,
            genericName = gVal,
            genericConfidence = gConf,
            manufacturer = mfrVal,
            manufacturerConfidence = mfrConf,
            strength = strength ?: incoming.strength,
            dosageForm = dosageForm ?: incoming.dosageForm,
            netQty = netQty ?: incoming.netQty,
            suggestedCategory = suggestedCategory ?: incoming.suggestedCategory,
            suggestedHsn = suggestedHsn ?: incoming.suggestedHsn,
            suggestedGst = suggestedGst ?: incoming.suggestedGst,
            suggestedPackUnit = suggestedPackUnit ?: incoming.suggestedPackUnit,
            suggestedUnitsPerPack = suggestedUnitsPerPack ?: incoming.suggestedUnitsPerPack,
            onlineVerifiedSource = incoming.onlineVerifiedSource ?: onlineVerifiedSource,
            rawText = combinedRaw
        )
    }

    fun summary(): String {
        val parts = buildList {
            if (!suggestedName.isNullOrBlank()) add(suggestedName)
            if (mrp != null) add("MRP ₹${"%.2f".format(mrp)}")
            if (!batchNumber.isNullOrBlank()) add("Batch $batchNumber")
            if (!mfgLabel.isNullOrBlank()) add("MFG $mfgLabel")
            if (!expiryLabel.isNullOrBlank()) {
                val tag = if (expiryIsCalculated) " (calc)" else ""
                add("Exp $expiryLabel$tag")
            }
            if (!suggestedCategory.isNullOrBlank()) add(suggestedCategory)
            if (!onlineVerifiedSource.isNullOrBlank()) add("✓ $onlineVerifiedSource")
        }
        return if (parts.isEmpty()) "No reliable fields found — please enter manually or scan the other side"
        else "Detected: ${parts.joinToString(" • ")}"
    }
}

/**
 * Intelligent layout-aware parser for Indian medicine cartons, strips, tubes, bottles,
 * and cosmetics packaging.
 *
 * Key capabilities:
 * - Spatial bounding-box analysis for dot-matrix / rubber-stamp overprint blocks shifted up or down
 * - Strict MFG / MFD / DOM vs EXP / E / Best Before separation (never confuses MFG with EXP)
 * - Calendar-based EXP calculation ("24 Months from MFG", "2 Years from Manufacturing Date", "Use within 18 months", etc.)
 * - Distinguishes Product Name vs Brand Name vs Salt/Composition vs Strength vs Dosage Form vs Manufacturer
 * - Per-field confidence scoring (HIGH = auto-fill, MEDIUM = highlight to verify, LOW = leave blank, never guess)
 */
object ProductLabelOcrParser {

    // ---- Label detectors ----
    private val batchLabelRegex = Regex("""(?i)\b(?:b\s*\.?\s*no\.?|batch\s*(?:no\.?|num|#)?|lot\s*(?:no\.?|num|#)?|b\s*/\s*no\.?|b\s*\.?\s*#)\b""")
    private val mfgLabelRegex = Regex("""(?i)\b(?:mfg|mfd|dom|pkd|packed|date\s+of\s+manufactur(?:e|ing))(?:\s*\.?\s*(?:dt|date))?\b(?!\s*\.?\s*lic)""")
    private val expLabelRegex = Regex("""(?i)\b(?:exp(?:iry)?(?:\s*\.?\s*(?:dt|date))?|use\s*(?:by|before|within)|best\s*before)\b|(?<![a-zA-Z])e\s*[:.]""")
    private val mrpLabelRegex = Regex("""(?i)\b(?:m\s*\.?\s*r\s*\.?\s*p\.?|max\.?\s*retail\s*price)\b""")
    private val licenseNoiseRegex = Regex("""(?i)(?:lic\.?\s*no|dl\s*no|d\.l\.|mkt\.?\s*lic|ktk/|mh/|up/|gj/|hp/|tn/|dl-|ka-|reg\.?\s*no|fssai|gstin|cin\b)""")

    // ---- Value extractors ----
    private val mrpInlineRegex = Regex(
        """(?i)(?:m\s*\.?\s*r\s*\.?\s*p\.?|max\.?\s*retail\s*price)(?:\s*[:.\-/]|\s+incl[^\d]{0,22}|\s+of\s+all\s+taxes|\s+rs\.?|\s+inr|\s*₹)*\s*(\d{1,5}(?:[.,]\d{1,2})?)"""
    )
    private val currencyRegex = Regex("""(?i)(?:₹|rs\.?|inr)\s*[:.]?\s*(\d{1,5}(?:[.,]\d{1,2})?)""")
    private val decimalPriceTokenRegex = Regex("""^\s*(?:₹|rs\.?|inr)?\s*(\d{1,5}\.\d{2})\s*(?:/-)?\s*$""", RegexOption.IGNORE_CASE)
    private val rupeeSlashPriceRegex = Regex("""^\s*(?:₹|rs\.?|inr)?\s*(\d{2,5})\s*/-\s*$""", RegexOption.IGNORE_CASE)
    // Dot-matrix Indian MRP formats: "60/Test", "60 / Test", "6O/Strip", "120/Pack", "45/Tab", "35/Unit", "99/-"
    private val mrpUnitSlashRegex = Regex(
        """(?i)^\s*(?:₹|rs\.?|inr)?\s*([\dOoIlBSG]{1,5}(?:[.,][\dOoIl]{1,2})?)\s*/\s*(?:-|test|strip|pack|pkt|tab|tabs|tablet|cap|caps|capsule|card|kit|pc|pcs|piece|unit|units|bottle|btl|tube|vial|box|sachet|pouch|no|nos|ea|set|t)?\s*$"""
    )
    private val mrpUnitSlashInlineRegex = Regex(
        """(?i)\b([\dOoIlBSG]{1,5}(?:[.,][\dOoIl]{1,2})?)\s*/\s*(?:test|strip|pack|pkt|tab|tabs|tablet|cap|caps|capsule|card|kit|pc|pcs|piece|unit|units|bottle|btl|tube|vial|box|sachet|pouch|no|nos|ea|set)\b"""
    )
    private val batchInlineRegex = Regex(
        """(?i)(?:b\s*\.?\s*no\.?|batch\s*(?:no\.?|num|#)?|lot\s*(?:no\.?|num|#)?|b\s*/\s*no\.?|b\s*\.?\s*#)\s*[:.\-]?\s*([A-Z]{1,3}\s+[A-Z0-9]{4,14}|[A-Z0-9][A-Z0-9/\-]{2,18})"""
    )
    private val batchTokenRegex = Regex("""^[A-Z0-9][A-Z0-9\-/]{2,18}$""")
    private val dateRegex = Regex(
        """(?i)\b((?:0?[1-9]|1[0-2])\s*[/\-.\s]\s*(?:20\d{2}|\d{2})|(?:0?[1-9]|[12]\d|3[01])\s*[/\-.]\s*(?:0?[1-9]|1[0-2])\s*[/\-.]\s*(?:20\d{2}|\d{2})|(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*[\s\-/.,]*(?:20\d{2}|\d{2}))\b"""
    )
    private val standaloneDateTokenRegex = Regex(
        """^(?:0?[1-9]|1[0-2])\s*[/\-.]\s*(?:20\d{2}|\d{2})$|^(?:JAN|FEB|MAR|APR|MAY|JUN|JUL|AUG|SEP|SEPT|OCT|NOV|DEC)[A-Z]*[\s\-/.,]*(?:20\d{2}|\d{2})$""",
        RegexOption.IGNORE_CASE
    )
    private val expExplicitRegex = Regex(
        """(?i)(?:exp(?:iry)?(?:\s*\.?\s*(?:dt|date))?|use\s*(?:by|before)|best\s*before)\s*[:.\-]?\s*((?:0?[1-9]|1[0-2])\s*[/\-.\s]\s*(?:20\d{2}|\d{2})|(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\s*[/\-.,\s]*\s*(?:20\d{2}|\d{2}))"""
    )
    private val mfgExplicitRegex = Regex(
        """(?i)(?:mfg|mfd|dom|pkd|packed|date\s+of\s+manufactur(?:e|ing))(?:\s*\.?\s*(?:dt|date))?\s*[:.\-]?\s*((?:0?[1-9]|1[0-2])\s*[/\-.\s]\s*(?:20\d{2}|\d{2})|(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\s*[/\-.,\s]*\s*(?:20\d{2}|\d{2}))"""
    )

    // Validity duration expressions:
    // "EXP: 24 Months from MFG", "Best Before: 2 Years from Manufacturing Date",
    // "Use Within: 18 Months from MFD", "Expiry: 36 Months from the Date of Manufacture"
    private val validityRegex = Regex(
        """(?i)(?:exp(?:iry)?|best\s*before|use\s*(?:within|by|before)|valid\s*(?:for|upto|up\s*to))[^\d\n]{0,24}(\d{1,3})\s*(months?|mths?|mos?|mon|years?|yrs?|days?)(?:\s+from\s+(?:the\s+)?(?:mfg|mfd|dom|pkd|date\s+of\s+manufactur(?:e|ing)|manufactur(?:e|ing)\s*date|packing|pack))?"""
    )
    private val pincodeRegex = Regex("""\b\d{3}\s?\d{3}\b""")
    private val strengthRegex = Regex("""(?i)\b(\d+(?:\.\d+)?\s*(?:mg|mcg|gm|g|ml|iu|%)(?:\s*/\s*\d*\s*(?:ml|mg|g))?(?:\s*w/w|\s*w/v)?)\b""")
    private val netQtyRegex = Regex("""(?i)(?:net\s*(?:wt\.?|weight|qty\.?|quantity|vol\.?|content[s]?)\s*[:.\-]?\s*)(\d+(?:\.\d+)?\s*(?:g|gm|gms|kg|ml|l|tabs?|tablets?|caps?|capsules?|pcs|nos|sachets?))""")
    private val standaloneNetQtyRegex = Regex("""(?i)\b(\d+(?:\.\d+)?\s*(?:ml|gm|g|kg|tablets?|capsules?|sachets?))\b""")
    private val mfrLabelRegex = Regex("""(?i)(?:manufactured\s+(?:in\s+india\s+)?by|mfg\.?\s*by|marketed\s+by|mkt\.?\s*by|produced\s+by)\s*[:.\-]?\s*(.*)""")
    private val companySuffixRegex = Regex("""(?i)\b(?:pvt\.?\s*ltd\.?|private\s+limited|limited|ltd\.?|llp|laboratories|labs|pharmaceuticals?|pharma\s*\(india\)|healthcare|lifesciences?)\b""")
    private val trailingCompanyRegex = Regex("""(?i)\b(?:pharma|biotech|meditech|therapeutics|remedies|formulations)\b""")

    private val dosageFormMap = linkedMapOf(
        "oral gel" to Triple("Gel", "Gel", "Tube"),
        "gel" to Triple("Gel", "Gel", "Tube"),
        "ointment" to Triple("Ointment", "Ointment", "Tube"),
        "cream" to Triple("Cream", "Cream", "Tube"),
        "lotion" to Triple("Lotion", "Lotion", "Bottle"),
        "syrup" to Triple("Syrup", "Syrup", "Bottle"),
        "suspension" to Triple("Suspension", "Suspension", "Bottle"),
        "drops" to Triple("Drops", "Drops", "Bottle"),
        "eye drop" to Triple("Drops", "Drops", "Bottle"),
        "ear drop" to Triple("Drops", "Drops", "Bottle"),
        "injection" to Triple("Injection", "Injection", "Vial"),
        "inj." to Triple("Injection", "Injection", "Vial"),
        "inhaler" to Triple("Inhaler", "Inhaler", "Piece"),
        "sachet" to Triple("Sachet", "Sachet", "Sachet"),
        "powder" to Triple("Powder", "Powder", "Box"),
        "capsule" to Triple("Capsule", "Capsule", "Strip"),
        "caps" to Triple("Capsule", "Capsule", "Strip"),
        "tablet" to Triple("Tablet", "Tablet", "Strip"),
        "tabs" to Triple("Tablet", "Tablet", "Strip"),
        "solution" to Triple("Solution", "Syrup", "Bottle"),
        "spray" to Triple("Spray", "OTC", "Bottle")
    )

    private val saltKeywords = setOf(
        "acid", "salicylate", "hydrochloride", "hcl", "sulphate", "sulfate", "sodium",
        "potassium", "maleate", "tartrate", "citrate", "phosphate", "acetate", "benzoate",
        "bromide", "chloride", "calcium", "magnesium", "zinc", "ip", "bp", "usp",
        "tannic", "choline", "paracetamol", "acetaminophen", "aceclofenac", "diclofenac",
        "ibuprofen", "nimesulide", "pantoprazole", "omeprazole", "rabeprazole", "domperidone",
        "amoxycillin", "amoxicillin", "clavulanate", "clavulanic", "azithromycin", "cefixime",
        "ofloxacin", "ciprofloxacin", "metronidazole", "cetirizine", "levocetirizine",
        "montelukast", "fexofenadine", "metformin", "glimepiride", "telmisartan",
        "amlodipine", "atorvastatin", "rosuvastatin", "aspirin", "betamethasone",
        "neomycin", "clotrimazole", "ketoconazole", "miconazole", "povidone", "chlorhexidine",
        "lignocaine", "lidocaine", "benzocaine", "cetrimide", "salicylic", "niacinamide",
        "hyaluronic", "vitamin", "methylcobalamin", "pregabalin", "gabapentin", "ondansetron",
        "losartan", "enalapril", "ramipril", "dexamethasone", "prednisolone", "clindamycin",
        "adapalene", "benzoyl", "permethrin", "ivermectin", "albendazole", "fluconazole",
        "itraconazole", "terbinafine", "ranitidine", "famotidine", "sucralfate", "ambroxol",
        "terbutaline", "salbutamol", "dextromethorphan", "phenylephrine", "chlorpheniramine"
    )

    private val cosmeticsKeywords = mapOf(
        "shampoo" to Triple("Haircare", "3305", "Bottle"),
        "conditioner" to Triple("Haircare", "3305", "Bottle"),
        "hair oil" to Triple("Haircare", "3305", "Bottle"),
        "hair serum" to Triple("Haircare", "3305", "Bottle"),
        "hair colour" to Triple("Haircare", "3305", "Box"),
        "hair color" to Triple("Haircare", "3305", "Box"),
        "perfume" to Triple("Perfume / Deo", "3303", "Bottle"),
        "deodorant" to Triple("Perfume / Deo", "3307", "Bottle"),
        "eau de" to Triple("Perfume / Deo", "3303", "Bottle"),
        "body spray" to Triple("Perfume / Deo", "3307", "Bottle"),
        "soap" to Triple("Personal Care", "3401", "Piece"),
        "body wash" to Triple("Personal Care", "3401", "Bottle"),
        "toothpaste" to Triple("Personal Care", "3306", "Tube"),
        "talc" to Triple("Cosmetics", "3304", "Bottle"),
        "diaper" to Triple("Baby Care", "9619", "Pack"),
        "face wash" to Triple("Skincare", "3304", "Tube"),
        "facewash" to Triple("Skincare", "3304", "Tube"),
        "sunscreen" to Triple("Skincare", "3304", "Tube"),
        "spf" to Triple("Skincare", "3304", "Tube"),
        "moistur" to Triple("Skincare", "3304", "Bottle"),
        "body lotion" to Triple("Skincare", "3304", "Bottle"),
        "serum" to Triple("Skincare", "3304", "Bottle"),
        "toner" to Triple("Skincare", "3304", "Bottle"),
        "cleanser" to Triple("Skincare", "3304", "Bottle"),
        "scrub" to Triple("Skincare", "3304", "Tube"),
        "face cream" to Triple("Skincare", "3304", "Piece"),
        "night cream" to Triple("Skincare", "3304", "Piece"),
        "day cream" to Triple("Skincare", "3304", "Piece"),
        "cold cream" to Triple("Skincare", "3304", "Piece"),
        "lip balm" to Triple("Cosmetics", "3304", "Piece"),
        "lipstick" to Triple("Cosmetics", "3304", "Piece"),
        "kajal" to Triple("Cosmetics", "3304", "Piece"),
        "eyeliner" to Triple("Cosmetics", "3304", "Piece"),
        "foundation" to Triple("Cosmetics", "3304", "Bottle"),
        "compact" to Triple("Cosmetics", "3304", "Piece"),
        "cosmetic" to Triple("Cosmetics", "3304", "Piece"),
        "vaseline" to Triple("Skincare", "3304", "Piece"),
        "nivea" to Triple("Skincare", "3304", "Piece"),
        "lakme" to Triple("Cosmetics", "3304", "Piece"),
        "loreal" to Triple("Haircare", "3305", "Bottle"),
        "l'oreal" to Triple("Haircare", "3305", "Bottle"),
        "garnier" to Triple("Skincare", "3304", "Tube"),
        "cetaphil" to Triple("Skincare", "3304", "Bottle"),
        "mamaearth" to Triple("Skincare", "3304", "Tube"),
        "minimalist" to Triple("Skincare", "3304", "Bottle"),
        "pond's" to Triple("Skincare", "3304", "Piece"),
        "ponds" to Triple("Skincare", "3304", "Piece"),
        "himalaya" to Triple("Skincare", "3304", "Tube")
    )

    private val noiseLinePrefixes = listOf(
        "mrp", "m.r.p", "batch", "b.no", "b no", "lot", "exp", "mfg", "mfd", "dom", "pkd",
        "best before", "use before", "use by", "use within", "incl. of all", "inclusive of",
        "net wt", "net qty", "net vol", "for external", "for local", "store in", "keep out",
        "manufactured", "marketed by", "lic", "rs.", "inr", "₹", "gst", "indications",
        "composition", "dosage", "directions", "caution", "warning", "schedule", "plot no",
        "at:", "registered trade", "trade mark", "stomatitis", "glossitis", "tooth pain",
        "mouth irritation", "pain reliever", "astringent", "dental braces", "not for",
        "prescription", "keep away", "protect from", "shake well", "consult"
    )

    private val noiseBatchWords = setOf(
        "NO", "NUM", "NUMBER", "DATE", "DT", "EXP", "EXPIRY", "MFG", "MFD", "DOM", "PKD",
        "MRP", "RS", "INR", "INCL", "TAXES", "OF", "ALL", "BEFORE", "LIC", "BATCH", "LOT",
        "FREE", "ONLY", "GEL", "CREAM", "TAB", "CAP", "CODE", "USE",
        "HCG", "CARD", "TEST", "KIT", "STRIP", "PACK", "TAX", "PER", "EACH", "MAX", "PRICE"
    )

    /** Text-only entry point (backward compatible with unit tests & non-layout callers). */
    fun parse(rawText: String): ParsedProductLabel = parseInternal(emptyList(), rawText)

    /** Preferred layout-aware entry point using ML Kit bounding-box tokens. */
    fun parseTokens(tokens: List<OcrToken>, rawTextFallback: String = ""): ParsedProductLabel {
        val rowText = if (tokens.isNotEmpty()) ImageOcrHelper.reconstructRowsFromTokens(tokens) else rawTextFallback
        return parseInternal(tokens, rowText.ifBlank { rawTextFallback })
    }

    private fun parseInternal(tokens: List<OcrToken>, rawText: String): ParsedProductLabel {
        if (rawText.isBlank() && tokens.isEmpty()) return ParsedProductLabel(rawText = rawText)

        val lines = rawText.lines()
            .map { it.replace(Regex("""\s+"""), " ").trim() }
            .filter { it.isNotBlank() }
        val joined = lines.joinToString("\n")

        // 1. Run spatial two-column overprint alignment first when bounding boxes are present!
        val spatial = if (tokens.isNotEmpty()) extractSpatialBlockFields(tokens) else SpatialFields()

        // 2. Extract Batch
        val inlineBatch = extractBatchFromLines(lines)
        val (batchVal, batchConf, batchSrc) = when {
            spatial.batch != null -> Triple(spatial.batch, spatial.batchConfidence, spatial.batchSource)
            inlineBatch != null -> Triple(inlineBatch.first, inlineBatch.second, inlineBatch.third)
            else -> Triple(null, FieldConfidence.LOW, "")
        }

        // 3. Extract MFG & EXP + Validity Period (NEVER confuse MFG with EXP, NEVER fabricate!)
        val textMfg = extractExplicitMfg(lines)
        val textExp = extractExplicitExp(lines)
        val validity = extractValidity(joined)

        var mfgVal = spatial.mfg ?: textMfg?.first
        var mfgConf = when {
            spatial.mfg != null -> spatial.dateConfidence
            textMfg != null -> textMfg.second
            else -> FieldConfidence.LOW
        }
        var mfgSrc = when {
            spatial.mfg != null -> if (spatial.dateConfidence == FieldConfidence.MEDIUM) "Dot-matrix date repaired — verify" else "Spatial MFG/EXP block"
            textMfg != null -> textMfg.third
            else -> ""
        }

        var expVal = spatial.exp ?: textExp?.first
        var expConf = when {
            spatial.exp != null -> spatial.dateConfidence
            textExp != null -> textExp.second
            else -> FieldConfidence.LOW
        }
        var expSrc = when {
            spatial.exp != null -> if (spatial.dateConfidence == FieldConfidence.MEDIUM) "Dot-matrix date repaired — verify" else "Spatial MFG/EXP block"
            textExp != null -> textExp.third
            else -> ""
        }
        var expIsCalc = false
        var validityDesc: String? = null

        // Safety check: if both MFG and EXP were read and MFG > EXP, trust only unambiguous relation
        if (mfgVal != null && expVal != null) {
            val mfgMs = FormatUtils.parseExpiryToMillis(mfgVal)?.first
            val expMs = FormatUtils.parseExpiryToMillis(expVal)?.first
            if (mfgMs != null && expMs != null && mfgMs > expMs) {
                // Likely swapped by noisy print — swap only if both came from spatial block, otherwise downgrade to verify
                if (spatial.mfg != null && spatial.exp != null) {
                    val tmp = mfgVal
                    mfgVal = expVal
                    expVal = tmp
                    expConf = FieldConfidence.MEDIUM
                    mfgConf = FieldConfidence.MEDIUM
                    expSrc = "Reordered chronologically — please verify"
                } else {
                    expConf = FieldConfidence.MEDIUM
                    mfgConf = FieldConfidence.MEDIUM
                }
            }
        }

        // Calendar-based auto-calculation when EXP is not directly printed
        if (expVal == null && mfgVal != null && validity != null) {
            val computed = addValidityToExpiry(mfgVal, validity.amount, validity.isDays)
            if (computed != null) {
                expVal = computed
                expConf = if (mfgConf == FieldConfidence.HIGH) FieldConfidence.HIGH else FieldConfidence.MEDIUM
                expSrc = "Calculated from MFG ($mfgVal) + ${validity.displayText}"
                expIsCalc = true
                validityDesc = "${validity.displayText} from MFG ($mfgVal → $computed)"
            }
        } else if (expVal == null && mfgVal == null && validity != null) {
            // Do NOT invent expiry date when MFG is missing!
            validityDesc = "${validity.displayText} from MFG (enter MFG to calculate)"
        }

        // 4. Extract MRP (spatial block beats generic regex; never confuse with pincode or license!)
        val inlineMrp = extractMrpFromLines(lines, joined)
        val (mrpVal, mrpConf, mrpSrc) = when {
            spatial.mrp != null -> Triple(spatial.mrp, spatial.mrpConfidence, spatial.mrpSource)
            inlineMrp != null -> Triple(inlineMrp.first, inlineMrp.second, inlineMrp.third)
            else -> Triple(null, FieldConfidence.LOW, "")
        }

        // 5. Distinguish Composition (Generic/Salt), Manufacturer, Strength, Dosage Form, Net Qty, Brand & Product Name
        val manufacturerResult = extractManufacturer(lines)
        val dosageFormInfo = detectDosageForm(lines, joined)
        val cosmeticHint = detectCosmeticsHint(joined)
        val genericResult = extractGenericComposition(lines, dosageFormInfo?.first)
        val strength = extractStrength(lines, genericResult?.first)
        val netQty = extractNetQty(joined)

        val nameResult = extractProductNameAndBrand(
            tokens = tokens,
            lines = lines,
            genericName = genericResult?.first,
            manufacturer = manufacturerResult?.first,
            dosageForm = dosageFormInfo?.first
        )

        // Category / HSN / GST / PackUnit mapping (supports both medicines & cosmetics)
        val category: String?
        val hsn: String?
        val gst: Double?
        val packUnit: String?
        val unitsPerPack: Int?

        if (cosmeticHint != null) {
            category = cosmeticHint.first
            hsn = cosmeticHint.second
            gst = 18.0
            packUnit = cosmeticHint.third
            unitsPerPack = 1
        } else if (dosageFormInfo != null) {
            category = dosageFormInfo.second
            hsn = "3004"
            gst = 12.0
            packUnit = dosageFormInfo.third
            unitsPerPack = if (packUnit == "Strip") 10 else 1
        } else {
            category = null
            hsn = null
            gst = null
            packUnit = null
            unitsPerPack = null
        }

        return ParsedProductLabel(
            mrp = mrpVal,
            mrpConfidence = mrpConf,
            mrpSource = mrpSrc,
            batchNumber = batchVal,
            batchConfidence = batchConf,
            batchSource = batchSrc,
            mfgLabel = mfgVal,
            mfgConfidence = mfgConf,
            mfgSource = mfgSrc,
            expiryLabel = expVal,
            expiryConfidence = expConf,
            expirySource = expSrc,
            expiryIsCalculated = expIsCalc,
            validityMonths = validity?.let { if (it.isDays) null else it.amount },
            validityDescription = validityDesc,
            suggestedName = nameResult.productName,
            nameConfidence = nameResult.confidence,
            nameSource = nameResult.source,
            brandName = nameResult.brandName,
            genericName = genericResult?.first,
            genericConfidence = genericResult?.second ?: FieldConfidence.LOW,
            manufacturer = manufacturerResult?.first,
            manufacturerConfidence = manufacturerResult?.second ?: FieldConfidence.LOW,
            strength = strength,
            dosageForm = dosageFormInfo?.first,
            netQty = netQty,
            suggestedCategory = category,
            suggestedHsn = hsn,
            suggestedGst = gst,
            suggestedPackUnit = packUnit,
            suggestedUnitsPerPack = unitsPerPack,
            rawText = rawText
        )
    }

    // ---- Spatial Overprint-Shift Block Matcher ----

    private data class SpatialFields(
        val batch: String? = null,
        val batchConfidence: FieldConfidence = FieldConfidence.LOW,
        val batchSource: String = "",
        val mfg: String? = null,
        val exp: String? = null,
        val dateConfidence: FieldConfidence = FieldConfidence.HIGH,
        val mrp: Double? = null,
        val mrpConfidence: FieldConfidence = FieldConfidence.LOW,
        val mrpSource: String = ""
    )

    /** Repairs common dot-matrix OCR digit confusions ONLY when used in numeric/date/price slots. */
    internal fun repairDotMatrixDigits(raw: String): Pair<String, Boolean> {
        var repaired = false
        val out = buildString(raw.length) {
            for (ch in raw) {
                when (ch) {
                    'O', 'o', 'Q', 'D' -> { append('0'); repaired = true }
                    'I', 'l', '|' -> { append('1'); repaired = true }
                    'S', 's' -> { append('5'); repaired = true }
                    'G' -> { append('6'); repaired = true }
                    'B' -> { append('8'); repaired = true }
                    else -> append(ch)
                }
            }
        }
        return out to repaired
    }

    /** Parses dot-matrix per-unit price tokens like "60/Test", "6O/Strip", "120.00", "₹99/-". */
    internal fun parseDotMatrixPrice(raw: String): Pair<Double, Boolean>? {
        val compact = raw.replace(",", ".").replace(" ", "").trim()
        decimalPriceTokenRegex.find(compact)?.groupValues?.get(1)?.toDoubleOrNull()?.let { v ->
            if (v in 1.0..100000.0 && !pincodeRegex.matches(raw.trim())) return FormatUtils.round2(v) to false
        }
        rupeeSlashPriceRegex.find(compact)?.groupValues?.get(1)?.toDoubleOrNull()?.let { v ->
            if (v in 1.0..100000.0 && !pincodeRegex.matches(raw.trim())) return FormatUtils.round2(v) to false
        }
        mrpUnitSlashRegex.find(compact)?.groupValues?.get(1)?.let { numRaw ->
            val (fixed, repaired) = repairDotMatrixDigits(numRaw)
            val v = fixed.toDoubleOrNull()
            if (v != null && v in 1.0..100000.0 && !pincodeRegex.matches(fixed)) {
                return FormatUtils.round2(v) to repaired
            }
        }
        currencyRegex.find(raw)?.groupValues?.get(1)?.replace(",", ".")?.toDoubleOrNull()?.let { v ->
            if (v in 1.0..100000.0 && !pincodeRegex.matches(raw.trim())) return FormatUtils.round2(v) to false
        }
        return null
    }

    /**
     * Handles real Indian pharma cartons where stamped black-ink values (Batch, MFG, EXP, MRP)
     * are shifted up/down by 0.5–1.5 rows relative to their left-column printed labels,
     * AND handles dot-matrix stamps with spaces inside batch codes ("HP C2505088") or "/Test" MRPs.
     */
    private fun extractSpatialBlockFields(tokens: List<OcrToken>): SpatialFields {
        if (tokens.size < 2) return SpatialFields()

        val labelTokens = tokens.filter { t ->
            val l = t.text
            !licenseNoiseRegex.containsMatchIn(l) &&
                (batchLabelRegex.containsMatchIn(l) || mfgLabelRegex.containsMatchIn(l) ||
                    expLabelRegex.containsMatchIn(l) || mrpLabelRegex.containsMatchIn(l))
        }.sortedBy { it.centerY }

        if (labelTokens.isEmpty()) return SpatialFields()

        val heights = tokens.map { it.height }.sorted()
        val medianH = heights[heights.size / 2].toFloat().coerceAtLeast(10f)

        val hasBatchLabel = labelTokens.any { batchLabelRegex.containsMatchIn(it.text) }
        val hasMfgLabel = labelTokens.any { mfgLabelRegex.containsMatchIn(it.text) }
        val hasExpLabel = labelTokens.any { expLabelRegex.containsMatchIn(it.text) }
        val hasMrpLabel = labelTokens.any { mrpLabelRegex.containsMatchIn(it.text) }

        val minLabelY = labelTokens.minOf { it.top } - (medianH * 1.9f)
        val maxLabelY = labelTokens.maxOf { it.bottom } + (medianH * 2.2f)
        val leftAnchorX = labelTokens.minOf { it.left }.toFloat()

        // Find candidate stamped value tokens located inside the vertical band around the labels
        val bandValues = tokens.filter { t ->
            t !in labelTokens &&
                t.centerY in minLabelY..maxLabelY &&
                t.left >= leftAnchorX - (medianH * 0.5f) &&
                !licenseNoiseRegex.containsMatchIn(t.text)
        }.sortedBy { it.centerY }

        // Separate pure right-column value tokens (not narrative sentences)
        val rightColumnCandidates = bandValues.filter { t ->
            val clean = t.text.trim()
            val toRightOfAnyLabel = labelTokens.any { lbl -> t.left >= lbl.left + lbl.width * 0.45f }
            toRightOfAnyLabel && clean.length <= 26
        }

        // 1. Dates inside right column (handles shifted MFG/EXP pairs & dot-matrix O5-2O25 / 04-2O27!)
        val datePairs = mutableListOf<Triple<OcrToken, Pair<Long, String>, Boolean>>()
        for (tok in rightColumnCandidates) {
            val rawTrim = tok.text.trim()
            val cleaned = cleanOcrDateText(rawTrim)
            val m = dateRegex.find(cleaned) ?: continue
            val parsed = FormatUtils.parseExpiryToMillis(m.groupValues[1]) ?: continue
            val year = parsed.second.takeLast(2).toIntOrNull() ?: continue
            if (year in 18..45) {
                val repaired = cleaned != rawTrim.replace(Regex("""\s*([/\-.])\s*"""), "$1")
                datePairs.add(Triple(tok, parsed, repaired))
            }
        }

        var foundMfg: String? = null
        var foundExp: String? = null
        var dateRepaired = false
        if (datePairs.size >= 2 && hasMfgLabel && hasExpLabel) {
            val uniqueByLabel = datePairs.distinctBy { it.second.second }.sortedBy { it.second.first }
            if (uniqueByLabel.size >= 2) {
                foundMfg = uniqueByLabel.first().second.second
                foundExp = uniqueByLabel.last().second.second
                dateRepaired = uniqueByLabel.first().third || uniqueByLabel.last().third
            }
        } else if (datePairs.size == 1) {
            val (tok, parsed, repaired) = datePairs.first()
            dateRepaired = repaired
            val dateLabels = labelTokens.filter { mfgLabelRegex.containsMatchIn(it.text) || expLabelRegex.containsMatchIn(it.text) }
            val nearest = dateLabels.minByOrNull { abs(it.centerY - tok.centerY) }
            if (nearest != null) {
                if (expLabelRegex.containsMatchIn(nearest.text) && !mfgLabelRegex.containsMatchIn(nearest.text)) {
                    foundExp = parsed.second
                } else if (mfgLabelRegex.containsMatchIn(nearest.text)) {
                    foundMfg = parsed.second
                }
            }
        }

        // 2. Price / MRP inside right column (supports 123.00, ₹123/-, AND dot-matrix 60/Test, 6O/Strip!)
        var foundMrp: Double? = null
        var mrpConf = FieldConfidence.LOW
        var mrpSrc = ""
        if (hasMrpLabel) {
            val priceCandidates = rightColumnCandidates.mapNotNull { tok ->
                val p = parseDotMatrixPrice(tok.text) ?: return@mapNotNull null
                val isUnitSlash = mrpUnitSlashRegex.matches(tok.text.replace(",", ".").replace(" ", "").trim()) &&
                    !decimalPriceTokenRegex.matches(tok.text.replace(",", ".").replace(" ", "").trim()) &&
                    !rupeeSlashPriceRegex.matches(tok.text.replace(",", ".").replace(" ", "").trim())
                Triple(tok, p.first, p.second || isUnitSlash)
            }
            if (priceCandidates.isNotEmpty()) {
                val mrpLabel = labelTokens.first { mrpLabelRegex.containsMatchIn(it.text) }
                val bestPrice = priceCandidates.minByOrNull { abs(it.first.centerY - mrpLabel.centerY) }!!
                foundMrp = bestPrice.second
                if (bestPrice.third) {
                    mrpConf = FieldConfidence.MEDIUM
                    mrpSrc = "Dot-matrix MRP — please verify digits"
                } else {
                    mrpConf = FieldConfidence.HIGH
                    mrpSrc = "Spatial label block"
                }
            }
        }

        // 3. Batch code inside right column (stitch dot-matrix space-separated prefixes like "HP" + "C2505088"!)
        var foundBatch: String? = null
        var batchConf = FieldConfidence.LOW
        var batchSrc = ""
        if (hasBatchLabel) {
            val batchLabel = labelTokens.first { batchLabelRegex.containsMatchIn(it.text) }
            val stitchedCandidates = buildStitchedBatchCandidates(rightColumnCandidates, medianH)
            val best = stitchedCandidates
                .filter { (code, _, _) ->
                    batchTokenRegex.matches(code) &&
                        code.length in 3..18 &&
                        code !in noiseBatchWords &&
                        code.any(Char::isDigit) &&
                        !standaloneDateTokenRegex.matches(code) &&
                        !dateRegex.matches(cleanOcrDateText(code)) &&
                        !decimalPriceTokenRegex.matches(code) &&
                        !mrpUnitSlashRegex.matches(code) &&
                        !pincodeRegex.matches(code) &&
                        !code.startsWith("KTK") && !code.startsWith("25A") &&
                        !code.contains("/200") && !code.contains("/201") && !code.contains("/202") &&
                        !code.endsWith("/TEST") && !code.endsWith("/STRIP") && !code.endsWith("/PACK") &&
                        !code.endsWith("/TAB") && !code.endsWith("/CAP") && !code.endsWith("/CARD")
                }
                .minByOrNull { (_, centerY, _) -> abs(centerY - batchLabel.centerY) }
            if (best != null) {
                foundBatch = best.first
                val wasStitched = best.third
                // Dot-matrix codes with stitched gaps or ambiguous length get MEDIUM ("Verify") so user double-checks!
                batchConf = if (wasStitched) FieldConfidence.MEDIUM else FieldConfidence.HIGH
                batchSrc = if (wasStitched) "Dot-matrix stitched batch — verify" else "Spatial label block"
            }
        }

        return SpatialFields(
            batch = foundBatch,
            batchConfidence = batchConf,
            batchSource = batchSrc,
            mfg = foundMfg,
            exp = foundExp,
            dateConfidence = if (dateRepaired) FieldConfidence.MEDIUM else FieldConfidence.HIGH,
            mrp = foundMrp,
            mrpConfidence = mrpConf,
            mrpSource = mrpSrc
        )
    }

    /**
     * Stitches adjacent dot-matrix tokens on the same horizontal line (e.g. "HP" + "C2505088" -> "HPC2505088"),
     * returning triples of (normalizedCode, centerY, wasStitched).
     */
    private fun buildStitchedBatchCandidates(tokens: List<OcrToken>, medianH: Float): List<Triple<String, Float, Boolean>> {
        val out = mutableListOf<Triple<String, Float, Boolean>>()
        val sortedByY = tokens.sortedBy { it.centerY }
        val rowTolerance = medianH * 0.60f

        // Group right-column tokens into horizontal rows
        val rows = mutableListOf<MutableList<OcrToken>>()
        for (tok in sortedByY) {
            val match = rows.lastOrNull { row ->
                val avgY = row.map { it.centerY }.average().toFloat()
                abs(tok.centerY - avgY) <= rowTolerance
            }
            if (match != null) match.add(tok) else rows.add(mutableListOf(tok))
        }

        for (row in rows) {
            val ordered = row.sortedBy { it.left }
            val avgY = ordered.map { it.centerY }.average().toFloat()
            // Add stitched full-row code when adjacent fragments are close & short uppercase prefix + alphanumeric code
            if (ordered.size in 2..3) {
                val maxGap = ordered.zipWithNext().maxOf { (a, b) -> (b.left - a.right).toFloat() }
                val cleanParts = ordered.map { it.text.trim().uppercase(Locale.US).replace(" ", "") }
                if (maxGap <= medianH * 2.2f && cleanParts.none { it in noiseBatchWords }) {
                    val merged = cleanParts.joinToString("")
                    if (merged.length in 5..18 && merged.any(Char::isDigit)) {
                        out.add(Triple(merged, avgY, true))
                    }
                }
            }
            for (tok in ordered) {
                val raw = tok.text.trim().uppercase(Locale.US)
                val hadInternalSpace = raw.contains(' ')
                val compact = raw.replace(" ", "")
                out.add(Triple(compact, tok.centerY, hadInternalSpace))
            }
        }
        return out
    }

    private fun cleanOcrDateText(text: String): String {
        val tightened = text
            .replace(Regex("""\s*([/\-.])\s*"""), "$1")
            .trim()
        // Repair dot-matrix date tokens like "O5-2O25", "04-2O27", "l2-2026" without altering words like "OCT-2026"
        return Regex("""(?i)\b([0-9OoIlBS]{1,2})([/\-.])([0-9OoIlBS]{2,4})\b""").replace(tightened) { m ->
            val p1 = m.groupValues[1]
            val sep = m.groupValues[2]
            val p2 = m.groupValues[3]
            val looksNumeric = (p1 + p2).any(Char::isDigit)
            if (looksNumeric) {
                val f1 = repairDotMatrixDigits(p1).first
                val f2 = repairDotMatrixDigits(p2).first
                "$f1$sep$f2"
            } else m.value
        }
    }

    // ---- Inline / Multi-Line Extractors ----

    private fun extractBatchFromLines(lines: List<String>): Triple<String, FieldConfidence, String>? {
        for (i in lines.indices) {
            val line = lines[i]
            if (licenseNoiseRegex.containsMatchIn(line)) continue
            val m = batchInlineRegex.find(line)
            if (m != null) {
                val rawCand = m.groupValues[1].trim(' ', ':', '.', '-', '/').uppercase(Locale.US)
                val hadSpace = rawCand.contains(' ')
                val candidate = rawCand.replace(" ", "")
                if (isValidBatchCandidate(candidate)) {
                    return Triple(
                        candidate,
                        if (hadSpace) FieldConfidence.MEDIUM else FieldConfidence.HIGH,
                        if (hadSpace) "Dot-matrix stitched batch — verify" else "Printed after Batch label"
                    )
                }
            }
            val lower = line.lowercase(Locale.US)
            if ((lower.endsWith("b.no") || lower.endsWith("b.no.") || lower.endsWith("batch no") ||
                    lower.endsWith("batch no.") || lower.endsWith("batch") || lower.endsWith("lot")) &&
                i + 1 < lines.size
            ) {
                val nextParts = lines[i + 1].split(" ", "|").filter { it.isNotBlank() }
                val stitched = if (nextParts.size >= 2 && nextParts[0].length in 1..3 && nextParts[0].all(Char::isLetter) && nextParts[1].any(Char::isDigit)) {
                    (nextParts[0] + nextParts[1]).trim(' ', ':', '.', '-').uppercase(Locale.US)
                } else null
                val chosen = stitched ?: nextParts.firstOrNull()?.trim(' ', ':', '.', '-')?.uppercase(Locale.US)
                if (chosen != null && isValidBatchCandidate(chosen)) {
                    return Triple(chosen, FieldConfidence.MEDIUM, "Line below Batch label — verify")
                }
            }
        }
        return null
    }

    private fun isValidBatchCandidate(candidate: String): Boolean {
        return candidate.length in 3..18 &&
            candidate !in noiseBatchWords &&
            candidate.any(Char::isDigit) &&
            !pincodeRegex.matches(candidate) &&
            !standaloneDateTokenRegex.matches(candidate) &&
            !dateRegex.matches(cleanOcrDateText(candidate)) &&
            !decimalPriceTokenRegex.matches(candidate) &&
            !mrpUnitSlashRegex.matches(candidate) &&
            !licenseNoiseRegex.containsMatchIn(candidate)
    }

    private fun extractExplicitMfg(lines: List<String>): Triple<String, FieldConfidence, String>? {
        for (i in lines.indices) {
            val line = lines[i]
            if (licenseNoiseRegex.containsMatchIn(line)) continue
            val cleaned = cleanOcrDateText(line)
            mfgExplicitRegex.find(cleaned)?.let { m ->
                FormatUtils.parseExpiryToMillis(m.groupValues[1])?.let {
                    return Triple(it.second, FieldConfidence.HIGH, "Printed after MFG/MFD/DOM")
                }
            }
            if (mfgLabelRegex.containsMatchIn(line) && !expLabelRegex.containsMatchIn(line) && i + 1 < lines.size) {
                val nextClean = cleanOcrDateText(lines[i + 1])
                dateRegex.find(nextClean)?.let { m ->
                    FormatUtils.parseExpiryToMillis(m.groupValues[1])?.let {
                        return Triple(it.second, FieldConfidence.MEDIUM, "Line below MFG label — verify")
                    }
                }
            }
        }
        return null
    }

    private fun extractExplicitExp(lines: List<String>): Triple<String, FieldConfidence, String>? {
        for (i in lines.indices) {
            val line = lines[i]
            val cleaned = cleanOcrDateText(line)
            expExplicitRegex.find(cleaned)?.let { m ->
                FormatUtils.parseExpiryToMillis(m.groupValues[1])?.let {
                    return Triple(it.second, FieldConfidence.HIGH, "Printed after EXP/Use By")
                }
            }
            if (expLabelRegex.containsMatchIn(line) && !mfgLabelRegex.containsMatchIn(line) && i + 1 < lines.size) {
                val nextLine = lines[i + 1]
                // Guard against shifted price line like "123.00" being read as date!
                if (!decimalPriceTokenRegex.matches(nextLine.trim())) {
                    val nextClean = cleanOcrDateText(nextLine)
                    dateRegex.find(nextClean)?.let { m ->
                        FormatUtils.parseExpiryToMillis(m.groupValues[1])?.let {
                            return Triple(it.second, FieldConfidence.MEDIUM, "Line below EXP label — verify")
                        }
                    }
                }
            }
        }
        return null
    }

    private data class ValidityPeriod(val amount: Int, val isDays: Boolean, val displayText: String)

    private fun extractValidity(joined: String): ValidityPeriod? {
        val m = validityRegex.find(joined) ?: return null
        val rawNum = m.groupValues[1].toIntOrNull() ?: return null
        val unit = m.groupValues[2].lowercase(Locale.US)
        return when {
            unit.startsWith("y") && rawNum in 1..15 ->
                ValidityPeriod(rawNum * 12, false, if (rawNum == 1) "1 year" else "$rawNum years")
            unit.startsWith("d") && rawNum in 7..1825 ->
                ValidityPeriod(rawNum, true, "$rawNum days")
            rawNum in 1..120 ->
                ValidityPeriod(rawNum, false, if (rawNum == 1) "1 month" else "$rawNum months")
            else -> null
        }
    }

    /** Adds months to an MM/YY or MM/YYYY MFG date using Calendar arithmetic. */
    fun addMonthsToExpiry(mfgRaw: String, monthsToAdd: Int): String? {
        return addValidityToExpiry(mfgRaw, monthsToAdd, isDays = false)
    }

    /** Parses user-typed validity like "24 months", "2 years", "18 mo", or "24" (defaults to months). */
    fun parseValidityInputMonths(raw: String): Int? {
        val clean = raw.trim().lowercase(Locale.US)
        if (clean.isEmpty()) return null
        val m = Regex("""^(\d{1,3})\s*(months?|mths?|mos?|mon|m|years?|yrs?|yr|y)?$""").find(clean) ?: return null
        val n = m.groupValues[1].toIntOrNull() ?: return null
        val unit = m.groupValues[2]
        val months = if (unit.startsWith("y")) n * 12 else n
        return months.takeIf { it in 1..120 }
    }

    private fun addValidityToExpiry(mfgRaw: String, amount: Int, isDays: Boolean): String? {
        if (amount <= 0) return null
        val mfg = FormatUtils.parseExpiryToMillis(mfgRaw) ?: return null
        val cal = Calendar.getInstance().apply {
            timeInMillis = mfg.first
            set(Calendar.DAY_OF_MONTH, 15) // avoid month-end rollover quirks (e.g. Jan 31 + 1 month)
            if (isDays) add(Calendar.DAY_OF_MONTH, amount)
            else add(Calendar.MONTH, amount)
        }
        return String.format(
            Locale.US,
            "%02d/%02d",
            cal.get(Calendar.MONTH) + 1,
            cal.get(Calendar.YEAR) % 100
        )
    }

    private fun extractMrpFromLines(lines: List<String>, joined: String): Triple<Double, FieldConfidence, String>? {
        for (line in lines) {
            mrpInlineRegex.find(line)?.let { m ->
                val v = m.groupValues[1].replace(",", ".").toDoubleOrNull()
                if (v != null && v in 1.0..100000.0 && !pincodeRegex.matches(m.groupValues[1])) {
                    return Triple(FormatUtils.round2(v), FieldConfidence.HIGH, "Printed after MRP label")
                }
            }
        }
        for (i in lines.indices) {
            val l = lines[i].lowercase(Locale.US)
            if (l.contains("mrp") || l.contains("m.r.p") || l.contains("retail price") || l.contains("incl")) {
                val window = listOfNotNull(lines.getOrNull(i - 1), lines.getOrNull(i), lines.getOrNull(i + 1)).joinToString(" ")
                mrpUnitSlashInlineRegex.find(window)?.let { m ->
                    val (fixed, _) = repairDotMatrixDigits(m.groupValues[1].replace(",", "."))
                    val v = fixed.toDoubleOrNull()
                    if (v != null && v in 1.0..100000.0 && !pincodeRegex.matches(fixed)) {
                        return Triple(FormatUtils.round2(v), FieldConfidence.MEDIUM, "Dot-matrix MRP — verify digits")
                    }
                }
                currencyRegex.find(window)?.let { m ->
                    val v = m.groupValues[1].replace(",", ".").toDoubleOrNull()
                    if (v != null && v in 1.0..100000.0) {
                        return Triple(FormatUtils.round2(v), FieldConfidence.MEDIUM, "Near MRP label — verify")
                    }
                }
                Regex("""\b(\d{1,5}\.\d{2})\b""").find(window)?.let { m ->
                    val v = m.groupValues[1].toDoubleOrNull()
                    if (v != null && v in 1.0..100000.0) {
                        return Triple(FormatUtils.round2(v), FieldConfidence.MEDIUM, "Decimal near MRP — verify")
                    }
                }
                Regex("""\b(\d{2,5})\s*/-""").find(window)?.let { m ->
                    val v = m.groupValues[1].toDoubleOrNull()
                    if (v != null && v in 1.0..100000.0) {
                        return Triple(FormatUtils.round2(v), FieldConfidence.MEDIUM, "Near MRP label — verify")
                    }
                }
            }
        }
        // Check explicit "60/Test", "120/Strip", "45/Pack" style Indian MRPs even if label shifted far away
        mrpUnitSlashInlineRegex.find(joined)?.let { m ->
            val (fixed, _) = repairDotMatrixDigits(m.groupValues[1].replace(",", "."))
            val v = fixed.toDoubleOrNull()
            if (v != null && v in 1.0..100000.0 && !pincodeRegex.matches(fixed)) {
                return Triple(FormatUtils.round2(v), FieldConfidence.MEDIUM, "Per-unit MRP — verify digits")
            }
        }
        // Only fall back to explicit ₹/Rs./INR currency mark (never guess bare numbers!)
        currencyRegex.findAll(joined).forEach { m ->
            val v = m.groupValues[1].replace(",", ".").toDoubleOrNull()
            if (v != null && v in 1.0..100000.0) {
                return Triple(FormatUtils.round2(v), FieldConfidence.MEDIUM, "Currency symbol — verify")
            }
        }
        return null
    }

    // ---- Product Name vs Brand vs Composition vs Manufacturer ----

    private fun extractManufacturer(lines: List<String>): Pair<String, FieldConfidence>? {
        for (i in lines.indices) {
            val line = lines[i].replace("|", " ").trim()
            val m = mfrLabelRegex.find(line)
            if (m != null) {
                val after = m.groupValues[1].trim()
                val nameParts = mutableListOf<String>()
                if (after.length >= 3) nameParts.add(after)
                var j = i + 1
                while (j < lines.size && nameParts.joinToString(" ").length < 48) {
                    val nxt = lines[j].replace("|", " ").trim()
                    if (nxt.isEmpty() || Regex("""^\d{2,}|^(?:plot|at:|road|phase|sector|mumbai|delhi|hyderabad|bengaluru|chennai|kolkata|malur|deonar)""", RegexOption.IGNORE_CASE).containsMatchIn(nxt)) {
                        break
                    }
                    nameParts.add(nxt)
                    if (companySuffixRegex.containsMatchIn(nxt)) break
                    j++
                }
                val combined = nameParts.joinToString(" ").replace(Regex("""\s+"""), " ").trim(' ', ',', ':', '.')
                if (combined.length >= 3) return combined to FieldConfidence.HIGH
            }
        }
        val suffixHit = lines.firstOrNull { line ->
            val clean = line.replace("|", " ").trim()
            companySuffixRegex.containsMatchIn(clean) && !licenseNoiseRegex.containsMatchIn(clean) && clean.length in 5..65
        }
        if (suffixHit != null) {
            return suffixHit.replace("|", " ").trim() to FieldConfidence.MEDIUM
        }
        val footerHit = lines.drop((lines.size / 2).coerceAtLeast(0)).firstOrNull { line ->
            val clean = line.replace("|", " ").trim()
            trailingCompanyRegex.containsMatchIn(clean) &&
                !licenseNoiseRegex.containsMatchIn(clean) &&
                !clean.contains("®") && !clean.contains("™") &&
                clean.split(" ").size in 2..4 &&
                clean.length in 6..40
        }
        return footerHit?.replace("|", " ")?.trim()?.let { it to FieldConfidence.MEDIUM }
    }

    private fun isSaltOrCompositionLine(line: String): Boolean {
        val lower = line.lowercase(Locale.US)
        if (lower.startsWith("composition") || lower.startsWith("contains")) return true
        val words = lower.replace(Regex("""[^a-z0-9 ]"""), " ").split(" ").filter { it.length >= 2 }
        val saltHits = words.count { it in saltKeywords }
        val hasConnector = lower.contains(" and ") || lower.contains(" + ") || lower.contains("&")
        return saltHits >= 2 || (saltHits >= 1 && (hasConnector || words.size >= 4))
    }

    private fun extractGenericComposition(lines: List<String>, dosageForm: String?): Pair<String, FieldConfidence>? {
        // Explicit Composition: line first
        for (i in lines.indices) {
            val l = lines[i].replace("|", " ").trim()
            if (l.lowercase(Locale.US).startsWith("composition")) {
                val after = l.substringAfter(":", "").trim()
                if (after.length >= 4) return after to FieldConfidence.HIGH
                lines.getOrNull(i + 1)?.let { nxt ->
                    if (nxt.length >= 4) return nxt.replace("|", " ").trim() to FieldConfidence.MEDIUM
                }
            }
        }
        // Merge consecutive salt/composition lines (like "Tannic Acid" / "and Choline" / "Salicylate Gel")
        val collected = mutableListOf<String>()
        var started = false
        for (line in lines) {
            val clean = line.replace("|", " ").trim()
            val lower = clean.lowercase(Locale.US)
            val isSaltToken = lower.split(Regex("""[^a-z]+""")).any { it in saltKeywords }
            val isContinuation = started && (lower.startsWith("and ") || lower.startsWith("with ") || isSaltToken ||
                (dosageForm != null && lower == dosageForm.lowercase(Locale.US)))
            if ((isSaltOrCompositionLine(clean) || isContinuation) && !clean.contains("®")) {
                collected.add(clean)
                started = true
            } else if (started) {
                break
            }
        }
        if (collected.isNotEmpty()) {
            var joinedSalt = collected.joinToString(" ").replace(Regex("""\s+"""), " ").trim()
            // Trim trailing dosage form ("Gel", "Tablet", etc.) so genericName stays pure salt/composition!
            if (dosageForm != null) {
                joinedSalt = joinedSalt.replace(Regex("""(?i)\s+\b${Regex.escape(dosageForm)}s?\b$"""), "").trim()
            }
            if (joinedSalt.length >= 4) return joinedSalt to FieldConfidence.HIGH
        }
        return null
    }

    private fun detectDosageForm(lines: List<String>, joined: String): Triple<String, String, String>? {
        val lower = joined.lowercase(Locale.US)
        for ((kw, info) in dosageFormMap) {
            if (Regex("""\b${Regex.escape(kw)}s?\b""").containsMatchIn(lower)) {
                return info
            }
        }
        // Check standalone uppercase word lines
        lines.forEach { l ->
            val clean = l.trim().lowercase(Locale.US)
            dosageFormMap[clean]?.let { return it }
        }
        return null
    }

    private fun detectCosmeticsHint(joined: String): Triple<String, String, String>? {
        val lower = joined.lowercase(Locale.US)
        for ((keyword, info) in cosmeticsKeywords) {
            if (lower.contains(keyword)) return info
        }
        return null
    }

    private fun extractStrength(lines: List<String>, genericName: String?): String? {
        for (line in lines) {
            val l = line.lowercase(Locale.US)
            if (l.contains("net wt") || l.contains("net qty") || l.contains("net vol") || l.contains("mrp")) continue
            strengthRegex.find(line)?.let { m ->
                val v = m.groupValues[1].trim()
                // Ignore pure pack weights like "100ml" or "15g" if no mg/mcg/iu/%
                if (Regex("""(?i)(?:mg|mcg|iu|%)""").containsMatchIn(v)) return v
            }
        }
        if (genericName != null) {
            strengthRegex.find(genericName)?.let { return it.groupValues[1].trim() }
        }
        return null
    }

    private fun extractNetQty(joined: String): String? {
        netQtyRegex.find(joined)?.let { return it.groupValues[1].trim() }
        return standaloneNetQtyRegex.find(joined)?.groupValues?.get(1)?.trim()
    }

    private data class NameResult(
        val productName: String?,
        val brandName: String?,
        val confidence: FieldConfidence,
        val source: String
    )

    private fun extractProductNameAndBrand(
        tokens: List<OcrToken>,
        lines: List<String>,
        genericName: String?,
        manufacturer: String?,
        dosageForm: String?
    ): NameResult {
        val genericLower = genericName?.lowercase(Locale.US).orEmpty()
        val mfrLower = manufacturer?.lowercase(Locale.US).orEmpty()

        val medianH = if (tokens.isNotEmpty()) {
            val hs = tokens.map { it.height }.sorted()
            hs[hs.size / 2].toFloat().coerceAtLeast(10f)
        } else 10f

        data class Scored(val raw: String, val brand: String, val score: Int, val hasTrademark: Boolean)

        val candidates = if (tokens.isNotEmpty()) {
            tokens.map { it.text to (it.height / medianH) }
        } else {
            lines.map { it to 1.0f }
        }

        val scored = mutableListOf<Scored>()
        for ((orig, heightRatio) in candidates) {
            val clean = orig.replace("|", " ").replace(Regex("""\s+"""), " ").trim()
            if (clean.length !in 3..38) continue
            val lower = clean.lowercase(Locale.US)
            if (clean.count(Char::isLetter) < 3) continue
            if (noiseLinePrefixes.any { lower.startsWith(it) || lower.contains("lic.") || lower.contains("indications") }) continue
            if (licenseNoiseRegex.containsMatchIn(clean)) continue
            if (pincodeRegex.containsMatchIn(clean)) continue
            if (companySuffixRegex.containsMatchIn(clean)) continue
            if (!clean.contains("®") && !clean.contains("™") && trailingCompanyRegex.containsMatchIn(clean)) continue
            if (lower.contains("use only") || lower.contains("all taxes") || lower.contains("trade mark")) continue
            if (isSaltOrCompositionLine(clean)) continue
            if (genericLower.isNotBlank() && genericLower.contains(lower.replace("®", "").trim()) && lower.length >= 5) continue
            if (mfrLower.isNotBlank() && (mfrLower.contains(lower) || lower.contains(mfrLower.take(10)))) continue
            // Reject single dosage-form word on its own ("GEL", "TABLET")
            if (dosageForm != null && lower == dosageForm.lowercase(Locale.US)) continue
            if (lower.matches(Regex("""[\d\s./\-:]+"""))) continue
            if (decimalPriceTokenRegex.matches(clean.replace(" ", ""))) continue
            // Reject comma-heavy sentences (indications / addresses)
            if (clean.count { it == ',' } >= 2 || clean.split(" ").size > 5) continue

            var score = 0
            val hasTm = clean.contains("®") || clean.contains("™")
            if (hasTm) score += 50
            if (heightRatio >= 1.35f) score += 28
            else if (heightRatio >= 1.15f) score += 14
            if (clean.split(" ").size in 1..3) score += 12
            if (clean.first().isUpperCase()) score += 6
            if (Regex("""\b\d{2,4}\b""").containsMatchIn(clean)) score += 10 // e.g. Dolo 650, Augmentin 625
            if (dosageForm != null && lower.contains(dosageForm.lowercase(Locale.US))) score += 10
            if (clean.endsWith(".") || clean.endsWith(":")) score -= 20

            val brandOnly = clean.replace("®", "").replace("™", "").trim()
            scored.add(Scored(brandOnly, brandOnly, score, hasTm))
        }

        val best = scored.maxByOrNull { it.score } ?: return NameResult(null, null, FieldConfidence.LOW, "")
        if (best.score < 12) return NameResult(null, null, FieldConfidence.LOW, "")

        val baseName = best.raw.trim()
        val fullName = if (dosageForm != null && !baseName.lowercase(Locale.US).contains(dosageForm.lowercase(Locale.US))) {
            // Append dosage form only for clean concise single/two-word brand marks (e.g. "Orasep" + "Gel" → "Orasep Gel")
            if (baseName.split(" ").size <= 2 && !Regex("""\b\d{2,4}\b""").containsMatchIn(baseName)) {
                "$baseName $dosageForm"
            } else baseName
        } else baseName

        val conf = when {
            best.hasTrademark || best.score >= 45 -> FieldConfidence.HIGH
            best.score >= 22 -> FieldConfidence.MEDIUM
            else -> FieldConfidence.LOW
        }
        val brand = baseName.split(" ").firstOrNull()
        val src = when {
            best.hasTrademark -> "Trademark product mark (®/™)"
            conf == FieldConfidence.HIGH -> "Prominent pack title"
            else -> "Suggested title — verify"
        }
        return if (conf == FieldConfidence.LOW) {
            NameResult(null, brand, FieldConfidence.LOW, "")
        } else {
            NameResult(fullName, brand, conf, src)
        }
    }
}

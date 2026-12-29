package com.medstock.pro.domain.intelligence

import java.util.Locale

enum class ProductField(val label: String) {
    PRODUCT_NAME("Product Name"),
    BRAND("Brand"),
    COMPOSITION("Composition"),
    STRENGTH("Strength"),
    DOSAGE_FORM("Form"),
    NET_CONTENT("Net Content"),
    PACK_SIZE("Pack Size"),
    MANUFACTURER("Manufacturer"),
    BATCH("Batch No."),
    MFG("MFG Date"),
    EXP("EXP Date"),
    MRP("MRP"),
    BARCODE("Barcode")
}

enum class SemanticRole {
    PRODUCT_NAME_CANDIDATE,
    BRAND_MARK,
    COMPOSITION_INGREDIENT,
    STRENGTH,
    DOSAGE_FORM,
    NET_CONTENT,
    PACK_SIZE,
    MANUFACTURER,
    MARKETER,
    BATCH_NUMBER,
    MFG_DATE,
    EXP_DATE,
    MRP,
    VALIDITY_RULE,
    NOISE_LEGAL_INFO
}

data class FormSpec(
    val canonicalForm: String,
    val displayPluralOrForm: String,
    val category: String,
    val hsnCode: String,
    val gstPercent: Double,
    val packUnit: String,
    val defaultUnitsPerPack: Int,
    val isCosmetic: Boolean = false
)

/**
 * 100% offline local pharmaceutical & cosmetic packaging knowledge base.
 * Used by ProductIntelligenceEngine for semantic role classification,
 * brand/form/size recognition, and standardized display-name construction.
 */
object ProductKnowledgeBase {

    /**
     * Ordered longest-phrase-first so "eye drops" matches before "drops",
     * "face wash" matches before "wash", and "oral gel" matches before "gel".
     */
    val dosageFormEntries: List<Pair<Regex, FormSpec>> = listOf(
        Regex("""(?i)\bface\s*wash\b""") to FormSpec("Face Wash", "Face Wash", "Skincare", "3304", 18.0, "Tube", 1, isCosmetic = true),
        Regex("""(?i)\bbody\s*wash\b""") to FormSpec("Body Wash", "Body Wash", "Personal Care", "3401", 18.0, "Bottle", 1, isCosmetic = true),
        Regex("""(?i)\beye\s*drops?\b|\bophthalmic\s+sol(?:n|ution)\b""") to FormSpec("Eye Drops", "Eye Drops", "Drops", "3004", 12.0, "Bottle", 1),
        Regex("""(?i)\bear\s*drops?\b""") to FormSpec("Ear Drops", "Ear Drops", "Drops", "3004", 12.0, "Bottle", 1),
        Regex("""(?i)\bnasal\s*(?:drops?|spray)\b""") to FormSpec("Nasal Drops", "Nasal Drops", "Drops", "3004", 12.0, "Bottle", 1),
        Regex("""(?i)\bhair\s*oil\b""") to FormSpec("Hair Oil", "Hair Oil", "Haircare", "3305", 18.0, "Bottle", 1, isCosmetic = true),
        Regex("""(?i)\bhair\s*serum\b""") to FormSpec("Hair Serum", "Hair Serum", "Haircare", "3305", 18.0, "Bottle", 1, isCosmetic = true),
        Regex("""(?i)\bbody\s*lotion\b""") to FormSpec("Body Lotion", "Body Lotion", "Skincare", "3304", 18.0, "Bottle", 1, isCosmetic = true),
        Regex("""(?i)\bmoisturiz(?:ing|er)\s*cream\b|\bcold\s*cream\b|\bday\s*cream\b|\bnight\s*cream\b|\bface\s*cream\b""") to FormSpec("Cream", "Cream", "Skincare", "3304", 18.0, "Piece", 1, isCosmetic = true),
        Regex("""(?i)\blip\s*balm\b""") to FormSpec("Lip Balm", "Lip Balm", "Cosmetics", "3304", 18.0, "Piece", 1, isCosmetic = true),
        Regex("""(?i)\btoothpaste\b""") to FormSpec("Toothpaste", "Toothpaste", "Personal Care", "3306", 18.0, "Tube", 1, isCosmetic = true),
        Regex("""(?i)\bshampoo\b""") to FormSpec("Shampoo", "Shampoo", "Haircare", "3305", 18.0, "Bottle", 1, isCosmetic = true),
        Regex("""(?i)\bconditioner\b""") to FormSpec("Conditioner", "Conditioner", "Haircare", "3305", 18.0, "Bottle", 1, isCosmetic = true),
        Regex("""(?i)\bsunscreen\b|\bsun\s*block\b""") to FormSpec("Sunscreen", "Sunscreen", "Skincare", "3304", 18.0, "Tube", 1, isCosmetic = true),
        Regex("""(?i)\bcleanser\b""") to FormSpec("Cleanser", "Cleanser", "Skincare", "3304", 18.0, "Bottle", 1, isCosmetic = true),
        Regex("""(?i)\btoner\b""") to FormSpec("Toner", "Toner", "Skincare", "3304", 18.0, "Bottle", 1, isCosmetic = true),
        Regex("""(?i)\bserum\b""") to FormSpec("Serum", "Serum", "Skincare", "3304", 18.0, "Bottle", 1, isCosmetic = true),
        Regex("""(?i)\bface\s*scrub\b|\bscrub\b""") to FormSpec("Scrub", "Scrub", "Skincare", "3304", 18.0, "Tube", 1, isCosmetic = true),
        Regex("""(?i)\bdeodorant\b|\bbody\s*spray\b""") to FormSpec("Deodorant", "Deodorant", "Perfume / Deo", "3307", 18.0, "Bottle", 1, isCosmetic = true),
        Regex("""(?i)\bperfume\b|\beau\s*de\b""") to FormSpec("Perfume", "Perfume", "Perfume / Deo", "3303", 18.0, "Bottle", 1, isCosmetic = true),
        Regex("""(?i)\bsoap\b""") to FormSpec("Soap", "Soap", "Personal Care", "3401", 18.0, "Piece", 1, isCosmetic = true),
        Regex("""(?i)\blotion\b""") to FormSpec("Lotion", "Lotion", "Lotion", "3304", 18.0, "Bottle", 1, isCosmetic = true),
        Regex("""(?i)\bcough\s*syrup\b""") to FormSpec("Syrup", "Syrup", "Syrup", "3004", 12.0, "Bottle", 1),
        Regex("""(?i)\b(?:oral\s+)?gel\b""") to FormSpec("Gel", "Gel", "Gel", "3004", 12.0, "Tube", 1),
        Regex("""(?i)\b(?:oint\.?|ointment)\b""") to FormSpec("Ointment", "Ointment", "Ointment", "3004", 12.0, "Tube", 1),
        Regex("""(?i)\b(?:crm\.?|cream)\b""") to FormSpec("Cream", "Cream", "Cream", "3004", 12.0, "Tube", 1),
        Regex("""(?i)\b(?:syp\.?|syrup)\b""") to FormSpec("Syrup", "Syrup", "Syrup", "3004", 12.0, "Bottle", 1),
        Regex("""(?i)\b(?:susp\.?|suspension)\b""") to FormSpec("Suspension", "Suspension", "Suspension", "3004", 12.0, "Bottle", 1),
        Regex("""(?i)\bdrops?\b""") to FormSpec("Drops", "Drops", "Drops", "3004", 12.0, "Bottle", 1),
        Regex("""(?i)\b(?:inj\.?|injection)\b""") to FormSpec("Injection", "Injection", "Injection", "3004", 12.0, "Vial", 1),
        Regex("""(?i)\binhaler\b""") to FormSpec("Inhaler", "Inhaler", "Inhaler", "3004", 12.0, "Piece", 1),
        Regex("""(?i)\bspray\b""") to FormSpec("Spray", "Spray", "OTC", "3004", 12.0, "Bottle", 1),
        Regex("""(?i)\bsachet\b""") to FormSpec("Sachet", "Sachet", "Sachet", "3004", 12.0, "Sachet", 1),
        Regex("""(?i)\bpowder\b""") to FormSpec("Powder", "Powder", "Powder", "3004", 12.0, "Box", 1),
        Regex("""(?i)\b(?:caps?\.?|capsules?)\b""") to FormSpec("Capsule", "Capsules", "Capsule", "3004", 12.0, "Strip", 10),
        Regex("""(?i)\b(?:tabs?\.?|tablets?)\b""") to FormSpec("Tablet", "Tablets", "Tablet", "3004", 12.0, "Strip", 10),
        Regex("""(?i)\bsolution\b|\bsoln\b""") to FormSpec("Solution", "Solution", "Syrup", "3004", 12.0, "Bottle", 1)
    )

    val knownBrands: Set<String> = setOf(
        // Indian & global cosmetic / personal care brands
        "himalaya", "nivea", "dove", "garnier", "l'oreal", "loreal", "lakme", "cetaphil",
        "vaseline", "pond's", "ponds", "colgate", "sensodyne", "pepsodent", "dabur", "patanjali",
        "mamaearth", "minimalist", "plum", "biotique", "neutrogena", "sebamed", "bioderma",
        "dettol", "savlon", "johnson's", "johnsons", "huggies", "pampers", "pears", "lux",
        "lifebuoy", "head & shoulders", "pantene", "tresemme", "clinic plus", "sunsilk",
        "parachute", "indulekha", "derma co", "la shield", "fixderma", "forest essentials",
        "wow", "mcaffeine", "nykaa", "maybelline", "olay", "boroplus", "boroline", "vicco",
        "medimix", "mysore sandal", "santoor", "wild stone", "fogg", "nivea men", "set wet",
        // Common Indian pharma brands / product families
        "dolo", "crocin", "calpol", "augmentin", "pan-d", "pantocid", "pantop", "orasep",
        "benadryl", "allegra", "montair", "azithral", "taxim-o", "combiflam", "brufen",
        "ecosprin", "telma", "glycomet", "shelcal", "becosules", "neurobion", "revital",
        "limcee", "electral", "ors", "digene", "gelusil", "eno", "vicks", "otrivin",
        "volini", "moov", "betadine", "candid", "betnovate", "soframycin", "burnol",
        "refresh tears", "systane", "moxicip", "ciplox", "zifi", "moxikind", "azee",
        "avil", "phenergan", "ondem", "emeset", "meftal", "zerodol", "hifenac", "rantac",
        "omez", "rabicip", "nexpro", "fenolip", "urihold", "pioz", "supradyn", "zincovit"
    )

    val knownManufacturers: Set<String> = setOf(
        "cipla", "sun pharma", "glaxosmithkline", "gsk", "abbott", "mankind", "alkem",
        "dr. reddy's", "dr reddy", "lupin", "torrent", "zydus", "macleods", "aristo",
        "usv", "intas", "glenmark", "elan pharma", "micro labs", "ipca", "hetero",
        "emcure", "wockhardt", "alembic", "biocon", "ajanta", "jbcpl", "pfizer",
        "sanofi", "novartis", "bayer", "hindustan unilever", "hul", "procter & gamble",
        "p&g", "beiersdorf", "l'oreal", "loreal", "colgate-palmolive", "itc", "godrej",
        "marico", "emami", "reckitt", "galderma", "allergan", "himalaya wellness"
    )

    /** Active pharma salts AND common cosmetic INCI ingredients — never allowed as Product Name! */
    val ingredientKeywords: Set<String> = setOf(
        // Pharma salts / excipients
        "acid", "salicylate", "hydrochloride", "hcl", "sulphate", "sulfate", "sodium",
        "potassium", "maleate", "tartrate", "citrate", "phosphate", "acetate", "benzoate",
        "bromide", "chloride", "calcium", "magnesium", "zinc", "tannic", "choline",
        "paracetamol", "acetaminophen", "aceclofenac", "diclofenac", "ibuprofen",
        "nimesulide", "pantoprazole", "omeprazole", "rabeprazole", "esomeprazole",
        "domperidone", "amoxycillin", "amoxicillin", "clavulanate", "clavulanic",
        "azithromycin", "cefixime", "cefpodoxime", "ofloxacin", "ciprofloxacin",
        "metronidazole", "cetirizine", "levocetirizine", "montelukast", "fexofenadine",
        "metformin", "glimepiride", "telmisartan", "amlodipine", "atorvastatin",
        "rosuvastatin", "aspirin", "betamethasone", "neomycin", "clotrimazole",
        "ketoconazole", "miconazole", "povidone", "iodine", "chlorhexidine",
        "lignocaine", "lidocaine", "benzocaine", "cetrimide", "diphenhydramine",
        "ammonium", "menthol", "camphor", "carboxymethylcellulose", "oxymetazoline",
        "phenylephrine", "chlorpheniramine", "dextromethorphan", "ambroxol",
        "guaifenesin", "terbutaline", "salbutamol", "methylcobalamin", "pregabalin",
        "gabapentin", "ondansetron", "losartan", "enalapril", "ramipril",
        "dexamethasone", "prednisolone", "clindamycin", "adapalene", "benzoyl",
        "peroxide", "permethrin", "ivermectin", "albendazole", "fluconazole",
        "itraconazole", "terbinafine", "ranitidine", "famotidine", "sucralfate",
        "fenofibrate", "pioglitazone", "silodosin", "mirabegron", "vitamin", "excipients",
        "ip", "bp", "usp",
        // Cosmetic INCI terms
        "aqua", "water", "glycerin", "glycerol", "glycerine", "paraffin", "petrolatum",
        "dimethicone", "lanolin", "alcohol", "cetyl", "stearyl", "cetearyl", "tocopherol",
        "phenoxyethanol", "carbomer", "parfum", "fragrance", "linalool", "limonene",
        "laureth", "lauryl", "cocamidopropyl", "betaine", "decyl", "glucoside",
        "allantoin", "panthenol", "niacinamide", "hyaluronic", "salicylic", "glycolic",
        "citric", "lactic", "xanthan", "titanium", "dioxide", "mica", "paraben",
        "methylparaben", "propylparaben", "edta", "peg", "polysorbate", "bht", "urea",
        "squalane", "ceramide", "retinol", "peptides", "azadirachta", "curcuma",
        "aloe", "barbadensis", "extract", "benzoate", "sorbate", "disodium", "triethanolamine",
        "fluoride", "monofluorophosphate", "sorbitol", "silica", "saccharin", "sucrose",
        "myristic", "stearic", "palmitic", "lauric", "behentrimonium", "amodimethicone",
        "propylene", "butylene", "cyclopentasiloxane", "isopropyl", "myristate",
        "simmondsia", "jojoba", "shea", "butter", "mineral", "preservative", "colour", "color",
        "ci 77891", "q.s", "qs", "equivalent"
    )

    val compositionIntroRegex = Regex(
        """(?i)^(?:ingredients?|composition|active\s+ingredients?|contains|each\s+(?:film\s+coated\s+|uncoated\s+)?(?:tablet|cap(?:sule)?|ml|5\s*ml|10\s*ml|g|gm|sachet|drop|spray)\s+contains|key\s+ingredients?|formula)\b"""
    )

    val netContentLabelRegex = Regex(
        """(?i)\b(?:net\s*(?:wt\.?|weight|qty\.?|quantity|vol\.?|volume|content[s]?|mass)|contents?\s*:)\b"""
    )

    val legalNoiseRegex = Regex(
        """(?i)(?:\blic\.?\s*no\b|\bdl\s*no\b|\bd\.l\.|\bfssai\b|\bgstin\b|\bcin\b|\breg\.?\s*no\b|\bcustomer\s*care\b|\bconsumer\s*care\b|\btoll\s*free\b|\bhelpline\b|\bfeedback\b|\bwrite\s+to\b|\bemail\b|\be-?mail\b|@|\bwww\.|\.com\b|\.in\b|\bplot\s*no\b|\bindustrial\s*(?:area|estate)\b|\bsector\s*[-#]?\d|\bphase\s*[-#]?\d|\bregistered\s+trade\s*mark\b|\btrade\s*mark\b|\bschedule\s+[hxg]\b|\bwarning\b|\bcaution\b|\bdosage\b|\bindications?\b|\bdirections?\b|\bhow\s+to\s+use\b|\bstore\s+in\b|\bkeep\s+out\s+of\b|\bkeep\s+away\b|\bfor\s+external\s+use\b|\bfor\s+local\s+application\b|\bnot\s+for\s+(?:injection|medicinal)\b|\bprotect\s+from\b|\bshake\s+well\b|\ball\s+rights\s+reserved\b|\bmade\s+in\s+india\b|\bcountry\s+of\s+origin\b|\bproduct\s+of\b|\bincl\.?\s+of\s+all\s+taxes\b|\binclusive\s+of\s+all\b|\bp\.?o\.?\s*box\b|\bbatch\s*no\b|\bbarcode\b|\bean\b|\bsku\b|\bktk/|\bmh/|\bup/|\bgj/|\bhp/|\btn/|\bka-)"""
    )

    val marketerLabelRegex = Regex(
        """(?i)\b(?:marketed\s+(?:in\s+india\s+)?by|mkt\.?\s*by|mktd\.?\s*by|distributed\s+by|imported\s+by)\s*[:.\-]?\s*(.*)"""
    )

    val manufacturerLabelRegex = Regex(
        """(?i)\b(?:manufactured\s+(?:in\s+india\s+)?by|mfd\.?\s*by|mfg\.?\s*by|produced\s+by)\s*[:.\-]?\s*(.*)"""
    )

    val pincodeRegex = Regex("""\b[1-8]\d{2}\s?\d{3}\b""")
    val phoneRegex = Regex("""(?:\+?91[\s\-]?)?[6-9]\d{4}[\s\-]?\d{5}|1800[\s\-]?\d{3}[\s\-]?\d{3,4}""")

    // Strength patterns (potency of active ingredient)
    val strengthRegex = Regex(
        """(?i)\b(\d+(?:\.\d+)?\s*(?:mg|mcg|iu)(?:\s*/\s*\d*\s*(?:ml|mg|g))?\b|\d+(?:\.\d+)?\s*%(?:\s*(?:w/w|w/v)\b)?)"""
    )

    // Net content patterns (physical container volume/weight)
    val labeledNetContentRegex = Regex(
        """(?i)(?:net\s*(?:wt\.?|weight|qty\.?|quantity|vol\.?|volume|content[s]?)\s*[:.\-]?\s*)(\d+(?:\.\d+)?\s*(?:ml|l|ltr|g|gm|gms|kg))\b"""
    )
    val standaloneNetContentRegex = Regex(
        """(?i)\b(\d+(?:\.\d+)?\s*(?:ml|l|ltr|gm|gms|g|kg))\b"""
    )

    // Pack count patterns (tablets/capsules/pieces count)
    val packCountRegex = Regex(
        """(?i)\b(\d{1,3})\s*(?:'s|s\b\s*(?:tabs?|tablets?|caps?|capsules?)|tabs?\.?|tablets?|caps?\.?|capsules?|pcs|pieces|units|sachets?|nos)\b|\b\d{1,2}\s*[x×*]\s*(\d{1,3})\b"""
    )

    fun detectForm(text: String): FormSpec? {
        for ((rx, spec) in dosageFormEntries) {
            if (rx.containsMatchIn(text)) return spec
        }
        return null
    }

    fun normalizeNetContent(raw: String): String? {
        val m = standaloneNetContentRegex.find(raw.replace(Regex("""\s+"""), " ").trim()) ?: return null
        val numMatch = Regex("""(\d+(?:\.\d+)?)\s*(ml|ltr|l|gms|gm|g|kg)""", RegexOption.IGNORE_CASE).find(m.groupValues[1])
            ?: return null
        val num = numMatch.groupValues[1]
        val unitRaw = numMatch.groupValues[2].lowercase(Locale.US)
        val unit = when (unitRaw) {
            "ml" -> "ml"
            "l", "ltr" -> "L"
            "g", "gm", "gms" -> "g"
            "kg" -> "kg"
            else -> unitRaw
        }
        return "$num $unit"
    }

    fun normalizePackSize(raw: String, formSpec: FormSpec?): String? {
        val m = packCountRegex.find(raw) ?: return null
        val countStr = m.groupValues[1].ifBlank { m.groupValues[2] }
        val count = countStr.toIntOrNull()?.takeIf { it in 1..500 } ?: return null
        return when (formSpec?.canonicalForm) {
            "Tablet", "Capsule", "Sachet", null -> "${count}'s"
            else -> "$count ${formSpec.packUnit}${if (count == 1) "" else "s"}"
        }
    }

    /**
     * Checks whether a line looks primarily like an ingredient/INCI list or salt formula.
     */
    fun isIngredientLike(line: String): Boolean {
        val clean = line.trim()
        if (clean.isEmpty()) return false
        if (compositionIntroRegex.containsMatchIn(clean)) return true
        val lower = clean.lowercase(Locale.US)
        val tokens = lower.replace(Regex("""[^a-z0-9 ]"""), " ")
            .split(" ")
            .filter { it.length >= 2 }
        if (tokens.isEmpty()) return false
        val hits = tokens.count { it in ingredientKeywords }
        val hasPercentOrMg = Regex("""\b\d+(?:\.\d+)?\s*(?:%|mg|mcg|w/w|w/v)\b""").containsMatchIn(lower)
        val hasSeparator = lower.contains(",") || lower.contains("+") || lower.contains(" and ") || lower.contains("&")
        return hits >= 2 ||
            (hits >= 1 && (hasSeparator || hasPercentOrMg || tokens.size >= 4)) ||
            (clean.count { it == ',' } >= 3)
    }

    /**
     * Checks whether a string is purely a net content / strength / pack-size label
     * (must NEVER become Product Name on its own).
     */
    fun isPureMeasurementLine(line: String): Boolean {
        val stripped = line.lowercase(Locale.US)
            .replace(Regex("""\b(?:net\s*(?:wt\.?|weight|qty\.?|quantity|vol\.?|volume|content[s]?)|approx\.?|when\s+packed|pack\s+of|strip\s+of|bottle\s+of|each|contains|e)\b"""), " ")
            .replace(Regex("""\b\d+(?:\.\d+)?\s*(?:ml|l|ltr|mg|mcg|g|gm|gms|kg|iu|%|w/w|w/v|tabs?\.?|tablets?|caps?\.?|capsules?|pcs|nos|sachets?|'s)\b"""), " ")
            .replace(Regex("""[^a-z]+"""), "")
        return stripped.length <= 2
    }

    /**
     * Builds the standardized, consistent product display name:
     *   "<Product Name> [Form] [Net Content | Pack Size]"
     * Examples:
     * - "Himalaya Purifying Neem" + Face Wash + "100 ml" → "Himalaya Purifying Neem Face Wash 100 ml"
     * - "Nivea Soft Moisturizing Cream" + Cream + "50 g" → "Nivea Soft Moisturizing Cream 50 g"
     * - "Benadryl Cough Syrup" + Syrup + "100 ml" → "Benadryl Cough Syrup 100 ml"
     * - "Pantocid 40" + Tablet + "10's" → "Pantocid 40 Tablets 10's"
     * - "Orasep" + Gel + "15 g" → "Orasep Gel 15 g"
     *
     * Never duplicates words already present, never appends ingredients or manufacturers.
     */
    fun buildDisplayName(
        baseProductName: String,
        dosageForm: String?,
        netContent: String?,
        packSize: String?,
        formSpec: FormSpec? = dosageForm?.let { detectForm(it) }
    ): String {
        val base = baseProductName
            .replace("®", "")
            .replace("™", "")
            .replace(Regex("""\s+"""), " ")
            .trim(' ', '-', ',', ':', '.')
        if (base.isBlank()) return ""

        val parts = mutableListOf(base)
        val baseLower = base.lowercase(Locale.US)

        val resolvedFormSpec = formSpec ?: dosageForm?.let { detectForm(it) }
        val formDisplay = when {
            resolvedFormSpec != null -> {
                if (resolvedFormSpec.canonicalForm in listOf("Tablet", "Capsule") && !packSize.isNullOrBlank()) {
                    resolvedFormSpec.displayPluralOrForm // "Tablets", "Capsules"
                } else {
                    resolvedFormSpec.canonicalForm
                }
            }
            !dosageForm.isNullOrBlank() -> dosageForm.trim()
            else -> null
        }

        if (!formDisplay.isNullOrBlank()) {
            val checkToken = resolvedFormSpec?.canonicalForm?.lowercase(Locale.US) ?: formDisplay.lowercase(Locale.US)
            val alreadyHasForm = baseLower.contains(checkToken) ||
                (checkToken == "tablet" && Regex("""\btabs?\b""").containsMatchIn(baseLower)) ||
                (checkToken == "capsule" && Regex("""\bcaps?\b""").containsMatchIn(baseLower)) ||
                (checkToken == "ointment" && Regex("""\boint\b""").containsMatchIn(baseLower)) ||
                (checkToken == "syrup" && Regex("""\bsyp\b""").containsMatchIn(baseLower)) ||
                (checkToken == "injection" && Regex("""\binj\b""").containsMatchIn(baseLower)) ||
                (checkToken == "drops" && baseLower.contains("drop"))
            if (!alreadyHasForm) {
                parts.add(formDisplay)
            }
        }

        // Prefer liquid/weight Net Content for tubes/bottles/creams/syrups; Pack Size (10's) for tablets/capsules/sachets
        val isCountForm = resolvedFormSpec?.canonicalForm in listOf("Tablet", "Capsule", "Sachet")
        val sizeSuffix = if (isCountForm) {
            packSize?.takeIf { it.isNotBlank() } ?: netContent?.takeIf { it.isNotBlank() }
        } else {
            netContent?.takeIf { it.isNotBlank() } ?: packSize?.takeIf { it.isNotBlank() }
        }

        if (!sizeSuffix.isNullOrBlank()) {
            val normalizedCompare = parts.joinToString(" ").lowercase(Locale.US).replace(" ", "")
            val suffixCompare = sizeSuffix.lowercase(Locale.US).replace(" ", "")
            if (!normalizedCompare.contains(suffixCompare)) {
                parts.add(sizeSuffix)
            }
        }

        return parts.joinToString(" ").replace(Regex("""\s+"""), " ").trim()
    }
}

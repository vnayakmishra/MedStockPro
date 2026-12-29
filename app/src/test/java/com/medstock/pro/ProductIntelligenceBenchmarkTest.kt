package com.medstock.pro

import com.medstock.pro.data.intelligence.LearnedCorrection
import com.medstock.pro.domain.intelligence.IssueSeverity
import com.medstock.pro.domain.intelligence.ProductAnalysis
import com.medstock.pro.domain.intelligence.ProductField
import com.medstock.pro.domain.intelligence.ProductIntelligenceEngine
import com.medstock.pro.domain.intelligence.ProductKnowledgeBase
import com.medstock.pro.domain.util.FieldConfidence
import com.medstock.pro.domain.util.OcrToken
import org.junit.Assert.*
import org.junit.Test

/**
 * Comprehensive real-world packaging benchmark measuring field-level accuracy across
 * Indian medicines & cosmetics: strips, cartons, syrup bottles, face wash tubes,
 * cream boxes, shampoo bottles, eye drops, toothpaste, INCI ingredient lists,
 * shifted dot-matrix stamps, multi-date traps, and faded/noisy packs.
 */
class ProductIntelligenceBenchmarkTest {

    private data class ExpectedPack(
        val id: String,
        val tokens: List<OcrToken>,
        val expectedDisplayContains: String? = null,
        val expectedBrand: String? = null,
        val expectedForm: String? = null,
        val expectedNetOrPack: String? = null,
        val expectedStrength: String? = null,
        val expectedCompositionContains: String? = null,
        val expectedBatch: String? = null,
        val expectedMfg: String? = null,
        val expectedExp: String? = null,
        val expectedMrp: Double? = null,
        val mustNotBeProductName: List<String> = emptyList()
    )

    private fun tok(text: String, top: Int, h: Int = 24, left: Int = 40, right: Int = 340, block: Int = 0) =
        OcrToken(text = text, left = left, top = top, right = right, bottom = top + h, blockIndex = block)

    @Test
    fun testFieldLevelAccuracyAcrossRealWorldPackagingDataset() {
        val dataset = listOf(
            // 1. Orasep Gel (Real Photo 1 Front + Photo 2 Shifted Back combined via merge)
            ExpectedPack(
                id = "orasep_gel_front",
                tokens = listOf(
                    tok("Tannic Acid", 40, h = 55),
                    tok("and Choline", 100, h = 55),
                    tok("Salicylate Gel", 160, h = 55),
                    tok("Orasep®", 260, h = 70),
                    tok("GEL", 345, h = 30, left = 240),
                    tok("PAIN RELIEVER + ASTRINGENT", 620, h = 22),
                    tok("For local application in the Mouth only", 646, h = 19),
                    tok("ELAN", 710, h = 28, left = 190),
                    tok("PHARMA", 742, h = 26, left = 190)
                ),
                expectedDisplayContains = "Orasep Gel",
                expectedBrand = "Orasep",
                expectedForm = "Gel",
                expectedCompositionContains = "Tannic Acid",
                mustNotBeProductName = listOf("Tannic Acid", "Salicylate Gel", "ELAN PHARMA")
            ),
            // 2. Orasep Gel Back (shifted dot-matrix overprint!)
            ExpectedPack(
                id = "orasep_gel_back_shifted",
                tokens = listOf(
                    tok("Orasep®", 20, h = 55),
                    tok("Indications:", 120, h = 20),
                    tok("Stomatitis, Glossitis, Tooth Pain,", 145, h = 20),
                    tok("FOR EXTERNAL USE ONLY", 210, h = 22),
                    tok("Mfg. Lic. No. KTK/25A/583/2005", 260, h = 22),
                    tok("Batch No.", 330, h = 24, left = 40, right = 140),
                    tok("OG2605", 325, h = 30, left = 160, right = 290),
                    tok("Mfg. Date", 380, h = 24, left = 40, right = 140),
                    tok("07/26", 368, h = 30, left = 185, right = 295),
                    tok("06/28", 406, h = 30, left = 185, right = 295),
                    tok("Expiry Date", 435, h = 24, left = 40, right = 155),
                    tok("123.00", 442, h = 30, left = 178, right = 305),
                    tok("M.R.P. ₹", 490, h = 24, left = 40, right = 135),
                    tok("Manufactured in India by :", 570, h = 22),
                    tok("ELAN PHARMA", 598, h = 24),
                    tok("(INDIA) PVT. LTD.", 626, h = 24),
                    tok("Deonar, Mumbai - 400 088", 675, h = 20)
                ),
                expectedDisplayContains = "Orasep",
                expectedBatch = "OG2605",
                expectedMfg = "07/26",
                expectedExp = "06/28",
                expectedMrp = 123.00,
                mustNotBeProductName = listOf("OG2605", "123.00", "ELAN PHARMA")
            ),
            // 3. Medicine Strip: Dolo 650 (strength vs pack count!)
            ExpectedPack(
                id = "dolo_650_strip",
                tokens = listOf(
                    tok("Paracetamol Tablets IP", 30, h = 22),
                    tok("Dolo-650", 65, h = 42),
                    tok("Each uncoated tablet contains:", 120, h = 18),
                    tok("Paracetamol IP 650 mg", 142, h = 18),
                    tok("15 Tablets", 175, h = 24),
                    tok("B.No. DL2609X", 210, h = 22),
                    tok("MFG 01/2026 EXP 12/2028", 240, h = 22),
                    tok("MRP Rs. 34.00 incl. of all taxes", 270, h = 22),
                    tok("Manufactured by: Micro Labs Ltd.", 310, h = 18)
                ),
                expectedDisplayContains = "15's",
                expectedBrand = "Dolo",
                expectedForm = "Tablet",
                expectedNetOrPack = "15's",
                expectedStrength = "650 mg",
                expectedCompositionContains = "Paracetamol",
                expectedBatch = "DL2609X",
                expectedMfg = "01/26",
                expectedExp = "12/28",
                expectedMrp = 34.00,
                mustNotBeProductName = listOf("DL2609X", "15 Tablets", "Paracetamol")
            ),
            // 4. Medicine Carton: Augmentin 625 Duo
            ExpectedPack(
                id = "augmentin_625_carton",
                tokens = listOf(
                    tok("Amoxycillin and Potassium Clavulanate Tablets IP", 20, h = 22),
                    tok("Augmentin 625 Duo", 60, h = 46),
                    tok("10 Tablets", 120, h = 24),
                    tok("Batch No: AG7731", 180, h = 22),
                    tok("MFD 05/26", 210, h = 22),
                    tok("EXP 04/28", 240, h = 22),
                    tok("MRP ₹ 204.50", 270, h = 22),
                    tok("Marketed by: GlaxoSmithKline Pharmaceuticals Ltd.", 330, h = 18)
                ),
                expectedDisplayContains = "Augmentin 625 Duo",
                expectedBrand = "Augmentin",
                expectedForm = "Tablet",
                expectedNetOrPack = "10's",
                expectedStrength = "625 mg",
                expectedCompositionContains = "Amoxycillin",
                expectedBatch = "AG7731",
                expectedMfg = "05/26",
                expectedExp = "04/28",
                expectedMrp = 204.50
            ),
            // 5. Syrup Bottle: Benadryl Cough Syrup 100 ml
            ExpectedPack(
                id = "benadryl_cough_syrup",
                tokens = listOf(
                    tok("Benadryl", 30, h = 48),
                    tok("Cough Syrup", 85, h = 36),
                    tok("Net Vol. 100 ml", 130, h = 24),
                    tok("Each 5 ml contains:", 175, h = 18),
                    tok("Diphenhydramine Hydrochloride 14.08 mg", 198, h = 18),
                    tok("Ammonium Chloride 138 mg", 220, h = 18),
                    tok("Batch No. BN4412", 265, h = 22),
                    tok("MFG 02/26", 295, h = 22),
                    tok("EXP 01/28", 325, h = 22),
                    tok("MRP Rs. 142.00", 355, h = 22)
                ),
                expectedDisplayContains = "100 ml",
                expectedBrand = "Benadryl",
                expectedForm = "Syrup",
                expectedNetOrPack = "100 ml",
                expectedCompositionContains = "Diphenhydramine",
                expectedBatch = "BN4412",
                expectedMfg = "02/26",
                expectedExp = "01/28",
                expectedMrp = 142.00,
                mustNotBeProductName = listOf("Net Vol. 100 ml", "BN4412")
            ),
            // 6. Face Wash Tube with HUGE Cosmetic INCI Ingredients List!
            ExpectedPack(
                id = "himalaya_face_wash",
                tokens = listOf(
                    tok("Himalaya", 30, h = 42),
                    tok("Purifying Neem", 80, h = 34),
                    tok("Face Wash", 120, h = 34),
                    tok("Net Wt. 100 ml", 170, h = 24),
                    tok("Ingredients:", 220, h = 20),
                    tok("Aqua, Ammonium Lauryl Sulfate, Cocamidopropyl Betaine,", 244, h = 18),
                    tok("Glycerin, Azadirachta Indica Leaf Extract, Curcuma Longa,", 266, h = 18),
                    tok("Carbomer, Sodium Hydroxide, Phenoxyethanol, Parfum,", 288, h = 18),
                    tok("Tocopheryl Acetate, Methylparaben, Citric Acid", 310, h = 18),
                    tok("Batch No. HM9082", 360, h = 22),
                    tok("MFD 06/26", 390, h = 22),
                    tok("Best Before 24 Months from Manufacturing Date", 420, h = 20),
                    tok("MRP ₹ 145.00", 450, h = 22),
                    tok("Manufactured by: The Himalaya Wellness Company", 500, h = 18)
                ),
                expectedDisplayContains = "Face Wash 100 ml",
                expectedBrand = "Himalaya",
                expectedForm = "Face Wash",
                expectedNetOrPack = "100 ml",
                expectedCompositionContains = "Aqua",
                expectedBatch = "HM9082",
                expectedMfg = "06/26",
                expectedExp = "06/28",
                expectedMrp = 145.00,
                mustNotBeProductName = listOf("Aqua", "Ingredients", "Net Wt. 100 ml", "HM9082")
            ),
            // 7. Cream Box: Nivea Soft Moisturizing Cream 50 g
            ExpectedPack(
                id = "nivea_soft_cream",
                tokens = listOf(
                    tok("Nivea Soft", 30, h = 48),
                    tok("Moisturizing Cream", 84, h = 32),
                    tok("Net Weight 50 g", 130, h = 22),
                    tok("Ingredients: Aqua, Glycerin, Paraffinum Liquidum, Jojoba Oil", 190, h = 18),
                    tok("B.No. NV7721B", 240, h = 22),
                    tok("MFD 03/2026", 270, h = 22),
                    tok("Best Before: 2 Years from Manufacturing Date", 300, h = 20),
                    tok("MRP ₹ 110/-", 330, h = 22)
                ),
                expectedDisplayContains = "50 g",
                expectedBrand = "Nivea",
                expectedForm = "Cream",
                expectedNetOrPack = "50 g",
                expectedCompositionContains = "Glycerin",
                expectedBatch = "NV7721B",
                expectedMfg = "03/26",
                expectedExp = "03/28",
                expectedMrp = 110.00
            ),
            // 8. Shampoo Bottle: Dove Daily Shine Shampoo 200 ml
            ExpectedPack(
                id = "dove_shampoo",
                tokens = listOf(
                    tok("Dove", 30, h = 50),
                    tok("Daily Shine", 86, h = 34),
                    tok("Shampoo", 125, h = 34),
                    tok("Net Vol. 200 ml", 170, h = 22),
                    tok("Customer Care: 1800-102-2221", 210, h = 18),
                    tok("Ingredients: Aqua, Sodium Laureth Sulfate, Dimethicone, Parfum", 240, h = 18),
                    tok("Batch: DV5521", 290, h = 22),
                    tok("MFG 08/26 EXP 07/29", 320, h = 22),
                    tok("MRP Rs. 210.00", 350, h = 22),
                    tok("Marketed by: Hindustan Unilever Ltd.", 400, h = 18)
                ),
                expectedDisplayContains = "Shampoo 200 ml",
                expectedBrand = "Dove",
                expectedForm = "Shampoo",
                expectedNetOrPack = "200 ml",
                expectedBatch = "DV5521",
                expectedMfg = "08/26",
                expectedExp = "07/29",
                expectedMrp = 210.00,
                mustNotBeProductName = listOf("Customer Care", "Aqua", "Net Vol. 200 ml")
            ),
            // 9. Eye Drops: Refresh Tears 5 ml
            ExpectedPack(
                id = "refresh_tears_eye_drops",
                tokens = listOf(
                    tok("Refresh Tears®", 30, h = 44),
                    tok("Eye Drops", 80, h = 32),
                    tok("5 ml", 120, h = 24),
                    tok("Composition: Sodium Carboxymethylcellulose 0.5% w/v", 165, h = 18),
                    tok("Batch No. RT3318", 215, h = 22),
                    tok("MFG 04/26", 245, h = 22),
                    tok("EXP 03/28", 275, h = 22),
                    tok("MRP ₹ 158.00", 305, h = 22)
                ),
                expectedDisplayContains = "Eye Drops 5 ml",
                expectedBrand = "Refresh Tears",
                expectedForm = "Eye Drops",
                expectedNetOrPack = "5 ml",
                expectedStrength = "0.5% w/v",
                expectedBatch = "RT3318",
                expectedMfg = "04/26",
                expectedExp = "03/28",
                expectedMrp = 158.00
            ),
            // 10. Toothpaste Carton: Colgate Strong Teeth 100 g
            ExpectedPack(
                id = "colgate_toothpaste",
                tokens = listOf(
                    tok("Colgate", 25, h = 50),
                    tok("Strong Teeth", 80, h = 34),
                    tok("Toothpaste", 120, h = 30),
                    tok("Net Wt. 100 g", 160, h = 22),
                    tok("Ingredients: Calcium Carbonate, Water, Sorbitol, Sodium Monofluorophosphate", 210, h = 18),
                    tok("B.No. CG2091", 260, h = 22),
                    tok("PKD 05/26", 290, h = 22),
                    tok("Use Before 24 Months from Packing", 320, h = 20),
                    tok("MRP Rs. 68.00", 350, h = 22)
                ),
                expectedDisplayContains = "Toothpaste 100 g",
                expectedBrand = "Colgate",
                expectedForm = "Toothpaste",
                expectedNetOrPack = "100 g",
                expectedBatch = "CG2091",
                expectedMfg = "05/26",
                expectedMrp = 68.00
            ),
            // 11. Cosmetic Serum with Net Content + Strength separation!
            ExpectedPack(
                id = "minimalist_serum",
                tokens = listOf(
                    tok("Minimalist", 30, h = 42),
                    tok("Niacinamide 10%", 78, h = 34),
                    tok("Face Serum", 118, h = 30),
                    tok("Net Content: 30 ml", 160, h = 22),
                    tok("Key Ingredients: Aqua, Niacinamide, Zinc PCA, Glycerin", 210, h = 18),
                    tok("Batch No. MN8822", 260, h = 22),
                    tok("MFG 09/26", 290, h = 22),
                    tok("EXP 08/28", 320, h = 22),
                    tok("MRP ₹ 599.00", 350, h = 22)
                ),
                expectedBrand = "Minimalist",
                expectedForm = "Serum",
                expectedNetOrPack = "30 ml",
                expectedStrength = "10%",
                expectedBatch = "MN8822",
                expectedMfg = "09/26",
                expectedExp = "08/28",
                expectedMrp = 599.00
            ),
            // 12. Multi-date / License / Toll-free confusion trap!
            ExpectedPack(
                id = "multi_number_noise_trap",
                tokens = listOf(
                    tok("FSSAI Lic. No. 10014022003112", 20, h = 18),
                    tok("Mfg. Lic. No. MH/103445/2018", 44, h = 18),
                    tok("Toll Free: 1800 22 4567", 68, h = 18),
                    tok("Pantocid 40", 110, h = 44),
                    tok("10 Tablets", 160, h = 24),
                    tok("Batch No: PC8810", 200, h = 22),
                    tok("MFG 10/26", 230, h = 22),
                    tok("EXP 09/28", 260, h = 22),
                    tok("MRP Rs. 155.00", 290, h = 22),
                    tok("Plot No. 22, Mumbai - 400093", 340, h = 18)
                ),
                expectedDisplayContains = "Pantocid 40 Tablets 10's",
                expectedBrand = "Pantocid",
                expectedForm = "Tablet",
                expectedNetOrPack = "10's",
                expectedBatch = "PC8810",
                expectedMfg = "10/26",
                expectedExp = "09/28",
                expectedMrp = 155.00
            )
        )

        val scores = mutableMapOf<String, Pair<Int, Int>>()
        fun track(field: String, ok: Boolean) {
            val (pass, total) = scores.getOrDefault(field, 0 to 0)
            scores[field] = (pass + if (ok) 1 else 0) to (total + 1)
        }

        val failures = mutableListOf<String>()
        for (item in dataset) {
            val a = ProductIntelligenceEngine.analyze(item.tokens)
            item.expectedDisplayContains?.let { exp ->
                val ok = a.displayName.contains(exp, ignoreCase = true)
                track("DisplayName", ok)
                if (!ok) failures.add("${item.id}: displayName='${a.displayName}' missing '$exp'")
            }
            item.mustNotBeProductName.forEach { bad ->
                if (a.productName?.equals(bad, ignoreCase = true) == true) {
                    failures.add("${item.id}: productName wrongly set to forbidden '$bad'")
                }
            }
            item.expectedBrand?.let { exp ->
                val ok = a.brandName?.contains(exp, ignoreCase = true) == true
                track("Brand", ok)
                if (!ok) failures.add("${item.id}: brand='${a.brandName}' expected '$exp'")
            }
            item.expectedForm?.let { exp ->
                val ok = a.dosageForm.equals(exp, ignoreCase = true)
                track("Form", ok)
                if (!ok) failures.add("${item.id}: form='${a.dosageForm}' expected '$exp'")
            }
            item.expectedNetOrPack?.let { exp ->
                val ok = a.netContent.equals(exp, ignoreCase = true) || a.packSize.equals(exp, ignoreCase = true)
                track("Net/Pack", ok)
                if (!ok) failures.add("${item.id}: net='${a.netContent}' pack='${a.packSize}' expected '$exp'")
            }
            item.expectedStrength?.let { exp ->
                val ok = a.strength?.replace(" ", "").equals(exp.replace(" ", ""), ignoreCase = true)
                track("Strength", ok)
                if (!ok) failures.add("${item.id}: strength='${a.strength}' expected '$exp'")
            }
            item.expectedCompositionContains?.let { exp ->
                val ok = a.genericName?.contains(exp, ignoreCase = true) == true
                track("Composition", ok)
                if (!ok) failures.add("${item.id}: composition='${a.genericName}' missing '$exp'")
            }
            item.expectedBatch?.let { exp ->
                val ok = a.batchNumber.equals(exp, ignoreCase = true)
                track("Batch", ok)
                if (!ok) failures.add("${item.id}: batch='${a.batchNumber}' expected '$exp'")
            }
            item.expectedMfg?.let { exp ->
                val ok = a.mfgLabel == exp
                track("MFG", ok)
                if (!ok) failures.add("${item.id}: mfg='${a.mfgLabel}' expected '$exp'")
            }
            item.expectedExp?.let { exp ->
                val ok = a.expiryLabel == exp
                track("EXP", ok)
                if (!ok) failures.add("${item.id}: exp='${a.expiryLabel}' expected '$exp'")
            }
            item.expectedMrp?.let { exp ->
                val ok = a.mrp != null && kotlin.math.abs(a.mrp - exp) < 0.05
                track("MRP", ok)
                if (!ok) failures.add("${item.id}: mrp='${a.mrp}' expected '$exp'")
            }
        }

        println("=== MedStock Pro v7.0 Field-Level Accuracy Report ===")
        scores.forEach { (field, pair) ->
            val pct = if (pair.second > 0) (pair.first * 100.0 / pair.second) else 0.0
            println(String.format("%-12s : %2d / %2d (%.0f%%)", field, pair.first, pair.second, pct))
        }
        assertTrue("Benchmark mismatches:\n${failures.joinToString("\n")}", failures.isEmpty())
    }

    @Test
    fun testNoisyFadedPackagingNeverGuesses() {
        val noisy = listOf(
            tok("...blur... 400088", 20),
            tok("Mfg. Lic. No. KTK/25A/583/2005", 50),
            tok("AB2409X", 80),
            tok("Net Wt. 100 g", 110)
        )
        val a = ProductIntelligenceEngine.analyze(noisy)
        assertNull("Should not set batch/net-content/license as Product Name", a.productName)
        assertNull(a.mrp)
        assertNull(a.expiryLabel)
        assertEquals(FieldConfidence.LOW, a.nameConfidence)
        assertTrue(a.shouldVerifyOnline())
    }

    @Test
    fun testLearnedCorrectionsAreScopedAndReversible() {
        val tokens = listOf(
            tok("BrandX®", 20, h = 42),
            tok("Tonic Syrup", 70, h = 30),
            tok("100 ml", 110, h = 22)
        )
        val activeRule = LearnedCorrection(
            field = ProductField.PRODUCT_NAME,
            originalOcr = "BrandX",
            correctedValue = "BrandX Kids Tonic",
            barcode = "8901234567890",
            enabled = true
        )
        val disabledRule = activeRule.copy(enabled = false)

        val withLearning = ProductIntelligenceEngine.analyze(
            tokens = tokens,
            barcode = "8901234567890",
            learnedCorrections = listOf(activeRule)
        )
        assertEquals("BrandX Kids Tonic", withLearning.productName)
        assertTrue(withLearning.appliedCorrections.contains("Product Name"))

        val withDisabled = ProductIntelligenceEngine.analyze(
            tokens = tokens,
            barcode = "8901234567890",
            learnedCorrections = listOf(disabledRule)
        )
        assertTrue(withDisabled.appliedCorrections.isEmpty())

        // Unrelated barcode must NOT be rewritten blindly
        val otherBarcode = ProductIntelligenceEngine.analyze(
            tokens = tokens,
            barcode = "8909999999999",
            learnedCorrections = listOf(activeRule.copy(originalOcr = "WrongOtherOcr"))
        )
        assertTrue(otherBarcode.appliedCorrections.isEmpty())
    }

    @Test
    fun testTargetedSingleFieldCameraCorrectionPreservesOtherFields() {
        val base = ProductAnalysis(
            productName = "Wrong Salt Name",
            brandName = "Orasep",
            dosageForm = "Gel",
            netContent = "15 g",
            batchNumber = "OG2605",
            mfgLabel = "07/26",
            expiryLabel = "06/28",
            mrp = 123.00
        ).withRebuiltDisplayName()

        val fixedName = ProductIntelligenceEngine.extractForTargetField(
            targetField = ProductField.PRODUCT_NAME,
            tokens = listOf(tok("Orasep®", 100, h = 50)),
            rawText = "Orasep®",
            current = base
        )
        assertEquals("Orasep", fixedName.productName)
        assertEquals("Orasep Gel 15 g", fixedName.displayName)
        assertEquals("OG2605", fixedName.batchNumber)
        assertEquals(123.00, fixedName.mrp!!, 0.01)
        assertEquals("07/26", fixedName.mfgLabel)
        assertEquals("06/28", fixedName.expiryLabel)

        val fixedMrp = ProductIntelligenceEngine.extractForTargetField(
            targetField = ProductField.MRP,
            tokens = listOf(tok("₹ 135.50", 100)),
            rawText = "₹ 135.50",
            current = fixedName
        )
        assertEquals(135.50, fixedMrp.mrp!!, 0.01)
        assertEquals("Orasep", fixedMrp.productName) // preserved!
    }

    @Test
    fun testCrossFieldValidationDetectsAllMajorMistakes() {
        val badBatchAsName = ProductAnalysis(productName = "OG2605", batchNumber = "OG2605", mrp = 50.0)
        assertTrue(ProductIntelligenceEngine.validate(badBatchAsName).any {
            it.field == ProductField.PRODUCT_NAME && it.severity == IssueSeverity.ERROR
        })

        val badNetAsName = ProductAnalysis(productName = "Net Wt. 100 ml", mrp = 50.0)
        assertTrue(ProductIntelligenceEngine.validate(badNetAsName).any {
            it.field == ProductField.PRODUCT_NAME && it.severity == IssueSeverity.ERROR
        })

        val badIngredientsAsName = ProductAnalysis(productName = "Aqua, Glycerin, Sodium Laureth Sulfate", mrp = 50.0)
        assertTrue(ProductIntelligenceEngine.validate(badIngredientsAsName).any {
            it.field == ProductField.PRODUCT_NAME && it.severity == IssueSeverity.ERROR
        })

        val swappedDates = ProductAnalysis(productName = "Test", mfgLabel = "08/28", expiryLabel = "08/26", mrp = 50.0)
        assertTrue(ProductIntelligenceEngine.validate(swappedDates).any {
            it.field == ProductField.EXP && it.severity == IssueSeverity.ERROR
        })

        val zeroMrp = ProductAnalysis(productName = "Test", mrp = 0.0)
        assertTrue(ProductIntelligenceEngine.validate(zeroMrp).any {
            it.field == ProductField.MRP && it.severity == IssueSeverity.ERROR
        })

        val sameNameAndSalt = ProductAnalysis(productName = "Paracetamol", genericName = "Paracetamol", mrp = 20.0)
        assertTrue(ProductIntelligenceEngine.validate(sameNameAndSalt).any {
            it.field == ProductField.PRODUCT_NAME && it.severity == IssueSeverity.WARNING
        })

        // Display name builder formats consistently without duplication
        assertEquals("Face Wash 100 ml", ProductKnowledgeBase.buildDisplayName("Face Wash", "Face Wash", "100 ml", null))
        assertEquals("Pantocid 40 Tablets 10's", ProductKnowledgeBase.buildDisplayName("Pantocid 40", "Tablet", null, "10's"))
        assertEquals("Eye Drops 5 ml", ProductKnowledgeBase.buildDisplayName("Eye Drops", "Eye Drops", "5 ml", null))
        assertEquals("Toothpaste 100 g", ProductKnowledgeBase.buildDisplayName("Toothpaste", "Toothpaste", "100 g", null))
    }

    @Test
    fun testInventoryVisualMatcherForNoBarcodeBilling() {
        val stock = listOf(
            com.medstock.pro.domain.intelligence.StockCandidate(
                id = 1L, name = "Orasep Gel 15 g", genericName = "Tannic Acid and Choline Salicylate",
                barcode = "8901111111111", batchNumbers = listOf("OG2605"), inStock = true
            ),
            com.medstock.pro.domain.intelligence.StockCandidate(
                id = 2L, name = "Dolo 650 Tablets 15's", genericName = "Paracetamol 650 mg",
                barcode = "8902222222222", batchNumbers = listOf("DL2609X"), inStock = true
            ),
            com.medstock.pro.domain.intelligence.StockCandidate(
                id = 3L, name = "Himalaya Purifying Neem Face Wash 100 ml", genericName = "Neem Turmeric",
                barcode = "8903333333333", batchNumbers = listOf("HM9082"), inStock = true
            ),
            com.medstock.pro.domain.intelligence.StockCandidate(
                id = 4L, name = "Dolo 650 Tablets 15's Old", genericName = "Paracetamol 650 mg",
                barcode = null, batchNumbers = listOf("OLD1"), inStock = false
            )
        )

        // 1. Live product front (NO barcode!) → matches Orasep Gel 15 g
        val orasepFront = ProductIntelligenceEngine.analyze(
            listOf(
                tok("Tannic Acid and Choline Salicylate Gel", 30, h = 42),
                tok("Orasep®", 90, h = 60),
                tok("GEL", 160, h = 28)
            )
        )
        val m1 = com.medstock.pro.domain.intelligence.InventoryVisualMatcher.match(orasepFront, stock)
        assertTrue(m1.isNotEmpty())
        assertEquals(1L, m1.first().productId)
        assertTrue("Expected high score for Orasep Gel, got ${m1.first().score}", m1.first().score >= 85)

        // 2. Back side showing only Batch No. → still matches stock!
        val batchOnly = ProductAnalysis(batchNumber = "OG2605", rawText = "Batch No. OG2605")
        val m2 = com.medstock.pro.domain.intelligence.InventoryVisualMatcher.match(batchOnly, stock)
        assertEquals(1L, m2.first().productId)
        assertTrue(m2.first().score >= 90)

        // 3. Dolo-650 strip (NO barcode!) → prefers IN-STOCK over out-of-stock SKU
        val doloScan = ProductIntelligenceEngine.analyze(
            listOf(tok("Paracetamol Tablets IP", 20), tok("Dolo-650", 60, h = 44), tok("15 Tablets", 110))
        )
        val m3 = com.medstock.pro.domain.intelligence.InventoryVisualMatcher.match(doloScan, stock)
        assertEquals(2L, m3.first().productId)
        assertTrue(m3.first().inStock)

        // 4. Salt-only fallback (different brand name on pack) → suggests Salt Match
        val saltOnly = ProductAnalysis(genericName = "Paracetamol 650 mg", rawText = "Generic Paracetamol 650 mg")
        val m4 = com.medstock.pro.domain.intelligence.InventoryVisualMatcher.match(saltOnly, stock)
        assertTrue(m4.any { it.productId == 2L })

        // 5. Unrelated photo text → returns empty (never bills wrong medicine!)
        val random = ProductAnalysis(productName = "Notebook Paper", rawText = "Notebook Paper 100 pages")
        assertTrue(com.medstock.pro.domain.intelligence.InventoryVisualMatcher.match(random, stock).isEmpty())
    }
}

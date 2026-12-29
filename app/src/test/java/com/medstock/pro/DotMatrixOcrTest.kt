package com.medstock.pro

import com.medstock.pro.domain.util.FieldConfidence
import com.medstock.pro.domain.util.OcrToken
import com.medstock.pro.domain.util.ProductLabelOcrParser
import org.junit.Assert.*
import org.junit.Test

/**
 * Tests reproducing the real dot-matrix packaging photo (Dr. Morepen HCG CARD):
 * Left column: HCG CARD / LOT / MFG / EXP / M.R.P ₹ / Incl. of all taxes
 * Right dot-matrix white box: HP C2505088 / 05-2025 / 04-2027 / 60/Test
 */
class DotMatrixOcrTest {

    @Test
    fun testDrMorepenHcgCardSpatialDotMatrixSplitTokens() {
        val tokens = listOf(
            // Left printed labels
            OcrToken("HCG CARD", left = 180, top = 450, right = 310, bottom = 472),
            OcrToken("LOT", left = 180, top = 478, right = 230, bottom = 500),
            OcrToken("MFG", left = 180, top = 506, right = 235, bottom = 528),
            OcrToken("EXP", left = 180, top = 534, right = 230, bottom = 556),
            OcrToken("M.R.P ₹", left = 180, top = 562, right = 280, bottom = 586),
            OcrToken("Incl. of all taxes", left = 180, top = 590, right = 280, bottom = 626),
            // Right dot-matrix white box (split prefix "HP" + "C2505088", shifted slightly down)
            OcrToken("HP", left = 370, top = 486, right = 425, bottom = 516),
            OcrToken("C2505088", left = 445, top = 486, right = 735, bottom = 516),
            OcrToken("05-2025", left = 375, top = 522, right = 665, bottom = 550),
            OcrToken("04-2027", left = 375, top = 556, right = 665, bottom = 584),
            OcrToken("60/Test", left = 375, top = 590, right = 655, bottom = 618)
        )

        val parsed = ProductLabelOcrParser.parseTokens(tokens)
        assertEquals("HPC2505088", parsed.batchNumber)
        assertEquals("Stitched dot-matrix batch should ask user to verify", FieldConfidence.MEDIUM, parsed.batchConfidence)
        assertEquals("05/25", parsed.mfgLabel)
        assertEquals("04/27", parsed.expiryLabel)
        assertNotNull("60/Test MRP must be detected", parsed.mrp)
        assertEquals(60.0, parsed.mrp!!, 0.01)
        assertEquals("Per-unit dot-matrix MRP should be highlighted to verify", FieldConfidence.MEDIUM, parsed.mrpConfidence)
    }

    @Test
    fun testDrMorepenDotMatrixNoisedDigitsRepairedAndFlaggedVerify() {
        val tokens = listOf(
            OcrToken("LOT", left = 180, top = 478, right = 230, bottom = 500),
            OcrToken("MFG", left = 180, top = 506, right = 235, bottom = 528),
            OcrToken("EXP", left = 180, top = 534, right = 230, bottom = 556),
            OcrToken("M.R.P", left = 180, top = 562, right = 270, bottom = 586),
            OcrToken("HP C2505088", left = 370, top = 486, right = 735, bottom = 516),
            OcrToken("O5-2O25", left = 375, top = 522, right = 665, bottom = 550),
            OcrToken("04-2O27", left = 375, top = 556, right = 665, bottom = 584),
            OcrToken("6O/Test", left = 375, top = 590, right = 655, bottom = 618)
        )

        val parsed = ProductLabelOcrParser.parseTokens(tokens)
        assertEquals("HPC2505088", parsed.batchNumber)
        assertEquals("05/25", parsed.mfgLabel)
        assertEquals("04/27", parsed.expiryLabel)
        assertEquals("Repaired date should carry Verify confidence", FieldConfidence.MEDIUM, parsed.mfgConfidence)
        assertEquals("Repaired date should carry Verify confidence", FieldConfidence.MEDIUM, parsed.expiryConfidence)
        assertEquals(60.0, parsed.mrp ?: -1.0, 0.01)
        assertEquals(FieldConfidence.MEDIUM, parsed.mrpConfidence)
    }

    @Test
    fun testInlineDotMatrixLotAndUnitSlashMrp() {
        val text = """
            HCG CARD
            LOT HP C2505088
            MFG 05-2025
            EXP 04-2027
            M.R.P ₹
            Incl. of all taxes 60/Test
        """.trimIndent()

        val parsed = ProductLabelOcrParser.parse(text)
        assertEquals("HPC2505088", parsed.batchNumber)
        assertEquals("05/25", parsed.mfgLabel)
        assertEquals("04/27", parsed.expiryLabel)
        assertEquals(60.0, parsed.mrp ?: -1.0, 0.01)
    }

    @Test
    fun testPriceUnitSlashNeverBecomesBatchCode() {
        val parsed = ProductLabelOcrParser.parseDotMatrixPrice("120/Strip")
        assertNotNull(parsed)
        assertEquals(120.0, parsed!!.first, 0.01)
        assertFalse(parsed.second)

        val parsedNoised = ProductLabelOcrParser.parseDotMatrixPrice("B0/Test")
        assertNotNull(parsedNoised)
        assertEquals(80.0, parsedNoised!!.first, 0.01)
        assertTrue(parsedNoised.second)
    }
}

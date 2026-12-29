package com.medstock.pro

import com.medstock.pro.domain.util.BillOcrParser
import com.medstock.pro.domain.util.GeminiBillAiHelper
import com.medstock.pro.domain.util.OcrToken
import com.medstock.pro.domain.util.ScannedBillLine
import org.junit.Assert.*
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Verifies the upgraded v11.1.0 open-source-inspired bill scanning pipeline against the user's
 * real uploaded 13-column Marg/Indian wholesale GST invoice: GET WELL MEDICALS (GTM/005850).
 */
class GetWellMedicalsBillTest {

    private val fullRowBillText = """
        GET WELL MEDICALS | M/s VINAYAK MEDICAL STORE CHINHAT
        23/24, NEAR AMRAPALI MARKET, | CHINNHAT LUCKNOW
        GSTIN : 09ALYPY2390J1ZY | GST INVOICE
        Invoice No. : GTM/005850 | Date : 29-12-2026
        Sales Man : AMAN SHARMA | Due Date : 13-01-2027
        Sn. | Qty.+Free | Pack | Product | Batch | Exp. | HSN | MRP | Rate | Dis | SGST | CGST | Amount
        1. | 10 | 1*20 | AVIL 50 | 6P1566A | 5/29 | 30049099 | 1208.00 | 11.51 | 6.00 | 2.50 | 2.50 | 115.10
        2. | 1 | 1*10 | ZERODOL P TAB | KVB0126109AS | 9/28 | 30049099 | 81.00 | 61.72 | 6.00 | 2.50 | 2.50 | 61.72
        3. | 5 | 1*5 | BUDECORT 0.5 RESP | 6T00336 | 10/28 | 30049099 | 25.58 | 19.49 | 9.00 | 2.50 | 2.50 | 97.45
        4. | 6 | 1*15 | DULCOFLEX TAB | DLA26086 | 8/29 | 30049099 | 785.82 | 14.97 | 6.00 | 2.50 | 2.50 | 89.82
        5. | 1 | 1*10 | ARVAST CV 10 | S2596803K | 10/27 | 300490 | 210.70 | 160.55 | 6.00 | 2.50 | 2.50 | 160.55
        6. | 10 | 1*25 | AVIL-25 | 6P2243A | 7/29 | 30049099 | 1092.80 | 10.41 | 6.00 | 2.50 | 2.50 | 104.10
        7. | 1 | 100ML | BETADINE LOTION 100ML | MK06926 | 8/28 | 30049099 | 103.95 | 83.16 | 5.00 | 2.50 | 2.50 | 83.16
        8. | 3 | OZOMET PG 2 | B2F005074 | 7/28 | 30049099 | 60.27 | 45.92 | 6.00 | 2.50 | 2.50 | 137.76
        9. | 1 | 1*30 | REVITAL H CC | SIH0964B | 5/28 | 210690 | 315.00 | 240.00 | 0.00 | 2.50 | 2.50 | 240.00
        CLASS | TOTAL | SCH. | DISC. | SGST | CGST | TOTAL GST | SUB TOTAL | 1036.58
        GST 5.00 | 1089.66 | 0.00 | 53.08 | 25.92 | 25.92 | 51.84 | SGST PAYABLE | 25.92
        GRAND TOTAL | 1088.00
        For GET WELL MEDICALS
    """.trimIndent()

    @Test
    fun parsesAll9ExactItemsFromGetWellMedicalsRowText() {
        val draft = BillOcrParser.parse(fullRowBillText)

        assertEquals("GET WELL MEDICALS", draft.supplierName)
        assertEquals("GTM/005850", draft.invoiceNumber)

        val dateFmt = SimpleDateFormat("dd/MM/yyyy", Locale.US)
        assertEquals("29/12/2026", dateFmt.format(draft.invoiceDateMillis))

        assertEquals("Expected all 9 line items", 9, draft.items.size)

        val row1 = draft.items[0]
        assertEquals("AVIL 50", row1.productName)
        assertEquals(10, row1.qtyPacks)
        assertEquals("6P1566A", row1.batchNumber)
        assertEquals("05/29", row1.expiryLabel)
        assertEquals(1208.00, row1.mrpPerPack, 0.01)
        assertEquals(11.51, row1.ptrPerPack, 0.01)
        assertEquals(6.0, row1.discountPercent, 0.01)
        assertEquals(5.0, row1.gstPercent, 0.01)

        val row2 = draft.items[1]
        assertEquals("ZERODOL P TAB", row2.productName)
        assertEquals("KVB0126109AS", row2.batchNumber)
        assertEquals("09/28", row2.expiryLabel)
        assertEquals(81.00, row2.mrpPerPack, 0.01)
        assertEquals(61.72, row2.ptrPerPack, 0.01)

        val row7 = draft.items[6]
        assertEquals("BETADINE LOTION 100ML", row7.productName)
        assertEquals(1, row7.qtyPacks)
        assertEquals("MK06926", row7.batchNumber)
        assertEquals("08/28", row7.expiryLabel)
        assertEquals(103.95, row7.mrpPerPack, 0.01)
        assertEquals(83.16, row7.ptrPerPack, 0.01)

        val row8 = draft.items[7]
        assertEquals("OZOMET PG 2", row8.productName)
        assertEquals(3, row8.qtyPacks)
        assertEquals("B2F005074", row8.batchNumber)
        assertEquals("07/28", row8.expiryLabel)
        assertEquals(60.27, row8.mrpPerPack, 0.01)
        assertEquals(45.92, row8.ptrPerPack, 0.01)

        val row9 = draft.items[8]
        assertEquals("REVITAL H CC", row9.productName)
        assertEquals("210690", row9.hsnCode)
        assertEquals("SIH0964B", row9.batchNumber)
        assertEquals("05/28", row9.expiryLabel)
        assertEquals(315.00, row9.mrpPerPack, 0.01)
        assertEquals(240.00, row9.ptrPerPack, 0.01)
        assertEquals(5.0, row9.gstPercent, 0.01)
    }

    @Test
    fun splitsGluedBatchAndExpiryAndSupportsXPackFormat() {
        val noisy = """
            GET WELL MEDICALS
            Invoice No. : GTM/005850 Date : 29-12-2026
            Sn. | Qty.+Free | Pack | Product | Batch | Exp. | HSN | MRP | Rate | Dis | SGST | CGST | Amount
            1. | 10 | 1x20 | AVIL 50 | 6P1566A5/29 | 30049099 | 1208.00 | 11.51 | 6.00 | 2.50 | 2.50 | 115.10
            2. | 1 | 1X10 | ZERODOL P TAB | KVB0126109AS9/28 | 30049099 | 81.00 | 61.72 | 6.00 | 2.50 | 2.50 | 61.72
            5. | 1 | 1×10 | ARVAST CV 10 | S2596803K10/27 | 300490 | 210.70 | 160.55 | 6.00 | 2.50 | 2.50 | 160.55
            For GET WELL MEDICALS
        """.trimIndent()

        val draft = BillOcrParser.parse(noisy)
        assertEquals(3, draft.items.size)
        assertEquals("AVIL 50", draft.items[0].productName)
        assertEquals("6P1566A", draft.items[0].batchNumber)
        assertEquals("05/29", draft.items[0].expiryLabel)

        assertEquals("ZERODOL P TAB", draft.items[1].productName)
        assertEquals("KVB0126109AS", draft.items[1].batchNumber)
        assertEquals("09/28", draft.items[1].expiryLabel)

        assertEquals("ARVAST CV 10", draft.items[2].productName)
        assertEquals("S2596803K", draft.items[2].batchNumber)
        assertEquals("10/27", draft.items[2].expiryLabel)
    }

    @Test
    fun stitchesCreasedTwoBlockSplitRowsBackTogether() {
        val creasedSplitBill = """
            GET WELL MEDICALS
            Invoice No. : GTM/005850 Date : 29-12-2026
            Sn. | Qty.+Free | Pack | Product | Batch | Exp. | HSN | MRP | Rate | Dis | SGST | CGST | Amount
            1. | 10 | 1*20 | AVIL 50
            2. | 1 | 1*10 | ZERODOL P TAB
            3. | 5 | 1*5 | BUDECORT 0.5 RESP
            4. | 6 | 1*15 | DULCOFLEX TAB
            6P1566A | 5/29 | 30049099 | 1208.00 | 11.51 | 6.00 | 2.50 | 2.50 | 115.10
            KVB0126109AS | 9/28 | 30049099 | 81.00 | 61.72 | 6.00 | 2.50 | 2.50 | 61.72
            6T00336 | 10/28 | 30049099 | 25.58 | 19.49 | 9.00 | 2.50 | 2.50 | 97.45
            DLA26086 | 8/29 | 30049099 | 785.82 | 14.97 | 6.00 | 2.50 | 2.50 | 89.82
            GRAND TOTAL | 1088.00
            For GET WELL MEDICALS
        """.trimIndent()

        val draft = BillOcrParser.parse(creasedSplitBill)
        assertEquals("Split-row stitcher should pair all 4 rows", 4, draft.items.size)
        assertEquals("AVIL 50", draft.items[0].productName)
        assertEquals(10, draft.items[0].qtyPacks)
        assertEquals("05/29", draft.items[0].expiryLabel)
        assertEquals(11.51, draft.items[0].ptrPerPack, 0.01)

        assertEquals("DULCOFLEX TAB", draft.items[3].productName)
        assertEquals("DLA26086", draft.items[3].batchNumber)
        assertEquals("08/29", draft.items[3].expiryLabel)
    }

    @Test
    fun extractsAllItemsByHeaderXCoordinatesEvenWithTilt() {
        val slope = 0.025f
        val colCenters = listOf(
            30, 90, 155, 290, 510, 600, 690, 790, 880, 950, 1020, 1090, 1175
        )
        fun tok(text: String, colIdx: Int, baseY: Int): OcrToken {
            val cx = colCenters[colIdx]
            val tiltedY = (baseY + cx * slope).toInt()
            val halfW = (text.length * 5).coerceAtLeast(10)
            return OcrToken(text, cx - halfW, tiltedY - 12, cx + halfW, tiltedY + 12)
        }

        val headers = listOf("Sn.", "Qty.", "Pack", "Product", "Batch", "Exp.", "HSN", "MRP", "Rate", "Dis", "SGST", "CGST", "Amount")
        val dataRows = listOf(
            listOf("1.", "10", "1*20", "AVIL 50", "6P1566A", "5/29", "30049099", "1208.00", "11.51", "6.00", "2.50", "2.50", "115.10"),
            listOf("2.", "1", "1*10", "ZERODOL P TAB", "KVB0126109AS", "9/28", "30049099", "81.00", "61.72", "6.00", "2.50", "2.50", "61.72"),
            listOf("8.", "3", "", "OZOMET PG 2", "B2F005074", "7/28", "30049099", "60.27", "45.92", "6.00", "2.50", "2.50", "137.76"),
            listOf("9.", "1", "1*30", "REVITAL H CC", "SIH0964B", "5/28", "210690", "315.00", "240.00", "0.00", "2.50", "2.50", "240.00")
        )

        val tokens = mutableListOf<OcrToken>()
        headers.forEachIndexed { idx, h -> tokens.add(tok(h, idx, 200)) }
        dataRows.forEachIndexed { rIdx, row ->
            val y = 250 + rIdx * 40
            row.forEachIndexed { cIdx, cell ->
                if (cell.isNotEmpty()) tokens.add(tok(cell, cIdx, y))
            }
        }
        tokens.add(tok("GRAND TOTAL", 0, 440))
        tokens.add(tok("1088.00", 12, 440))

        val draft = BillOcrParser.parseFromLayout(
            tokens = tokens,
            rowText = "GET WELL MEDICALS\nFor GET WELL MEDICALS",
            elementTokens = tokens,
            skewSlope = slope
        )
        assertEquals(4, draft.items.size)
        assertEquals("AVIL 50", draft.items[0].productName)
        assertEquals(10, draft.items[0].qtyPacks)
        assertEquals(5.0, draft.items[0].gstPercent, 0.01)

        assertEquals("OZOMET PG 2", draft.items[2].productName)
        assertEquals(3, draft.items[2].qtyPacks)
        assertEquals("B2F005074", draft.items[2].batchNumber)
        assertEquals("07/28", draft.items[2].expiryLabel)

        assertEquals("REVITAL H CC", draft.items[3].productName)
        assertEquals(240.00, draft.items[3].ptrPerPack, 0.01)
    }

    @Test
    fun auditFlagsSuspiciousLinesAndGeminiJsonParsesCleanly() {
        val warnings = BillOcrParser.auditBillItems(
            listOf(
                ScannedBillLine(1, "OK TAB", batchNumber = "AB1234", expiryLabel = "08/28", ptrPerPack = 50.0, mrpPerPack = 80.0),
                ScannedBillLine(2, "BAD TAB", batchNumber = "B102", expiryLabel = "", ptrPerPack = 95.0, mrpPerPack = 80.0, discountPercent = 42.0)
            )
        )
        assertEquals(1, warnings.size)
        assertEquals(2, warnings[0].lineId)
        assertTrue(warnings[0].warnings.contains("Missing expiry"))
        assertTrue(warnings[0].warnings.contains("Rate > MRP"))

        val aiJson = """
            {
              "supplierName": "GET WELL MEDICALS",
              "supplierGstin": "09ALYPY2390J1ZY",
              "invoiceNumber": "GTM/005850",
              "invoiceDate": "29/12/2026",
              "items": [
                {
                  "productName": "AVIL 50",
                  "batchNumber": "6P1566A",
                  "expiryLabel": "5/29",
                  "hsnCode": "30049099",
                  "qtyPacks": 10,
                  "freePacks": 0,
                  "mrpPerPack": 1208.0,
                  "ptrPerPack": 11.51,
                  "discountPercent": 6.0,
                  "gstPercent": 5.0
                }
              ]
            }
        """.trimIndent()
        val parsed = GeminiBillAiHelper.parseBillJson(aiJson)
        assertNotNull(parsed)
        assertEquals("GET WELL MEDICALS", parsed!!.supplierName)
        assertEquals(1, parsed.items.size)
        assertEquals("05/29", parsed.items[0].expiryLabel)
        assertEquals(5.0, parsed.items[0].gstPercent, 0.01)
    }
}

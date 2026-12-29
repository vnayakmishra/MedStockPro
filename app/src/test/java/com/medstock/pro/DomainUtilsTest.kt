package com.medstock.pro

import com.medstock.pro.data.local.entity.SaleInvoiceEntity
import com.medstock.pro.data.local.entity.SaleItemEntity
import com.medstock.pro.data.model.StoreProfile
import com.medstock.pro.domain.util.*
import org.junit.Assert.*
import org.junit.Test

class DomainUtilsTest {

    @Test
    fun testBillOcrParserExtractsIndianPharmaInvoice() {
        val sample = """
            SRI BALAJI PHARMA DISTRIBUTORS
            GSTIN: 29AABCS1429B1Z1
            TAX INVOICE
            Inv No: BP-2026-9921
            Date: 28/12/2026
            1 Dolo 650 3004 DL2612Z 08/28 20 2 21.50 34.00 12%
            2 Pan-D Capsule 3004 PD2688A 11/27 15 1 136.00 199.00 12%
            3 Augmentin 625 Duo 3004 AG7731 05/2028 10 0 140.00 204.00 12%
            4 Nivea Soft Cream 3304 NV4499 09/28 12 0 162.00 235.00
        """.trimIndent()

        val existing = listOf(1L to "Dolo 650", 2L to "Pan-D Capsule")
        val draft = BillOcrParser.parse(sample, existing)

        assertEquals("BP-2026-9921", draft.invoiceNumber)
        assertEquals("29AABCS1429B1Z1", draft.supplierGstin)
        assertTrue(draft.supplierName.contains("BALAJI", ignoreCase = true))
        assertEquals(4, draft.items.size)

        val first = draft.items[0]
        assertTrue(first.productName.contains("Dolo 650"))
        assertEquals("3004", first.hsnCode)
        assertEquals("DL2612Z", first.batchNumber)
        assertEquals("08/28", first.expiryLabel)
        assertEquals(20, first.qtyPacks)
        assertEquals(2, first.freePacks)
        assertEquals(21.50, first.ptrPerPack, 0.01)
        assertEquals(34.00, first.mrpPerPack, 0.01)
        assertEquals(12.0, first.gstPercent, 0.01)
        assertEquals(1L, first.matchedProductId)

        val third = draft.items[2]
        assertEquals("05/28", third.expiryLabel)

        val cosmetic = draft.items[3]
        assertEquals("3304", cosmetic.hsnCode)
        assertEquals(18.0, cosmetic.gstPercent, 0.01)
    }

    @Test
    fun testProductLabelOcrParserMedicineAndCosmetics() {
        val medLabel = """
            DOLO 650
            B.No. DL2609X
            MFG 01/2026
            EXP 12/2028
            M.R.P. Rs. 34.00 incl. of all taxes
        """.trimIndent()
        val medParsed = ProductLabelOcrParser.parse(medLabel)
        assertEquals(34.00, medParsed.mrp!!, 0.01)
        assertEquals("DL2609X", medParsed.batchNumber)
        assertEquals("12/28", medParsed.expiryLabel)
        assertNull(medParsed.suggestedCategory)

        val cosmeticLabel = """
            Nivea Soft Cream 100ml
            Batch No: NV7721B
            MFD 06/26
            Best before 24 months from mfg
            MRP ₹ 235/-
        """.trimIndent()
        val cosParsed = ProductLabelOcrParser.parse(cosmeticLabel)
        assertEquals(235.0, cosParsed.mrp!!, 0.01)
        assertEquals("NV7721B", cosParsed.batchNumber)
        assertEquals("06/28", cosParsed.expiryLabel)
        assertEquals("Skincare", cosParsed.suggestedCategory)
        assertEquals("3304", cosParsed.suggestedHsn)
        assertEquals(18.0, cosParsed.suggestedGst!!, 0.01)
        assertEquals(1, cosParsed.suggestedUnitsPerPack)
    }

    @Test
    fun testBillFileImporterCsvAndHtmlXls() {
        val csv = """
            SRI BALAJI PHARMA
            Invoice No: CSV-5510
            Product Name,HSN,Batch,Expiry,Qty,Free,PTR,MRP,GST%
            Dolo 650,3004,DL01,08/28,25,2,21.50,34.00,12
            "Lakme Sunscreen SPF 50",3304,LK99,11/27,10,0,220.00,325.00,18
        """.trimIndent()
        val csvRows = BillFileImporter.parseDelimitedText(csv)
        val csvDraft = BillFileImporter.rowsToDraft(csvRows, "bill.csv", listOf(1L to "Dolo 650"))
        assertEquals("CSV-5510", csvDraft.invoiceNumber)
        assertEquals(2, csvDraft.items.size)
        assertEquals("DL01", csvDraft.items[0].batchNumber)
        assertEquals(25, csvDraft.items[0].qtyPacks)
        assertEquals(2, csvDraft.items[0].freePacks)
        assertEquals(1L, csvDraft.items[0].matchedProductId)
        assertEquals("3304", csvDraft.items[1].hsnCode)
        assertEquals(18.0, csvDraft.items[1].gstPercent, 0.01)

        val htmlXls = """
            <html><body><table>
                <tr><th>Item</th><th>Batch</th><th>Exp</th><th>Qty</th><th>Rate</th><th>MRP</th></tr>
                <tr><td>Himalaya Face Wash</td><td>HM88</td><td>05/28</td><td>12</td><td>98.00</td><td>145.00</td></tr>
            </table></body></html>
        """.trimIndent()
        val htmlRows = BillFileImporter.parseHtmlTable(htmlXls)
        val htmlDraft = BillFileImporter.rowsToDraft(htmlRows, "marg_bill.xls")
        assertEquals(1, htmlDraft.items.size)
        assertEquals("Himalaya Face Wash", htmlDraft.items[0].productName)
        assertEquals("HM88", htmlDraft.items[0].batchNumber)
        assertEquals(145.00, htmlDraft.items[0].mrpPerPack, 0.01)
    }

    @Test
    fun testGs1BarcodeParserStandardAndPharmaCodes() {
        val ean = Gs1BarcodeParser.parse("8906010810014")
        assertEquals("8906010810014", ean.primaryCode)
        assertNull(ean.batchNumber)

        val gs1 = Gs1BarcodeParser.parse("(01)08906010810014(17)280831(10)DL2612Z")
        assertEquals("8906010810014", gs1.primaryCode)
        assertEquals("08/28", gs1.expiryLabel)
        assertEquals("DL2612Z", gs1.batchNumber)
        assertNotNull(gs1.expiryMillis)
    }

    @Test
    fun testFormatPackQtyAndExpiryParsing() {
        assertEquals("2 Strips + 5 Tabs", FormatUtils.formatPackQty(35, 15, "Strip"))
        assertEquals("1 Strip", FormatUtils.formatPackQty(10, 10, "Strip"))
        assertEquals("4 Bottles", FormatUtils.formatPackQty(4, 1, "Bottle"))
        assertEquals("1 Bottle", FormatUtils.formatPackQty(1, 1, "Bottle"))
        assertEquals("1 Tab", FormatUtils.formatPackQty(1, 10, "Strip"))
        assertEquals("7 Tabs", FormatUtils.formatPackQty(7, 10, "Strip"))

        assertEquals("919876543210", FormatUtils.normalizeIndianPhone("9876543210"))
        assertEquals("919876543210", FormatUtils.normalizeIndianPhone("+91 98765-43210"))
        assertEquals("919876543210", FormatUtils.normalizeIndianPhone("09876543210"))
        assertNull(FormatUtils.normalizeIndianPhone("12345"))

        val exp = FormatUtils.parseExpiryToMillis("09/2027")
        assertNotNull(exp)
        assertEquals("09/27", exp!!.second)
        assertNull(FormatUtils.parseExpiryToMillis("15/27"))
    }

    @Test
    fun testThermalReceiptFormattingRespectsWidth() {
        val store = StoreProfile(storeName = "Arogya Medical", phone = "9876543210", gstin = "29ABCDE1234F1Z5")
        val inv = SaleInvoiceEntity(
            id = 1, invoiceNumber = "MSP-1001", customerName = "Walk-in",
            invoiceDateMillis = System.currentTimeMillis(),
            subTotal = 100.0, discountAmount = 5.0, taxableAmount = 84.82,
            cgstAmount = 5.09, sgstAmount = 5.09, gstAmount = 10.18,
            roundOff = 0.0, totalAmount = 95.0, paidAmount = 95.0,
            paymentMode = "UPI", paymentStatus = "PAID",
            totalCostAmount = 70.0, grossProfitAmount = 25.0
        )
        val items = listOf(
            SaleItemEntity(
                saleInvoiceId = 1, productId = 1, productName = "Dolo 650",
                hsnCode = "3004", batchId = 1, batchNumber = "DL01", expiryLabel = "08/28",
                qtyUnits = 30, unitsPerPack = 15, packUnit = "Strip",
                mrpPerPack = 34.0, saleRatePerPack = 34.0, costPerUnitSnapshot = 1.5,
                discountPercent = 0.0, gstPercent = 12.0, taxableAmount = 60.71,
                gstAmount = 7.29, lineTotal = 68.0, lineProfit = 23.0
            )
        )
        val receipt = ThermalReceiptFormatter.formatReceipt(store, inv, items, widthCols = 32)
        assertTrue(receipt.contains("AROGYA MEDICAL"))
        assertTrue(receipt.contains("MSP-1001"))
        assertTrue(receipt.contains("Dolo 650"))
        assertTrue(receipt.contains("95.00"))
        assertTrue(receipt.lines().all { it.length <= 32 })
    }

    @Test
    fun testUpiUriBuilder() {
        val uri = UpiQrGenerator.buildUpiUri("arogya@upi", "Arogya Medical", 245.5, "Bill MSP-1002")
        assertTrue(uri.startsWith("upi://pay?pa=arogya@upi&"))
        assertTrue(uri.contains("am=245.50"))
        assertTrue(uri.contains("cu=INR"))
    }

    @Test
    fun testLiveOrderTaraMedicosPdfInvoice() {
        val bill = """
            TARA MEDICOS WELLNESS
            PVT LTD
            C-1/5, PHASE 2
            TRANSPORT NAGAR
            LUCKNOW (UP),226012
            GSTIN: 09AAGCT7151E1Z9
            INVOICE COPY | Credit
            Invoice No: | 260007300132040 | Order No: 260008300135025
            Invoice Date: | 2026-12-14 | Order Date: 2026-12-14
            Party Name: | VINAYAK MEDICAL STORE
            SI | Qty | Free | Mfr | Pack | Product Name | Batch | Exp | HSN | M.R.P | Rate | Dis | SGST | Value | CGST | Value | IGST | Value | Amount
            1 | 1 | 0 | CIPLA-CIPLA VITALIS 3 | 10S | FENOLIP-145MG. | 6SN2044 | 2028-08-31 | 30049099 | 293.37 | 223.52 | 5.00 | 2.50 | 5.31 | 2.50 | 5.31 | 0.00 | 0.00 | 223.52
            2 | 3 | 0 | GSK-DERMA CTT | 1*20GM | BETNOVATE GM SKIN
            CREAM
            6D9M | 2027-10-01 | 30043200 | 46.63 | 35.53 | 5.00 | 2.50 | 2.53 | 2.50 | 2.53 | 0.00 | 0.00 | 106.59
            3 | 1 | 0 | TORRENT-PRIMA | 1*10CAP. | NEXPRO-L CAP. | OHE6N017 | 2028-04-30 | 30049039 | 324.70 | 247.39 | 5.00 | 2.50 | 5.88 | 2.50 | 5.88 | 0.00 | 0.00 | 247.39
            4 | 2 | 0 | ARISTO-MF 3 | 10 TAB | URIHOLD S 25MG TAB | MT262365 | 2028-04-30 | 30049029 | 200.00 | 152.38 | 5.00 | 2.50 | 7.24 | 2.50 | 7.24 | 0.00 | 0.00 | 304.76
            5 | 1 | 0 | USV-CONQUER | 1*10TAB | PIOZ 30MG | 48021662 | 2028-07-31 | 30049099 | 135.75 | 103.43 | 5.00 | 2.50 | 2.46 | 2.50 | 2.46 | 0.00 | 0.00 | 103.43
            CLASS | TOTAL | SCHEME | DISCOUNT | SGST | CGST | IGST | TOTAL GST
            GST 5.00% : | 936.40 | 0.00 | 49.29 | 23.42 | 23.42 | 0.00 | 46.84
            For TARA MEDICOS WELLNESS PVT LTD
            GRAND TOTAL : | 983.00
        """.trimIndent()

        // Test 2: also ensure a wrapped continuation line right AFTER an item row merges cleanly
        val billWrapped = bill.replace(
            "BETNOVATE GM SKIN\nCREAM\n6D9M",
            "BETNOVATE GM SKIN | 6D9M"
        )
        val draft = BillOcrParser.parse(billWrapped)
        assertEquals("TARA MEDICOS WELLNESS PVT LTD", draft.supplierName)
        assertEquals("09AAGCT7151E1Z9", draft.supplierGstin)
        assertEquals("260007300132040", draft.invoiceNumber)
        assertEquals(5, draft.items.size)

        val f = draft.items[0]
        assertEquals("FENOLIP-145MG", f.productName)
        assertEquals(1, f.qtyPacks)
        assertEquals(0, f.freePacks)
        assertEquals("6SN2044", f.batchNumber)
        assertEquals("08/28", f.expiryLabel)
        assertEquals("30049099", f.hsnCode)
        assertEquals(293.37, f.mrpPerPack, 0.01)
        assertEquals(223.52, f.ptrPerPack, 0.01)
        assertEquals(5.0, f.discountPercent, 0.01)
        assertEquals(5.0, f.gstPercent, 0.01)

        val b4 = draft.items[3]
        assertEquals("URIHOLD S 25MG TAB", b4.productName)
        assertEquals(2, b4.qtyPacks)
        assertEquals("MT262365", b4.batchNumber)
        assertEquals("04/28", b4.expiryLabel)
        assertEquals(200.00, b4.mrpPerPack, 0.01)
        assertEquals(152.38, b4.ptrPerPack, 0.01)

        val grandTotal = kotlin.math.round(draft.items.sumOf { it.lineTotal })
        assertEquals(983.0, grandTotal, 0.01)
    }

    @Test
    fun testPdfBoxSpaceDelimitedLiveOrderAndOtyHeader() {
        val pdfText = """
            TARA MEDICOS WELLNESS
            PVT LTD
            GSTIN: 09AAGCT7151E1Z9
            Invoice No: 260007300132040 Order No: 260008300135025
            Invoice Date: 2026-12-14 Order Date: 2026-12-14
            Party Name: VINAYAK MEDICAL STORE
            SI Oty Free Mfr Pack Product Name Batch Exp HSN M.R.P Rate Dis SGST Value CGST Value IGST Value Amount
            1 1 0 CIPLA-CIPLA VITALIS 3 10S FENOLIP-145MG. 6SN2044 2028-08-31 30049099 293.37 223.52 5.00 2.50 5.31 2.50 5.31 0.00 0.00 223.52
            2 3 0 GSK-DERMA CTT 1*20GM BETNOVATE GM SKIN CREAM 6D9M 2027-10-01 30043200 46.63 35.53 5.00 2.50 2.53 2.50 2.53 0.00 0.00 106.59
            3 1 0 TORRENT-PRIMA 1*10CAP. NEXPRO-L CAP. OHE6N017 2028-04-30 30049039 324.70 247.39 5.00 2.50 5.88 2.50 5.88 0.00 0.00 247.39
            4 2 0 ARISTO-MF 3 10 TAB URIHOLD S 25MG TAB MT262365 2028-04-30 30049029 200.00 152.38 5.00 2.50 7.24 2.50 7.24 0.00 0.00 304.76
            5 1 0 USV-CONQUER 1*10TAB PIOZ 30MG 48021662 2028-07-31 30049099 135.75 103.43 5.00 2.50 2.46 2.50 2.46 0.00 0.00 103.43
            GST 5.00% : 936.40 0.00 49.29 23.42 23.42 0.00 46.84
            For TARA MEDICOS WELLNESS PVT LTD
            GRAND TOTAL : 983.00
        """.trimIndent()

        val draft = BillOcrParser.parse(pdfText)
        assertEquals("TARA MEDICOS WELLNESS PVT LTD", draft.supplierName)
        assertEquals("260007300132040", draft.invoiceNumber)
        assertEquals("09AAGCT7151E1Z9", draft.supplierGstin)
        assertEquals(5, draft.items.size)
        assertEquals("BETNOVATE GM SKIN CREAM", draft.items[1].productName)
        assertEquals("6D9M", draft.items[1].batchNumber)
        assertEquals("10/27", draft.items[1].expiryLabel)
        assertEquals(5.0, draft.items[1].gstPercent, 0.01)
        assertEquals(983.0, kotlin.math.round(draft.items.sumOf { it.lineTotal }), 0.01)
    }

    @Test
    fun testFormatUtilsThreadSafetyAndCsvEscaping() {
        val pool = java.util.concurrent.Executors.newFixedThreadPool(6)
        val errors = java.util.concurrent.CopyOnWriteArrayList<Throwable>()
        val futures = (1..60).map { i ->
            pool.submit {
                try {
                    val millis = 1765670400000L + (i * 86_400_000L)
                    assertTrue(FormatUtils.formatInr(1234.56 + i).isNotBlank())
                    assertTrue(FormatUtils.formatDate(millis).isNotBlank())
                    assertTrue(FormatUtils.formatIsoDayKey(millis).matches(Regex("""\d{4}-\d{2}-\d{2}""")))
                } catch (t: Throwable) {
                    errors.add(t)
                }
            }
        }
        futures.forEach { it.get() }
        pool.shutdown()
        assertTrue("Thread safety errors: $errors", errors.isEmpty())

        assertEquals("'=CMD|'/C calc'!A0", FormatUtils.csvEscape("=CMD|'/C calc'!A0"))
        assertEquals("'+100", FormatUtils.csvEscape("+100"))
        assertEquals("\"'@SUM(A1:A2),test\"", FormatUtils.csvEscape("@SUM(A1:A2),test"))
        assertEquals("\"Dolo \"\"650\"\" mg\"", FormatUtils.csvEscape("Dolo \"650\" mg"))
        assertEquals("line1 line2", FormatUtils.csvEscape("line1\nline2"))
    }

    @Test
    fun testExtraDiscountProportionalGstBreakdownMatchesTotals() {
        val prod1 = com.medstock.pro.data.local.entity.ProductEntity(
            id = 1, name = "Dolo 650", hsnCode = "3004", gstPercent = 12.0, packUnit = "Strip", unitsPerPack = 10
        )
        val batch1 = com.medstock.pro.data.local.entity.BatchEntity(
            id = 10, productId = 1, batchNumber = "B1", expiryDateMillis = 1900000000000L,
            expiryLabel = "03/30", quantityUnits = 100, purchaseRatePerPack = 20.0,
            mrpPerPack = 34.0, saleRatePerPack = 34.0, gstPercent = 12.0
        )
        val prod2 = com.medstock.pro.data.local.entity.ProductEntity(
            id = 2, name = "Nivea Cream", hsnCode = "3304", gstPercent = 18.0, packUnit = "Piece", unitsPerPack = 1
        )
        val batch2 = com.medstock.pro.data.local.entity.BatchEntity(
            id = 20, productId = 2, batchNumber = "N1", expiryDateMillis = 1900000000000L,
            expiryLabel = "03/30", quantityUnits = 50, purchaseRatePerPack = 120.0,
            mrpPerPack = 200.0, saleRatePerPack = 200.0, gstPercent = 18.0
        )
        val cart = listOf(
            com.medstock.pro.data.model.CartItem(prod1, batch1, qtyUnits = 20), // 68.00
            com.medstock.pro.data.model.CartItem(prod2, batch2, qtyUnits = 1)   // 200.00
        )
        val breakdown = com.medstock.pro.data.repository.PharmacyRepository.computeSaleBreakdown(cart, extraDiscountAmount = 20.0)
        // Raw net should equal 248.00 (268 - 20)
        assertEquals(248.0, breakdown.grandTotal, 0.01)
        assertEquals(20.0, breakdown.totalDiscount, 0.01)
        // Taxable + GST must equal exact discounted net total (not pre-discount!)
        assertEquals(248.0, breakdown.taxableTotal + breakdown.gstTotal, 0.02)
        assertEquals(breakdown.gstTotal, breakdown.cgstTotal + breakdown.sgstTotal, 0.01)
        // Each line's taxable + gst matches its net discounted total
        breakdown.lines.forEach { line ->
            assertEquals(line.lineTotal, line.taxableAmount + line.gstAmount, 0.01)
        }
        // Invoice grossProfit matches summed line profits (plus roundOff)
        val summedLineProfit = breakdown.lines.sumOf { it.lineProfit }
        assertEquals(breakdown.grossProfit, summedLineProfit + breakdown.roundOff, 0.02)
    }

    @Test
    fun testInferNewSkuDefaultsAndHtmlEntitiesAndYearAgnosticInvoiceNo() {
        val cosmetic = com.medstock.pro.data.repository.PharmacyRepository.inferNewSkuDefaults("Nivea Soft Cream", "3004", 0.0)
        assertEquals("Skincare", cosmetic.category)
        assertEquals("3304", cosmetic.hsnCode)
        assertEquals(18.0, cosmetic.gstPercent, 0.01)
        assertEquals(1, cosmetic.unitsPerPack)

        val hsnCosmetic = com.medstock.pro.data.repository.PharmacyRepository.inferNewSkuDefaults("XYZ Glow", "33049990", 0.0)
        assertEquals("Cosmetics", hsnCosmetic.category)
        assertEquals("Piece", hsnCosmetic.packUnit)
        assertEquals(1, hsnCosmetic.unitsPerPack)

        val med = com.medstock.pro.data.repository.PharmacyRepository.inferNewSkuDefaults("Pan 40", "3004", 12.0)
        assertEquals("Tablet", med.category)
        assertEquals("Strip", med.packUnit)
        assertEquals(10, med.unitsPerPack)

        assertEquals("Johnson & Johnson <\"Baby\"> 'Soap'", BillFileImporter.decodeHtmlEntities("Johnson &amp; Johnson &lt;&quot;Baby&quot;&gt; &#39;Soap&#39;"))
        assertEquals("₹250", BillFileImporter.decodeHtmlEntities("&#8377;250"))

        val futureBill = """
            ALPHA PHARMA DISTRIBUTORS
            Invoice No: 2028-01-15
            Invoice No: AP-2028-441
            1 Dolo 650 3004 DL28 08/29 10 0 21.50 34.00 12%
        """.trimIndent()
        val parsedFuture = BillOcrParser.parse(futureBill)
        assertEquals("AP-2028-441", parsedFuture.invoiceNumber)
    }

    @Test
    fun testA3GstSplitRoundingMatchesSummaryAndShortDateParsing() {
        val prod = com.medstock.pro.data.local.entity.ProductEntity(
            id = 1, name = "FENOLIP-145MG", hsnCode = "30049099", gstPercent = 5.0, packUnit = "Strip", unitsPerPack = 10
        )
        val batch = com.medstock.pro.data.local.entity.BatchEntity(
            id = 1, productId = 1, batchNumber = "6SN2044", expiryDateMillis = 1900000000000L,
            expiryLabel = "08/28", quantityUnits = 50, purchaseRatePerPack = 223.52,
            mrpPerPack = 293.37, saleRatePerPack = 293.37, gstPercent = 5.0
        )
        val cart = listOf(com.medstock.pro.data.model.CartItem(prod, batch, qtyUnits = 10))
        val breakdown = com.medstock.pro.data.repository.PharmacyRepository.computeSaleBreakdown(cart, 0.0)
        assertEquals(293.37, breakdown.subTotal, 0.001)
        assertEquals(279.40, breakdown.taxableTotal, 0.001)
        assertEquals(13.97, breakdown.gstTotal, 0.001)
        assertEquals(293.00, breakdown.grandTotal, 0.001)
        assertEquals(-0.37, breakdown.roundOff, 0.001)

        // Row CGST + SGST must match summary CGST & SGST identically!
        val lineCgst = FormatUtils.round2(breakdown.lines[0].gstAmount / 2.0)
        val lineSgst = FormatUtils.round2(breakdown.lines[0].gstAmount - lineCgst)
        assertEquals(breakdown.cgstTotal, lineCgst, 0.001)
        assertEquals(breakdown.sgstTotal, lineSgst, 0.001)
        assertEquals(13.97, lineCgst + lineSgst, 0.001)

        // Date parsing validation
        val parsedDate = FormatUtils.parseShortDateToMillis("29/12/2026")
        assertNotNull(parsedDate)
        assertEquals("29/12/2026", FormatUtils.formatShortDate(parsedDate!!))
        assertNull(FormatUtils.parseShortDateToMillis("31/02/2026"))
    }

    @Test
    fun testMissingRateCartItemApproxProfitModes() {
        val zeroProd = com.medstock.pro.data.local.entity.ProductEntity(
            id = 5, name = "New Medicine", hsnCode = "3004", gstPercent = 12.0, packUnit = "Strip", unitsPerPack = 10
        )
        val zeroBatch = com.medstock.pro.data.local.entity.BatchEntity(
            id = 50, productId = 5, batchNumber = "B1", expiryDateMillis = 1900000000000L,
            expiryLabel = "12/28", quantityUnits = 30, purchaseRatePerPack = 0.0,
            mrpPerPack = 0.0, saleRatePerPack = 0.0, gstPercent = 12.0
        )

        // 1. Patent / Branded default estimate (20% margin) when user enters MRP ₹100
        val patentItem = com.medstock.pro.data.model.CartItem(
            product = zeroProd, batch = zeroBatch, qtyUnits = 10,
            overrideSaleRatePerPack = 100.0,
            costSource = com.medstock.pro.data.model.CartItem.COST_PATENT_EST,
            estimatedMarginPercent = 20.0
        )
        assertEquals(100.0, patentItem.lineTotalInclusive, 0.01)
        assertEquals(80.0, patentItem.lineCost, 0.01)
        assertEquals(20.0, patentItem.lineProfit, 0.01)
        assertTrue(patentItem.isEstimatedProfit)

        // 2. Generic estimate (45% margin)
        val genericItem = patentItem.copy(
            costSource = com.medstock.pro.data.model.CartItem.COST_GENERIC_EST,
            estimatedMarginPercent = 45.0
        )
        assertEquals(55.0, genericItem.lineCost, 0.01)
        assertEquals(45.0, genericItem.lineProfit, 0.01)
        assertTrue(genericItem.isEstimatedProfit)

        // 3. Uploaded purchase bill history override (PTR ₹60 incl GST = ₹6.00/unit)
        val billHistItem = patentItem.copy(
            overrideCostPerUnit = 6.0,
            costSource = com.medstock.pro.data.model.CartItem.COST_BILL_HISTORY
        )
        assertEquals(60.0, billHistItem.lineCost, 0.01)
        assertEquals(40.0, billHistItem.lineProfit, 0.01)
        assertFalse(billHistItem.isEstimatedProfit)
    }

    @Test
    fun testOrasepGelFrontAndShiftedBackSpatialParsingAndMerge() {
        // Real Photo 1: Front of Orasep Gel — largest text at top is the salt composition!
        val frontTokens = listOf(
            OcrToken("Tannic Acid", left = 40, top = 40, right = 340, bottom = 95, blockIndex = 0),
            OcrToken("and Choline", left = 40, top = 100, right = 340, bottom = 155, blockIndex = 0),
            OcrToken("Salicylate Gel", left = 40, top = 160, right = 350, bottom = 215, blockIndex = 0),
            OcrToken("Orasep®", left = 45, top = 260, right = 360, bottom = 330, blockIndex = 1),
            OcrToken("GEL", left = 240, top = 345, right = 340, bottom = 375, blockIndex = 2),
            OcrToken("PAIN RELIEVER + ASTRINGENT", left = 30, top = 620, right = 360, bottom = 642, blockIndex = 3),
            OcrToken("For local application in the Mouth only", left = 30, top = 646, right = 360, bottom = 665, blockIndex = 3),
            OcrToken("ELAN", left = 190, top = 710, right = 290, bottom = 738, blockIndex = 4),
            OcrToken("PHARMA", left = 190, top = 742, right = 320, bottom = 768, blockIndex = 4)
        )
        val front = ProductLabelOcrParser.parseTokens(frontTokens)
        assertEquals("Orasep Gel", front.suggestedName)
        assertEquals(FieldConfidence.HIGH, front.nameConfidence)
        assertNotNull(front.genericName)
        assertTrue(front.genericName!!.contains("Tannic Acid", ignoreCase = true))
        assertTrue(front.genericName!!.contains("Choline Salicylate", ignoreCase = true))
        assertFalse(front.genericName!!.contains("Orasep", ignoreCase = true))
        assertEquals("Gel", front.dosageForm)
        assertEquals("Gel", front.suggestedCategory)
        assertEquals("Tube", front.suggestedPackUnit)
        assertNull(front.mrp)
        assertNull(front.expiryLabel)

        // Real Photo 2: Back of Orasep Gel — dot-matrix values shifted UP ~1 row relative to pre-printed labels!
        val backTokens = listOf(
            OcrToken("Orasep®", left = 50, top = 20, right = 320, bottom = 75, blockIndex = 0),
            OcrToken("GEL", left = 260, top = 80, right = 330, bottom = 104, blockIndex = 0),
            OcrToken("Indications:", left = 40, top = 120, right = 160, bottom = 140, blockIndex = 1),
            OcrToken("Stomatitis, Glossitis, Tooth Pain,", left = 40, top = 145, right = 320, bottom = 165, blockIndex = 1),
            OcrToken("FOR EXTERNAL USE ONLY", left = 40, top = 210, right = 280, bottom = 232, blockIndex = 2),
            OcrToken("Mfg. Lic. No. KTK/25A/583/2005", left = 40, top = 260, right = 320, bottom = 282, blockIndex = 3),
            OcrToken("Batch No.", left = 40, top = 330, right = 140, bottom = 354, blockIndex = 4),
            OcrToken("OG2605", left = 160, top = 325, right = 290, bottom = 355, blockIndex = 4),
            OcrToken("Mfg. Date", left = 40, top = 380, right = 140, bottom = 404, blockIndex = 5),
            OcrToken("07/26", left = 185, top = 368, right = 295, bottom = 398, blockIndex = 5),
            OcrToken("06/28", left = 185, top = 406, right = 295, bottom = 436, blockIndex = 6),
            OcrToken("Expiry Date", left = 40, top = 435, right = 155, bottom = 459, blockIndex = 7),
            OcrToken("123.00", left = 178, top = 442, right = 305, bottom = 472, blockIndex = 7),
            OcrToken("M.R.P. ₹", left = 40, top = 490, right = 135, bottom = 514, blockIndex = 8),
            OcrToken("(Incl. of all Taxes)", left = 40, top = 518, right = 185, bottom = 536, blockIndex = 8),
            OcrToken("Manufactured in India by :", left = 40, top = 570, right = 270, bottom = 592, blockIndex = 9),
            OcrToken("ELAN PHARMA", left = 40, top = 598, right = 240, bottom = 622, blockIndex = 9),
            OcrToken("(INDIA) PVT. LTD.", left = 40, top = 626, right = 260, bottom = 650, blockIndex = 9),
            OcrToken("Deonar, Mumbai - 400 088", left = 40, top = 675, right = 290, bottom = 695, blockIndex = 10)
        )
        val back = ProductLabelOcrParser.parseTokens(backTokens)
        assertEquals("Orasep Gel", back.suggestedName)
        assertEquals("OG2605", back.batchNumber)
        assertEquals(FieldConfidence.HIGH, back.batchConfidence)
        assertEquals("07/26", back.mfgLabel)
        assertEquals(FieldConfidence.HIGH, back.mfgConfidence)
        assertEquals("06/28", back.expiryLabel)
        assertEquals(FieldConfidence.HIGH, back.expiryConfidence)
        assertFalse(back.expiryIsCalculated)
        assertEquals(123.00, back.mrp!!, 0.01)
        assertEquals(FieldConfidence.HIGH, back.mrpConfidence)
        assertTrue(back.manufacturer!!.contains("ELAN PHARMA", ignoreCase = true))

        // Multi-photo merge combines Front salt + Back stamped batch/MFG/EXP/MRP/company
        val merged = front.mergeWith(back)
        assertEquals("Orasep Gel", merged.suggestedName)
        assertTrue(merged.genericName!!.contains("Tannic Acid", ignoreCase = true))
        assertTrue(merged.manufacturer!!.contains("ELAN PHARMA", ignoreCase = true))
        assertEquals("OG2605", merged.batchNumber)
        assertEquals("07/26", merged.mfgLabel)
        assertEquals("06/28", merged.expiryLabel)
        assertEquals(123.00, merged.mrp!!, 0.01)
        assertFalse("Complete high-confidence pack should NOT force online lookup", merged.shouldVerifyOnline())
    }

    @Test
    fun testAutoCalculateExpiryFromValidityFormatsAndNoFabrication() {
        val c1 = ProductLabelOcrParser.parse("MFG Date: 08/2025\nEXP: 24 Months from MFG")
        assertEquals("08/25", c1.mfgLabel)
        assertEquals("08/27", c1.expiryLabel)
        assertTrue(c1.expiryIsCalculated)
        assertEquals(24, c1.validityMonths)

        val c2 = ProductLabelOcrParser.parse("MFD: 03/2026\nBest Before: 2 Years from Manufacturing Date")
        assertEquals("03/26", c2.mfgLabel)
        assertEquals("03/28", c2.expiryLabel)
        assertTrue(c2.expiryIsCalculated)
        assertEquals(24, c2.validityMonths)

        val c3 = ProductLabelOcrParser.parse("DOM 05/2025\nUse Within: 18 Months from MFD")
        assertEquals("05/25", c3.mfgLabel)
        assertEquals("11/26", c3.expiryLabel)
        assertTrue(c3.expiryIsCalculated)
        assertEquals(18, c3.validityMonths)

        val c4 = ProductLabelOcrParser.parse("MFG: 01/2025\nExpiry: 36 Months from the Date of Manufacture")
        assertEquals("01/25", c4.mfgLabel)
        assertEquals("01/28", c4.expiryLabel)
        assertTrue(c4.expiryIsCalculated)
        assertEquals(36, c4.validityMonths)

        // Missing MFG with validity period → MUST NEVER fabricate EXP!
        val missingMfg = ProductLabelOcrParser.parse("Best Before: 24 Months from MFG")
        assertNull(missingMfg.mfgLabel)
        assertNull(missingMfg.expiryLabel)
        assertFalse(missingMfg.expiryIsCalculated)
        assertEquals(24, missingMfg.validityMonths)

        // Cross-side merge: front has validity only, back has MFG only → calculates EXP automatically!
        val backMfgOnly = ProductLabelOcrParser.parse("MFG 08/2025\nBatch AB123")
        val mergedAutoExp = missingMfg.mergeWith(backMfgOnly)
        assertEquals("08/25", mergedAutoExp.mfgLabel)
        assertEquals("08/27", mergedAutoExp.expiryLabel)
        assertTrue(mergedAutoExp.expiryIsCalculated)

        // Manual input helper
        assertEquals(24, ProductLabelOcrParser.parseValidityInputMonths("24 mo"))
        assertEquals(24, ProductLabelOcrParser.parseValidityInputMonths("2 years"))
        assertEquals(18, ProductLabelOcrParser.parseValidityInputMonths("18"))
        assertNull(ProductLabelOcrParser.parseValidityInputMonths("abc"))
    }

    @Test
    fun testConfidenceGatingAndOnlineVerificationTrigger() {
        val noisy = ProductLabelOcrParser.parse("blurred label 400088 Mfg. Lic. No. KTK/25A/583/2005")
        assertNull(noisy.mrp)
        assertNull(noisy.batchNumber)
        assertNull(noisy.mfgLabel)
        assertNull(noisy.expiryLabel)
        assertEquals(FieldConfidence.LOW, noisy.mrpConfidence)
        assertEquals(FieldConfidence.LOW, noisy.batchConfidence)
        assertEquals(FieldConfidence.LOW, noisy.expiryConfidence)
        assertTrue(noisy.shouldVerifyOnline())

        // Packaging-first online merge MUST NOT overwrite physical MRP/Batch/MFG/EXP
        val pack = ParsedProductLabel(
            mrp = 123.00,
            mrpConfidence = FieldConfidence.HIGH,
            batchNumber = "OG2605",
            batchConfidence = FieldConfidence.HIGH,
            mfgLabel = "07/26",
            mfgConfidence = FieldConfidence.HIGH,
            expiryLabel = "06/28",
            expiryConfidence = FieldConfidence.HIGH,
            suggestedName = "Orasep Gel",
            nameConfidence = FieldConfidence.HIGH
        )
        val online = OnlineVerificationResult(
            sourceName = "RxNorm",
            productName = "Different Online Name",
            genericName = "Tannic Acid + Choline Salicylate",
            manufacturer = "Elan Pharma",
            dosageForm = "Gel"
        )
        val merged = OnlineProductVerifier.mergePackagingFirst(pack, online)
        assertEquals("Orasep Gel", merged.suggestedName) // packaging wins!
        assertEquals(123.00, merged.mrp!!, 0.01)
        assertEquals("OG2605", merged.batchNumber)
        assertEquals("07/26", merged.mfgLabel)
        assertEquals("06/28", merged.expiryLabel)
        assertEquals("Tannic Acid + Choline Salicylate", merged.genericName) // filled missing salt!
        assertEquals("Elan Pharma", merged.manufacturer) // filled missing manufacturer!
        assertEquals("RxNorm", merged.onlineVerifiedSource)
    }

    @Test
    fun testBillOcrParserMargBusyPlusFreeMonthExpiryAndMissingExp() {
        val messyBill = """
            CITY PHARMA AGENCIES
            GSTIN: 09ABCDE1234F1Z5
            TAX INVOICE
            Bill No: CP-2026-441
            Bill Date: 14 Dec 2026
            S.No Item Name HSN Batch Exp Qty Rate MRP Amount GST
            1 Dolo-650 3OO4 DL99A AUG-28 10+2 21.50 34.00 215.00 12%
            2 Pan D Capsule 3004 PD44X O8/28 5+1 145,50 199.00 727.50 12%
            3 Nivea Soft Cream 33O4 NV22 10 162.00 235.00 1620.00 18%
            4 Refresh Tears Drops 3004 RT11 Nov 2027 4 118.00 158.00 472.00 12%
            Grand Total 3034.50
        """.trimIndent()

        val existing = listOf(10L to "Dolo 650 Tablets 15's", 20L to "Pan-D Capsule")
        val draft = BillOcrParser.parse(messyBill, existing)

        assertEquals("CP-2026-441", draft.invoiceNumber)
        assertTrue(draft.supplierName.contains("CITY PHARMA", ignoreCase = true))
        assertEquals(4, draft.items.size)

        val d = draft.items[0]
        assertEquals("3004", d.hsnCode) // repaired from 3OO4!
        assertEquals("08/28", d.expiryLabel) // month-name AUG-28!
        assertEquals(10, d.qtyPacks)
        assertEquals(2, d.freePacks) // 10+2!
        assertEquals(21.50, d.ptrPerPack, 0.01)
        assertEquals(34.00, d.mrpPerPack, 0.01)
        assertEquals(12.0, d.gstPercent, 0.01)

        val p = draft.items[1]
        assertEquals("08/28", p.expiryLabel) // repaired from O8/28!
        assertEquals(5, p.qtyPacks)
        assertEquals(1, p.freePacks) // 5+1!
        assertEquals(145.50, p.ptrPerPack, 0.01) // comma-decimal 145,50!
        assertEquals(20L, p.matchedProductId) // hyphen-safe match Pan D ↔ Pan-D Capsule!

        val cosmeticNoExp = draft.items[2]
        assertTrue(cosmeticNoExp.productName.contains("Nivea Soft Cream"))
        assertEquals("3304", cosmeticNoExp.hsnCode) // repaired from 33O4!
        assertEquals("", cosmeticNoExp.expiryLabel) // kept cleanly without fabricating fake EXP!
        assertEquals(18.0, cosmeticNoExp.gstPercent, 0.01)
        assertEquals(162.00, cosmeticNoExp.ptrPerPack, 0.01)
        assertEquals(235.00, cosmeticNoExp.mrpPerPack, 0.01)

        val rt = draft.items[3]
        assertEquals("11/27", rt.expiryLabel) // Nov 2027!
        assertEquals(118.00, rt.ptrPerPack, 0.01)
        assertEquals(158.00, rt.mrpPerPack, 0.01)
    }

    @Test
    fun testLocalWellSimplePdfInvoiceHelpers() {
        assertEquals("BILL OF SUPPLY", PdfInvoiceGenerator.invoiceTitle("", 0.0))
        assertEquals("BILL OF SUPPLY", PdfInvoiceGenerator.invoiceTitle("", 12.5))
        assertEquals("BILL OF SUPPLY", PdfInvoiceGenerator.invoiceTitle("09ABCDE1234F1Z5", 0.0))
        assertEquals("TAX INVOICE", PdfInvoiceGenerator.invoiceTitle("09ABCDE1234F1Z5", 13.97))

        assertEquals("1'S", PdfInvoiceGenerator.formatPackLabel(1, "Piece"))
        assertEquals("10'S", PdfInvoiceGenerator.formatPackLabel(10, "Strip"))
        assertEquals("15'S", PdfInvoiceGenerator.formatPackLabel(15, "Strip"))

        assertEquals("1", PdfInvoiceGenerator.formatSimpleQty(1, 1, "Bottle"))
        assertEquals("1", PdfInvoiceGenerator.formatSimpleQty(10, 10, "Strip"))
        assertEquals("2 Tabs", PdfInvoiceGenerator.formatSimpleQty(2, 10, "Strip"))
        assertEquals("1+3T", PdfInvoiceGenerator.formatSimpleQty(13, 10, "Strip"))

        assertEquals("-", PdfInvoiceGenerator.formatSimpleDisc(0.0))
        assertEquals("15%", PdfInvoiceGenerator.formatSimpleDisc(15.0))
        assertEquals("7.5%", PdfInvoiceGenerator.formatSimpleDisc(7.5))

        assertEquals("950.00/0.00", PdfInvoiceGenerator.formatPaidDue(950.0, 950.0))
        assertEquals("500.00/450.00", PdfInvoiceGenerator.formatPaidDue(950.0, 500.0))
    }
}

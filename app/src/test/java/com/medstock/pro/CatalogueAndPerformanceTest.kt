package com.medstock.pro

import com.medstock.pro.data.local.entity.CatalogueProductEntity
import com.medstock.pro.domain.util.*
import org.junit.Assert.*
import org.junit.Test

class CatalogueAndPerformanceTest {

    @Test
    fun testLruPreviewCacheHitEvictionAndInvalidation() {
        val cache = LruPreviewCache<Long, String>(maxEntries = 3)
        assertNull(cache.get(1L))
        cache.put(1L, "Bill-1")
        cache.put(2L, "Bill-2")
        cache.put(3L, "Bill-3")
        assertEquals(3, cache.size())

        // Touch 1L so 2L becomes least-recently-used
        assertEquals("Bill-1", cache.get(1L))
        cache.put(4L, "Bill-4")
        assertEquals(3, cache.size())
        assertNotNull(cache.get(1L))
        assertNull("LRU entry 2L should have been evicted", cache.get(2L))
        assertNotNull(cache.get(3L))
        assertNotNull(cache.get(4L))

        cache.remove(3L)
        assertNull(cache.get(3L))
        cache.clear()
        assertEquals(0, cache.size())
    }

    @Test
    fun testCustomColumnMappingAndAutoDetect() {
        val csv = """
            Medicine,Company,Salt,Packing,MRP,Category,RackHint
            Dolo 650 Tablet,Micro Labs,Paracetamol 650mg,15 Tabs,34.00,Tablet,A1
            Nivea Soft Cream 100 ml,Beiersdorf,Vitamin E + Jojoba Oil,100 ml,235.00,Skincare,C2
            Pan-D Capsule,Alkem,Pantoprazole + Domperidone,15 Caps,199.00,Capsule,B3
        """.trimIndent()

        val rows = BillFileImporter.parseDelimitedText(csv)
        val raw = CatalogueFileImporter.buildTabularRaw(rows, "master_list.csv", "CSV")
        val mapping = CatalogueFileImporter.autoDetectMapping(raw.headers)

        assertEquals(CatalogueField.PRODUCT_NAME, mapping.fieldFor(0))
        assertEquals(CatalogueField.MANUFACTURER, mapping.fieldFor(1))
        assertEquals(CatalogueField.COMPOSITION, mapping.fieldFor(2))
        assertEquals(CatalogueField.PACK_SIZE, mapping.fieldFor(3))
        assertEquals(CatalogueField.MRP, mapping.fieldFor(4))
        assertEquals(CatalogueField.CATEGORY, mapping.fieldFor(5))
        assertEquals(CatalogueField.IGNORE, mapping.fieldFor(6))

        val preview = CatalogueFileImporter.buildPreview(raw, mapping, emptyList(), emptyList())
        assertEquals(3, preview.totalDetected)
        assertEquals(3, preview.recognizedCount)
        assertEquals(0, preview.duplicateCount)
        assertEquals(listOf("RackHint"), preview.unrecognizedHeaders)
        assertTrue("Extra unmapped column should be preserved", preview.rows[0].extraInfo.contains("RackHint: A1"))
        assertEquals("Micro Labs", preview.rows[0].manufacturer)
        assertEquals(34.0, preview.rows[0].mrp, 0.001)
    }

    @Test
    fun testSmartDuplicateDetectionAgainstCatalogueAndActualStock() {
        val existingCat = listOf(
            CatalogueProductEntity(
                id = 10L,
                sourceImportId = 1L,
                name = "Dolo 650 Tablet",
                brandName = "Dolo",
                genericName = "Paracetamol 650mg",
                strength = "650 mg",
                packSize = "15's",
                manufacturer = "Micro Labs",
                mrp = 34.0
            )
        )
        val existingStock = listOf(
            ExistingStockSignature(productId = 99L, name = "Augmentin 625 Duo Tablet", barcode = "8901234567890")
        )

        val rows = listOf(
            listOf("Medicine", "Company", "Salt", "Packing", "MRP"),
            listOf("Dolo 650 Tablet", "Micro Labs", "Paracetamol 650mg", "15's", "34.00"), // dup in catalogue
            listOf("Augmentin 625 Duo Tablet", "GSK", "Amoxycillin + Clavulanic Acid", "10's", "204.00"), // already in stock
            listOf("Cetaphil Gentle Cleanser 125 ml", "Galderma", "", "125 ml", "399.00"), // new
            listOf("Cetaphil Gentle Cleanser 125 ml", "Galderma", "", "125 ml", "399.00")  // intra-file dup
        )

        val raw = CatalogueFileImporter.buildTabularRaw(rows, "dups.csv", "CSV")
        val mapping = CatalogueFileImporter.autoDetectMapping(raw.headers)
        val preview = CatalogueFileImporter.buildPreview(raw, mapping, existingCat, existingStock)

        assertEquals(4, preview.totalDetected)
        assertEquals(CatalogueRowStatus.DUPLICATE_CATALOGUE, preview.rows[0].status)
        assertEquals(10L, preview.rows[0].matchedCatalogueId)
        assertEquals(CatalogueRowStatus.ALREADY_IN_STOCK, preview.rows[1].status)
        assertEquals(99L, preview.rows[1].matchedInventoryProductId)
        assertEquals(CatalogueRowStatus.NEW, preview.rows[2].status)
        assertEquals(CatalogueRowStatus.DUPLICATE_CATALOGUE, preview.rows[3].status)
        assertEquals(2, preview.duplicateCount)
        assertEquals(1, preview.alreadyInStockCount)
    }

    @Test
    fun testPdfMedicineListAndHtmlXlsTableParsing() {
        val pdfText = """
            Page 1
            SR.NO Medicine Name
            1. Azithral 500 Tablet Rs. 132.50
            2. Orasep Oral Gel 15 g ₹95.00
            3. Allegra 120mg Strip 10's
            4. Himalaya Neem Face Wash 100 ml 145.00
            Printed on: 29/12/2026
        """.trimIndent()

        val rawPdf = CatalogueFileImporter.parseFreeTextToRaw(pdfText, "medicines.pdf", "PDF", isScanned = false)
        assertTrue("Expected >=4 parsed lines from PDF list, got ${rawPdf.rows.size}", rawPdf.rows.size >= 4)
        val pdfPreview = CatalogueFileImporter.buildPreview(rawPdf, CatalogueFileImporter.autoDetectMapping(rawPdf.headers), emptyList(), emptyList())
        assertEquals(132.50, pdfPreview.rows[0].mrp, 0.01)
        assertEquals("Gel", pdfPreview.rows[1].dosageForm)
        assertEquals("Skincare", pdfPreview.rows[3].category)

        val htmlXls = """
            <table>
              <tr><th>Item Name</th><th>Mfg</th><th>Salt</th><th>Pack</th><th>MRP</th></tr>
              <tr><td>Montair LC Tablet</td><td>Cipla</td><td>Montelukast + Levocetirizine</td><td>15's</td><td>215.00</td></tr>
              <tr><td>Shelcal 500 Tablet</td><td>Torrent</td><td>Calcium + Vitamin D3</td><td>15's</td><td>144.00</td></tr>
            </table>
        """.trimIndent()
        val htmlRows = BillFileImporter.parseHtmlTable(htmlXls)
        val rawHtml = CatalogueFileImporter.buildTabularRaw(htmlRows, "catalogue.xls", "XLS")
        val htmlPreview = CatalogueFileImporter.buildPreview(rawHtml, CatalogueFileImporter.autoDetectMapping(rawHtml.headers), emptyList(), emptyList())
        assertEquals(2, htmlPreview.totalDetected)
        assertEquals("Cipla", htmlPreview.rows[0].manufacturer)
        assertEquals(215.0, htmlPreview.rows[0].mrp, 0.001)
    }

    @Test
    fun testLarge2500RowCsvParseAndDuplicateDetectionSpeed() {
        val sb = StringBuilder()
        sb.appendLine("Medicine,Company,Salt,Packing,MRP,Category")
        for (i in 1..2500) {
            sb.appendLine("MedTestItem $i 500mg Tablet,PharmaCo ${i % 25},SaltComp ${i % 80},10's,${50 + (i % 400)}.00,Tablet")
        }
        val csv = sb.toString()

        val startMs = System.currentTimeMillis()
        val rows = BillFileImporter.parseDelimitedText(csv)
        val raw = CatalogueFileImporter.buildTabularRaw(rows, "bulk_2500.csv", "CSV")
        val mapping = CatalogueFileImporter.autoDetectMapping(raw.headers)
        val preview = CatalogueFileImporter.buildPreview(raw, mapping, emptyList(), emptyList())
        val elapsedMs = System.currentTimeMillis() - startMs

        println("MedStockPro Benchmark: 2,500-row CSV parse + mapping + O(N) dedup = ${elapsedMs} ms")
        assertEquals(2500, preview.totalDetected)
        assertEquals(2500, preview.recognizedCount)
        assertEquals(0, preview.duplicateCount)
        assertTrue("2,500-row parse+dedup should finish quickly (< 5000 ms), took ${elapsedMs} ms", elapsedMs < 5000L)
    }

    @Test
    fun testStrictSeparationAndIncompleteFlagging() {
        val raw = CatalogueFileImporter.buildTabularRaw(
            listOf(
                listOf("Medicine", "MRP"),
                listOf("Unverified Mystery Powder", "")
            ),
            "incomplete.csv",
            "CSV"
        )
        val preview = CatalogueFileImporter.buildPreview(raw, CatalogueFileImporter.autoDetectMapping(raw.headers), emptyList(), emptyList())
        assertEquals(1, preview.totalDetected)
        assertEquals(1, preview.incompleteCount)
        assertTrue(preview.rows[0].isIncomplete)
        assertEquals(0.0, preview.rows[0].mrp, 0.0)
        // Notice: CataloguePreviewRow has NO quantity/batch/expiry fields at all — impossible to create fake stock!
    }
}

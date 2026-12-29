package com.medstock.pro

import com.medstock.pro.data.local.entity.BatchEntity
import com.medstock.pro.data.local.entity.ProductEntity
import com.medstock.pro.data.local.entity.SaleInvoiceEntity
import com.medstock.pro.data.local.entity.SaleItemEntity
import com.medstock.pro.data.model.ProductWithBatches
import com.medstock.pro.data.model.PromiseOrderItem
import com.medstock.pro.domain.util.PharmacyProUtils
import org.junit.Assert.*
import org.junit.Test

class PharmacyProFeaturesTest {

    private fun samplePwb(
        id: Long,
        name: String,
        salt: String,
        qtyUnits: Int,
        ptr: Double,
        mrp: Double,
        schedule: String = "OTC"
    ): ProductWithBatches {
        val prod = ProductEntity(
            id = id,
            name = name,
            genericName = salt,
            manufacturer = "PharmaCo",
            category = "Tablet",
            hsnCode = "3004",
            gstPercent = 12.0,
            packUnit = "Strip",
            unitsPerPack = 10,
            scheduleType = schedule
        )
        val batches = if (qtyUnits > 0) listOf(
            BatchEntity(
                id = id * 10,
                productId = id,
                batchNumber = "B$id",
                expiryDateMillis = System.currentTimeMillis() + 86_400_000L * 180,
                expiryLabel = "12/27",
                quantityUnits = qtyUnits,
                purchaseRatePerPack = ptr,
                mrpPerPack = mrp,
                saleRatePerPack = mrp,
                gstPercent = 12.0
            )
        ) else emptyList()
        return ProductWithBatches(prod, batches)
    }

    @Test
    fun testSubstitutesFinderMatchesSameSaltPrioritizingInStockAndMargin() {
        val target = samplePwb(1, "Dolo 650", "Paracetamol IP 650mg", 0, 20.0, 34.0)
        val outOfStock = samplePwb(2, "Calpol 650", "Paracetamol IP 650mg", 0, 21.0, 34.0)
        val lowMargin = samplePwb(3, "Crocin 650", "Paracetamol 650mg", 20, 25.0, 32.0)
        val highMargin = samplePwb(4, "P-650 Generic", "Paracetamol 650mg", 30, 12.0, 30.0)
        val unrelated = samplePwb(5, "Pan-D", "Pantoprazole + Domperidone", 50, 120.0, 199.0)

        val subs = PharmacyProUtils.findSubstitutes(
            target.product,
            listOf(target, outOfStock, lowMargin, highMargin, unrelated)
        )
        assertEquals(3, subs.size)
        assertEquals("P-650 Generic", subs[0].pwb.product.name) // in-stock + highest margin (60%)
        assertEquals("Crocin 650", subs[1].pwb.product.name)
        assertEquals("Calpol 650", subs[2].pwb.product.name) // out-of-stock last
        assertTrue(subs[0].marginPercent > subs[1].marginPercent)
    }

    @Test
    fun testDaybookClosingIncludesCashUpiCardCreditAndCreditNotes() {
        val now = System.currentTimeMillis()
        fun inv(id: Long, no: String, total: Double, paid: Double, mode: String) = SaleInvoiceEntity(
            id = id, invoiceNumber = no, invoiceDateMillis = now,
            subTotal = total, discountAmount = 0.0, taxableAmount = total, cgstAmount = 0.0, sgstAmount = 0.0, gstAmount = 0.0,
            roundOff = 0.0, totalAmount = total, paidAmount = paid, paymentMode = mode,
            paymentStatus = if (paid >= total) "PAID" else "PARTIAL",
            totalCostAmount = 0.0, grossProfitAmount = 0.0
        )

        val sales = listOf(
            inv(1, "INV-1", 500.0, 500.0, "CASH"),
            inv(2, "INV-2", 800.0, 800.0, "UPI"),
            inv(3, "INV-3", 400.0, 400.0, "CARD"),
            inv(4, "INV-4", 1000.0, 300.0, "CREDIT"),
            inv(5, "CN-INV-1-123", -100.0, -100.0, "CASH")
        )
        val db = PharmacyProUtils.computeDaybook(sales)
        assertEquals(700.0, db.cashCollected, 0.01) // 500 + 300 partial credit - 100 cash return
        assertEquals(800.0, db.upiCollected, 0.01)
        assertEquals(400.0, db.cardCollected, 0.01)
        assertEquals(700.0, db.creditPending, 0.01)
        assertEquals(100.0, db.returnsAmount, 0.01)
        assertEquals(1900.0, db.totalCollected, 0.01)
        assertEquals(4, db.invoiceCount)
        assertEquals(1, db.returnCount)
    }

    @Test
    fun testGstr1SlabsHsnSummaryAndNegativeReturnAdjustment() {
        val items = listOf(
            SaleItemEntity(1, 1, 1, "Dolo 650", "3004", 10, "B1", "12/27", 10, 10, "Strip", 112.0, 112.0, 6.0, 0.0, 12.0, 100.0, 12.0, 112.0, 52.0),
            SaleItemEntity(2, 2, 1, "Dolo 650", "3004", 10, "B1", "12/27", -2, 10, "Strip", 112.0, 112.0, 6.0, 0.0, 12.0, -20.0, -2.4, -22.4, -10.4),
            SaleItemEntity(3, 1, 2, "Face Wash", "3304", 20, "B2", "12/27", 1, 1, "Tube", 118.0, 118.0, 80.0, 0.0, 18.0, 100.0, 18.0, 118.0, 38.0)
        )
        val slabs = PharmacyProUtils.computeGstSlabs(items, setOf(1L, 2L))
        assertEquals(2, slabs.size)
        val slab12 = slabs.first { it.gstPercent == 12.0 }
        assertEquals(80.0, slab12.taxableAmount, 0.01)
        assertEquals(9.6, slab12.totalGst, 0.01)
        assertEquals(4.8, slab12.cgstAmount, 0.01)

        val hsn = PharmacyProUtils.computeHsnSummary(items, setOf(1L, 2L))
        assertEquals(2, hsn.size)
        val hsn3004 = hsn.first { it.hsnCode == "3004" }
        assertEquals(8, hsn3004.totalUnits)

        val csv = PharmacyProUtils.buildGstr1Csv(slabs, hsn)
        assertTrue(csv.contains("GSTR-1 RATE-WISE SUMMARY"))
        assertTrue(csv.contains("HSN-WISE SUMMARY"))
        assertTrue(csv.contains("3004"))
        assertTrue(csv.contains("3304"))
    }

    @Test
    fun testScheduleHRegisterExcludesOtcAndReturns() {
        val now = System.currentTimeMillis()
        val products = mapOf(
            1L to samplePwb(1, "Azithral 500", "Azithromycin", 10, 80.0, 132.0, schedule = "H").product,
            2L to samplePwb(2, "Dolo 650", "Paracetamol", 10, 20.0, 34.0, schedule = "OTC").product
        )
        val sales = listOf(
            SaleInvoiceEntity(1, "INV-1", null, "Rahul", "9876543210", "Dr. Verma", now, 100.0, 0.0, 90.0, 5.0, 5.0, 10.0, 0.0, 100.0, 100.0, "CASH", "PAID", 60.0, 40.0),
            SaleInvoiceEntity(2, "CN-INV-1-10", null, "Rahul", "9876543210", "Dr. Verma", now, -100.0, 0.0, -90.0, -5.0, -5.0, -10.0, 0.0, -100.0, -100.0, "CASH", "PAID", -60.0, -40.0)
        )
        val items = listOf(
            SaleItemEntity(1, 1, 1, "Azithral 500", "3004", 10, "AZ1", "09/27", 5, 5, "Strip", 132.0, 132.0, 16.0, 0.0, 12.0, 117.8, 14.2, 132.0, 52.0),
            SaleItemEntity(2, 1, 2, "Dolo 650", "3004", 20, "DL1", "09/27", 15, 15, "Strip", 34.0, 34.0, 1.3, 0.0, 12.0, 30.3, 3.7, 34.0, 14.5),
            SaleItemEntity(3, 2, 1, "Azithral 500", "3004", 10, "AZ1", "09/27", -5, 5, "Strip", 132.0, 132.0, 16.0, 0.0, 12.0, -117.8, -14.2, -132.0, -52.0)
        )

        val reg = PharmacyProUtils.buildScheduleRegister(sales, items, products)
        assertEquals(1, reg.size)
        assertEquals("H", reg[0].scheduleType)
        assertEquals("Dr. Verma", reg[0].doctorName)
        val csv = PharmacyProUtils.buildScheduleRegisterCsv(reg)
        assertTrue(csv.contains("Sch H"))
        assertTrue(csv.contains("Azithral 500"))
    }

    @Test
    fun testWhatsAppReminderAndAutoPoText() {
        val reminder = PharmacyProUtils.buildWhatsAppPaymentReminder("Vinayak Medical", "Ramesh", 1250.5)
        assertTrue(reminder.contains("Vinayak Medical"))
        assertTrue(reminder.contains("Ramesh"))
        assertTrue(reminder.contains("1,250.50"))

        val po = PharmacyProUtils.buildSupplierPurchaseOrderText(
            storeName = "Vinayak Medical",
            supplierName = "Balaji Pharma",
            shortItems = listOf(samplePwb(1, "Dolo 650", "Paracetamol", 0, 20.0, 34.0)),
            promiseOrders = listOf(PromiseOrderItem(1, "Neurobion Forte", 2, "Sharma ji")),
            qtyOverrides = mapOf(1L to 25)
        )
        assertTrue(po.contains("To: Balaji Pharma"))
        assertTrue(po.contains("Dolo 650 — 25 Strips"))
        assertTrue(po.contains("Neurobion Forte — 2 pcs"))
    }
}

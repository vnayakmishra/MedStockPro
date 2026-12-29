package com.medstock.pro.data.seed

import com.medstock.pro.data.local.AppDatabase
import com.medstock.pro.data.local.entity.*
import com.medstock.pro.domain.util.FormatUtils

object SampleDataSeeder {

    suspend fun seedRealisticPharmacyData(db: AppDatabase) {
        val now = System.currentTimeMillis()
        val day = 24L * 60 * 60 * 1000

        // 1. Suppliers & Customers
        val supCipla = db.partyDao().insertParty(
            PartyEntity(
                name = "Sri Balaji Pharma Distributors",
                type = PartyEntity.TYPE_SUPPLIER,
                phone = "9845011223",
                address = "42, Sultanpet Main Rd, Bengaluru",
                gstin = "29AABCS1429B1Z1",
                drugLicenseNo = "KA-BG-20B-88210",
                openingBalance = 4200.0,
                notes = "Primary Cipla & Sun Pharma stockist • 21 days credit"
            )
        )
        val supApollo = db.partyDao().insertParty(
            PartyEntity(
                name = "MedPlus Wholesale Agencies",
                type = PartyEntity.TYPE_SUPPLIER,
                phone = "9880233445",
                address = "18, JC Road Industrial Area",
                gstin = "29AAECM4521K1Z8",
                drugLicenseNo = "KA-BG-20B-91405",
                openingBalance = 0.0,
                notes = "Antibiotics & cold chain distributor"
            )
        )
        val supHealth = db.partyDao().insertParty(
            PartyEntity(
                name = "Lifecare Surgical & OTC",
                type = PartyEntity.TYPE_SUPPLIER,
                phone = "9741566778",
                address = "7, Gandhinagar Cross",
                gstin = "29AADFL7731P1Z4",
                drugLicenseNo = "KA-BG-20B-77412",
                openingBalance = 1850.0,
                notes = "OTC, vitamins & surgical supplies"
            )
        )

        val custClinic = db.partyDao().insertParty(
            PartyEntity(
                name = "Dr. Sharma Family Clinic",
                type = PartyEntity.TYPE_CUSTOMER,
                phone = "9900112233",
                address = "88, Indiranagar 100ft Rd",
                openingBalance = 1200.0,
                notes = "Monthly clinic credit account"
            )
        )
        val custRamesh = db.partyDao().insertParty(
            PartyEntity(
                name = "Ramesh Nair (Regular)",
                type = PartyEntity.TYPE_CUSTOMER,
                phone = "9844556677",
                address = "23, Ulsoor Lake View",
                openingBalance = 0.0,
                notes = "Senior citizen regular cardiac meds"
            )
        )

        // 2. Medical Products (realistic Indian pharmacy SKUs with barcodes)
        data class SeedProd(
            val name: String, val generic: String, val mfg: String, val cat: String,
            val barcode: String, val hsn: String, val gst: Double, val unit: String,
            val perPack: Int, val rack: String, val reorder: Int, val sched: String,
            val batch: String, val expMonths: Int, val qtyPacks: Int, val ptr: Double, val mrp: Double, val supId: Long
        )

        val items = listOf(
            SeedProd("Dolo 650", "Paracetamol 650mg", "Micro Labs", "Tablet", "8906010810014", "3004", 12.0, "Strip", 15, "A-01", 10, "OTC", "DL2504A", 14, 48, 21.50, 34.00, supCipla),
            SeedProd("Pan-D Capsule", "Pantoprazole + Domperidone", "Alkem Labs", "Capsule", "8904091102145", "3004", 12.0, "Strip", 15, "A-03", 8, "H", "PD2601B", 9, 24, 138.00, 199.00, supCipla),
            SeedProd("Azithral 500", "Azithromycin 500mg", "Alembic", "Tablet", "8901148231502", "3004", 12.0, "Strip", 5, "B-02", 6, "H", "AZ8842", 1, 7, 84.00, 132.50, supApollo),
            SeedProd("Augmentin 625 Duo", "Amoxycillin + Clavulanic Acid", "GSK", "Tablet", "8901030704123", "3004", 12.0, "Strip", 10, "B-01", 5, "H", "AG4410", 6, 14, 142.00, 204.00, supApollo),
            SeedProd("Montair LC", "Montelukast + Levocetirizine", "Cipla", "Tablet", "8901117254108", "3004", 12.0, "Strip", 10, "A-06", 8, "H", "ML9102", 2, 12, 152.00, 218.00, supCipla),
            SeedProd("Crocin Advance", "Paracetamol 500mg", "Haleon", "Tablet", "8901571012345", "3004", 12.0, "Strip", 20, "A-02", 10, "OTC", "CR1109", -1, 4, 14.00, 22.00, supHealth),
            SeedProd("Ecosprin 75", "Aspirin 75mg", "USV Pvt Ltd", "Tablet", "8904006200112", "3004", 12.0, "Strip", 14, "C-01", 12, "H", "EC7721", 18, 35, 3.60, 5.40, supCipla),
            SeedProd("Shelcal 500", "Calcium + Vitamin D3", "Torrent", "Tablet", "8904091199008", "3004", 12.0, "Strip", 15, "C-04", 8, "OTC", "SH5503", 12, 18, 98.00, 144.00, supHealth),
            SeedProd("Allegra 120mg", "Fexofenadine 120mg", "Sanofi", "Tablet", "8901348011229", "3004", 12.0, "Strip", 10, "A-08", 5, "H", "AL3029", 3, 6, 168.00, 238.00, supCipla),
            SeedProd("Benadryl Cough Syrup", "Diphenhydramine 100ml", "Johnson & Johnson", "Syrup", "8901012115501", "3004", 12.0, "Bottle", 1, "D-02", 6, "OTC", "BN6201", 10, 16, 94.00, 138.00, supHealth),
            SeedProd("Cetirizine 10mg", "Cetirizine HCl", "Dr. Reddy's", "Tablet", "8901148009811", "3004", 12.0, "Strip", 10, "A-05", 10, "OTC", "CT4011", 0, 3, 12.00, 21.00, supApollo),
            SeedProd("Volini Pain Gel 30g", "Diclofenac Diethylamine", "Sun Pharma", "Cream", "8901117987112", "3004", 12.0, "Tube", 1, "D-05", 5, "OTC", "VL8831", 16, 11, 88.00, 130.00, supHealth),
            SeedProd("Glucon-D Tangy 200g", "Glucose + Vitamin C", "Zydus", "OTC", "8901548123456", "2106", 18.0, "Box", 1, "E-01", 4, "OTC", "GD1029", 8, 3, 62.00, 88.00, supHealth),
            SeedProd("Insulin Glargine Pen", "Insulin Glargine 100IU", "Biocon", "Injection", "8904103312098", "3004", 5.0, "Vial", 1, "FRIDGE-1", 3, "H", "IG9901", 5, 4, 410.00, 565.00, supApollo),
            // Cosmetics & Personal Care sample items
            SeedProd("Nivea Soft Cream 100ml", "Vitamin E & Jojoba Oil", "Nivea", "Skincare", "4005900037060", "3304", 18.0, "Piece", 1, "COS-1", 5, "OTC", "NV4401", 20, 12, 165.00, 235.00, supHealth),
            SeedProd("Himalaya Neem Face Wash", "Neem & Turmeric 100ml", "Himalaya", "Skincare", "8901138504113", "3304", 18.0, "Tube", 1, "COS-2", 6, "OTC", "HM7821", 15, 14, 98.00, 145.00, supHealth),
            SeedProd("Lakme Sun Expert SPF 50", "Sunscreen Lotion 50ml", "Lakme", "Cosmetics", "8901030709913", "3304", 18.0, "Tube", 1, "COS-3", 4, "OTC", "LK3309", 11, 8, 228.00, 325.00, supHealth)
        )

        val productIds = mutableMapOf<String, Long>()
        val batchMap = mutableMapOf<String, BatchEntity>()

        for (item in items) {
            val pid = db.productDao().insertProduct(
                ProductEntity(
                    name = item.name,
                    genericName = item.generic,
                    manufacturer = item.mfg,
                    category = item.cat,
                    barcode = item.barcode,
                    hsnCode = item.hsn,
                    gstPercent = item.gst,
                    packUnit = item.unit,
                    unitsPerPack = item.perPack,
                    rackLocation = item.rack,
                    reorderLevel = item.reorder,
                    scheduleType = item.sched
                )
            )
            productIds[item.name] = pid

            val (expMillis, expLabel) = FormatUtils.monthsFromNowExpiry(item.expMonths)
            val batch = BatchEntity(
                productId = pid,
                batchNumber = item.batch,
                expiryDateMillis = expMillis,
                expiryLabel = expLabel,
                quantityUnits = item.qtyPacks * item.perPack,
                purchaseRatePerPack = item.ptr,
                mrpPerPack = item.mrp,
                saleRatePerPack = item.mrp,
                gstPercent = item.gst,
                supplierId = item.supId
            )
            val bid = db.batchDao().insertBatch(batch)
            batchMap[item.name] = batch.copy(id = bid)
        }

        // Add a second fresh batch for Dolo 650 to demonstrate FEFO multi-batch stock
        val doloId = productIds["Dolo 650"]!!
        val (doloExp2, doloLabel2) = FormatUtils.monthsFromNowExpiry(22)
        db.batchDao().insertBatch(
            BatchEntity(
                productId = doloId,
                batchNumber = "DL2609X",
                expiryDateMillis = doloExp2,
                expiryLabel = doloLabel2,
                quantityUnits = 30 * 15,
                purchaseRatePerPack = 22.00,
                mrpPerPack = 34.00,
                saleRatePerPack = 34.00,
                gstPercent = 12.0,
                supplierId = supCipla
            )
        )

        // 3. Sample Purchase Invoice + Ledger Entry
        val purId = db.purchaseDao().insertInvoice(
            PurchaseInvoiceEntity(
                invoiceNumber = "BP-2026-4418",
                supplierId = supCipla,
                supplierName = "Sri Balaji Pharma Distributors",
                invoiceDateMillis = now - 5 * day,
                subTotal = 8420.0,
                discountAmount = 210.0,
                gstAmount = 985.20,
                roundOff = -0.20,
                totalAmount = 9195.0,
                paidAmount = 5000.0,
                paymentStatus = "PARTIAL",
                notes = "Scanned wholesale bill"
            )
        )
        db.purchaseDao().insertItems(
            listOf(
                PurchaseItemEntity(
                    purchaseInvoiceId = purId,
                    productId = doloId,
                    productName = "Dolo 650",
                    hsnCode = "3004",
                    batchNumber = "DL2504A",
                    expiryLabel = batchMap["Dolo 650"]!!.expiryLabel,
                    qtyPacks = 50,
                    freePacks = 5,
                    ptrPerPack = 21.50,
                    mrpPerPack = 34.00,
                    discountPercent = 2.0,
                    gstPercent = 12.0,
                    lineTotal = 1179.92
                ),
                PurchaseItemEntity(
                    purchaseInvoiceId = purId,
                    productId = productIds["Pan-D Capsule"]!!,
                    productName = "Pan-D Capsule",
                    hsnCode = "3004",
                    batchNumber = "PD2601B",
                    expiryLabel = batchMap["Pan-D Capsule"]!!.expiryLabel,
                    qtyPacks = 25,
                    freePacks = 2,
                    ptrPerPack = 138.00,
                    mrpPerPack = 199.00,
                    discountPercent = 3.0,
                    gstPercent = 12.0,
                    lineTotal = 3748.08
                )
            )
        )
        db.partyTransactionDao().insertTransaction(
            PartyTransactionEntity(
                partyId = supCipla,
                dateMillis = now - 5 * day,
                txType = PartyTransactionEntity.TX_PURCHASE,
                amount = 9195.0,
                paymentMode = "CREDIT",
                referenceNo = "BP-2026-4418",
                linkedInvoiceId = purId,
                notes = "Purchase bill BP-2026-4418"
            )
        )
        db.partyTransactionDao().insertTransaction(
            PartyTransactionEntity(
                partyId = supCipla,
                dateMillis = now - 3 * day,
                txType = PartyTransactionEntity.TX_PAYMENT_OUT,
                amount = -5000.0,
                paymentMode = "UPI",
                referenceNo = "UTR88321104",
                notes = "Part payment against BP-2026-4418"
            )
        )

        // 4. Sample Sale Invoices over last 6 days for rich Profit & Revenue charts!
        suspend fun createSampleSale(
            invNo: String, daysAgo: Int, custId: Long?, custName: String,
            mode: String, status: String, paidFrac: Double,
            lines: List<Triple<String, Int, Double>> // productName, packs, disc%
        ) {
            val saleItems = mutableListOf<SaleItemEntity>()
            var subTotal = 0.0
            var totalDisc = 0.0
            var totalTaxable = 0.0
            var totalGst = 0.0
            var totalCost = 0.0
            var totalProfit = 0.0

            val invoiceMillis = now - daysAgo * day + (daysAgo * 3_600_000L % 20_000_000L)
            for ((name, packs, discPct) in lines) {
                val pId = productIds[name] ?: continue
                val batch = batchMap[name] ?: continue
                val prod = db.productDao().getProductById(pId) ?: continue
                val qtyUnits = packs * prod.unitsPerPack
                val gross = packs * batch.saleRatePerPack
                val disc = gross * discPct / 100.0
                val lineTot = FormatUtils.round2(gross - disc)
                val taxable = FormatUtils.round2(lineTot / (1.0 + batch.gstPercent / 100.0))
                val gst = FormatUtils.round2(lineTot - taxable)
                val costPerPack = batch.purchaseRatePerPack * (1.0 + batch.gstPercent / 100.0)
                val lineCost = FormatUtils.round2(packs * costPerPack)
                val lineProf = FormatUtils.round2(lineTot - lineCost)

                subTotal += gross
                totalDisc += disc
                totalTaxable += taxable
                totalGst += gst
                totalCost += lineCost
                totalProfit += lineProf

                saleItems.add(
                    SaleItemEntity(
                        saleInvoiceId = 0,
                        productId = pId,
                        productName = prod.name,
                        hsnCode = prod.hsnCode,
                        batchId = batch.id,
                        batchNumber = batch.batchNumber,
                        expiryLabel = batch.expiryLabel,
                        qtyUnits = qtyUnits,
                        unitsPerPack = prod.unitsPerPack,
                        packUnit = prod.packUnit,
                        mrpPerPack = batch.mrpPerPack,
                        saleRatePerPack = batch.saleRatePerPack,
                        costPerUnitSnapshot = costPerPack / prod.unitsPerPack,
                        discountPercent = discPct,
                        gstPercent = batch.gstPercent,
                        taxableAmount = taxable,
                        gstAmount = gst,
                        lineTotal = lineTot,
                        lineProfit = lineProf
                    )
                )
            }

            val rawNet = subTotal - totalDisc
            val rounded = kotlin.math.round(rawNet)
            val paid = FormatUtils.round2(rounded * paidFrac)
            val invId = db.saleDao().insertInvoice(
                SaleInvoiceEntity(
                    invoiceNumber = invNo,
                    customerId = custId,
                    customerName = custName,
                    invoiceDateMillis = invoiceMillis,
                    subTotal = FormatUtils.round2(subTotal),
                    discountAmount = FormatUtils.round2(totalDisc),
                    taxableAmount = FormatUtils.round2(totalTaxable),
                    cgstAmount = FormatUtils.round2(totalGst / 2.0),
                    sgstAmount = FormatUtils.round2(totalGst / 2.0),
                    gstAmount = FormatUtils.round2(totalGst),
                    roundOff = FormatUtils.round2(rounded - rawNet),
                    totalAmount = rounded,
                    paidAmount = paid,
                    paymentMode = mode,
                    paymentStatus = status,
                    totalCostAmount = FormatUtils.round2(totalCost),
                    grossProfitAmount = FormatUtils.round2(totalProfit)
                )
            )
            db.saleDao().insertItems(saleItems.map { it.copy(saleInvoiceId = invId) })

            if (custId != null && rounded - paid > 0.01) {
                db.partyTransactionDao().insertTransaction(
                    PartyTransactionEntity(
                        partyId = custId,
                        dateMillis = invoiceMillis,
                        txType = PartyTransactionEntity.TX_SALE,
                        amount = rounded - paid,
                        paymentMode = mode,
                        referenceNo = invNo,
                        linkedInvoiceId = invId,
                        notes = "Credit balance on bill $invNo"
                    )
                )
            }
        }

        createSampleSale("MSP-995", 6, null, "Walk-in Customer", "CASH", "PAID", 1.0,
            listOf(Triple("Dolo 650", 4, 0.0), Triple("Pan-D Capsule", 2, 5.0), Triple("Benadryl Cough Syrup", 1, 0.0)))
        createSampleSale("MSP-996", 5, custRamesh, "Ramesh Nair (Regular)", "UPI", "PAID", 1.0,
            listOf(Triple("Ecosprin 75", 6, 5.0), Triple("Shelcal 500", 3, 5.0), Triple("Insulin Glargine Pen", 1, 2.0)))
        createSampleSale("MSP-997", 4, null, "Anita Deshmukh", "UPI", "PAID", 1.0,
            listOf(Triple("Augmentin 625 Duo", 2, 0.0), Triple("Montair LC", 2, 0.0), Triple("Volini Pain Gel 30g", 2, 0.0)))
        createSampleSale("MSP-998", 3, custClinic, "Dr. Sharma Family Clinic", "CREDIT", "PARTIAL", 0.4,
            listOf(Triple("Azithral 500", 5, 5.0), Triple("Augmentin 625 Duo", 4, 5.0), Triple("Dolo 650", 10, 5.0)))
        createSampleSale("MSP-999", 1, null, "Kiran Kumar", "CARD", "PAID", 1.0,
            listOf(Triple("Allegra 120mg", 2, 0.0), Triple("Pan-D Capsule", 3, 0.0), Triple("Shelcal 500", 2, 0.0)))
        createSampleSale("MSP-1000", 0, null, "Walk-in Customer", "UPI", "PAID", 1.0,
            listOf(Triple("Dolo 650", 3, 0.0), Triple("Augmentin 625 Duo", 2, 0.0), Triple("Benadryl Cough Syrup", 2, 0.0)))
        createSampleSale("MSP-1001", 0, custRamesh, "Ramesh Nair (Regular)", "CASH", "PAID", 1.0,
            listOf(Triple("Montair LC", 2, 5.0), Triple("Pan-D Capsule", 2, 0.0), Triple("Ecosprin 75", 4, 0.0)))
    }
}

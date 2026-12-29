# MedStock Pro — Free Offline Android Pharmacy Inventory & Billing

A fast, lightweight, **100% free & offline** native Android application for medical stores and pharmacies built with Kotlin, Jetpack Compose, Room SQLite, CameraX, and on-device Google ML Kit. Zero paid APIs, subscriptions, or server fees.

## Key Features

- **Barcode Scanning (Instant Add / Find / Bill)**: Supports EAN-13, EAN-8, UPC-A, UPC-E, Code-128, Code-39, QR, and **GS1-128 / DataMatrix pharma codes** (auto-extracts GTIN, Batch No., and Expiry `MM/YY`). Includes torch toggle, haptic confirmation, and manual barcode entry fallback.
- **Wholesale Bill Scanning (On-Device OCR)**: Capture a distributor GST invoice via camera or import from gallery. Powered by **free offline ML Kit Text Recognition** with automatic Indian pharma bill parsing (Invoice No., Supplier Name, GSTIN, Medicine Name, HSN, Batch, Expiry, Qty, Free Scheme Qty, PTR, MRP, GST%). Review & edit every row before one-tap stock commitment.
- **Multi-Batch Inventory & FEFO**: Track products by generic/salt, manufacturer, rack location, schedule (`OTC` / `H` / `H1` / `X`), HSN, GST%, strip/pack + loose units, and reorder alerts. Automatic **FEFO (First Expired, First Out)** batch selection during billing.
- **Expiry Tracker**: Color-coded buckets (`Expired`, `≤ 30 Days`, `31–60 Days`, `61–90 Days`, `Safe`) showing stock cost & MRP value at risk, with one-tap **Return to Supplier** (auto debit note & ledger credit) or **Write Off**.
- **POS GST Billing & Printing**: Fast counter billing with barcode scan-to-cart, strip/loose unit quantities, item/bill discounts, CGST/SGST split, and Cash/UPI/Card/Credit modes. Generates:
  - **A4 GST Tax Invoice PDF** (share or direct Android Print)
  - **58mm & 80mm Thermal Receipt PDFs**
  - **Plain-text ESC/POS-style Receipt** (WhatsApp / Bluetooth thermal printer share)
- **Profit & GST Analytics**: Real batch-cost profit snapshots (COGS stored per line item), Profit Margin %, Input vs Output GST summary, Sales vs Profit bar chart, Top-Profit medicines, and CSV export.
- **Parties & Payment Ledger**: Manage Suppliers (distributors) and Customers (patients/clinics) with automatic credit/debit ledger entries, Payment In/Out recording, and WhatsApp statement sharing.
- **100% Free Local Backup & Sync-Ready Schema**: Export/import complete JSON backups and CSV reports via Android Share Sheet. Every Room entity includes sync metadata (`remoteId`, `updatedAt`, `isDeleted`, `syncStatus`) behind `SyncRepository` so optional cloud sync can be plugged in later.

## Optimized for 6–8 GB RAM Devices

- Native Kotlin + Jetpack Compose (no WebView or JS bridge overhead)
- SQLite **Write-Ahead Logging (WAL)** with indexed lookup columns
- CameraX `STRATEGY_KEEP_ONLY_LATEST` backpressure & `ResolutionSelector` (`1280×720`)
- Downscaled `RGB_565` bitmap decoding (max `1600px`) with immediate `.recycle()` and cache cleanup for bill OCR
- R8 code shrinking, resource shrinking, and ARM-focused ABI splits (`arm64-v8a`, `armeabi-v7a`)

## Build & Install

```bash
# Run JVM unit tests
gradle testDebugUnitTest

# Build shrunk, installable release APKs
gradle assembleRelease
```

APKs are generated under `app/build/outputs/apk/release/`:
- `app-arm64-v8a-release.apk` — recommended smallest & fastest build for modern Android phones
- `app-armeabi-v7a-release.apk` — for older 32-bit ARM devices
- `app-universal-release.apk` — universal fallback

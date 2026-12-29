package com.medstock.pro.domain.util

import java.util.Locale

data class ParsedBarcode(
    val rawValue: String,
    val primaryCode: String,   // GTIN / EAN / lookup key
    val batchNumber: String? = null,
    val expiryLabel: String? = null,
    val expiryMillis: Long? = null
)

/**
 * Supports standard retail EAN-13/EAN-8/UPC/Code-128 barcodes as well as
 * GS1-128 / GS1 DataMatrix pharma barcodes with Application Identifiers:
 * (01) GTIN-14, (17) Expiry YYMMDD, (10) Batch/Lot.
 */
object Gs1BarcodeParser {
    private val ai01 = Regex("""\(?01\)?(\d{14})""")
    private val ai17 = Regex("""\(?17\)?(\d{6})""")
    private val ai10Paren = Regex("""\(10\)([^\(\u001D]+)""")
    private val ai10Raw = Regex("""(?:\u001D)10([^\u001D]{1,20})""")

    fun parse(rawInput: String): ParsedBarcode {
        val raw = rawInput.trim()
        if (raw.isEmpty()) return ParsedBarcode("", "")

        var primary = raw.replace("\u001D", "")
        var batch: String? = null
        var expLabel: String? = null
        var expMillis: Long? = null

        val isLikelyGs1 = raw.contains("(01)") || raw.contains("\u001D") ||
            (raw.startsWith("01") && raw.length >= 20 && raw.all { it.isDigit() || it.isLetter() || it == '-' })

        if (isLikelyGs1) {
            ai01.find(raw)?.let { m ->
                val gtin14 = m.groupValues[1]
                // Strip leading 0 to match EAN-13 where applicable
                primary = if (gtin14.startsWith("0")) gtin14.drop(1) else gtin14
            }
            ai17.find(raw)?.let { m ->
                val yymmdd = m.groupValues[1]
                val yy = yymmdd.substring(0, 2)
                val mm = yymmdd.substring(2, 4)
                val candidate = "$mm/$yy"
                FormatUtils.parseExpiryToMillis(candidate)?.let { (millis, label) ->
                    expMillis = millis
                    expLabel = label
                }
            }
            batch = ai10Paren.find(raw)?.groupValues?.get(1)?.trim()
                ?: ai10Raw.find(raw)?.groupValues?.get(1)?.trim()

            // Fallback: handle compact numeric/alphanumeric GS1 like 01XXXXXXXXXXXXXX17YYMMDD10BATCH
            if (batch == null && raw.contains("10") && raw.length > 26 && !raw.contains("(")) {
                val afterExp = ai17.find(raw)?.range?.last?.plus(1)
                if (afterExp != null && afterExp + 2 < raw.length && raw.substring(afterExp, afterExp + 2) == "10") {
                    batch = raw.substring(afterExp + 2).takeWhile { it != '\u001D' }.trim().ifBlank { null }
                }
            }
        }

        return ParsedBarcode(
            rawValue = rawInput,
            primaryCode = primary,
            batchNumber = batch?.uppercase(Locale.US),
            expiryLabel = expLabel,
            expiryMillis = expMillis
        )
    }
}

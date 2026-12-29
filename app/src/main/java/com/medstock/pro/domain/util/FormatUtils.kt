package com.medstock.pro.domain.util

import java.text.DecimalFormat
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.round

enum class ExpiryBucket(val label: String) {
    EXPIRED("Expired"),
    DAYS_30("≤ 30 Days"),
    DAYS_60("31–60 Days"),
    DAYS_90("61–90 Days"),
    SAFE("Safe")
}

object FormatUtils {
    private val enInLocale = Locale("en", "IN")

    private val inrFormat: ThreadLocal<NumberFormat> = ThreadLocal.withInitial {
        NumberFormat.getCurrencyInstance(enInLocale).apply {
            maximumFractionDigits = 2
            minimumFractionDigits = 2
        }
    }
    private val inrCompact: ThreadLocal<NumberFormat> = ThreadLocal.withInitial {
        NumberFormat.getCurrencyInstance(enInLocale).apply {
            maximumFractionDigits = 0
            minimumFractionDigits = 0
        }
    }
    private val qtyFormat: ThreadLocal<DecimalFormat> = ThreadLocal.withInitial {
        DecimalFormat("#,##0.##")
    }
    private val dateFormat: ThreadLocal<SimpleDateFormat> = ThreadLocal.withInitial {
        SimpleDateFormat("dd MMM yyyy", enInLocale)
    }
    private val dateTimeFormat: ThreadLocal<SimpleDateFormat> = ThreadLocal.withInitial {
        SimpleDateFormat("dd MMM yyyy, hh:mm a", enInLocale)
    }
    private val shortDateFormat: ThreadLocal<SimpleDateFormat> = ThreadLocal.withInitial {
        SimpleDateFormat("dd/MM/yyyy", enInLocale)
    }
    private val dayKeyFormat: ThreadLocal<SimpleDateFormat> = ThreadLocal.withInitial {
        SimpleDateFormat("dd MMM", enInLocale)
    }
    private val isoDayKeyFormat: ThreadLocal<SimpleDateFormat> = ThreadLocal.withInitial {
        SimpleDateFormat("yyyy-MM-dd", Locale.US)
    }

    fun formatInr(amount: Double): String = inrFormat.get()!!.format(amount)

    fun formatInrCompact(amount: Double): String {
        val sign = if (amount < 0) "-" else ""
        val value = abs(amount)
        return when {
            value >= 10_000_000 -> "${sign}₹${String.format(Locale.US, "%.2f", value / 10_000_000.0)}Cr"
            value >= 100_000 -> "${sign}₹${String.format(Locale.US, "%.2f", value / 100_000.0)}L"
            value >= 1_000 && value % 1.0 == 0.0 -> "${sign}${inrCompact.get()!!.format(value)}"
            else -> if (amount < 0) "-${inrFormat.get()!!.format(value)}" else inrCompact.get()!!.format(value)
        }
    }

    fun formatDate(millis: Long): String = dateFormat.get()!!.format(Date(millis))
    fun formatDateTime(millis: Long): String = dateTimeFormat.get()!!.format(Date(millis))
    fun formatShortDate(millis: Long): String = shortDateFormat.get()!!.format(Date(millis))
    fun formatDayKey(millis: Long): String = dayKeyFormat.get()!!.format(Date(millis))
    fun formatIsoDayKey(millis: Long): String = isoDayKeyFormat.get()!!.format(Date(millis))

    fun parseShortDateToMillis(raw: String): Long? {
        val clean = raw.trim().replace("-", "/").replace(".", "/")
        val parser = SimpleDateFormat("dd/MM/yyyy", Locale.US).apply { isLenient = false }
        return runCatching {
            val parsed = parser.parse(clean) ?: return null
            val cal = Calendar.getInstance().apply {
                time = parsed
                set(Calendar.HOUR_OF_DAY, 12)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            cal.timeInMillis
        }.getOrNull()
    }

    fun round2(value: Double): Double = round(value * 100.0) / 100.0

    /** Escapes CSV fields and neutralizes spreadsheet formula injection (=, +, -, @, tab, CR). */
    fun csvEscape(value: String?): String {
        val raw = value.orEmpty().replace("\r\n", " ").replace('\r', ' ').replace('\n', ' ')
        val trimmedStart = raw.trimStart()
        val safe = if (trimmedStart.isNotEmpty() && trimmedStart[0] in charArrayOf('=', '+', '-', '@', '\t')) {
            "'$raw"
        } else {
            raw
        }
        val escaped = safe.replace("\"", "\"\"")
        return if (escaped.any { it == ',' || it == '"' || it == ';' }) "\"$escaped\"" else escaped
    }

    fun formatPackQty(qtyUnits: Int, unitsPerPack: Int, packUnit: String): String {
        val safePerPack = unitsPerPack.coerceAtLeast(1)
        val packs = qtyUnits / safePerPack
        val loose = qtyUnits % safePerPack
        val unitLabel = if (packs == 1 || (safePerPack == 1 && qtyUnits == 1)) packUnit else "${packUnit}s"
        val looseSingular = when {
            packUnit.equals("Strip", ignoreCase = true) -> "Tab"
            packUnit.equals("CapStrip", ignoreCase = true) -> "Cap"
            else -> "Unit"
        }
        val looseLabel = if (loose == 1) looseSingular else "${looseSingular}s"
        return when {
            safePerPack == 1 -> "$qtyUnits $unitLabel"
            packs > 0 && loose > 0 -> "$packs $unitLabel + $loose $looseLabel"
            packs > 0 -> "$packs $unitLabel"
            else -> "$loose $looseLabel"
        }
    }

    /** Normalizes Indian mobile numbers into 12-digit E.164 digits without '+' (91XXXXXXXXXX). */
    fun normalizeIndianPhone(raw: String): String? {
        val digits = raw.filter(Char::isDigit)
        return when {
            digits.length == 10 && digits[0] in '6'..'9' -> "91$digits"
            digits.length == 11 && digits.startsWith("0") && digits[1] in '6'..'9' -> "91${digits.drop(1)}"
            digits.length == 12 && digits.startsWith("91") && digits[2] in '6'..'9' -> digits
            digits.length in 10..15 -> digits
            else -> null
        }
    }

    /**
     * Parses MM/YY, MM/YYYY, MM-YY, or MMM-YY into end-of-month epoch millis
     * and canonical MM/YY label.
     */
    fun parseExpiryToMillis(raw: String): Pair<Long, String>? {
        val cleaned = raw.trim().uppercase(Locale.US).replace(".", "/")
            .replace("-", "/").replace(" ", "/")
        val parts = cleaned.split("/").filter { it.isNotBlank() }
        if (parts.size < 2) return null

        val monthMap = mapOf(
            "JAN" to 1, "FEB" to 2, "MAR" to 3, "APR" to 4,
            "MAY" to 5, "JUN" to 6, "JUL" to 7, "AUG" to 8,
            "SEP" to 9, "OCT" to 10, "NOV" to 11, "DEC" to 12
        )
        val month = parts[0].toIntOrNull() ?: monthMap[parts[0].take(3)] ?: return null
        if (month !in 1..12) return null

        val rawYear = parts[1].toIntOrNull() ?: return null
        val fullYear = when {
            rawYear in 0..99 -> 2000 + rawYear
            rawYear in 2000..2099 -> rawYear
            else -> return null
        }

        val cal = Calendar.getInstance().apply {
            clear()
            set(Calendar.YEAR, fullYear)
            set(Calendar.MONTH, month - 1)
            set(Calendar.DAY_OF_MONTH, getActualMaximum(Calendar.DAY_OF_MONTH))
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 59)
            set(Calendar.SECOND, 59)
        }
        val label = String.format(Locale.US, "%02d/%02d", month, fullYear % 100)
        return cal.timeInMillis to label
    }

    fun monthsFromNowExpiry(monthsOffset: Int): Pair<Long, String> {
        val cal = Calendar.getInstance().apply {
            add(Calendar.MONTH, monthsOffset)
            set(Calendar.DAY_OF_MONTH, getActualMaximum(Calendar.DAY_OF_MONTH))
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 59)
            set(Calendar.SECOND, 59)
        }
        val label = String.format(
            Locale.US,
            "%02d/%02d",
            cal.get(Calendar.MONTH) + 1,
            cal.get(Calendar.YEAR) % 100
        )
        return cal.timeInMillis to label
    }

    fun daysUntil(targetMillis: Long, nowMillis: Long = System.currentTimeMillis()): Long {
        val diff = targetMillis - nowMillis
        return diff / (1000L * 60L * 60L * 24L)
    }

    fun expiryBucket(expiryMillis: Long, nowMillis: Long = System.currentTimeMillis()): ExpiryBucket {
        val days = daysUntil(expiryMillis, nowMillis)
        return when {
            days < 0 -> ExpiryBucket.EXPIRED
            days <= 30 -> ExpiryBucket.DAYS_30
            days <= 60 -> ExpiryBucket.DAYS_60
            days <= 90 -> ExpiryBucket.DAYS_90
            else -> ExpiryBucket.SAFE
        }
    }

    fun startOfDayMillis(offsetDays: Int = 0): Long {
        return Calendar.getInstance().apply {
            add(Calendar.DAY_OF_YEAR, offsetDays)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    fun startOfMonthMillis(): Long {
        return Calendar.getInstance().apply {
            set(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    fun formatPercent(value: Double): String = "${qtyFormat.get()!!.format(round2(value))}%"
}

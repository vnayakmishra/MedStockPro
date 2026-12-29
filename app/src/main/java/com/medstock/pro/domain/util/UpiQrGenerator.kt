package com.medstock.pro.domain.util

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import java.net.URLEncoder
import java.util.Locale

object UpiQrGenerator {

    fun buildUpiUri(upiId: String, payeeName: String, amount: Double, note: String = "Pharmacy Bill"): String {
        val pa = upiId.trim()
        val pn = URLEncoder.encode(payeeName.trim().ifBlank { "Medical Store" }, "UTF-8")
        val am = String.format(Locale.US, "%.2f", amount.coerceAtLeast(0.0))
        val tn = URLEncoder.encode(note.take(40), "UTF-8")
        return "upi://pay?pa=$pa&pn=$pn&am=$am&cu=INR&tn=$tn"
    }

    fun generateQrBitmap(content: String, sizePx: Int = 512): Bitmap? {
        if (content.isBlank()) return null
        return runCatching {
            val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx)
            val pixels = IntArray(sizePx * sizePx)
            for (y in 0 until sizePx) {
                val offset = y * sizePx
                for (x in 0 until sizePx) {
                    pixels[offset + x] = if (matrix.get(x, y)) Color.BLACK else Color.WHITE
                }
            }
            Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.RGB_565).apply {
                setPixels(pixels, 0, sizePx, 0, 0, sizePx, sizePx)
            }
        }.getOrNull()
    }
}

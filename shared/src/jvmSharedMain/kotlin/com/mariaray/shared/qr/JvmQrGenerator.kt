package com.mariaray.shared.qr

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter

object JvmQrGenerator {
    fun generateQrImageBitmap(
        content: String,
        sizePx: Int = 512
    ): ImageBitmap? = runCatching {
        val hints = mapOf(EncodeHintType.MARGIN to 1)
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
        val dark = Color(0xFF0A0D14).toArgb()
        val light = Color(0xFFF3F6FC).toArgb()
        val pixels = IntArray(sizePx * sizePx)
        for (y in 0 until sizePx) {
            val rowOffset = y * sizePx
            for (x in 0 until sizePx) {
                pixels[rowOffset + x] = if (matrix.get(x, y)) dark else light
            }
        }
        decodeArgbToComposeBitmap(pixels, sizePx, sizePx)
    }.getOrNull()
}

internal expect fun decodeArgbToComposeBitmap(pixels: IntArray, width: Int, height: Int): ImageBitmap

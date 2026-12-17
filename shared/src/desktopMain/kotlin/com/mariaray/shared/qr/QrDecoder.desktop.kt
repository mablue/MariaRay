package com.mariaray.shared.qr

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo

internal actual fun decodeArgbToComposeBitmap(pixels: IntArray, width: Int, height: Int): ImageBitmap {
    val bgra = ByteArray(width * height * 4)
    var j = 0
    for (argb in pixels) {
        bgra[j++] = (argb and 0xFF).toByte()
        bgra[j++] = ((argb ushr 8) and 0xFF).toByte()
        bgra[j++] = ((argb ushr 16) and 0xFF).toByte()
        bgra[j++] = ((argb ushr 24) and 0xFF).toByte()
    }
    val info = ImageInfo(
        width = width,
        height = height,
        colorType = ColorType.BGRA_8888,
        alphaType = ColorAlphaType.UNPREMUL
    )
    return Image.makeRaster(info, bgra, width * 4).toComposeImageBitmap()
}

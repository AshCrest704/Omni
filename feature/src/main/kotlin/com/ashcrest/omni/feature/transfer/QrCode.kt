package com.ashcrest.omni.feature.transfer

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/**
 * 把文本编码成二维码位图。
 *
 * ## 为什么用 ZXing 的 core 而不是扫描库的封装
 *
 * 生成只需要 `QRCodeWriter`（纯 Java，无依赖）；扫描才需要相机与 Activity。
 * 分开依赖可以避免「不扫描也要装相机库」。
 *
 * 纠错级别取 M：二维码可能被用户在屏幕上显示、由另一台设备拍摄，
 * 屏幕反光与摩尔纹会吃掉一部分模块，M（约 15% 容错）比 L 更稳，
 * 又不像 H 那样把版本推高、二维码变密。
 */
fun encodeQrCode(text: String, sizePx: Int = 720): ImageBitmap? = runCatching {
    if (text.isBlank()) return@runCatching null
    val hints = mapOf(
        EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
        // 强制 UTF-8：配对码里有设备名，默认 charset 在某些 ROM 上会被猜成 ISO-8859-1
        EncodeHintType.CHARACTER_SET to "UTF-8",
        // 两模块白边，避免某些扫码器把边缘切掉
        EncodeHintType.MARGIN to 2,
    )
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
    val w = matrix.width
    val h = matrix.height
    val pixels = IntArray(w * h)
    for (y in 0 until h) {
        for (x in 0 until w) {
            pixels[y * w + x] = if (matrix.get(x, y)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
    }
    Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        .apply { setPixels(pixels, 0, w, 0, 0, w, h) }
        .asImageBitmap()
}.getOrNull()

package com.ashcrest.omni.core.downloader.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import java.io.File
import java.io.FileInputStream
import java.io.IOException

/** 通过文件头判断 WebP，避免 CDN 返回错误的 Content-Type / 扩展名时漏掉转换。 */
fun isWebpFile(source: File): Boolean = runCatching {
    FileInputStream(source).use { input ->
        val header = ByteArray(12)
        if (input.read(header) < 12) return@use false
        String(header, 0, 4, Charsets.US_ASCII) == "RIFF" &&
            String(header, 8, 4, Charsets.US_ASCII) == "WEBP"
    }
}.getOrDefault(false)

/**
 * 把 WebP 图片转成 JPEG 文件。
 *
 * 图集接口返回的图片链接常是 `.webp`，下载后统一转成 `.jpg` 保存。
 * 解码后重编码到同目录的新文件（同名 `.jpg`）：透明区域先铺白底，
 * 因为 JPEG 不支持透明通道。
 *
 * @return 生成的 jpg 文件；解码/编码失败返回 null，调用方保留原文件
 */
fun convertWebpToJpeg(source: File): File? {
    val bitmap = runCatching { BitmapFactory.decodeFile(source.absolutePath) }.getOrNull()
        ?: return null
    val output = File(source.parentFile, source.name.substringBeforeLast('.') + "_convert.jpg")
    var flattened: Bitmap? = null
    return try {
        val encodeTarget = if (bitmap.hasAlpha()) {
            Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888).also { flat ->
                flattened = flat
                val canvas = Canvas(flat)
                canvas.drawColor(Color.WHITE)
                canvas.drawBitmap(bitmap, 0f, 0f, null)
            }
        } else {
            bitmap
        }
        output.outputStream().use { out ->
            if (!encodeTarget.compress(Bitmap.CompressFormat.JPEG, 92, out)) {
                throw IOException("JPEG 编码失败")
            }
        }
        output
    } catch (t: Throwable) {
        output.delete()
        null
    } finally {
        flattened?.recycle()
        if (!bitmap.isRecycled) bitmap.recycle()
    }
}

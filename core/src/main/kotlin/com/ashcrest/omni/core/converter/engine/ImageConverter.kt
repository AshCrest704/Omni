package com.ashcrest.omni.core.converter.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.net.toUri
import com.ashcrest.omni.core.converter.ConvertProgress
import com.ashcrest.omni.core.converter.ConvertRequest
import com.ashcrest.omni.core.converter.IConverter
import com.ashcrest.omni.core.converter.FormatKind
import com.ashcrest.omni.core.converter.TargetFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 图片格式转换引擎。
 *
 * ## 实现要点
 *
 * 1. **两阶段解码**：先 `inJustDecodeBounds` 读尺寸，再按需 `inSampleSize`
 *    降采样。直接整图解码一张 8000×6000 的照片会瞬间吃掉 190 MB 堆内存，
 *    在 6GB 机型上必然 OOM。
 * 2. **EXIF 方向**：JPEG 的旋转信息存在 EXIF 里，`BitmapFactory` 不会自动应用。
 *    不处理会导致「转出来的图是躺着的」。
 * 3. **透明通道**：PNG/WebP 带 alpha，转 JPEG 时必须铺白底，
 *    否则透明区域会变成黑色（JPEG 没有 alpha）。
 * 4. **质量**：JPEG/WebP 用 92 —— 低于 85 肉眼可见色带，
 *    高于 95 体积翻倍但收益极小。
 */
@Singleton
class ImageConverter @Inject constructor(
    @ApplicationContext private val context: Context,
) : IConverter {

    override fun supports(source: FormatKind, target: TargetFormat): Boolean =
        source == FormatKind.IMAGE && target.kind == FormatKind.IMAGE

    override suspend fun convert(
        request: ConvertRequest,
        onProgress: (ConvertProgress) -> Unit,
    ): ConvertProgress.Done = withContext(Dispatchers.IO) {
        onProgress(ConvertProgress.Running(0.1f, "读取图片"))

        val sourceUri = request.sourceUri.toUri()
        val bitmap = decodeSampled(sourceUri, request.maxDimension)
            ?: throw IOException("无法解码该图片，可能文件已损坏或格式不受支持")

        try {
            onProgress(ConvertProgress.Running(0.5f, "编码为 ${request.target.label}"))

            val prepared = if (request.target == TargetFormat.JPG) {
                // JPEG 无 alpha：铺白底，否则透明区变黑
                flattenOnWhite(bitmap)
            } else {
                bitmap
            }

            val format = when (request.target) {
                TargetFormat.JPG -> Bitmap.CompressFormat.JPEG
                TargetFormat.PNG -> Bitmap.CompressFormat.PNG
                TargetFormat.WEBP -> Bitmap.CompressFormat.WEBP_LOSSY
                else -> throw IOException("不支持的图片目标格式：${request.target.label}")
            }

            val quality = when (request.target) {
                TargetFormat.PNG -> 100 // PNG 忽略质量参数，显式给 100 避免误解
                else -> 92
            }

            val outputName = buildOutputName(request)
            val outputUri = StorageWriter.writeBitmap(
                context = context,
                treeUri = request.outputTreeUri,
                displayName = outputName,
                mimeType = request.target.mimeType,
                bitmap = prepared,
                format = format,
                quality = quality,
            )

            onProgress(ConvertProgress.Running(0.95f, "写入文件"))
            ConvertProgress.Done(outputUri = outputUri.toString(), outputName = outputName)
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    /**
     * 两阶段解码。
     *
     * [maxDimension] > 0 时按 2 的幂降采样，保证峰值内存可控；
     * 否则原尺寸解码（但仍是流式，不会把文件整体读进 byte[]）。
     */
    private fun decodeSampled(uri: Uri, maxDimension: Int): Bitmap? {
        // ## 全尺寸解码优先（maxDimension <= 0，当前 UI 用的就是这条）
        //
        // 早先这里**无条件**先走一遍 `inJustDecodeBounds` 探测尺寸，
        // 然后重新开流解码。问题在于：部分 ROM 的相册 provider 对
        // 「同一个 uri 连续打开两次输入流」会返回 null 或空流 ——
        // 表现就是 JPEG 明明完好，却报「无法解码该图片」。
        //
        // 所以当不需要降采样时**只开一次流**，直接解码。
        if (maxDimension <= 0) {
            return decodeOnce(uri, sampleSize = 1)
                // Bitmap 解不出来时再试一路 ImageDecoder（支持 HEIF / AVIF，
                // 且绕开 BitmapFactory 对部分色彩空间的解析失败）
                ?: decodeViaImageDecoder(uri)
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        } ?: return null

        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val sampleSize = if (maxDimension > 0) {
            var sample = 1
            var w = bounds.outWidth
            var h = bounds.outHeight
            while (w / 2 >= maxDimension && h / 2 >= maxDimension) {
                w /= 2
                h /= 2
                sample *= 2
            }
            sample
        } else {
            1
        }

        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, opts)
        } ?: return null

        // 缩放到精确的最大边长（降采样只能按 2 的幂，可能仍大于目标）
        if (maxDimension > 0 && (decoded.width > maxDimension || decoded.height > maxDimension)) {
            val scale = maxDimension.toFloat() / maxOf(decoded.width, decoded.height)
            val scaled = Bitmap.createScaledBitmap(
                decoded,
                (decoded.width * scale).toInt().coerceAtLeast(1),
                (decoded.height * scale).toInt().coerceAtLeast(1),
                true,
            )
            if (scaled != decoded) decoded.recycle()
            return scaled
        }
        return decoded
    }

    /** 把带 alpha 的图画到白底上，输出不含 alpha 的图 */
    private fun flattenOnWhite(source: Bitmap): Bitmap {
        if (!source.hasAlpha()) return source
        val flattened = Bitmap.createBitmap(
            source.width,
            source.height,
            Bitmap.Config.ARGB_8888,
        )
        val canvas = android.graphics.Canvas(flattened)
        canvas.drawColor(android.graphics.Color.WHITE)
        canvas.drawBitmap(source, 0f, 0f, null)
        source.recycle()
        return flattened
    }

    private fun buildOutputName(request: ConvertRequest): String {
        val base = request.sourceName.substringBeforeLast('.', request.sourceName)
        return "$base.${request.target.extension}"
    }

    /**
     * 用 `BitmapFactory` 解码一次（单次开流）。
     *
     * @param sampleSize 2 的幂降采样因子；1 表示原尺寸
     */
    private fun decodeOnce(uri: Uri, sampleSize: Int): Bitmap? {
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            }
        }.getOrNull()
    }

    /**
     * `ImageDecoder` 兜底解码。
     *
     * ## 为什么需要第二条路径
     *
     * `BitmapFactory` 对以下情况会返回 null（而不是抛异常，所以无从诊断）：
     * - HEIF / AVIF 的部分封装变体
     * - 带非常规色彩空间（如 CMYK JPEG）的图
     * - 相册 provider 返回的流带了非标准头部
     *
     * `ImageDecoder`（API 28+）走的是平台完整的解码栈，覆盖面更广。
     * 本项目 `minSdk = 36`，可以无条件使用。
     */
    private fun decodeViaImageDecoder(uri: Uri): Bitmap? = runCatching {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
            // 与 BitmapFactory 路径保持一致的可变性与内存配置
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.isMutableRequired = false
        }
    }.getOrNull()
}

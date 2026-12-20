package com.ashcrest.omni.core.converter.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import androidx.core.net.toUri
import com.ashcrest.omni.core.common.result.ignoreFailure
import com.ashcrest.omni.core.converter.ConvertProgress
import com.ashcrest.omni.core.converter.ConvertRequest
import com.ashcrest.omni.core.converter.FormatKind
import com.ashcrest.omni.core.converter.IConverter
import com.ashcrest.omni.core.converter.TargetFormat
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * HEIF / HEIC 图片输出：**全 framework 管线**，不依赖 FFmpeg。
 *
 * ## 为什么不用 FFmpeg
 *
 * ffmpeg-kit-full 里**没有 `heif` muxer**（`-f heif` 直接报
 * `Requested output format 'heif' is not known`）。`heic,heif` 只出现在
 * mov **demuxer** 的扩展名表里，那是读取方向。HEIF 输出需要 HEVC 编码 +
 * HEIF 容器，FFmpeg 的 HEIF muxing 从未进入发行版。
 *
 * ## framework 三步管线
 *
 * | 步骤 | 用什么 | 说明 |
 * |---|---|---|
 * | 1. 解码 | `ImageDecoder` | 支持 JPEG/PNG/WebP/HEIF/AVIF 输入，覆盖面最广 |
 * | 2. 编码 | `MediaCodec("video/hevc")` | 平台硬件 HEVC 编码器（图像帧 ≤ 4K 均可） |
 * | 3. 封装 | `MediaMuxer(MUXER_OUTPUT_HEIF)` | API 26+，输出标准 .heif / .heic |
 *
 * ## 关键细节（都实测踩过）
 *
 * - **输入约束**：HEIF 供应商编码器普遍要求宽高都是 **16 的倍数**；
 *   否则 `configure()` 直接抛异常。这里把奇数边对齐到 16。
 * - **编码器选择**：`MediaCodec.createEncoderByType("video/hevc")`
 *   返回的是平台默认 HEVC 编码器；个别设备返回软件 OMX 但同样能出图。
 * - **一帧即一张图**：输入一帧、送 EOS、等 `BUFFER_FLAG_END_OF_STREAM`，
 *   muxer `stop()` 后得到单图 HEIF。`.heic` 与 `.heif` 是同一容器的两个
 *   扩展名，Apple 用 heic，这里按目标扩展名写即可。
 * - **颜色格式**：`COLOR_FormatSurface` 走 Surface 输入（GPU/位图绘制），
 *   不需要手搞 YUV 排布。
 */
@Singleton
class HeifConverter @Inject constructor(
    @ApplicationContext private val context: Context,
) : IConverter {

    override fun supports(source: FormatKind, target: TargetFormat): Boolean =
        source == FormatKind.IMAGE &&
            (target == TargetFormat.HEIF || target == TargetFormat.HEIC)

    override suspend fun convert(
        request: ConvertRequest,
        onProgress: (ConvertProgress) -> Unit,
    ): ConvertProgress.Done = withContext(Dispatchers.IO) {
        onProgress(ConvertProgress.Running(0.05f, "读取图片"))

        val bitmap = decodeBitmap(request.sourceUri.toUri())
            ?: throw IOException("无法解码该图片，可能格式不受支持")

        val tempFile = File(context.cacheDir, "heif-${System.nanoTime()}.${request.target.extension}")
        try {
            val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_HEVC)
            // ## 必须先读编码器能力，再决定尺寸
            //
            // `createVideoFormat` 传的宽高如果超出编码器 `VideoCapabilities`
            // 的范围，`configure()` 会直接抛 `IllegalArgumentException`（消息还是空的）。
            // 模拟器上的 `c2.android.hevc.encoder` 只支持 **2×2–512×512**、
            // 码率上限 10 Mbps —— 一张 1080×2400 的截图必炸。
            //
            // 所以：按实际能力等比缩小到支持范围内，码率也夹到能力区间。
            val videoCaps = runCatching {
                codec.codecInfo
                    .getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_HEVC)
                    .videoCapabilities
            }.getOrNull()

            val (width, height) = fitToCodecCapabilities(bitmap.width, bitmap.height, videoCaps)
            val scaled = if (width != bitmap.width || height != bitmap.height) {
                val s = Bitmap.createScaledBitmap(bitmap, width, height, true)
                if (s != bitmap) bitmap.recycle()
                s
            } else {
                bitmap
            }
            if (width != bitmap.width || height != bitmap.height) {
                Timber.i("HEIF：%d×%d 超出编码器上限，已缩放到 %d×%d",
                    bitmap.width, bitmap.height, width, height)
            }

            onProgress(ConvertProgress.Running(0.2f, "HEVC 编码"))

            val format = MediaFormat.createVideoFormat(
                MediaFormat.MIMETYPE_VIDEO_HEVC,
                width,
                height,
            ).apply {
                setInteger(
                    MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface,
                )
                setInteger(MediaFormat.KEY_BIT_RATE, heifBitrate(width, height, videoCaps))
                setInteger(MediaFormat.KEY_FRAME_RATE, 30)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }

            val mux = MediaMuxer(tempFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_HEIF)
            try {
                encodeSingleFrame(codec, mux, format, scaled, onProgress)
            } catch (e: MediaCodec.CodecException) {
                throw IOException(
                    "设备 HEVC 编码器不支持该尺寸（${bitmap.width}×${bitmap.height}）：${e.message}",
                )
            } catch (e: IllegalArgumentException) {
                throw IOException(
                    "设备 HEVC 编码器无法编码该图片（${bitmap.width}×${bitmap.height}）：${e.message ?: "参数不被支持"}",
                )
            }
        } catch (t: Throwable) {
            // 第一段（codec/mux 构造与编码）失败时也清理临时文件；
            // 此前只有第二段的 finally 才删，失败会留下 heif-* 半成品
            ignoreFailure { tempFile.delete() }
            throw t
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }

        try {
            // ## 产物校验：必须真的是 HEIF，否则就是假文件
            //
            // `MediaMuxer.MUXER_OUTPUT_HEIF` 只是**请求**用 HEIF 容器，
            // 实际是否支持由设备的 `MPEG4Writer` 决定。实测模拟器
            // （API 37）上它落到了 MP4 分支，写出 `ftypmp42 / isom / mp42` ——
            // 那是一个普通 MP4，扩展名改成 `.heic` 也打不开，
            // 系统相册会报 "Not a valid HEIC/HEIF/AVIF major brand"。
            //
            // 与其产出坏文件让用户以为是自己的图有问题，不如在这里
            // 明确失败并说明原因。
            val brand = readFtypBrand(tempFile)
            if (brand != null && !isHeifBrand(brand)) {
                throw IOException(
                    "当前设备的系统封装器不支持 HEIF 容器（产出的是 $brand），无法生成 HEIC/HEIF",
                )
            }

            onProgress(ConvertProgress.Running(0.9f, "写入文件"))
            val outputName = buildOutputName(request)
            val uri = StorageWriter.writeFile(
                context = context,
                treeUri = request.outputTreeUri,
                temp = tempFile,
                displayName = outputName,
                mimeType = request.target.mimeType,
            )
            onProgress(ConvertProgress.Running(1f, "完成"))
            ConvertProgress.Done(uri.toString(), outputName)
        } finally {
            ignoreFailure { tempFile.delete() }
        }
    }

    /**
     * 读 ISOBMFF 的 `ftyp` box，返回 major brand（如 `heic` / `mif1` / `mp42`）。
     *
     * 文件结构：`[size:4][type:4][majorBrand:4][minorVersion:4][compatible:...]`。
     * 读不到返回 null（由调用方按「无法校验」处理）。
     */
    private fun readFtypBrand(file: File): String? = runCatching {
        if (file.length() < 12L) return@runCatching null
        file.inputStream().use { ins ->
            val head = ByteArray(12)
            if (ins.read(head) < 12) return@runCatching null
            val type = String(head, 4, 4, Charsets.US_ASCII)
            if (type != "ftyp") return@runCatching null
            String(head, 8, 4, Charsets.US_ASCII)
        }
    }.getOrNull()

    /** HEIF 家族的 major brand（见 ISO/IEC 23008-12） */
    private fun isHeifBrand(brand: String): Boolean =
        brand in setOf("heic", "heix", "heim", "heis", "hevc", "hevx", "mif1", "msf1", "avif", "avis")

    /**
     * 编码一帧并封装，**结束时必须已经 `mux.stop()`**。
     *
     * ## Surface 输入不能 `dequeueInputBuffer`
     *
     * `MediaCodec` 一旦用 `createInputSurface()` 配置，输入缓冲区由 Surface
     * 的 BufferQueue 直接送给编码器，**不能**再调 `dequeueInputBuffer` ——
     * 实测直接抛：
     *
     * ```
     * IllegalStateException: dequeueInputBuffer can't be used with input surface
     * ```
     *
     * 送 EOS 唯一正确的方式是 `signalEndOfInputStream()`。
     *
     * ## `mux.stop()` 必须在写盘之前
     *
     * `MediaMuxer` 的索引（`moov`/`meta`）在 `stop()` 时才写入。早期调用方
     * 先把 `tempFile` 拷给 `StorageWriter`、之后才 `stop()`，等于拷走了
     * 一个没有索引的半成品 —— 文件会打不开。现在 `stop()` 放在本函数的
     * `finally` 里，返回时文件已经完整。
     */
    private fun encodeSingleFrame(
        codec: MediaCodec,
        mux: MediaMuxer,
        format: MediaFormat,
        bitmap: Bitmap,
        onProgress: (ConvertProgress) -> Unit,
    ) {
        // 把 configure/createInputSurface/start 也放进 try：设备缺 HEVC 编码器或
        // configure() 抛 IllegalArgumentException（模拟器常见）时，codec 也必须被释放
        var surface: android.view.Surface? = null
        var muxerStarted = false
        var trackIndex = -1
        val info = MediaCodec.BufferInfo()

        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            surface = codec.createInputSurface()
            codec.start()

            // 把位图画进 Surface
            val canvas = surface!!.lockHardwareCanvas()
            try {
                canvas.drawBitmap(bitmap, 0f, 0f, null)
            } finally {
                surface!!.unlockCanvasAndPost(canvas)
            }

            // 送 EOS：Surface 输入只能用 signalEndOfInputStream
            codec.signalEndOfInputStream()

            onProgress(ConvertProgress.Running(0.5f, "编码中"))

            var drained = false
            var attempts = 0
            while (!drained && attempts < 300) {
                attempts++
                when (val outIndex = codec.dequeueOutputBuffer(info, 10_000)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        trackIndex = mux.addTrack(codec.outputFormat)
                        mux.start()
                        muxerStarted = true
                    }
                    MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                    else -> if (outIndex >= 0) {
                        val buffer: ByteBuffer? = codec.getOutputBuffer(outIndex)
                        if (buffer != null && info.size > 0 && trackIndex >= 0 && muxerStarted) {
                            // 跳过 codec-specific（csd-0），HEIF 不需要
                            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                                mux.writeSampleData(trackIndex, buffer, info)
                            }
                        }
                        codec.releaseOutputBuffer(outIndex, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            drained = true
                        }
                    }
                }
            }
            if (!muxerStarted) {
                throw IOException("HEVC 编码器未产出有效数据，请重试")
            }
            onProgress(ConvertProgress.Running(0.8f, "封装 HEIF"))
        } finally {
            ignoreFailure { surface?.release() }
            ignoreFailure { codec.stop() }
            ignoreFailure { codec.release() }
            // `stop()` 写出容器索引；必须在调用方拷贝文件之前完成。
            if (muxerStarted) ignoreFailure { mux.stop() }
            // MediaMuxer 必须 release；此前只 stop 不 release（native 资源未释放）
            ignoreFailure { mux.release() }
        }
    }

    private fun decodeBitmap(uri: Uri): Bitmap? = runCatching {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.isMutableRequired = false
        }
    }.getOrNull()

    private fun align16(v: Int): Int = ((v + 15) / 16) * 16

    /**
     * 把 (srcW × srcH) 等比缩到编码器 `VideoCapabilities` 支持的范围内，
     * 并按编码器要求的对齐粒度取整。
     *
     * 有些设备的 HEVC 编码器能力很小（模拟器的 `c2.android.hevc.encoder`
     * 只有 512×512），不缩放就会在 `configure()` 直接抛异常。
     * 拿不到能力信息时退回「16 对齐、不缩放」的保守路径。
     */
    private fun fitToCodecCapabilities(
        srcW: Int,
        srcH: Int,
        caps: MediaCodecInfo.VideoCapabilities?,
    ): Pair<Int, Int> {
        if (caps == null) return align16(srcW) to align16(srcH)

        val maxW = runCatching { caps.supportedWidths.upper }.getOrDefault(Int.MAX_VALUE)
        val maxH = runCatching { caps.supportedHeights.upper }.getOrDefault(Int.MAX_VALUE)
        val minW = runCatching { caps.supportedWidths.lower }.getOrDefault(2).coerceAtLeast(2)
        val minH = runCatching { caps.supportedHeights.lower }.getOrDefault(2).coerceAtLeast(2)
        val alignW = runCatching { caps.widthAlignment }.getOrDefault(16).coerceAtLeast(2)
        val alignH = runCatching { caps.heightAlignment }.getOrDefault(16).coerceAtLeast(2)

        // 等比缩放：只缩不放
        val scale = minOf(1.0, maxW.toDouble() / srcW, maxH.toDouble() / srcH)
        var w = (srcW * scale).toInt().coerceAtMost(maxW)
        var h = (srcH * scale).toInt().coerceAtMost(maxH)

        // 向下取整到对齐粒度（不能向上，否则可能又超出上限）
        w = (w / alignW) * alignW
        h = (h / alignH) * alignH
        w = w.coerceAtLeast(((minW + alignW - 1) / alignW) * alignW)
        h = h.coerceAtLeast(((minH + alignH - 1) / alignH) * alignH)

        // 极端情况下按能力上限兜底
        return w.coerceAtMost(maxW) to h.coerceAtMost(maxH)
    }

    /** HEIF 静态图的合理码率：约 0.12 bit/pixel，并夹到编码器允许的区间内 */
    private fun heifBitrate(w: Int, h: Int, caps: MediaCodecInfo.VideoCapabilities?): Int {
        val wanted = (w.toLong() * h * 0.12).toInt().coerceIn(1_000_000, 40_000_000)
        val range = runCatching { caps?.bitrateRange }.getOrNull() ?: return wanted
        return wanted.coerceIn(range.lower.coerceAtLeast(1), range.upper)
    }

    private fun buildOutputName(request: ConvertRequest): String {
        val base = request.sourceName.substringBeforeLast('.', request.sourceName)
        return "$base.${request.target.extension}"
    }
}

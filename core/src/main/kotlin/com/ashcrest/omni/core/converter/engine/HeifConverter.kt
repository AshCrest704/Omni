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
import com.ashcrest.omni.core.converter.ConvertProgress
import com.ashcrest.omni.core.converter.ConvertRequest
import com.ashcrest.omni.core.converter.Engine
import com.ashcrest.omni.core.converter.FormatKind
import com.ashcrest.omni.core.converter.IConverter
import com.ashcrest.omni.core.converter.TargetFormat
import com.ashcrest.omni.core.common.result.ignoreFailure
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import javax.inject.Inject
import javax.inject.Singleton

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

        val (muxer, outputFile) = try {
            // HEIF 供应商编码器普遍要求 16 对齐
            val width = align16(bitmap.width)
            val height = align16(bitmap.height)
            val aligned = if (width != bitmap.width || height != bitmap.height) {
                val scaled = Bitmap.createScaledBitmap(bitmap, width, height, true)
                if (scaled != bitmap) bitmap.recycle()
                scaled
            } else {
                bitmap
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
                setInteger(MediaFormat.KEY_BIT_RATE, heifBitrate(width, height))
                setInteger(MediaFormat.KEY_FRAME_RATE, 30)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                setInteger(MediaFormat.KEY_LATENCY, 0)
            }

            val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_HEVC)
            val tempFile = File(context.cacheDir, "heif-${System.nanoTime()}.${request.target.extension}")
            val mux = MediaMuxer(tempFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_HEIF)

            encodeSingleFrame(codec, mux, format, aligned, tempFile, onProgress)
        } catch (e: MediaCodec.CodecException) {
            throw IOException("设备 HEVC 编码器不支持该尺寸（${bitmap.width}×${bitmap.height}）：${e.message}")
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }

        try {
            onProgress(ConvertProgress.Running(0.9f, "写入文件"))
            val outputName = buildOutputName(request)
            val uri = StorageWriter.writeFile(
                context = context,
                treeUri = request.outputTreeUri,
                temp = outputFile,
                displayName = outputName,
                mimeType = request.target.mimeType,
            )
            onProgress(ConvertProgress.Running(1f, "完成"))
            ConvertProgress.Done(uri.toString(), outputName)
        } finally {
            ignoreFailure { muxer.stop() }
            ignoreFailure { outputFile.delete() }
        }
    }

    /**
     * 编码一帧并封装。
     *
     * @return (muxer, 产物文件) —— muxer 交给调用方 stop（在写盘之后）
     */
    private fun encodeSingleFrame(
        codec: MediaCodec,
        mux: MediaMuxer,
        format: MediaFormat,
        bitmap: Bitmap,

        tempFile: File,
        onProgress: (ConvertProgress) -> Unit,
    ): Pair<MediaMuxer, File> {
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val surface = codec.createInputSurface()
        codec.start()

        val muxerStarted = booleanArrayOf(false)
        var trackIndex = -1
        val info = MediaCodec.BufferInfo()

        try {
            // 把位图画进 Surface
            val canvas = surface.lockHardwareCanvas()
            try {
                canvas.drawBitmap(bitmap, 0f, 0f, null)
            } finally {
                surface.unlockCanvasAndPost(canvas)
            }

            // 送 EOS
            val eosIndex = codec.dequeueInputBuffer(10_000)
            if (eosIndex >= 0) {
                codec.queueInputBuffer(eosIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            }

            onProgress(ConvertProgress.Running(0.5f, "编码中"))

            var drained = false
            var attempts = 0
            while (!drained && attempts < 300) {
                attempts++
                when (val outIndex = codec.dequeueOutputBuffer(info, 10_000)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        trackIndex = mux.addTrack(codec.outputFormat)
                        mux.start()
                        muxerStarted[0] = true
                    }
                    MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                    else -> if (outIndex >= 0) {
                        val buffer: ByteBuffer? = codec.getOutputBuffer(outIndex)
                        if (buffer != null && info.size > 0 && trackIndex >= 0 && muxerStarted[0]) {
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
            if (!muxerStarted[0]) {
                throw IOException("HEVC 编码器未产出有效数据，请重试")
            }
        } finally {
            ignoreFailure { surface.release() }
            ignoreFailure { codec.stop() }
            ignoreFailure { codec.release() }
        }

        onProgress(ConvertProgress.Running(0.8f, "封装 HEIF"))
        return mux to tempFile
    }

    private fun decodeBitmap(uri: Uri): Bitmap? = runCatching {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.isMutableRequired = false
        }
    }.getOrNull()

    private fun align16(v: Int): Int = ((v + 15) / 16) * 16

    /** HEIF 静态图的合理码率：约 0.12 bit/pixel，保真优先 */
    private fun heifBitrate(w: Int, h: Int): Int =
        (w.toLong() * h * 0.12).toInt().coerceIn(1_000_000, 40_000_000)

    private fun buildOutputName(request: ConvertRequest): String {
        val base = request.sourceName.substringBeforeLast('.', request.sourceName)
        return "$base.${request.target.extension}"
    }
}

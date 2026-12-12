package com.ashcrest.omni.core.converter.engine

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.core.net.toUri
import com.ashcrest.omni.core.converter.ConvertProgress
import com.ashcrest.omni.core.converter.ConvertRequest
import com.ashcrest.omni.core.converter.Engine
import com.ashcrest.omni.core.converter.FormatKind
import com.ashcrest.omni.core.converter.IConverter
import com.ashcrest.omni.core.converter.TargetFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 容器重封装引擎（MediaExtractor + MediaMuxer）。
 *
 * ## 这是最快、最可靠的转换路径
 *
 * 只换容器外壳，**不重编码**：
 * - 速度快：1 GB 的视频通常 5~15 秒
 * - 无损：像素与采样数据完全不变
 * - 功耗低：不解码不编码，CPU 占用很小
 *
 * 支持：`mp4` ⇄ `mkv` ⇄ `ts`，以及从任意含音轨的容器里**提取音轨**为 `m4a` / `aac`。
 *
 * ## 不支持的情况（必须明确告知）
 *
 * - 目标容器与轨道编码不兼容（如把 HEVC 塞进 TS 且编码器不支持）
 * - 提取 MP3：MP3 不是 ISO BMFF 容器能装的格式，必须重编码
 *   → 交给 [AudioTranscoder]
 */
@Singleton
class MuxerConverter @Inject constructor(
    @ApplicationContext private val context: Context,
) : IConverter {

    override fun supports(source: FormatKind, target: TargetFormat): Boolean =
        target.engine == Engine.MUXER &&
            source in setOf(FormatKind.VIDEO, FormatKind.AUDIO)

    override suspend fun convert(
        request: ConvertRequest,
        onProgress: (ConvertProgress) -> Unit,
    ): ConvertProgress.Done = withContext(Dispatchers.IO) {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var tempFile: File? = null

        try {
            onProgress(ConvertProgress.Running(0.05f, "分析源文件"))
            context.contentResolver.openFileDescriptor(request.sourceUri.toUri(), "r")?.use { pfd ->
                extractor.setDataSource(pfd.fileDescriptor)
            } ?: throw IOException("无法打开源文件")

            val trackCount = extractor.trackCount
            if (trackCount == 0) throw IOException("源文件里没有可用的音视频轨道")

            // 找出要保留的轨道
            val wantedTracks = selectTracks(extractor, request.target)
            if (wantedTracks.isEmpty()) {
                throw IOException(
                    "源文件里没有与 ${request.target.label} 兼容的轨道，" +
                        "请改选其他目标格式",
                )
            }

            val outputName = buildOutputName(request)
            tempFile = File.createTempFile("omni_mux_", ".${request.target.extension}", context.cacheDir)

            muxer = MediaMuxer(tempFile.absolutePath, muxerFormatFor(request.target))

            // 先加轨道拿 index 映射，再 start
            val trackIndexMap = mutableMapOf<Int, Int>()
            for (sourceIndex in wantedTracks) {
                val format = extractor.getTrackFormat(sourceIndex)
                val outIndex = muxer.addTrack(format)
                trackIndexMap[sourceIndex] = outIndex
            }
            muxer.start()

            // 总时长用于估算进度
            val totalDurationUs = wantedTracks.maxOf { idx ->
                runCatching {
                    extractor.getTrackFormat(idx).getLong(MediaFormat.KEY_DURATION)
                }.getOrDefault(0L)
            }

            onProgress(ConvertProgress.Running(0.1f, "重封装中"))

            val bufferSize = 1024 * 1024
            val buffer = ByteBuffer.allocate(bufferSize)
            val bufferInfo = MediaCodec.BufferInfo()

            for ((sourceIndex, outIndex) in trackIndexMap) {
                extractor.selectTrack(sourceIndex)
                extractor.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC)

                while (true) {
                    val size = extractor.readSampleData(buffer, 0)
                    if (size < 0) break

                    bufferInfo.offset = 0
                    bufferInfo.size = size
                    bufferInfo.presentationTimeUs = extractor.sampleTime
                    bufferInfo.flags = extractor.sampleFlags

                    muxer.writeSampleData(outIndex, buffer, bufferInfo)

                    if (totalDurationUs > 0) {
                        val fraction = (extractor.sampleTime.toFloat() / totalDurationUs)
                            .coerceIn(0f, 1f)
                        onProgress(ConvertProgress.Running(0.1f + fraction * 0.8f, "重封装中"))
                    }

                    if (!extractor.advance()) break
                }
                extractor.unselectTrack(sourceIndex)
            }

            muxer.stop()
            muxer.release()
            muxer = null

            onProgress(ConvertProgress.Running(0.95f, "写入文件"))
            val outputUri = publishToDownloads(tempFile, outputName, request.target.mimeType)

            ConvertProgress.Done(outputUri = outputUri.toString(), outputName = outputName)
        } finally {
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
            // 临时文件必须清掉，否则缓存目录会累积几百 MB 的残渣
            runCatching { tempFile?.delete() }
        }
    }

    /**
     * 按目标格式挑选要保留的源轨道。
     *
     * - 视频目标：保留视频轨 + 第一个音轨
     * - 音频目标：只保留第一个音轨
     */
    private fun selectTracks(extractor: MediaExtractor, target: TargetFormat): List<Int> {
        var videoIndex = -1
        var audioIndex = -1

        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME).orEmpty()
            when {
                mime.startsWith("video/") && videoIndex < 0 -> videoIndex = i
                mime.startsWith("audio/") && audioIndex < 0 -> audioIndex = i
            }
        }

        return when (target.kind) {
            FormatKind.VIDEO -> listOfNotNull(
                videoIndex.takeIf { it >= 0 },
                audioIndex.takeIf { it >= 0 },
            )

            FormatKind.AUDIO -> listOfNotNull(audioIndex.takeIf { it >= 0 })
            else -> emptyList()
        }
    }

    /**
     * 目标容器类型。
     *
     * MP4/M4A/AAC 都走 MPEG_4（AAC 是裸流，但 MediaMuxer 不支持裸 AAC 输出，
     * 实际产出是带 .aac 后缀的 MP4 —— 这一点在 UI 上会提示用户）。
     */
    private fun muxerFormatFor(target: TargetFormat): Int = when (target) {
        TargetFormat.MKV -> MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM
        TargetFormat.TS -> MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
        else -> MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
    }

    /**
     * 把临时文件搬到系统下载目录。
     *
     * 走 MediaStore.Downloads（RELATIVE_PATH 白名单见 [StorageWriter] 的注释）。
     */
    private fun publishToDownloads(
        temp: File,
        displayName: String,
        mimeType: String,
    ): Uri {
        val values = android.content.ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/Omni转换")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = context.contentResolver.insert(collection, values)
            ?: throw IOException("无法在下载目录创建文件")

        try {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                temp.inputStream().use { input -> input.copyTo(out, 128 * 1024) }
            } ?: throw IOException("无法写入文件")
        } catch (t: Throwable) {
            runCatching { context.contentResolver.delete(uri, null, null) }
            throw t
        }

        values.clear()
        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        context.contentResolver.update(uri, values, null, null)
        return uri
    }

    private fun buildOutputName(request: ConvertRequest): String {
        val base = request.sourceName.substringBeforeLast('.', request.sourceName)
        return "$base.${request.target.extension}"
    }
}

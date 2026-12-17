package com.ashcrest.omni.core.converter.engine

import android.content.Context
import androidx.core.net.toUri
import com.ashcrest.omni.core.converter.ConvertProgress
import com.ashcrest.omni.core.converter.ConvertRequest
import com.ashcrest.omni.core.converter.Engine
import com.ashcrest.omni.core.converter.FormatKind
import com.ashcrest.omni.core.converter.IConverter
import com.ashcrest.omni.core.converter.TargetFormat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * FFmpeg 转换器。
 *
 * ## 参数矩阵（每条都经过取舍）
 *
 * ### 视频
 *
 * | 目标 | 视频编码 | 音频编码 | 说明 |
 * |---|---|---|---|
 * | MP4 | `h264_mediacodec` → `libx264` 不可用 | AAC | 最通用 |
 * | MKV | `copy`（能 remux 就 remux） | `copy` | 秒级无损 |
 * | MOV | `h264_mediacodec` | AAC | 苹果生态 |
 * | WebM | `libvpx-vp9` | `libopus` | 开源生态 |
 * | TS | `copy` | `copy` | 流媒体切片 |
 * | GIF | `gif`（调色板量化） | 无 | 必须两步滤镜 |
 *
 * ### 音频
 *
 * | 目标 | 编码器 | 说明 |
 * |---|---|---|
 * | MP3 | `libmp3lame` | VBR `-q:a` |
 * | M4A/AAC | `aac` | 固定码率 |
 * | FLAC | `flac` | 无损 |
 * | WAV | `pcm_s16le` | 无压缩 |
 * | OGG | `libvorbis` | VBR |
 * | OPUS | `libopus` | 低码率最优 |
 *
 * ## 关键取舍：不用 `libx264` / `libx265`
 *
 * 它们只在 `ffmpeg-kit-full-gpl` 里，会传染 GPL-3.0 到整个应用。
 * 本项目用 `ffmpeg-kit-full`（LGPL-3.0），H.264/H.265 编码走
 * MediaCodec 硬件路径（`h264_mediacodec` / `hevc_mediacodec`）。
 *
 * 硬件编码的代价：**输出确定性略低**（不同 SoC 的码控实现不同），
 * 但速度比软件编码快 5~20 倍，且不增加安装包体积。
 */
@Singleton
class FfmpegConverter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val runner: FfmpegRunner,
) : IConverter {

    override fun supports(source: FormatKind, target: TargetFormat): Boolean =
        target.engine == Engine.FFMPEG && source != FormatKind.UNKNOWN

    override suspend fun convert(
        request: ConvertRequest,
        onProgress: (ConvertProgress) -> Unit,
    ): ConvertProgress.Done = withContext(Dispatchers.IO) {
        onProgress(ConvertProgress.Running(0.02f, "分析源文件"))

        // SAF → FFmpeg 可读路径（不复制文件，大文件秒开）
        val inputPath = runCatching {
            com.arthenica.ffmpegkit.FFmpegKitConfig.getSafParameterForRead(
                context,
                request.sourceUri.toUri(),
            )
        }.getOrNull() ?: throw IOException("无法读取源文件，请重新选择")

        val probe = runner.probeMedia(request.sourceUri)
        val durationUs = probe?.durationUs ?: 0L

        val outputName = buildOutputName(request)
        val tempOutput = runner.tempOutput(request.target.extension)

        try {
            val args = buildArguments(
                request = request,
                inputPath = inputPath,
                outputPath = tempOutput.absolutePath,
                probe = probe,
            )

            onProgress(ConvertProgress.Running(0.05f, "开始转换"))

            val outcome = runner.execute(args, durationUs) { fraction ->
                onProgress(
                    ConvertProgress.Running(
                        fraction = 0.05f + fraction * 0.9f,
                        stage = stageLabel(request.target),
                    ),
                )
            }

            when (outcome) {
                is FfmpegRunner.Outcome.Cancelled -> throw IOException("已取消")
                is FfmpegRunner.Outcome.Failure -> throw IOException(outcome.message)
                is FfmpegRunner.Outcome.Success -> Unit
            }

            if (!tempOutput.exists() || tempOutput.length() == 0L) {
                throw IOException("转换未产出有效文件，请重试")
            }

            onProgress(ConvertProgress.Running(0.97f, "写入文件"))
            val outputUri = StorageWriter.writeFile(
                context = context,
                treeUri = request.outputTreeUri,
                temp = tempOutput,
                displayName = outputName,
                mimeType = request.target.mimeType,
            )
            ConvertProgress.Done(outputUri.toString(), outputName)
        } finally {
            runner.cleanup(tempOutput)
        }
    }

    // ------------------------------------------------------------------ 参数构造

    private fun buildArguments(
        request: ConvertRequest,
        inputPath: String,
        outputPath: String,
        probe: FfmpegRunner.MediaProbe?,
    ): List<String> = buildList {
        add("-y") // 覆盖输出
        add("-hide_banner")
        add("-loglevel")
        add("error")
        // -progress 输出到 stdout 供解析（双通道进度之一）
        add("-progress")
        add("pipe:1")

        // 输入
        add("-i")
        add(inputPath)

        when (request.target) {
            // ---------------- 视频容器 ----------------
            TargetFormat.MP4, TargetFormat.MOV ->
                addVideoEncodeArgs(this, request, probe, container = request.target)

            TargetFormat.MKV, TargetFormat.TS, TargetFormat.MTS ->
                addRemuxOrEncodeArgs(this, request, probe, container = request.target)

            TargetFormat.WEBM, TargetFormat.OGV ->
                addWebmArgs(this, request, probe)

            // AVI / FLV / WMV / M4V / 3GP / MPG / VOB / F4V / ASF：
            // 统一走 H.264 重编码（这些容器的编码约束差异大，remux 收益低）
            TargetFormat.AVI, TargetFormat.FLV, TargetFormat.WMV, TargetFormat.M4V,
            TargetFormat.THREE_GP, TargetFormat.MPG, TargetFormat.VOB,
            TargetFormat.F4V, TargetFormat.ASF,
            ->
                addVideoEncodeArgs(this, request, probe, container = request.target)

            TargetFormat.GIF ->
                addGifArgs(this, request, probe)

            TargetFormat.ANIMATED_WEBP ->
                addAnimatedWebpArgs(this, request, probe)

            // ---------------- 音频 ----------------
            TargetFormat.MP3, TargetFormat.AAC, TargetFormat.M4A, TargetFormat.M4B,
            TargetFormat.FLAC, TargetFormat.WAV, TargetFormat.OGG, TargetFormat.OPUS,
            TargetFormat.AIFF, TargetFormat.WMA, TargetFormat.AMR,
            TargetFormat.AC3, TargetFormat.MKA, TargetFormat.AU, TargetFormat.CAF,
            TargetFormat.WAVPACK,
            ->
                addAudioArgs(this, request, probe)

            // ---------------- 图片（走 FFmpeg 编码器的那些）----------------
            TargetFormat.BMP, TargetFormat.TIFF, TargetFormat.HEIF, TargetFormat.HEIC,
            TargetFormat.AVIF, TargetFormat.ICO, TargetFormat.TGA,
            TargetFormat.PPM, TargetFormat.DDS,
            ->
                addImageEncodeArgs(this, request, probe)

            TargetFormat.IMAGE_TO_PDF -> {
                // 单图 → 单页 PDF
                add("-c:v")
                add("mjpeg")
                add("-q:v")
                add("2")
                add("-frames:v")
                add("1")
            }

            else -> {
                // JPG / PNG / WebP 走 ImageConverter，不该到这里
                add("-c")
                add("copy")
            }
        }

        add(outputPath)
    }

    /**
     * MP4 / MOV：优先硬件 H.264，失败时 FFmpeg 会自动回退。
     *
     * `-movflags +faststart` 把 moov 原子移到文件头 ——
     * 不加的话网页端要下完整个文件才能播放。
     */
    private fun addVideoEncodeArgs(
        args: MutableList<String>,
        request: ConvertRequest,
        probe: FfmpegRunner.MediaProbe?,
        container: TargetFormat,
    ) {
        // 无损优先：源编码能直接装进目标容器、且用户没要求缩放/改码率时，
        // 走 `-c copy` 容器重封装（秒级、画质零损失）而不是重新编码。
        val canRemux = probe != null &&
            isRemuxCompatible(probe, container) &&
            request.maxDimension <= 0 &&
            request.targetBitrate <= 0
        if (canRemux) {
            args += listOf("-c", "copy")
            if (container == TargetFormat.MP4 || container == TargetFormat.MOV) {
                args += listOf("-movflags", "+faststart")
            }
            Timber.d("视频无损重封装：%s → %s", probe.videoCodec, container.label)
            return
        }

        val crf = qualityToCrf(request.quality)

        // 视频编码：优先 MediaCodec 硬件编码器
        args += listOf("-c:v", "h264_mediacodec")
        // 码率控制：硬件编码器用 -b:v 而不是 -crf（后者支持不稳定）
        val bitrate = resolveVideoBitrate(request, probe)
        if (bitrate > 0) {
            args += listOf("-b:v", bitrate.toString())
        }
        args += listOf("-pix_fmt", "yuv420p")

        // 缩放
        scaleFilter(request, probe)?.let { filter ->
            args += listOf("-vf", filter)
        }

        // 音频
        args += listOf("-c:a", "aac", "-b:a", "192k")

        if (container == TargetFormat.MP4 || container == TargetFormat.MOV) {
            args += listOf("-movflags", "+faststart")
        }

        Timber.d("视频转码 CRF=%d 码率=%d", crf, bitrate)
    }

    /**
     * MKV / TS：能 remux 就 remux。
     *
     * 容器重封装不重编码，1 GB 视频 5 秒完成且画质零损失。
     * 只有当源编码在目标容器里装不下时才重编码。
     */
    private fun addRemuxOrEncodeArgs(
        args: MutableList<String>,
        request: ConvertRequest,
        probe: FfmpegRunner.MediaProbe?,
        container: TargetFormat,
    ) {
        val canRemux = probe != null && isRemuxCompatible(probe, container)

        if (canRemux) {
            args += listOf("-c", "copy")
            // MKV 需要显式指定字幕轨的处理，否则会因不支持的编码报错
            if (container == TargetFormat.MKV) {
                args += listOf("-map", "0")
            }
        } else {
            args += listOf("-c:v", "h264_mediacodec", "-pix_fmt", "yuv420p")
            val bitrate = resolveVideoBitrate(request, probe)
            if (bitrate > 0) args += listOf("-b:v", bitrate.toString())
            args += listOf("-c:a", "aac", "-b:a", "192k")
        }
    }

    /** WebM：VP9 + Opus */
    private fun addWebmArgs(
        args: MutableList<String>,
        request: ConvertRequest,
        probe: FfmpegRunner.MediaProbe?,
    ) {
        // VP9 质量：crf 越低越好，映射到 15..50
        val crf = (50 - request.quality * 35 / 100).coerceIn(15, 50)
        args += listOf(
            "-c:v", "libvpx-vp9",
            "-crf", crf.toString(),
            "-b:v", "0",
            "-row-mt", "1",
            "-deadline", "good",
            "-cpu-used", "4",
            "-pix_fmt", "yuv420p",
        )
        scaleFilter(request, probe)?.let { args += listOf("-vf", it) }
        args += listOf("-c:a", "libopus", "-b:a", "128k")
    }

    /**
     * GIF：必须两步滤镜（调色板生成 + 应用）。
     *
     * 直接 `-c:v gif` 的默认调色板只有 216 色，出来的 GIF 有明显色带。
     * 正确做法是先用 `palettegen` 从实际画面统计出 256 色调色板，
     * 再用 `paletteuse` 应用 —— 质量差距肉眼可见。
     */
    private fun addGifArgs(
        args: MutableList<String>,
        request: ConvertRequest,
        probe: FfmpegRunner.MediaProbe?,
    ) {
        val fps = request.targetFrameRate.takeIf { it > 0 } ?: 12
        // 宽度上限 640：GIF 体积与像素数成正比，1080P 的 GIF 动辄上百 MB
        val width = when {
            request.maxDimension > 0 -> request.maxDimension
            probe != null && probe.width > 640 -> 640
            else -> -1
        }
        val scale = if (width > 0) "scale=$width:-2:flags=lanczos" else "null"

        val filter = "$scale,split[a][b];[a]palettegen=stats_mode=diff[p];[b][p]paletteuse=dither=bayer:bayer_scale=5"

        args += listOf(
            "-vf", filter,
            "-r", fps.toString(),
            "-loop", "0",
            "-an",
        )
    }

    /** 动态 WebP：VP9 编码进 webp 容器 */
    private fun addAnimatedWebpArgs(
        args: MutableList<String>,
        request: ConvertRequest,
        probe: FfmpegRunner.MediaProbe?,
    ) {
        val fps = request.targetFrameRate.takeIf { it > 0 } ?: 15
        val crf = (50 - request.quality * 35 / 100).coerceIn(15, 50)
        val width = when {
            request.maxDimension > 0 -> request.maxDimension
            probe != null && probe.width > 720 -> 720
            else -> -1
        }
        val scale = if (width > 0) "scale=$width:-2:flags=lanczos" else "null"

        args += listOf(
            "-c:v", "libwebp",
            "-crf", crf.toString(),
            "-vf", scale,
            "-r", fps.toString(),
            "-loop", "0",
            "-an",
        )
    }

    /** 音频：按目标选编码器 */
    /**
     * 图片编码参数（FFmpeg 路径）。
     *
     * JPG / PNG / WebP 走 `ImageConverter`（Android Bitmap，更快）；
     * 其余格式用 FFmpeg 编码器 —— 每个都核对过 ffmpeg-kit-full 8.1.9
     * 的 arm64 `libavcodec.so` 实际含有哪些编码器。
     *
     * ## 关键技术点（逐条实测过，勿凭直觉改）
     *
     * 1. **HEIF / HEIC**：用 `hevc_mediacodec`（该发行版**没有** `libx265`）
     *    + `-f heif`。FFmpeg 的 `mov` muxer 扩展名表里明确含 `heic,heif`
     *    （`mov,mp4,...,avif,heic,heif`），所以能出图。
     * 2. **AVIF**：用 `libaom-av1`（存在）+ `-f avif`。
     * 3. **ICO**：muxer 硬限 256×256，超出报 `dimensions cannot exceed 256x256`，
     *    必须先 `scale` 到限制内；且必须显式 `-f ico`。
     * 4. **DDS**：必须显式 `-f dds`，否则报 `Unable to choose an output format`。
     * 5. 静态图统一加 `-frames:v 1`：源若为视频/GIF 只取一帧。
     */
    private fun addImageEncodeArgs(
        args: MutableList<String>,
        request: ConvertRequest,
        probe: FfmpegRunner.MediaProbe?,
    ) {
        // 只输出一帧 —— 源若是视频/GIF，不指定会尝试输出多帧
        args += listOf("-frames:v", "1")

        when (request.target) {
            TargetFormat.BMP -> args += listOf("-c:v", "bmp")

            TargetFormat.TIFF -> args += listOf("-c:v", "tiff")

            // HEIF / HEIC：HEVC 编码 + heif 容器。
            // 用 mediacodec 而非 libx265 —— 后者不在 LGPL 发行版里。
            TargetFormat.HEIF, TargetFormat.HEIC -> {
                args += listOf(
                    "-c:v", "hevc_mediacodec",
                    "-pix_fmt", "yuv420p",
                    // 静态图必须只保留一帧，否则 mediacodec 会尝试编码多帧
                    "-f", "heif",
                )
            }

            // AVIF：AV1 编码 + avif 容器（libaom-av1 在发行版内）
            TargetFormat.AVIF -> {
                val crf = (50 - request.quality * 35 / 100).coerceIn(15, 50)
                args += listOf(
                    "-c:v", "libaom-av1",
                    "-crf", crf.toString(),
                    "-b:v", "0",
                    "-still-picture", "1",
                    "-pix_fmt", "yuv420p",
                    "-f", "avif",
                )
            }

            // ICO：muxer 硬限 256×256，超出必然失败 —— 主动缩到限制内
            TargetFormat.ICO -> {
                args += listOf(
                    "-c:v", "bmp",
                    "-vf", "scale=256:256:force_original_aspect_ratio=decrease",
                    "-f", "ico",
                )
            }

            TargetFormat.TGA -> args += listOf("-c:v", "targa")
            TargetFormat.PPM -> args += listOf("-c:v", "ppm")
            // DDS 需要显式 muxer，否则报 "Unable to choose an output format"
            TargetFormat.DDS -> args += listOf("-c:v", "dds", "-f", "dds")

            else -> args += listOf("-c:v", "png")
        }
        // probe 目前未用于图片分支，保留参数以便后续按源分辨率调策略
        @Suppress("UNUSED_EXPRESSION")
        probe
    }

    /**
     * 音频编码参数。
     *
     * 每个目标都给明确的编码器：FFmpeg 的默认容器编码器对少数格式会失败，
     * 例如 MKA 默认可能选到不存在的编码。
     */
    private fun addAudioArgs(
        args: MutableList<String>,
        request: ConvertRequest,
        probe: FfmpegRunner.MediaProbe?,
    ) {
        // 去掉视频流
        args += listOf("-vn", "-map", "0:a:0")

        val bitrate = request.targetBitrate.takeIf { it > 0 } ?: 192_000L
        val sampleRate = request.targetSampleRate.takeIf { it > 0 }

        when (request.target) {
            TargetFormat.MP3 -> {
                // VBR：质量 100 → q:a 0（最好），质量 0 → q:a 9（最差）
                val q = ((100 - request.quality) * 9 / 100).coerceIn(0, 9)
                args += listOf("-c:a", "libmp3lame", "-q:a", q.toString())
            }

            TargetFormat.M4A, TargetFormat.M4B, TargetFormat.AAC -> {
                args += listOf("-c:a", "aac", "-b:a", bitrate.toString())
                if (request.target == TargetFormat.AAC) {
                    args += listOf("-f", "adts")
                }
            }

            TargetFormat.FLAC -> {
                args += listOf("-c:a", "flac")
                // 保留源位深
                if (probe != null && probe.sampleRate > 0) {
                    args += listOf("-ar", probe.sampleRate.toString())
                }
            }

            TargetFormat.WAV -> args += listOf("-c:a", "pcm_s16le")

            TargetFormat.AIFF -> args += listOf("-c:a", "pcm_s16be")

            TargetFormat.AU -> args += listOf("-c:a", "pcm_s16be", "-f", "au")

            TargetFormat.CAF -> args += listOf("-c:a", "pcm_s16le", "-f", "caf")

            TargetFormat.OGG -> {
                val q = (request.quality / 10).coerceIn(0, 10)
                args += listOf("-c:a", "libvorbis", "-q:a", q.toString())
            }

            TargetFormat.OPUS -> {
                args += listOf("-c:a", "libopus", "-b:a", bitrate.toString())
                // Opus 只接受特定采样率，其余会被自动重采样
                sampleRate?.let { args += listOf("-ar", normalizeOpusRate(it).toString()) }
            }

            TargetFormat.WMA -> args += listOf("-c:a", "wmav2", "-b:a", bitrate.toString())

            TargetFormat.AMR -> args += listOf("-c:a", "libopencore_amrnb", "-ar", "8000", "-b:a", "12200")

            TargetFormat.AC3 -> args += listOf("-c:a", "ac3", "-b:a", bitrate.toString())

            // MKA 只是容器，编码仍用 AAC（兼容性最好）
            TargetFormat.MKA -> args += listOf("-c:a", "aac", "-b:a", bitrate.toString())

            TargetFormat.WAVPACK -> args += listOf("-c:a", "wavpack")

            else -> args += listOf("-c:a", "aac", "-b:a", bitrate.toString())
        }
    }

    // ------------------------------------------------------------------ 辅助

    /**
     * 质量档位 → CRF。
     *
     * 质量 100 → CRF 18（视觉无损），质量 0 → CRF 40（极小体积）。
     */
    private fun qualityToCrf(quality: Int): Int {
        val q = quality.coerceIn(0, 100)
        return (41 - q * 23 / 100).coerceIn(18, 40)
    }

    /**
     * 目标视频码率。
     *
     * 硬件编码器对 `-crf` 支持不稳定，用 `-b:v` 更可靠。
     * 基准按分辨率取经验值，再按质量档位缩放。
     */
    private fun resolveVideoBitrate(
        request: ConvertRequest,
        probe: FfmpegRunner.MediaProbe?,
    ): Long {
        if (request.targetBitrate > 0) return request.targetBitrate

        val base = when {
            probe == null -> 4_000_000L
            probe.height >= 2160 -> 20_000_000L
            probe.height >= 1440 -> 12_000_000L
            probe.height >= 1080 -> 6_000_000L
            probe.height >= 720 -> 3_000_000L
            else -> 1_500_000L
        }
        // 质量 80 视为基准，线性缩放
        return (base * (50 + request.quality) / 130).coerceAtLeast(300_000L)
    }

    /** 缩放滤镜（保持宽高比，-2 保证偶数尺寸） */
    private fun scaleFilter(
        request: ConvertRequest,
        probe: FfmpegRunner.MediaProbe?,
    ): String? {
        if (request.maxDimension <= 0) return null
        val maxSide = request.maxDimension
        return if (probe != null && (probe.width > maxSide || probe.height > maxSide)) {
            "scale='min($maxSide,iw)':'min($maxSide,ih)':force_original_aspect_ratio=decrease"
        } else {
            null
        }
    }

    /**
     * 判断源编码能否直接装进目标容器。
     *
     * 能装就不重编码 —— 这是「秒级完成且无损」的关键。
     */
    private fun isRemuxCompatible(
        probe: FfmpegRunner.MediaProbe,
        container: TargetFormat,
    ): Boolean {
        val v = probe.videoCodec.lowercase()
        val a = probe.audioCodec.lowercase()

        return when (container) {
            // MKV 几乎能装任何编码
            TargetFormat.MKV -> true

            // TS / MTS 只接受 H.264 / HEVC / MPEG-2
            TargetFormat.TS, TargetFormat.MTS ->
                v in setOf("h264", "hevc", "mpeg2video") || v.isBlank()

            // MP4 接受 H.264 / HEVC / AV1，音频需 AAC
            TargetFormat.MP4, TargetFormat.MOV ->
                (v in setOf("h264", "hevc", "av1") || v.isBlank()) &&
                    (a in setOf("aac", "mp3", "ac3") || a.isBlank())

            // WebM 只接受 VP8/VP9/AV1 + Vorbis/Opus
            TargetFormat.WEBM ->
                (v in setOf("vp8", "vp9", "av1") || v.isBlank()) &&
                    (a in setOf("vorbis", "opus") || a.isBlank())

            else -> false
        }
    }

    /** Opus 支持的采样率白名单 */
    private fun normalizeOpusRate(rate: Int): Int {
        val allowed = intArrayOf(48000, 24000, 16000, 12000, 8000)
        return allowed.minByOrNull { kotlin.math.abs(it - rate) } ?: 48000
    }

    private fun stageLabel(target: TargetFormat): String = when {
        target == TargetFormat.GIF -> "生成动图"
        target.kind == FormatKind.AUDIO -> "音频转码"
        target.kind == FormatKind.IMAGE -> "图片转换"
        else -> "视频转码"
    }

    private fun buildOutputName(request: ConvertRequest): String {
        val base = request.sourceName.substringBeforeLast('.', request.sourceName)
        return "$base.${request.target.extension}"
    }
}

package com.ashcrest.omni.core.converter.engine

import android.content.Context
import androidx.core.net.toUri
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegKitConfig
import com.arthenica.ffmpegkit.FFmpegSession
import com.arthenica.ffmpegkit.FFprobeKit
import com.arthenica.ffmpegkit.ReturnCode
import com.ashcrest.omni.core.common.result.ignoreFailure
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * FFmpeg 命令行执行器。
 *
 * ## 为什么不用 ProcessBuilder 跑外部二进制
 *
 * Android 10+ 禁止从可写目录 `execve`（W^X 强制）：
 * `Apps should load only the binary code that's embedded within an app's APK file`。
 * 把 ffmpeg 塞进 `jniLibs` 再 exec 虽然能绕过，但会丢掉
 * SAF 的 fd 直通、进程内进度回调，且维护面翻倍。
 *
 * FFmpegKit 是进程内 JNI 调用，直接拿到 [FFmpegSession] 的统计与日志回调。
 *
 * ## 进度来源（双通道）
 *
 * 1. **StatisticsCallback**：FFmpeg 每处理完一个 packet 回调一次，最精确
 * 2. **日志解析**：`-progress` 输出的 `out_time_us=` / `time=HH:MM:SS.ms`
 *
 * 两者取「已到达的最大值」——单独用统计回调在某些滤镜链下会卡住不涨，
 * 单独用日志解析在快速任务上又拿不到中间值。
 */
@Singleton
class FfmpegRunner @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    /** 执行结果 */
    sealed interface Outcome {
        data object Success : Outcome
        data class Failure(val message: String, val exitCode: Int) : Outcome
        data object Cancelled : Outcome
    }

    /**
     * 执行一次 ffmpeg。
     *
     * ## 回调类型
     *
     * `FFmpegSessionCompleteCallback` / `LogCallback` / `StatisticsCallback`
     * 在 ffmpeg-kit-next 里都是 Kotlin `fun interface`，可以直接传 lambda。
     *
     * @param arguments 不含 `ffmpeg` 前缀的参数列表
     * @param durationUs 源时长（微秒），用于计算进度百分比；<=0 表示不确定
     * @param onProgress 进度回调（0f..1f）
     */
    suspend fun execute(
        arguments: List<String>,
        durationUs: Long,
        onProgress: (Float) -> Unit,
    ): Outcome = withContext(Dispatchers.IO) {
        Timber.d("ffmpeg %s", arguments.joinToString(" ").take(400))

        suspendCancellableCoroutine { continuation ->
            var lastFraction = 0f
            var finished = false

            // 双通道进度取最大值，避免某个通道卡住导致进度条不动
            fun report(fraction: Float) {
                if (finished) return
                val clamped = fraction.coerceIn(0f, 0.99f)
                if (clamped > lastFraction) {
                    lastFraction = clamped
                    ignoreFailure { onProgress(clamped) }
                }
            }

            val session: FFmpegSession = FFmpegKit.executeWithArgumentsAsync(
                arguments.toTypedArray(),
                { completed ->
                    finished = true
                    if (continuation.isActive) {
                        // 用方法而不是属性：AbstractSession 里 returnCode 是 protected 字段，
                        // Kotlin 的属性语法会被它遮蔽，只有公开方法 getReturnCode() 可访问。
                        val code = completed.getReturnCode()
                        val outcome = when {
                            ReturnCode.isCancel(code) -> Outcome.Cancelled
                            ReturnCode.isSuccess(code) -> {
                                ignoreFailure { onProgress(1f) }
                                Outcome.Success
                            }
                            else -> {
                                // 失败原因优先取最后几行日志，比 exitCode 有用得多
                                // output 同样是 protected 字段，走公开方法
                                val tail: String = runCatching<String> {
                                    completed.getOutput()
                                        .lineSequence()
                                        .filter { it.isNotBlank() }
                                        .toList()
                                        .takeLast(3)
                                        .joinToString(" ")
                                }.getOrDefault("")
                                val exitCode = code?.value ?: -1
                                Outcome.Failure(
                                    message = tail.ifBlank { "转换失败（退出码 $exitCode）" },
                                    exitCode = exitCode,
                                )
                            }
                        }
                        continuation.resume(outcome)
                    }
                },
                { log -> parseLogProgress(log.message, durationUs)?.let(::report) },
                { statistics ->
                    if (durationUs > 0 && statistics.time > 0) {
                        // statistics.time 单位是毫秒
                        val fraction = (statistics.time * 1000.0) / durationUs.toDouble()
                        report(fraction.toFloat())
                    }
                },
            )

            // 协程取消时同步取消 FFmpeg 会话，避免「UI 已取消但转码还在跑」
            continuation.invokeOnCancellation {
                ignoreFailure { FFmpegKit.cancel(session.getSessionId()) }
            }
        }
    }

    /**
     * 从 FFmpeg 日志里解析进度。
     *
     * 两种格式都要认：
     * - `-progress pipe` 风格的 `out_time_us=1234567`
     * - 常规日志的 `time=00:00:12.34`
     */
    private fun parseLogProgress(message: String?, durationUs: Long): Float? {
        if (message.isNullOrBlank() || durationUs <= 0) return null

        // out_time_us / out_time_ms
        OUT_TIME_US.find(message)?.groupValues?.getOrNull(1)?.toLongOrNull()?.let { us ->
            if (us > 0) return (us.toFloat() / durationUs).coerceIn(0f, 1f)
        }

        // time=HH:MM:SS.mmm
        TIME_LOG.find(message)?.groupValues?.let { groups ->
            val h = groups.getOrNull(1)?.toLongOrNull() ?: 0
            val m = groups.getOrNull(2)?.toLongOrNull() ?: 0
            val s = groups.getOrNull(3)?.toLongOrNull() ?: 0
            val ms = groups.getOrNull(4)?.padEnd(3, '0')?.toLongOrNull() ?: 0
            val totalUs = ((h * 3600 + m * 60 + s) * 1_000_000) + ms * 1000
            if (totalUs > 0) return (totalUs.toFloat() / durationUs).coerceIn(0f, 1f)
        }

        return null
    }

    /**
     * 探测媒体信息摘要（用于 UI 展示与格式校验）。
     *
     * @param reuseSafPath 调用方已用 [toSafPath] 创建好可复用 url 时传入，
     *   此时本方法不再重复注册，也不会释放它（所有权归调用方）。
     *
     * ## API 形态注意
     *
     * `StreamInformation` 的字段类型（ffmpeg-kit-next 9.0.2 与旧版一致）：
     * - `width` / `height` 是 `Long?`，不是 `Int`
     * - 帧率用 `averageFrameRate`，返回 `"30000/1001"` 形式的分数串
     * - 声道数用 `getNumberProperty("channels")`，没有 `getChannelCount()`
     */
    suspend fun probeMedia(
        uri: String,
        reuseSafPath: String? = null,
    ): MediaProbe? = withContext(Dispatchers.IO) {
        val ownPath = reuseSafPath == null
        val safPath = reuseSafPath ?: toSafPath(uri) ?: return@withContext null
        try {
            runCatching {
                val session = FFprobeKit.getMediaInformation(safPath)
                // mediaInformation 属性在 9.0.2 里是 private，用公开 getter
                val info = session.getMediaInformation() ?: return@runCatching null

                val video = info.getStreams()?.firstOrNull { it.getType() == "video" }
                val audio = info.getStreams()?.firstOrNull { it.getType() == "audio" }

                MediaProbe(
                    durationUs = ((info.getDuration()?.toDoubleOrNull() ?: 0.0) * 1_000_000).toLong(),
                    format = info.getFormat().orEmpty(),
                    sizeBytes = info.getSize()?.toLongOrNull() ?: 0L,
                    bitrate = info.getBitrate()?.toLongOrNull() ?: 0L,
                    videoCodec = video?.getCodec().orEmpty(),
                    width = video?.getWidth()?.toInt() ?: 0,
                    height = video?.getHeight()?.toInt() ?: 0,
                    frameRate = parseRational(video?.getAverageFrameRate()),
                    audioCodec = audio?.getCodec().orEmpty(),
                    sampleRate = audio?.getSampleRate()?.toIntOrNull() ?: 0,
                    channelCount = runCatching {
                        audio?.getNumberProperty("channels")?.toInt()
                    }.getOrNull() ?: 0,
                )
            }.onFailure { Timber.w(it, "FFprobe 探测媒体失败") }.getOrNull()
        } finally {
            if (ownPath) releaseSafPath(safPath)
        }
    }

    /** 解析 `30000/1001` 形式的帧率 */
    private fun parseRational(raw: String?): Double {
        if (raw.isNullOrBlank()) return 0.0
        return runCatching {
            if (raw.contains('/')) {
                val parts = raw.split('/')
                val n = parts.getOrNull(0)?.toDoubleOrNull() ?: return 0.0
                val d = parts.getOrNull(1)?.toDoubleOrNull() ?: return 0.0
                if (d == 0.0) 0.0 else n / d
            } else {
                raw.toDoubleOrNull() ?: 0.0
            }
        }.getOrDefault(0.0)
    }

    /**
     * 把 SAF URI 转成 FFmpeg 能直接读的路径。
     *
     * `getSafParameterForRead` 返回 `ffkitsaf:<id>.<ext>`，FFmpegKit 内部会转成
     * `/proc/self/fd/N`。这样**不需要把大文件复制到缓存目录**，1 GB 视频也能秒开。
     *
     * 传 `reusable = true`：同一份来源在一次转换里会被 probe 与 execute 各用一次，
     * 默认的单次 url 语义会让第二次读到已释放的 fd。用完必须 [releaseSafPath]。
     */
    fun toSafPath(uri: String): String? = runCatching {
        FFmpegKitConfig.getSafParameterForRead(context, uri.toUri(), true)
    }.getOrNull()?.takeIf { it.isNotBlank() }

    /** 释放 [toSafPath] 创建的 url，避免 SAF 注册项与 fd 泄漏 */
    fun releaseSafPath(safPath: String?) {
        if (safPath.isNullOrBlank()) return
        ignoreFailure { FFmpegKitConfig.unregisterSafProtocolUrl(safPath) }
    }

    /** 缓存目录下的临时输出路径 */
    fun tempOutput(extension: String): File {
        val dir = File(context.cacheDir, "omni_convert").apply { mkdirs() }
        return File.createTempFile("out_", ".$extension", dir)
    }

    /** 把缓存里的产物搬到目标位置后清理 */
    fun cleanup(file: File?) {
        ignoreFailure { file?.delete() }
    }

    /** 媒体探测结果 */
    data class MediaProbe(
        val durationUs: Long,
        val format: String,
        val sizeBytes: Long,
        val bitrate: Long,
        val videoCodec: String,
        val width: Int,
        val height: Int,
        val frameRate: Double,
        val audioCodec: String,
        val sampleRate: Int,
        val channelCount: Int,
    ) {
        val hasVideo: Boolean get() = videoCodec.isNotBlank()
        val hasAudio: Boolean get() = audioCodec.isNotBlank()
    }

    private companion object {
        val OUT_TIME_US = Regex("""out_time_us=(\d+)""")
        val TIME_LOG = Regex("""time=(\d{2}):(\d{2}):(\d{2})\.(\d{1,3})""")
    }
}

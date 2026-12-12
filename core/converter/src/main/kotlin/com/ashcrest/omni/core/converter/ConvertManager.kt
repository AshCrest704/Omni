package com.ashcrest.omni.core.converter

import com.ashcrest.omni.core.common.result.AppError
import com.ashcrest.omni.core.common.result.AppResult
import com.ashcrest.omni.core.database.ConvertTaskDao
import com.ashcrest.omni.core.database.ConvertTaskEntity
import com.ashcrest.omni.core.database.DownloadStatus
import com.ashcrest.omni.core.converter.engine.AudioTranscoder
import com.ashcrest.omni.core.converter.engine.FfmpegConverter
import com.ashcrest.omni.core.converter.engine.FfmpegRunner
import com.ashcrest.omni.core.converter.engine.ImageConverter
import com.ashcrest.omni.core.converter.engine.MuxerConverter
import com.ashcrest.omni.core.datastore.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 转换管理器。
 *
 * ## 引擎选择（按代价从低到高）
 *
 * 1. [Engine.MUXER] → [MuxerConverter]：容器重封装，秒级、无损
 * 2. [Engine.IMAGE] → [ImageConverter]：Android Bitmap，毫秒级
 * 3. [Engine.FFMPEG] → [FfmpegConverter]：全格式转码
 * 4. [Engine.MEDIACODEC] → [AudioTranscoder]：FFmpeg 不可用时的兜底
 *
 * ## 能力（打包 FFmpeg 后）
 *
 * - 视频：MP4 / MKV / MOV / WebM / TS / GIF / 动态 WebP
 * - 音频：MP3 / M4A / AAC / FLAC / WAV / OGG / OPUS
 * - 图片：JPG / PNG / WebP
 *
 * 唯一的能力缺口是 **软件 H.264/H.265 编码**（`libx264`/`libx265` 在
 * `ffmpeg-kit-full-gpl` 里，会传染 GPL-3.0）。H.264/H.265 走 MediaCodec
 * 硬件路径，兼容性由设备决定 —— 极少数老设备缺编码器时会明确报错。
 */
@Singleton
class ConvertManager @Inject constructor(
    private val dao: ConvertTaskDao,
    private val settingsRepository: SettingsRepository,
    private val imageConverter: ImageConverter,
    private val muxerConverter: MuxerConverter,
    private val audioTranscoder: AudioTranscoder,
    private val ffmpegConverter: FfmpegConverter,
    private val ffmpegRunner: FfmpegRunner,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = ConcurrentHashMap<String, kotlinx.coroutines.Job>()
    private val queueMutex = Mutex()

    fun observeAll() = dao.observeAll()

    /**
     * 判断某源类型能否转换为某目标。
     *
     * UI 用它过滤可选项，**不要**让用户选到一个注定失败的目标。
     */
    fun canConvert(sourceKind: FormatKind, target: TargetFormat): Boolean =
        when (target.engine) {
            Engine.IMAGE -> imageConverter.supports(sourceKind, target)
            Engine.MUXER -> muxerConverter.supports(sourceKind, target)
            Engine.MEDIACODEC -> audioTranscoder.supports(sourceKind, target)
            Engine.FFMPEG -> ffmpegConverter.supports(sourceKind, target)
        }

    /** 列出某源类型的全部可用目标 */
    fun availableTargets(sourceKind: FormatKind): List<TargetFormat> =
        TargetFormat.entries.filter { canConvert(sourceKind, it) }

    /** 探测源文件信息（用于 UI 展示时长/分辨率/编码） */
    suspend fun probe(sourceUri: String): FfmpegRunner.MediaProbe? =
        ffmpegRunner.probeMedia(sourceUri)

    /** FFmpeg 是否可用（首次调用会加载 JNI 库） */
    suspend fun isFfmpegAvailable(): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            com.arthenica.ffmpegkit.FFmpegKitConfig.getFFmpegVersion()
            true
        }.onFailure { Timber.w(it, "FFmpeg 不可用") }.getOrDefault(false)
    }

    /**
     * 提交转换任务。
     */
    suspend fun enqueue(request: ConvertRequest): String {
        val now = System.currentTimeMillis()
        val entity = ConvertTaskEntity(
            taskKey = request.taskKey,
            sourceUri = request.sourceUri,
            sourceName = request.sourceName,
            sourceMime = request.sourceMime,
            sourceSize = request.sourceSize,
            targetFormat = request.target.key,
            status = DownloadStatus.QUEUED.name,
            progress = 0,
            errorMessage = "",
            outputUri = "",
            createdAt = now,
            updatedAt = now,
            finishedAt = 0,
        )
        dao.upsert(entity)
        launchTask(request)
        return request.taskKey
    }

    private fun launchTask(request: ConvertRequest) {
        if (running.containsKey(request.taskKey)) return

        val job = scope.launch {
            try {
                dao.updateProgress(
                    key = request.taskKey,
                    status = DownloadStatus.RUNNING.name,
                    progress = 0,
                    error = "",
                    now = System.currentTimeMillis(),
                )

                val converter: IConverter = when (request.target.engine) {
                    Engine.IMAGE -> imageConverter
                    Engine.MUXER -> muxerConverter
                    Engine.MEDIACODEC -> audioTranscoder
                    Engine.FFMPEG -> ffmpegConverter
                }

                val result = converter.convert(request) { progress ->
                    if (progress is ConvertProgress.Running) {
                        val percent = ((progress.fraction ?: 0f) * 100).toInt()
                        scope.launch {
                            dao.updateProgress(
                                key = request.taskKey,
                                status = DownloadStatus.RUNNING.name,
                                progress = percent,
                                error = "",
                                now = System.currentTimeMillis(),
                            )
                        }
                    }
                }

                dao.updateFinished(
                    key = request.taskKey,
                    status = DownloadStatus.COMPLETED.name,
                    error = "",
                    outputUri = result.outputUri,
                    now = System.currentTimeMillis(),
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) {
                    Timber.d("转换任务 %s 取消", request.taskKey)
                } else {
                    Timber.w(t, "转换任务 %s 失败", request.taskKey)
                    dao.updateFinished(
                        key = request.taskKey,
                        status = DownloadStatus.FAILED.name,
                        error = t.message ?: "转换失败",
                        outputUri = "",
                        now = System.currentTimeMillis(),
                    )
                }
            } finally {
                running.remove(request.taskKey)
            }
        }

        running[request.taskKey] = job
    }

    /** 取消任务 */
    suspend fun cancel(taskKey: String) {
        running[taskKey]?.cancel()
        running.remove(taskKey)
        dao.updateFinished(
            key = taskKey,
            status = DownloadStatus.CANCELLED.name,
            error = "已取消",
            outputUri = "",
            now = System.currentTimeMillis(),
        )
    }

    /** 删除记录 */
    suspend fun delete(taskKey: String) {
        running[taskKey]?.cancel()
        running.remove(taskKey)
        dao.delete(taskKey)
    }

    /** 清空已结束 */
    suspend fun clearFinished() = dao.clearFinished()

    /** 当前设置 */
    suspend fun currentSettings() = settingsRepository.settings.first()
}

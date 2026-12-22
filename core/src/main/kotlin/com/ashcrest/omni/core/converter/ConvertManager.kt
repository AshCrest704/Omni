package com.ashcrest.omni.core.converter

import android.content.Context
import com.ashcrest.omni.core.common.media.normalizeRenamedFileName
import com.ashcrest.omni.core.common.media.renameStoredFile
import com.ashcrest.omni.core.converter.engine.ArchiveConverterEngine
import com.ashcrest.omni.core.converter.engine.AudioTranscoder
import com.ashcrest.omni.core.converter.engine.DocConverter
import com.ashcrest.omni.core.converter.engine.FfmpegConverter
import com.ashcrest.omni.core.converter.engine.FfmpegRunner
import com.ashcrest.omni.core.converter.engine.HeifConverter
import com.ashcrest.omni.core.converter.engine.ImageConverter
import com.ashcrest.omni.core.converter.engine.MuxerConverter
import com.ashcrest.omni.core.converter.engine.TextFormatConverter
import com.ashcrest.omni.core.database.ConvertTaskDao
import com.ashcrest.omni.core.database.ConvertTaskEntity
import com.ashcrest.omni.core.database.DownloadStatus
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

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
 * - 视频：MP4 / MKV / MOV / WebM / TS / MTS / AVI / FLV / WMV / M4V / 3GP / MPG / VOB / OGV / F4V / ASF / GIF / 动态 WebP
 * - 音频：MP3 / M4A / M4B / AAC / FLAC / WAV / OGG / OPUS / AIFF / WMA / AMR / AC3 / MKA / AU / CAF / WavPack
 * - 图片：JPG / PNG / WebP / BMP / TIFF / HEIF / HEIC / AVIF / ICO / TGA / PPM / DDS（另可转 PDF）
 * - 文档：PDF / TXT / Markdown / HTML / OOXML 文字提取
 * - 数据：JSON / JSON Lines / YAML / TOML / XML / CSV / TSV
 * - 字幕：SRT / WebVTT / ASS / LRC / 纯文字稿
 * - 压缩包：ZIP / TAR / TAR.GZ
 * - 字体：TTF / OTF / WOFF（WOFF 与 TTF/OTF 互转）
 *
 * 唯一的能力缺口是 **软件 H.264/H.265 编码**（`libx264`/`libx265` 在
 * `ffmpeg-kit-full-gpl` 里，会传染 GPL-3.0）。H.264/H.265 走 MediaCodec
 * 硬件路径，兼容性由设备决定 —— 极少数老设备缺编码器时会明确报错。
 */
@Singleton
class ConvertManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: ConvertTaskDao,

    private val imageConverter: ImageConverter,
    private val muxerConverter: MuxerConverter,
    private val audioTranscoder: AudioTranscoder,
    private val ffmpegConverter: FfmpegConverter,
    private val ffmpegRunner: FfmpegRunner,
    private val docConverter: DocConverter,
    private val textFormatConverter: TextFormatConverter,
    private val archiveConverterEngine: ArchiveConverterEngine,
    private val heifConverter: HeifConverter,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = ConcurrentHashMap<String, kotlinx.coroutines.Job>()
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
            Engine.DOC -> docConverter.supports(sourceKind, target)
            Engine.DATA, Engine.SUBTITLE, Engine.FONT ->
                textFormatConverter.supports(sourceKind, target)
            Engine.ARCHIVE -> archiveConverterEngine.supports(sourceKind, target)
            Engine.HEIF -> heifConverter.supports(sourceKind, target)
        }

    /** 列出某源类型的全部可用目标 */
    /** 该目标格式是否支持把多个源文件合并成一个输出（目前：图片 → PDF）。 */
    fun canMerge(target: TargetFormat): Boolean = docConverter.supportsMerge(target)

    fun availableTargets(sourceKind: FormatKind): List<TargetFormat> =
        TargetFormat.entries.filter { canConvert(sourceKind, it) }

    /** 探测源文件信息（用于 UI 展示时长/分辨率/编码） */
    suspend fun probe(sourceUri: String): FfmpegRunner.MediaProbe? =
        ffmpegRunner.probeMedia(sourceUri)

    /**
     * 提交转换任务。
     */
    suspend fun enqueue(request: ConvertRequest): String {
        val now = System.currentTimeMillis()
        val outputName = buildString {
            append(request.sourceName.substringBeforeLast('.', request.sourceName))
            append('.')
            append(request.target.extension)
        }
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
            outputName = outputName,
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
            // 进度落库节流：转换器（FFmpeg/Audio/Muxer）的回调频率很高（每个 PCM chunk
            // 或每个 sample 一次）。此前每次回调都 `scope.launch { dao.updateProgress }`，
            // 1GB 重封装会触发上千次独立 UPDATE；更糟的是晚到的进度协程可能在终态
            // 写入之后才执行，把已经 COMPLETED 的行又改回 RUNNING。
            //
            // 现在：回调只写一个 conflated StateFlow（同值自动合并），单一消费者最多每
            // 200ms 落库一次；DAO 的 updateProgressIfRunning 用 `AND status='RUNNING'`
            // 兜底，即使有在途写也绝不可能覆盖终态。
            val progressFlow = MutableStateFlow(-1)
            val progressWriter = scope.launch {
                progressFlow.collect { percent ->
                    if (percent < 0) return@collect
                    delay(200)
                    dao.updateProgressIfRunning(
                        key = request.taskKey,
                        progress = percent,
                        now = System.currentTimeMillis(),
                    )
                }
            }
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
                    Engine.DATA, Engine.SUBTITLE, Engine.FONT -> textFormatConverter
                    Engine.ARCHIVE -> archiveConverterEngine
                    Engine.HEIF -> heifConverter
                    Engine.DOC -> docConverter
                }

                val result = converter.convert(request) { progress ->
                    if (progress is ConvertProgress.Running) {
                        val percent = ((progress.fraction ?: 0f) * 100).toInt().coerceIn(0, 100)
                        progressFlow.value = percent
                    }
                }

                // 先停掉节流器，再写终态：避免最后一个进度值在终态之后才落库
                progressWriter.cancel()
                dao.updateProgress(
                    key = request.taskKey,
                    status = DownloadStatus.COMPLETED.name,
                    progress = 100,
                    error = "",
                    now = System.currentTimeMillis(),
                )
                dao.updateFinished(
                    key = request.taskKey,
                    status = DownloadStatus.COMPLETED.name,
                    error = "",
                    // 产物大小：写进记录，供记录页显示「结果文件多大」。
                    // 取不到（SAF provider 不支持查询）时为 0，UI 回落源大小。
                    outputUri = result.outputUri,
                    outputSize = outputSizeOf(result.outputUri),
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
                        outputSize = 0,
                        now = System.currentTimeMillis(),
                    )
                }
            } finally {
                progressWriter.cancel()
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
            outputSize = 0,
            now = System.currentTimeMillis(),
        )
    }

    /** 删除记录 */
    suspend fun delete(taskKey: String) {
        running[taskKey]?.cancel()
        running.remove(taskKey)
        dao.delete(taskKey)
    }

    /**
     * 批量删除记录。
     *
     * @param taskKeys 要删除的任务主键
     * @param deleteLocalFiles 是否同时删除产物文件（content:// → ContentResolver.delete，
     *   file:// → File.delete）
     * @return 实际删除的记录数
     */
    suspend fun delete(taskKeys: Collection<String>, deleteLocalFiles: Boolean): Int {
        if (taskKeys.isEmpty()) return 0
        val keys = taskKeys.toSet()

        // 1. 先停掉在跑的任务，避免删了记录文件还在写
        keys.forEach { key ->
            running.remove(key)?.cancel()
        }

        // 2. 需要删本地文件的话，先拿到产物 URI 再删记录
        if (deleteLocalFiles) {
            dao.observeAll().first()
                .filter { it.taskKey in keys && it.outputUri.isNotBlank() }
                .forEach { entity -> deleteOutputFile(entity.outputUri) }
        }

        // 3. 删记录
        var deleted = 0
        keys.forEach { key ->
            dao.delete(key)
            deleted++
        }
        return deleted
    }

    /**
     * 删除一个已落盘的产物文件。
     *
     * 两类 URI：
     * - `content://`（MediaStore 写入的）→ `ContentResolver.delete`
     * - `file://` 或无 scheme 的绝对路径 → `File.delete`
     *
     * 失败静默：文件可能已被用户手动删除、或存储卷被卸载，
     * 这些都不该阻断「删除记录」这个主流程。
     */
    private suspend fun deleteOutputFile(uri: String) = withContext(Dispatchers.IO) {
        runCatching {
            if (uri.startsWith("content://")) {
                context.contentResolver.delete(android.net.Uri.parse(uri), null, null)
            } else {
                val path = if (uri.startsWith("file://")) android.net.Uri.parse(uri).path else uri
                path?.let { java.io.File(it).takeIf(java.io.File::exists)?.delete() }
            }
        }.onFailure { Timber.w(it, "删除转换产物失败：%s", uri) }
        Unit
    }

    /** 清空已结束 */
    suspend fun clearFinished() = dao.clearFinished()

    /**
     * 重命名一条转换记录的产物文件。
     *
     * @return 是否成功；未完成、文件已被移动或新名为空时返回 false
     */
    suspend fun rename(taskKey: String, newDisplayName: String): Boolean =
        withContext(Dispatchers.IO) {
            val task = dao.find(taskKey) ?: return@withContext false
            if (task.status != DownloadStatus.COMPLETED.name || task.outputUri.isBlank()) {
                return@withContext false
            }
            val currentName = task.outputName.ifBlank {
                val ext = TargetFormat.fromKey(task.targetFormat)?.extension
                    ?: task.sourceName.substringAfterLast('.', "")
                task.sourceName.substringBeforeLast('.', task.sourceName) + "." + ext
            }
            val name = normalizeRenamedFileName(newDisplayName, currentName)
                ?: return@withContext false
            if (name == currentName) return@withContext true
            val newUri = renameStoredFile(context, task.outputUri, name)
                ?: return@withContext false
            dao.upsert(
                task.copy(
                    outputUri = newUri,
                    outputName = name,
                    updatedAt = System.currentTimeMillis(),
                ),
            )
            true
        }


    /**
     * 查询产物文件大小（字节）。
     *
     * ## 为什么只处理 `file://`
     *
     * MediaStore / SAF 产物的真实大小要 `ContentResolver.openAssetFileDescriptor`
     * —— 那需要 `Context`，而 `ConvertManager` 目前不持有（专门为这一处注入
     * `@ApplicationContext` 不值得）。
     *
     * 所以这里只处理 `file://` 与绝对路径；`content://` 返回 0，
     * 记录页会**回落到源文件大小**。对「png → pdf」这类转换，
     * 用户看到的是接近的大小（同一份内容），不影响可用性。
     *
     * 若后续要精确显示，把 `Context` 注入进来即可替换本函数。
     */
    private fun outputSizeOf(uriString: String): Long = runCatching {
        val uri = android.net.Uri.parse(uriString)
        if (uri.scheme == "content") return@runCatching 0L
        java.io.File(uri.path ?: uriString).length()
    }.getOrDefault(0L)
}

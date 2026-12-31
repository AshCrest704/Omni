package com.ashcrest.omni.core.downloader

import android.content.Context
import android.net.Uri
import com.ashcrest.omni.core.common.media.MediaType
import com.ashcrest.omni.core.common.media.normalizeRenamedFileName
import com.ashcrest.omni.core.common.media.renameStoredFile
import com.ashcrest.omni.core.common.text.MediaNames
import com.ashcrest.omni.core.database.DownloadStatus
import com.ashcrest.omni.core.database.DownloadTaskDao
import com.ashcrest.omni.core.database.DownloadTaskEntity
import com.ashcrest.omni.core.database.SYSTEM_TASK_PREFIX
import com.ashcrest.omni.core.datastore.OmniSettings
import com.ashcrest.omni.core.datastore.SettingsRepository
import com.ashcrest.omni.core.downloader.engine.ChunkPlanner
import com.ashcrest.omni.core.downloader.engine.MediaStoreWriter
import com.ashcrest.omni.core.downloader.engine.NetworkProbe
import com.ashcrest.omni.core.downloader.engine.ResumableTransfer
import com.ashcrest.omni.core.downloader.engine.SmartScheduling
import com.ashcrest.omni.core.downloader.engine.convertWebpToJpeg
import com.ashcrest.omni.core.downloader.engine.isWebpFile
import com.ashcrest.omni.core.downloader.service.DownloadForegroundService
import com.ashcrest.omni.core.downloader.service.DownloadNotifier
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber

/**
 * 下载管理器。
 *
 * ## 职责
 *
 * 1. 任务入队与调度（并发受 [ConcurrencyPolicy] 控制）
 * 2. 进度聚合与**常态化持久化**（每 5 秒写 Room）
 * 3. 暂停 / 继续 / 取消 / 重试
 * 4. 内存压力响应（金标联盟「公平运行内存」）
 *
 * ## 关键设计：常态化持久化
 *
 * 金标联盟文档强调的适配核心不在「收到广播再处理」，
 * 而在于**让下载状态在任意时刻都是可持久化、可恢复的**。
 * 因此这里每 5 秒把进行中任务的进度写一次库，
 * 进程被杀后能据此恢复断点续传，而不依赖任何广播到达。
 */
@Singleton
class DownloadManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: DownloadTaskDao,
    private val settingsRepository: SettingsRepository,
    private val transfer: ResumableTransfer,
    private val networkProbe: NetworkProbe,
    private val systemDownloader: SystemDownloader,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 正在运行的任务 job，key = taskKey */
    private val running = ConcurrentHashMap<String, Job>()

    /** 每个任务的进度快照（内存态，用于 UI 快速刷新） */
    private val liveProgress = MutableStateFlow<Map<String, Progress>>(emptyMap())

    /** 暂停标记 */
    private val paused = ConcurrentHashMap.newKeySet<String>()

    /** 取消标记 */
    private val cancelled = ConcurrentHashMap.newKeySet<String>()

    private val scheduleMutex = Mutex()

    private val _activeCount = MutableStateFlow(0)
    val activeCount: StateFlow<Int> = _activeCount.asStateFlow()

    private var persistenceJob: Job? = null

    /** 当前设置快照 */
    private var settings: OmniSettings = OmniSettings()

    /** 进度快照 */
    data class Progress(
        val downloaded: Long,
        val total: Long,
        val speed: Long,
    ) {
        val fraction: Float
            get() = if (total > 0) (downloaded.toFloat() / total).coerceIn(0f, 1f) else 0f
    }

    /**
     * 启动管理器：恢复未完成任务 + 开始常态化持久化。
     *
     * 必须在 Application.onCreate 里调用一次。
     */
    fun start() {
        scope.launch {
            settings = settingsRepository.settings.first()
            resumeInterrupted()
            startPeriodicPersistence()
        }
    }

    /** 观察全部任务 */
    fun observeAll() = dao.observeAll()

    /** 观察进行中的任务 */
    fun observeActive() = dao.observeActive()

    /** 实时进度（内存态，比 Room 更及时） */
    fun observeProgress(): StateFlow<Map<String, Progress>> = liveProgress.asStateFlow()

    /**
     * 入队一批任务。
     *
     * 幂等：已存在且处于终态的任务会被重置为 QUEUED 重新下载。
     *
     * ## 系统下载器分支
     *
     * 当用户在设置里选了「系统下载器」（`preferSystemDownloader`）时，
     * 任务**不写 Room、不产生进度流** —— 它们跑在系统进程里，
     * 我们既读不到进度也无法暂停/续传，写一条假任务只会让下载页出现
     * 永远 0% 的条目。改为直接交给 [SystemDownloader]，由它 Toast 明确告知。
     *
     * 注意：这里必须**实时读设置**，不能用构造时的快照 `settings` ——
     * `settings` 只在 [start] 时取一次，用户中途切下载器不会生效。
     */
    suspend fun enqueue(jobs: List<MediaJob>): Int {
        if (jobs.isEmpty()) return 0

        // 实时读取，保证设置页改完立刻生效
        val current = runCatching { settingsRepository.settings.first() }
            .getOrElse { settings }
        settings = current

        // 图片批次必须走内置引擎：系统下载器落盘后应用无法再拿到文件做 WebP→JPG，
        // 因此只要包含图片任务就整体改用内置下载器，保证图文产物始终是 JPG。
        if (current.preferSystemDownloader && jobs.none { it.mediaType == MediaType.IMAGE }) {
            val accepted = systemDownloader.enqueueWithIds(jobs, current)
            Timber.i("系统下载器：交接 %d/%d 个任务", accepted.size, jobs.size)
            if (accepted.isNotEmpty()) {
                // 系统下载器的任务也写进任务表。
                // 用 `resumeState = "system:<downloadId>"` 标记，进度 / 完成状态
                // 由 `syncSystemTasks()` 定时从系统 DownloadManager 查询回填。
                val now = System.currentTimeMillis()
                val entities = accepted.map { (job, downloadId) ->
                    DownloadTaskEntity(
                        taskKey = job.jobKey,
                        platform = job.platform.key,
                        workId = job.workId,
                        title = job.title,
                        author = job.author,
                        cover = job.cover,
                        mediaType = job.mediaType.name,
                        url = job.url,
                        backupUrls = job.backups.joinToString("\n"),
                        referer = job.referer,
                        userAgent = job.userAgent,
                        fileName = job.fileName,
                        relativeDir = job.relativeDir,
                        status = DownloadStatus.RUNNING.name,
                        progress = 0,
                        downloadedBytes = 0,
                        totalBytes = 0,
                        speedBytesPerSec = 0,
                        errorMessage = "",
                        retryCount = 0,
                        createdAt = now,
                        updatedAt = now,
                        finishedAt = 0,
                        outputUri = "",
                        resumeState = "$SYSTEM_TASK_PREFIX$downloadId",
                    )
                }
                dao.upsertAll(entities)
                startSystemSync()
            }
            return accepted.size
        }

        val now = System.currentTimeMillis()

        val entities = jobs.map { job ->
            DownloadTaskEntity(
                taskKey = job.jobKey,
                platform = job.platform.key,
                workId = job.workId,
                title = job.title,
                author = job.author,
                cover = job.cover,
                mediaType = job.mediaType.name,
                url = job.url,
                backupUrls = job.backups.joinToString("\n"),
                referer = job.referer,
                userAgent = job.userAgent,
                fileName = job.fileName,
                relativeDir = job.relativeDir,
                status = DownloadStatus.QUEUED.name,
                progress = 0,
                downloadedBytes = 0,
                totalBytes = 0,
                speedBytesPerSec = 0,
                errorMessage = "",
                retryCount = 0,
                createdAt = now,
                updatedAt = now,
                finishedAt = 0,
                outputUri = "",
                resumeState = "",
            )
        }

        dao.upsertAll(entities)
        // ## 启动前台服务：Omni 下载器的进度通知与后台保活
        //
        // 只有走 Omni 自建下载器（非系统下载器）时才需要 ——
        // 系统下载器由系统自己的 DownloadManager 处理通知，
        // 我们再挂一个前台服务只会出现两条通知。
        //
        // 前台服务同时承担「后台下载」：Android 会杀普通后台进程，
        // 但带常驻通知的前台服务不会被回收，下载能一直跑。
        DownloadForegroundService.start(context)

        scheduleNext()
        return entities.size
    }

    /**
     * 调度：按并发上限启动排队中的任务。
     */
    private suspend fun scheduleNext() = scheduleMutex.withLock {
        val active = dao.loadActive().filter {
            it.status == DownloadStatus.RUNNING.name && !it.isSystemTask
        }

        val queued = dao.loadActive()
            .filter { it.status == DownloadStatus.QUEUED.name && !it.isSystemTask }
            .sortedBy { it.createdAt }

        val maxConcurrency = resolveConcurrency(settings, queued, active.size)

        val slots = (maxConcurrency - active.size).coerceAtLeast(0)
        queued.take(slots).forEach { task -> launchTask(task) }

        _activeCount.value = running.size
    }

    /**
     * 并发数决策。
     *
     * 三档语义：
     * - `> 0`：用户点名的并发数，上限 6
     * - `-1`：无限制 —— **不真的无限**，收敛到 [MAX_CONCURRENCY]（16）。
     *   真的开无限个任务会让连接池、内存与运营商的 QoS 一起崩，
     *   16 已经远超单机网络能真正吃满的并行度。
     * - `0`：**智能** —— 按当前网络特征、待下载任务数与平均文件大小动态决策
     *   （见 [SmartScheduling.concurrency]）。
     *
     * 智能模式每次调度都重新探测网络：用户可能中途从 Wi-Fi 切到移动网络，
     * 若沿用启动时的并发数，会瞬间吃掉几百 MB 流量。
     */
    private fun resolveConcurrency(
        settings: OmniSettings,
        queued: List<DownloadTaskEntity>,
        activeCount: Int,
    ): Int {
        val value = settings.concurrency
        return when {
            value == UNLIMITED_CONCURRENCY -> MAX_CONCURRENCY
            value > 0 -> value.coerceIn(1, DownloadLimits.MAX_CONCURRENT_TASKS)
            else -> {
                val profile = networkProbe.probe()
                val pending = queued.size + activeCount
                val totalBytes = queued.sumOf { task ->
                    if (task.totalBytes > 0) task.totalBytes else 0L
                }
                SmartScheduling.concurrency(
                    profile = profile,
                    pendingTasks = pending,
                    totalBytes = totalBytes,
                ).also {
                    Timber.d(
                        "智能并发：%s，待下载 %d 个任务，总计 %d 字节 → %d 并发",
                        profile.label, pending, totalBytes, it,
                    )
                }
            }
        }
    }

    /**
     * 单文件分片线程数。
     *
     * 上限与 `ChunkPlanner` 的分片上限保持一致（都取 [ChunkPlanner.MAX_PARTS]），
     * 否则用户选了 16 片、这里被截到 8 片，UI 显示与实际行为不符。
     *
     * `0`（智能）时按 [SmartScheduling.chunks] 决策：网络越慢分片越少
     * （移动网络多分片会被 QoS 限速），文件越大分片越多。
     * 真正的文件大小要等探测响应才知道，所以这里用任务记录里的
     * `totalBytes`（续传任务已知）或 0（未知，按中等文件处理）。
     */
    private fun resolveThreads(settings: OmniSettings, task: DownloadTaskEntity? = null): Int {
        if (settings.threadsPerFile > 0) {
            return settings.threadsPerFile.coerceIn(1, ChunkPlanner.MAX_PARTS)
        }
        val profile = networkProbe.probe()
        val knownBytes = task?.totalBytes ?: 0L
        return SmartScheduling.chunks(
            profile = profile,
            fileBytes = knownBytes,
            // 探测阶段还不知道是否支持 Range，先按支持处理；
            // ResumableTransfer 内部会二次校验，不支持时自动退化为串行
            supportsRange = true,
        )
    }

    /**
     * 启动单个任务。
     */
    private fun launchTask(task: DownloadTaskEntity) {
        if (running.containsKey(task.taskKey)) return

        val job = scope.launch {
            try {
                dao.updateStatus(
                    key = task.taskKey,
                    status = DownloadStatus.RUNNING.name,
                    error = "",
                    now = System.currentTimeMillis(),
                    finishedAt = 0,
                    outputUri = "",
                )

                val tempDir = File(context.cacheDir, "omni_download").apply { mkdirs() }
                val tempFile = File(tempDir, "${sanitize(task.taskKey)}.part")

                val urls = listOf(task.url) + task.backupUrls.split('\n').filter { it.isNotBlank() }
                var lastError: String? = null
                var succeeded = false

                for ((index, url) in urls.withIndex()) {
                    if (cancelled.contains(task.taskKey)) break

                    val result = transfer.download(
                        url = url,
                        target = tempFile,
                        referer = task.referer,
                        userAgent = task.userAgent,
                        threads = resolveThreads(settings, task),
                    ) { downloaded, total, speed ->
                        // 内存态立刻更新（UI 无延迟）。
                        // 多任务/多分片回调来自不同 IO 线程，必须用原子 update，
                        // 否则读-改-写会丢失其他任务的进度。
                        liveProgress.update { current ->
                            current + (task.taskKey to Progress(downloaded, total, speed))
                        }
                    }

                    when (result) {
                        is ResumableTransfer.Result.Success -> {
                            // ---- Content-Type 兜底校正扩展名 ----
                            // 抖音/快手 CDN 的直链没有扩展名，入队时只能按媒体类型
                            // 猜（视频 mp4 / 图片 jpg / 音频 m4a|mp3）。这里能拿到
                            // 响应头真实的 Content-Type，在写入 MediaStore **之前**
                            // 改 DISPLAY_NAME 是最后也是唯一的纠正机会。
                            // URL 自带扩展名时 hasConcreteExtension = false 之外的
                            // 情况一律不覆盖（尊重平台给出的明确信息）。
                            val correctedName = MediaNames.correctedFileName(
                                fileName = task.fileName,
                                actualMime = result.contentType,
                                allowCorrection = !MediaNames.hasConcreteExtension(url),
                            )
                            if (correctedName != task.fileName) {
                                Timber.i(
                                    "任务 %s 扩展名按 Content-Type(%s) 校正：%s → %s",
                                    task.taskKey, result.contentType, task.fileName, correctedName,
                                )
                            }

                            // ---- 图集图片统一转成 JPG 保存 ----
                            //
                            // 图集接口返回的图片链接常是 `.webp`，用户希望在落盘前统一转成 `.jpg`。
                            // 解码失败时保留原文件，不让整条任务失败。
                            var publishTemp = result.file
                            var publishName = correctedName
                            var publishMime = result.contentType
                            if (task.mediaType == MediaType.IMAGE.name) {
                                val isWebp = MediaNames.extensionOf(publishName) == "webp" ||
                                    result.contentType.contains("webp", ignoreCase = true) ||
                                    isWebpFile(result.file)
                                if (isWebp) {
                                    val jpeg = convertWebpToJpeg(result.file)
                                    if (jpeg != null) {
                                        publishTemp = jpeg
                                        publishName = publishName.substringBeforeLast('.', publishName) + ".jpg"
                                        publishMime = "image/jpeg"
                                        Timber.i("图集图片转 JPG：%s → %s", correctedName, publishName)
                                    } else {
                                        Timber.w("WebP 转 JPG 失败，保留原格式：%s", publishName)
                                    }
                                }
                            }

                            // 落盘
                            val uri = MediaStoreWriter(context).publish(
                                temp = publishTemp,
                                displayName = publishName,
                                mimeType = MediaStoreWriter.resolveMime(publishMime, publishName),
                                relativeDir = task.relativeDir,
                                customTreeUri = settings.customDownloadTreeUri,
                            )
                            if (publishTemp != result.file) publishTemp.delete()
                            tempFile.delete()

                            val now = System.currentTimeMillis()
                            if (publishName != task.fileName) {
                                // 文件名变了要同步回任务表，否则下载页显示的名字
                                // 与实际落盘文件对不上。DAO 没有单独的改名列，
                                // 用整行 REPLACE 完成（此处各字段都已确定，不会丢信息）。
                                dao.upsert(
                                    task.copy(
                                        fileName = publishName,
                                        status = DownloadStatus.COMPLETED.name,
                                        progress = 100,
                                        downloadedBytes = result.totalBytes,
                                        totalBytes = result.totalBytes,
                                        speedBytesPerSec = 0,
                                        errorMessage = "",
                                        updatedAt = now,
                                        finishedAt = now,
                                        outputUri = uri.toString(),
                                    ),
                                )
                            } else {
                                dao.updateStatus(
                                    key = task.taskKey,
                                    status = DownloadStatus.COMPLETED.name,
                                    error = "",
                                    now = now,
                                    finishedAt = now,
                                    outputUri = uri.toString(),
                                )
                                dao.updateProgress(
                                    key = task.taskKey,
                                    downloaded = result.totalBytes,
                                    total = result.totalBytes,
                                    progress = 100,
                                    speed = 0,
                                    now = now,
                                )
                            }
                            succeeded = true
                            break
                        }

                        is ResumableTransfer.Result.Cancelled -> {
                            lastError = "已取消"
                            break
                        }

                        is ResumableTransfer.Result.Failure -> {
                            lastError = result.message
                            Timber.w(
                                "任务 %s 第 %d 个直链失败：%s",
                                task.taskKey, index + 1, result.message,
                            )
                            // 换下一个备用直链继续
                        }
                    }
                }

                if (!succeeded) {
                    val isCancel = cancelled.remove(task.taskKey)
                    val wasPaused = paused.contains(task.taskKey)
                    val status = when {
                        isCancel -> DownloadStatus.CANCELLED
                        wasPaused -> DownloadStatus.PAUSED
                        else -> DownloadStatus.FAILED
                    }
                    if (!wasPaused) {
                        // 取消/失败：不再有续传价值，清理临时文件。
                        // 旧实现只在成功路径删，失败/取消的 .part / .partN / .jpg 会一直留在 cache。
                        runCatching { deleteTempFiles(task.taskKey) }
                    }
                    dao.updateStatus(
                        key = task.taskKey,
                        status = status.name,
                        error = lastError.orEmpty(),
                        now = System.currentTimeMillis(),
                        finishedAt = System.currentTimeMillis(),
                        outputUri = "",
                    )
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) {
                    Timber.d("任务 %s 被取消", task.taskKey)
                } else {
                    Timber.w(t, "任务 %s 异常", task.taskKey)
                    // 异常（例如落盘失败）时同样清掉暂存文件，避免 cache 泄漏
                    runCatching { deleteTempFiles(task.taskKey) }
                    dao.updateStatus(
                        key = task.taskKey,
                        status = DownloadStatus.FAILED.name,
                        error = t.message ?: "下载失败",
                        now = System.currentTimeMillis(),
                        finishedAt = System.currentTimeMillis(),
                        outputUri = "",
                    )
                }
            } finally {
                running.remove(task.taskKey)
                liveProgress.update { it - task.taskKey }
                _activeCount.value = running.size
                // 空出一个槽位，继续调度
                scheduleNext()
            }
        }

        running[task.taskKey] = job
    }

    // ------------------------------------------------------------------ 控制

    /** 暂停任务（系统下载器任务不支持暂停，忽略） */
    suspend fun pause(taskKey: String) {
        val entity = dao.find(taskKey)
        if (entity?.isSystemTask == true) return
        paused.add(taskKey)
        running[taskKey]?.cancelAndJoin()
        running.remove(taskKey)
        dao.updateStatus(
            key = taskKey,
            status = DownloadStatus.PAUSED.name,
            error = "",
            now = System.currentTimeMillis(),
            finishedAt = 0,
            outputUri = "",
        )
    }

    /** 继续任务（系统下载器任务不支持继续，忽略） */
    suspend fun resume(taskKey: String) {
        val entity = dao.find(taskKey)
        if (entity?.isSystemTask == true) return
        paused.remove(taskKey)
        cancelled.remove(taskKey)
        dao.updateStatus(
            key = taskKey,
            status = DownloadStatus.QUEUED.name,
            error = "",
            now = System.currentTimeMillis(),
            finishedAt = 0,
            outputUri = "",
        )
        scheduleNext()
    }

    /** 取消任务（系统下载器任务：调用系统 remove 并标记取消） */
    suspend fun cancel(taskKey: String) {
        val entity = dao.find(taskKey)
        if (entity?.isSystemTask == true) {
            entity.resumeState.removePrefix(SYSTEM_TASK_PREFIX).toLongOrNull()?.let {
                systemDownloader.remove(it)
            }
            dao.updateStatus(
                key = taskKey,
                status = DownloadStatus.CANCELLED.name,
                error = "已取消",
                now = System.currentTimeMillis(),
                finishedAt = System.currentTimeMillis(),
                outputUri = "",
            )
            return
        }
        cancelled.add(taskKey)
        running[taskKey]?.cancelAndJoin()
        running.remove(taskKey)
        dao.updateStatus(
            key = taskKey,
            status = DownloadStatus.CANCELLED.name,
            error = "已取消",
            now = System.currentTimeMillis(),
            finishedAt = System.currentTimeMillis(),
            outputUri = "",
        )
    }

    /** 重试失败任务（系统下载器任务不支持重试，忽略） */
    suspend fun retry(taskKey: String) {
        val entity = dao.find(taskKey)
        if (entity?.isSystemTask == true) return
        paused.remove(taskKey)
        cancelled.remove(taskKey)
        dao.updateStatus(
            key = taskKey,
            status = DownloadStatus.QUEUED.name,
            error = "",
            now = System.currentTimeMillis(),
            finishedAt = 0,
            outputUri = "",
        )
        scheduleNext()
    }

    /** 清空已完成 */
    suspend fun clearFinished() = dao.clearFinished()

    // ------------------------------------------------------------------ 批量操作

    /**
     * 全部开始：把所有「已暂停 / 失败 / 已取消」的任务重新排队。
     *
     * 与逐个调 [resume] 的区别：这里只改状态、不立刻并发调度 ——
     * 由 [scheduleNext] 按当前并发策略统一拉起，避免一次性把几十个任务
     * 全塞进调度器造成瞬时限流。
     *
     * @return 实际重启的任务数
     */
    suspend fun resumeAll(): Int {
        val candidates = dao.loadAll().filter {
            if (it.isSystemTask) return@filter false
            val s = DownloadStatus.fromName(it.status)
            s == DownloadStatus.PAUSED || s == DownloadStatus.FAILED || s == DownloadStatus.CANCELLED
        }
        candidates.forEach { entity ->
            paused.remove(entity.taskKey)
            cancelled.remove(entity.taskKey)
            dao.updateStatus(
                key = entity.taskKey,
                status = DownloadStatus.QUEUED.name,
                error = "",
                now = System.currentTimeMillis(),
                finishedAt = 0,
                outputUri = "",
            )
        }
        scheduleNext()
        return candidates.size
    }

    /**
     * 全部暂停：把所有「排队中 / 下载中」的任务停掉。
     *
     * 与逐个调 [pause] 的区别：先批量置状态再取消协程，
     * 这样 `scheduleNext` 不会在中途又把它们拉起来。
     *
     * @return 实际暂停的任务数
     */
    suspend fun pauseAll(): Int {
        val candidates = dao.loadAll().filter {
            if (it.isSystemTask) return@filter false
            val s = DownloadStatus.fromName(it.status)
            s == DownloadStatus.RUNNING || s == DownloadStatus.QUEUED
        }
        candidates.forEach { entity ->
            paused.add(entity.taskKey)
            dao.updateStatus(
                key = entity.taskKey,
                status = DownloadStatus.PAUSED.name,
                error = "",
                now = System.currentTimeMillis(),
                finishedAt = 0,
                outputUri = entity.outputUri,
            )
        }
        // 状态已落地，再取消在跑的协程（顺序不能反，否则会被 scheduleNext 重新拉起）
        candidates.forEach { entity ->
            running.remove(entity.taskKey)?.cancel()
        }
        return candidates.size
    }

    /**
     * 删除任务（可同时删除本地文件）。
     *
     * @param taskKeys 要删除的任务主键
     * @param deleteLocalFiles 是否同时删除已落盘的本地文件
     * @return 实际删除的任务数
     */
    suspend fun delete(taskKeys: Collection<String>, deleteLocalFiles: Boolean): Int {
        if (taskKeys.isEmpty()) return 0
        val keys = taskKeys.toSet()

        // 1. 先停掉在跑的任务，避免删了记录文件还在写
        keys.forEach { key ->
            cancelled.add(key)
            paused.remove(key)
            running.remove(key)?.cancel()
        }

        // 1.5 系统下载器任务：取消系统里的下载
        if (deleteLocalFiles) {
            dao.loadAll()
                .filter { it.taskKey in keys && it.isSystemTask && !it.isTerminal }
                .forEach { entity ->
                    entity.resumeState.removePrefix(SYSTEM_TASK_PREFIX).toLongOrNull()?.let {
                        systemDownloader.remove(it)
                    }
                }
        }

        // 2. 需要删本地文件的话，先拿到落盘 URI 再删记录
        if (deleteLocalFiles) {
            dao.loadAll()
                .filter { it.taskKey in keys && it.outputUri.isNotBlank() }
                .forEach { entity -> deleteOutputFile(entity.outputUri) }
        }

        // 3. 删记录
        val deleted = dao.deleteByKeys(keys.toList())
        // 4. 任务被删除后临时文件也没有意义了（成功任务早已删除，这里主要清残留）
        keys.forEach { runCatching { deleteTempFiles(it) } }
        liveProgress.update { current -> current - keys }
        return deleted
    }

    /**
     * 重命名一个已完成任务的落盘文件。
     *
     * @return 是否成功；任务未完成、文件已被移动或新名为空时返回 false
     */
    suspend fun rename(taskKey: String, newDisplayName: String): Boolean =
        withContext(Dispatchers.IO) {
            val task = dao.find(taskKey) ?: return@withContext false
            if (task.status != DownloadStatus.COMPLETED.name || task.outputUri.isBlank()) {
                return@withContext false
            }
            val name = normalizeRenamedFileName(newDisplayName, task.fileName)
                ?: return@withContext false
            if (name == task.fileName) return@withContext true
            val newUri = renameStoredFile(context, task.outputUri, name)
                ?: return@withContext false
            dao.upsert(
                task.copy(
                    fileName = name,
                    outputUri = newUri,
                    updatedAt = System.currentTimeMillis(),
                ),
            )
            true
        }

    /**
     * 删除一个已落盘的文件。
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
                context.contentResolver.delete(Uri.parse(uri), null, null)
            } else {
                val path = if (uri.startsWith("file://")) Uri.parse(uri).path else uri
                path?.let { File(it).takeIf(File::exists)?.delete() }
            }
        }.onFailure { Timber.w(it, "删除本地文件失败：%s", uri) }
        Unit
    }

    // ------------------------------------------------------------------ 内存压力

    /**
     * 内存预警：清理已终结任务的进度快照，**不中断下载**。
     */
    fun onMemoryWarning() {
        Timber.d("内存预警：清理进度快照")
        liveProgress.value = liveProgress.value.filterKeys { running.containsKey(it) }
    }

    /**
     * 内存查杀：在极短时间内持久化现场。
     *
     * @return 是否在超时前完成
     */
    suspend fun onMemoryKill(): Boolean = withTimeoutOrNull(3000) {
        persistAll()
        true
    } ?: false

    // ------------------------------------------------------------------ 恢复

    /**
     * 恢复被中断的任务。
     *
     * 两条触发路径：
     * 1. 开机广播（系统侧）
     * 2. Application.onCreate
     *
     * 后者总能兜住 —— 用户手动打开一次应用就能续上，
     * 即使应用曾被「强行停止」（此时静态广播被系统冻结）。
     */
    suspend fun resumeInterrupted() {
        // 系统下载器任务不归内部引擎恢复（由 syncSystemTasks 从系统查询状态）
        val allActive = dao.loadActive()
        val active = allActive.filter { !it.isSystemTask }
        // 启动时清理孤儿暂存：只保留属于活动任务（QUEUED/RUNNING/PAUSED）的文件，
        // 失败/取消/被强杀留下的 .part / .partN / .jpg 没有续传价值
        runCatching { cleanupOrphanTempFiles(allActive.map { it.taskKey }.toSet()) }
        if (active.isEmpty()) {
            startSystemSync()
            return
        }

        Timber.i("恢复 %d 个未完成任务", active.size)

        // 断点数据还在的任务 → 重新排队
        for (task in active) {
            if (task.status == DownloadStatus.RUNNING.name) {
                dao.updateStatus(
                    key = task.taskKey,
                    status = DownloadStatus.QUEUED.name,
                    error = "",
                    now = System.currentTimeMillis(),
                    finishedAt = 0,
                    outputUri = "",
                )
            }
        }
        scheduleNext()
        // 应用重启后，若还有未终态的系统下载任务，恢复轮询
        startSystemSync()
    }

    // ------------------------------------------------------------------ 持久化

    // ------------------------------------------------------------------ 系统下载器任务同步

    private var systemSyncJob: Job? = null

    /**
     * 启动系统下载器任务的状态同步（幂等：只启动一个协程）。
     *
     * 系统下载器把任务跑在系统进程里，我们只能通过
     * `DownloadManager.query()` 轮询它的状态。每 1 秒查一次：
     * - RUNNING / PENDING → 回填进度（下载中）
     * - SUCCESSFUL → 回填完成 + 本地 uri（`COLUMN_LOCAL_URI`）
     * - FAILED → 回填失败原因
     *
     * 全部系统任务进入终态后协程自动退出。
     */
    private fun startSystemSync() {
        if (systemSyncJob?.isActive == true) return
        systemSyncJob = scope.launch {
            while (isActive) {
                val synced = runCatching { syncSystemTasksOnce() }
                    .onFailure { Timber.w(it, "系统下载任务同步失败") }
                    .getOrDefault(0)
                if (synced == 0) break
                delay(1_000)
            }
        }
    }

    /**
     * 同步一次系统下载器任务状态。
     *
     * @return 仍在进行中的系统任务数（0 表示全部已终态，可以停止轮询）
     */
    private suspend fun syncSystemTasksOnce(): Int {
        val systemTasks = dao.loadAll().filter { it.isSystemTask && !it.isTerminal }
        if (systemTasks.isEmpty()) return 0

        val idMap = systemTasks.associateBy { task ->
            task.resumeState.removePrefix(SYSTEM_TASK_PREFIX).toLongOrNull() ?: -1L
        }.filterKeys { it > 0 }
        if (idMap.isEmpty()) return 0

        val statuses = systemDownloader.query(idMap.keys.toList())
        val now = System.currentTimeMillis()
        var stillActive = 0

        for ((downloadId, entity) in idMap) {
            val st = statuses[downloadId]
            if (st == null) {
                // 系统记录已不存在→ 标记失败
                dao.updateStatus(
                    key = entity.taskKey,
                    status = DownloadStatus.FAILED.name,
                    error = "系统下载记录已不存在",
                    now = now,
                    finishedAt = now,
                    outputUri = "",
                )
                continue
            }
            val mapped = systemDownloader.mapStatus(st.status)
            if (mapped == DownloadStatus.COMPLETED.name) {
                dao.updateStatus(
                    key = entity.taskKey,
                    status = mapped,
                    error = "",
                    now = now,
                    finishedAt = now,
                    outputUri = st.localUri,
                )
                // ## 系统下载器完成提示
                //
                // 系统下载器全程由系统 DownloadManager 处理，**我们不发任何
                // 进度通知**。
                // 但下载完成是用户关心的事件，这里补一条完成提示，
                // 点开直达文件。
                runCatching {
                    DownloadNotifier.notifySystemDownloadComplete(
                        context = context,
                        taskKey = entity.taskKey,
                        fileName = entity.fileName,
                        localUri = st.localUri,
                    )
                }.onFailure { Timber.w(it, "系统下载完成提示发送失败") }
                dao.updateProgress(
                    key = entity.taskKey,
                    downloaded = if (st.total > 0) st.total else st.downloaded,
                    total = st.total,
                    progress = 100,
                    speed = 0,
                    now = now,
                )
            } else if (mapped == DownloadStatus.FAILED.name) {
                dao.updateStatus(
                    key = entity.taskKey,
                    status = mapped,
                    error = "系统下载器失败（code=${st.reason}）",
                    now = now,
                    finishedAt = now,
                    outputUri = "",
                )
            } else if (mapped == DownloadStatus.PAUSED.name) {
                dao.updateStatus(
                    key = entity.taskKey,
                    status = mapped,
                    error = "",
                    now = now,
                    finishedAt = 0,
                    outputUri = "",
                )
                stillActive++
            } else {
                val fraction = if (st.total > 0) (st.downloaded.toFloat() / st.total).coerceIn(0f, 1f) else 0f
                dao.updateProgress(
                    key = entity.taskKey,
                    downloaded = st.downloaded,
                    total = st.total,
                    progress = (fraction * 100).toInt(),
                    speed = 0,
                    now = now,
                )
                if (entity.status != DownloadStatus.RUNNING.name) {
                    dao.updateStatus(
                        key = entity.taskKey,
                        status = DownloadStatus.RUNNING.name,
                        error = "",
                        now = now,
                        finishedAt = 0,
                        outputUri = "",
                    )
                }
                stillActive++
            }
        }
        return stillActive
    }

    /**
     * 常态化持久化：每 5 秒把进行中任务的进度写一次库。
     *
     * 这是「公平运行内存」适配的真正底座：
     * 即使内存查杀广播一个都没收到，最多也只丢 5 秒的进度。
     */
    private fun startPeriodicPersistence() {
        if (persistenceJob != null) return
        persistenceJob = scope.launch {
            while (isActive) {
                delay(PERSIST_INTERVAL_MS)
                runCatching { persistAll() }
                    .onFailure { Timber.w(it, "进度持久化失败") }
            }
        }
    }

    /** 把当前内存进度写入数据库 */
    private suspend fun persistAll() {
        val snapshot = liveProgress.value
        if (snapshot.isEmpty()) return
        val now = System.currentTimeMillis()

        for ((key, progress) in snapshot) {
            dao.updateProgress(
                key = key,
                downloaded = progress.downloaded,
                total = progress.total,
                progress = (progress.fraction * 100).toInt(),
                speed = progress.speed,
                now = now,
            )
        }
    }

    private fun sanitize(key: String): String =
        key.replace(SANITIZE_KEY_REGEX, "_").take(80)

    /** 某任务的暂存文件：`<base>.part`、分片 `<base>.part.partN`、WebP→JPG 的 `<base>.jpg`。 */
    private fun tempFilesOf(taskKey: String): List<File> {
        val dir = File(context.cacheDir, "omni_download")
        if (!dir.isDirectory) return emptyList()
        val base = sanitize(taskKey)
        return dir.listFiles()?.filter { f ->
            f.isFile && (
                f.name == "$base.part" ||
                    f.name.startsWith("$base.part.") ||
                    f.name == "$base.jpg"
                )
        } ?: emptyList()
    }

    /** 删除某任务的全部暂存文件（任务成功发布/失败/取消/被删除时调用）。 */
    private fun deleteTempFiles(taskKey: String) {
        tempFilesOf(taskKey).forEach { runCatching { it.delete() } }
    }

    /**
     * 启动时清理不属于任何活动任务的暂存文件。
     *
     * 活动任务的暂存必须保留（断点续传依赖它们）；其余视为进程被杀/失败/取消
     * 留下的垃圾。`sanitize` 不含 `.`，所以按第一个 `.` 截断即可还原 base。
     */
    private fun cleanupOrphanTempFiles(activeKeys: Set<String>) {
        val dir = File(context.cacheDir, "omni_download")
        if (!dir.isDirectory) return
        val keep = activeKeys.map { sanitize(it) }.toSet()
        dir.listFiles()?.forEach { f ->
            if (f.isFile && f.name.substringBefore('.') !in keep) {
                runCatching { f.delete() }
            }
        }
    }

    private companion object {
        /** 任务 key 里的非法文件名字符（预编译，避免每次下载反复构造 Regex） */
        val SANITIZE_KEY_REGEX = Regex("""[^a-zA-Z0-9_-]""")

        /** 常态化持久化间隔：5 秒 */
        const val PERSIST_INTERVAL_MS = 5_000L

        /**
         * `concurrency` 的「无限制」哨兵值。
         *
         * 与 `OmniSettings.concurrency` 的语义约定：0=智能，-1=无限制，>0=具体值。
         */
        const val UNLIMITED_CONCURRENCY = -1

        /**
         * 「无限制」实际收敛到的并发上限。
         *
         * 真开无限个任务会同时压垮连接池、堆内存和运营商的 QoS，
         * 16 已经超过单机网络能真正吃满的并行度，够用且安全。
         */
        const val MAX_CONCURRENCY = DownloadLimits.MAX_RUNNING_TASKS
    }
}

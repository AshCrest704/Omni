package com.ashcrest.omni.core.downloader

import android.content.Context
import com.ashcrest.omni.core.common.result.AppError
import com.ashcrest.omni.core.common.text.MediaNames
import com.ashcrest.omni.core.database.ConvertTaskDao
import com.ashcrest.omni.core.database.DownloadStatus
import com.ashcrest.omni.core.database.DownloadTaskDao
import com.ashcrest.omni.core.database.DownloadTaskEntity
import com.ashcrest.omni.core.datastore.OmniSettings
import com.ashcrest.omni.core.datastore.SettingsRepository
import com.ashcrest.omni.core.downloader.engine.ChunkPlanner
import com.ashcrest.omni.core.downloader.engine.MediaStoreWriter
import com.ashcrest.omni.core.downloader.engine.NetworkProbe
import com.ashcrest.omni.core.downloader.engine.ResumableTransfer
import com.ashcrest.omni.core.downloader.engine.SmartScheduling
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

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
    private val convertDao: ConvertTaskDao,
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

        if (current.preferSystemDownloader) {
            val accepted = systemDownloader.enqueue(jobs, current)
            Timber.i("系统下载器：交接 %d/%d 个任务", accepted, jobs.size)
            return accepted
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
        scheduleNext()
        return entities.size
    }

    /**
     * 调度：按并发上限启动排队中的任务。
     */
    private suspend fun scheduleNext() = scheduleMutex.withLock {
        val active = dao.loadActive().filter { it.status == DownloadStatus.RUNNING.name }

        val queued = dao.loadActive()
            .filter { it.status == DownloadStatus.QUEUED.name }
            .sortedBy { it.createdAt }

        val maxConcurrency = resolveConcurrency(settings, queued, active.size)

        val slots = (maxConcurrency - active.size).coerceAtLeast(0)
        queued.take(slots).forEach { task -> launchTask(task) }

        _activeCount.value = running.size
    }

    /**
     * 并发数决策。
     *
     * 三档语义（与 `OmniSettings.concurrency` 一致）：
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
            value > 0 -> value.coerceIn(1, 6)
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
                        // 内存态立刻更新（UI 无延迟）
                        liveProgress.value = liveProgress.value + (
                            task.taskKey to Progress(downloaded, total, speed)
                            )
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

                            // 落盘
                            val uri = MediaStoreWriter(context).publish(
                                temp = result.file,
                                displayName = correctedName,
                                mimeType = MediaStoreWriter.resolveMime(result.contentType, correctedName),
                                relativeDir = task.relativeDir,
                                customTreeUri = settings.customDownloadTreeUri,
                            )
                            tempFile.delete()

                            val now = System.currentTimeMillis()
                            if (correctedName != task.fileName) {
                                // 文件名变了要同步回任务表，否则下载页显示的名字
                                // 与实际落盘文件对不上。DAO 没有单独的改名列，
                                // 用整行 REPLACE 完成（此处各字段都已确定，不会丢信息）。
                                dao.upsert(
                                    task.copy(
                                        fileName = correctedName,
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
                    val status = when {
                        isCancel -> DownloadStatus.CANCELLED
                        paused.contains(task.taskKey) -> DownloadStatus.PAUSED
                        else -> DownloadStatus.FAILED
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
                liveProgress.value = liveProgress.value - task.taskKey
                _activeCount.value = running.size
                // 空出一个槽位，继续调度
                scheduleNext()
            }
        }

        running[task.taskKey] = job
    }

    // ------------------------------------------------------------------ 控制

    /** 暂停任务 */
    suspend fun pause(taskKey: String) {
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

    /** 继续任务 */
    suspend fun resume(taskKey: String) {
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

    /** 取消任务 */
    suspend fun cancel(taskKey: String) {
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

    /** 重试失败任务 */
    suspend fun retry(taskKey: String) {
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
     * 2. Application.onCreate（用户侧）
     *
     * 后者总能兜住 —— 用户手动打开一次应用就能续上，
     * 即使应用曾被「强行停止」（此时静态广播被系统冻结）。
     */
    suspend fun resumeInterrupted() {
        val active = dao.loadActive()
        if (active.isEmpty()) return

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
    }

    // ------------------------------------------------------------------ 持久化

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

    /** 停止管理器（测试用） */
    suspend fun shutdown() {
        persistenceJob?.cancel()
        running.values.forEach { it.cancel() }
        running.clear()
    }

    private fun sanitize(key: String): String =
        key.replace(Regex("""[^a-zA-Z0-9_-]"""), "_").take(80)

    private companion object {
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
        const val MAX_CONCURRENCY = 16
    }
}

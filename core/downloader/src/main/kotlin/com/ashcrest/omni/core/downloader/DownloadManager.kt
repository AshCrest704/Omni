package com.ashcrest.omni.core.downloader

import android.content.Context
import com.ashcrest.omni.core.common.result.AppError
import com.ashcrest.omni.core.database.ConvertTaskDao
import com.ashcrest.omni.core.database.DownloadStatus
import com.ashcrest.omni.core.database.DownloadTaskDao
import com.ashcrest.omni.core.database.DownloadTaskEntity
import com.ashcrest.omni.core.datastore.OmniSettings
import com.ashcrest.omni.core.datastore.SettingsRepository
import com.ashcrest.omni.core.downloader.engine.MediaStoreWriter
import com.ashcrest.omni.core.downloader.engine.ResumableTransfer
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
     */
    suspend fun enqueue(jobs: List<MediaJob>): Int {
        if (jobs.isEmpty()) return 0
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
        val maxConcurrency = resolveConcurrency(settings)
        val active = dao.loadActive().filter { it.status == DownloadStatus.RUNNING.name }

        val queued = dao.loadActive()
            .filter { it.status == DownloadStatus.QUEUED.name }
            .sortedBy { it.createdAt }

        val slots = (maxConcurrency - active.size).coerceAtLeast(0)
        queued.take(slots).forEach { task -> launchTask(task) }

        _activeCount.value = running.size
    }

    /**
     * 并发数决策。
     *
     * 用户显式设置优先；`0` 表示智能模式：
     * 待下载任务数少时不冒进（2 个任务开 5 并发没意义）。
     */
    private fun resolveConcurrency(settings: OmniSettings): Int {
        if (settings.concurrency > 0) return settings.concurrency.coerceIn(1, 6)
        return 3 // 智能模式的保守值：3 个并发在绝大多数网络上都不会打满
    }

    /** 单文件分片线程数 */
    private fun resolveThreads(settings: OmniSettings): Int {
        if (settings.threadsPerFile > 0) return settings.threadsPerFile.coerceIn(1, 8)
        return 4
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
                        threads = resolveThreads(settings),
                    ) { downloaded, total, speed ->
                        // 内存态立刻更新（UI 无延迟）
                        liveProgress.value = liveProgress.value + (
                            task.taskKey to Progress(downloaded, total, speed)
                            )
                    }

                    when (result) {
                        is ResumableTransfer.Result.Success -> {
                            // 落盘
                            val uri = MediaStoreWriter(context).publish(
                                temp = result.file,
                                displayName = task.fileName,
                                mimeType = task.mimeTypeOrFallback(),
                                relativeDir = task.relativeDir,
                                customTreeUri = settings.customDownloadTreeUri,
                            )
                            tempFile.delete()

                            dao.updateStatus(
                                key = task.taskKey,
                                status = DownloadStatus.COMPLETED.name,
                                error = "",
                                now = System.currentTimeMillis(),
                                finishedAt = System.currentTimeMillis(),
                                outputUri = uri.toString(),
                            )
                            dao.updateProgress(
                                key = task.taskKey,
                                downloaded = result.totalBytes,
                                total = result.totalBytes,
                                progress = 100,
                                speed = 0,
                                now = System.currentTimeMillis(),
                            )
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

    /** MIME 兜底：实体里没存时按文件名推 */
    private fun DownloadTaskEntity.mimeTypeOrFallback(): String =
        MediaStoreWriter.resolveMime(null, fileName)

    private companion object {
        /** 常态化持久化间隔：5 秒 */
        const val PERSIST_INTERVAL_MS = 5_000L
    }
}

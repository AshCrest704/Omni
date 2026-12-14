package com.ashcrest.omni.feature.download

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ashcrest.omni.core.database.DownloadStatus
import com.ashcrest.omni.core.database.DownloadTaskEntity
import com.ashcrest.omni.core.downloader.DownloadManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 下载任务中心 ViewModel。
 *
 * 直接把 DAO 的 Flow 与内存进度合并成 UI 状态：
 * Room 的进度最多滞后 5 秒（常态化持久化间隔），
 * 内存进度是实时的，两者合并后 UI 既流畅又能在进程恢复后接上。
 */
@HiltViewModel
class DownloadViewModel @Inject constructor(
    private val downloadManager: DownloadManager,
) : ViewModel() {

    /** 一条任务 + 其实时进度 */
    data class TaskUi(
        val entity: DownloadTaskEntity,
        val downloaded: Long,
        val total: Long,
        val speed: Long,
    ) {
        val fraction: Float
            get() = if (total > 0) (downloaded.toFloat() / total).coerceIn(0f, 1f) else 0f

        val status: DownloadStatus get() = DownloadStatus.fromName(entity.status)

        /**
         * 下载耗时（毫秒）：从入队到完成。
         *
         * 只在任务**已完成**时有意义 —— 未完成时 `finishedAt` 为 0，
         * 返回 0 让调用方跳过显示。用 `createdAt` 而不是「第一次开始下载」
         * 是因为实体里没有记录后者；对用户来说「从创建到完成」也够用。
         */
        val elapsedMs: Long
            get() {
                if (entity.finishedAt <= 0 || entity.createdAt <= 0) return 0
                return (entity.finishedAt - entity.createdAt).coerceAtLeast(0)
            }

        val isActive: Boolean
            get() = status in setOf(
                DownloadStatus.QUEUED,
                DownloadStatus.RUNNING,
                DownloadStatus.PAUSED,
            )

        val canPause: Boolean get() = status == DownloadStatus.RUNNING
        val canResume: Boolean get() = status == DownloadStatus.PAUSED
        val canCancel: Boolean get() = isActive
        val canRetry: Boolean get() = status == DownloadStatus.FAILED
    }

    /** 页面状态 */
    data class UiState(
        val tasks: List<TaskUi> = emptyList(),
        val filter: Filter = Filter.ALL,
    ) {
        /**
         * 按指定筛选条件取任务列表。
         *
         * 单独暴露方法而不是只留 [filtered]，是因为切 Tab 的过渡动画里
         * 同一帧会同时渲染**旧筛选**与**新筛选**两份内容，
         * 那时 `state.filter` 已经指向新值，拿不到旧列表。
         */
        fun tasksFor(filter: Filter): List<TaskUi> = when (filter) {
            Filter.ALL -> tasks
            Filter.ACTIVE -> tasks.filter { it.isActive }
            Filter.DONE -> tasks.filter { !it.isActive }
        }

        val filtered: List<TaskUi>
            get() = tasksFor(filter)

        val activeCount: Int get() = tasks.count { it.isActive }
        val totalSpeed: Long
            get() = tasks.filter { it.status == DownloadStatus.RUNNING }.sumOf { it.speed }
    }

    enum class Filter(val label: String) {
        ALL("全部"),
        ACTIVE("进行中"),
        DONE("已完成"),
    }

    private val filterFlow = kotlinx.coroutines.flow.MutableStateFlow(Filter.ALL)

    val state: StateFlow<UiState> = combine(
        downloadManager.observeAll(),
        downloadManager.observeProgress(),
        filterFlow,
    ) { entities, progress, filter ->
        UiState(
            tasks = entities.map { entity ->
                val live = progress[entity.taskKey]
                TaskUi(
                    entity = entity,
                    downloaded = live?.downloaded ?: entity.downloadedBytes,
                    total = live?.total ?: entity.totalBytes,
                    speed = live?.speed ?: 0,
                )
            },
            filter = filter,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState())

    fun setFilter(filter: Filter) {
        filterFlow.value = filter
    }

    fun pause(taskKey: String) {
        viewModelScope.launch { downloadManager.pause(taskKey) }
    }

    fun resume(taskKey: String) {
        viewModelScope.launch { downloadManager.resume(taskKey) }
    }

    fun cancel(taskKey: String) {
        viewModelScope.launch { downloadManager.cancel(taskKey) }
    }

    fun retry(taskKey: String) {
        viewModelScope.launch { downloadManager.retry(taskKey) }
    }

    fun clearFinished() {
        viewModelScope.launch { downloadManager.clearFinished() }
    }

    // ------------------------------------------------------------------ 批量操作

    /**
     * 全部开始：把所有已停止的任务（暂停 / 失败 / 取消）重新排队。
     *
     * @param onDone 回调实际重启数量，供 UI 弹 Toast
     */
    fun resumeAll(onDone: (Int) -> Unit = {}) {
        viewModelScope.launch {
            val count = downloadManager.resumeAll()
            withContext(Dispatchers.Main) { onDone(count) }
        }
    }

    /**
     * 全部暂停：把所有排队中 / 下载中的任务停掉。
     *
     * @param onDone 回调实际暂停数量，供 UI 弹 Toast
     */
    fun pauseAll(onDone: (Int) -> Unit = {}) {
        viewModelScope.launch {
            val count = downloadManager.pauseAll()
            withContext(Dispatchers.Main) { onDone(count) }
        }
    }

    /**
     * 删除任务（可同时删除本地文件）。
     *
     * @param taskKeys 要删除的任务主键
     * @param deleteLocalFiles 是否同时删除已落盘的本地文件
     * @param onDone 回调实际删除数量
     */
    fun deleteTasks(
        taskKeys: Collection<String>,
        deleteLocalFiles: Boolean,
        onDone: (Int) -> Unit = {},
    ) {
        if (taskKeys.isEmpty()) {
            onDone(0)
            return
        }
        viewModelScope.launch {
            val count = downloadManager.delete(taskKeys, deleteLocalFiles)
            withContext(Dispatchers.Main) { onDone(count) }
        }
    }
}

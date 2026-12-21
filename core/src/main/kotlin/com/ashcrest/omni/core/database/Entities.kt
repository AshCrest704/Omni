package com.ashcrest.omni.core.database

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 下载任务实体。
 *
 * ## 为什么把进度字段也落库
 *
 * 金标联盟「公平运行内存」适配的核心不在「收到广播再处理」，
 * 而在于**让下载状态在任意时刻都是可持久化、可恢复的**。
 * 所以 `downloadedBytes` / `totalBytes` 必须每几秒写一次库，
 * 进程被杀后能据此恢复断点续传。
 *
 * ## 字段语义
 *
 * - [taskKey]：稳定主键，由「作品 ID + 内容类型 + 序号」派生。
 *   用它而不是自增 ID，是为了让「同一个作品重复下载」能幂等去重。
 * - [status]：见 [DownloadStatus]
 * - [outputUri]：落盘后的 content:// 或 file:// 地址
 */
@Entity(tableName = "download_tasks")
data class DownloadTaskEntity(
    @PrimaryKey val taskKey: String,

    /** 平台 key（`Platform.key`） */
    val platform: String,
    /** 作品 ID */
    val workId: String,
    /** 作品标题（原始文案） */
    val title: String,
    val author: String,
    /** 封面地址 */
    val cover: String,
    /** 内容类型（`MediaType.name`） */
    val mediaType: String,

    /** 直链 */
    val url: String,
    /** 备用直链，换行分隔 */
    val backupUrls: String,
    /** 下载时必须带的请求头 */
    val referer: String,
    val userAgent: String,

    /** 目标文件名（含扩展名） */
    val fileName: String,
    /** 目标子目录（相对下载根） */
    val relativeDir: String,

    /** 任务状态，见 [DownloadStatus] */
    val status: String,
    /** 0..100，便于直接绑定进度条 */
    val progress: Int,
    val downloadedBytes: Long,
    val totalBytes: Long,
    /** 最近一次测得的瞬时速度（字节/秒） */
    val speedBytesPerSec: Long,

    /** 失败时的中文原因 */
    val errorMessage: String,
    /** 已重试次数 */
    val retryCount: Int,

    val createdAt: Long,
    val updatedAt: Long,
    /** 完成时间；未完成为 0 */
    val finishedAt: Long,

    /** 落盘后的 URI */
    val outputUri: String,
    /** 分片完成标记（JSON），断点续传用 */
    val resumeState: String,
) {
    val isTerminal: Boolean
        get() = status in setOf(
            DownloadStatus.COMPLETED.name,
            DownloadStatus.FAILED.name,
            DownloadStatus.CANCELLED.name,
        )

    /**
     * 是否由**系统下载器**（`android.app.DownloadManager`）执行。
     *
     * 系统下载器的任务也会写进任务表，
     * 用 `resumeState = "system:<downloadId>"` 标记 —— 这样：
     * - 进度 / 完成状态由 `DownloadManager.syncSystemTasks()` 从系统查询回填；
     * - 内部引擎的调度 / 恢复逻辑会跳过它们（不能重复下载）；
     * - UI 不给它们显示「暂停 / 继续 / 重试」（系统下载器不支持这些操作）。
     */
    val isSystemTask: Boolean
        get() = resumeState.startsWith(SYSTEM_TASK_PREFIX)
}

/** 系统下载器任务的 `resumeState` 前缀，后接系统 DownloadManager 的下载 id。 */
const val SYSTEM_TASK_PREFIX = "system:"

/**
 * 任务状态机。
 *
 * ```
 * QUEUED ──► RUNNING ──► COMPLETED
 *   │           │
 *   │           ├──► PAUSED ──► RUNNING
 *   │           ├──► FAILED ──► QUEUED (retry)
 *   │           └──► CANCELLED
 *   └──► CANCELLED
 * ```
 *
 * 硬性约束：**终态（COMPLETED / FAILED / CANCELLED）不可直接回到 RUNNING**，
 * 必须经由 QUEUED。否则进度聚合会把已完成任务当成进行中，
 * 导致「下载完成但通知栏一直转圈」。
 */
enum class DownloadStatus(val label: String) {
    QUEUED("排队中"),
    RUNNING("下载中"),
    PAUSED("已暂停"),
    COMPLETED("已完成"),
    FAILED("失败"),
    CANCELLED("已取消"),
    ;

    companion object {
        fun fromName(value: String?): DownloadStatus =
            entries.firstOrNull { it.name == value } ?: QUEUED
    }
}

/**
 * 解析结果缓存。
 *
 * 平台解析一次要发 2~4 个请求，用户重复粘贴同一个链接时
 * 直接读缓存能省掉 1~3 秒。缓存按 [workId] 去重，保留 30 分钟。
 */
@Entity(tableName = "parse_cache")
data class ParseCacheEntity(
    @PrimaryKey val workId: String,
    val platform: String,
    /** MediaInfo 的 JSON 序列化 */
    val payload: String,
    val cachedAt: Long,
)

/**
 * 转换任务实体。
 */
@Entity(tableName = "convert_tasks")
data class ConvertTaskEntity(
    @PrimaryKey val taskKey: String,
    /** 源文件 URI */
    val sourceUri: String,
    val sourceName: String,
    val sourceMime: String,
    val sourceSize: Long,
    /** 目标格式 key，如 `mp3` / `mkv` / `jpg` */
    val targetFormat: String,
    val status: String,
    val progress: Int,
    val errorMessage: String,
    /** 产物文件 URI */
    val outputUri: String,
    /**
     * 产物文件名（含扩展名）。
     *
     * 转换完成后由 `ConvertManager` 写入；用户重命名时同步更新。
     * 空字符串表示老记录（按 sourceName + targetFormat 推导）。
     */
    val outputName: String = "",
    /**
     * 产物文件大小（字节）。
     *
     * 转换完成后由 `ConvertManager` 回填。记录页显示的是**结果文件**大小，
     * 与 `sourceSize`（源文件）常常相差数倍，例如 png → pdf。
     * 0 表示未知（老记录），UI 回落到 `sourceSize`。
     */
    val outputSize: Long = 0,
    val createdAt: Long,
    val updatedAt: Long,
    val finishedAt: Long,
)

/**
 * 文件传输历史（阶段 3）。
 *
 * 只记「已发生的事情」，不作为真实传输状态源 ——
 * 真实状态在传输会话里，UI 不能用这张表冒充实时进度（文档 18.9）。
 */
@Entity(
    tableName = "transfer_history",
    // 列表按完成时间倒序读取；索引名必须与 MIGRATION_3_4 里创建的一致，
    // 否则 Room 启动时 schema 校验失败（Room cannot verify the data integrity）。
    indices = [Index(value = ["finishedAt"], name = "index_transfer_history_finishedAt")],
)
data class TransferHistoryEntity(
    @PrimaryKey
    val taskKey: String,
    /** `send` / `receive` */
    val direction: String,
    /** 对端证书指纹（密码学可信）。 */
    val peerFingerprint: String,
    /** 对端显示名（可空）。 */
    val peerName: String,
    val fileName: String,
    val size: Long,
    /** 校验通过的 SHA-256；失败时为空。 */
    val sha256: String,
    /** `done` / `failed` / `cancelled` */
    val status: String,
    /** 失败原因（可空）。 */
    val errorMessage: String,
    val createdAt: Long,
    val finishedAt: Long,
)

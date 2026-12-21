package com.ashcrest.omni.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * 下载任务 DAO。
 *
 * 所有查询都返回 [Flow]：UI 直接订阅，进度变化自动刷新，
 * 不需要 ViewModel 手工轮询。
 */
@Dao
interface DownloadTaskDao {

    @Query("SELECT * FROM download_tasks ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<DownloadTaskEntity>>

    @Query("SELECT * FROM download_tasks WHERE status IN ('QUEUED','RUNNING','PAUSED') ORDER BY createdAt ASC")
    fun observeActive(): Flow<List<DownloadTaskEntity>>

    @Query("SELECT * FROM download_tasks WHERE taskKey = :key")
    suspend fun find(key: String): DownloadTaskEntity?

    @Query("SELECT * FROM download_tasks WHERE status IN ('QUEUED','RUNNING','PAUSED')")
    suspend fun loadActive(): List<DownloadTaskEntity>

    /**
     * 一次性取全部任务（非 Flow）。
     *
     * 用于「全部开始 / 全部暂停 / 批量删除」这类**一次性快照**场景：
     * 它们只关心此刻有哪些任务，不需要持续订阅。
     */
    @Query("SELECT * FROM download_tasks ORDER BY createdAt DESC")
    suspend fun loadAll(): List<DownloadTaskEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(task: DownloadTaskEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(tasks: List<DownloadTaskEntity>)

    @Query("DELETE FROM download_tasks WHERE taskKey = :key")
    suspend fun delete(key: String)

    /**
     * 批量删除。
     *
     * @return 实际删除的行数
     */
    @Query("DELETE FROM download_tasks WHERE taskKey IN (:keys)")
    suspend fun deleteByKeys(keys: List<String>): Int

    @Query("DELETE FROM download_tasks WHERE status IN ('COMPLETED','FAILED','CANCELLED')")
    suspend fun clearFinished()

    /** 常态化持久化：只更新进度字段，避免整行 REPLACE 造成的写放大 */
    @Query(
        """
        UPDATE download_tasks
        SET downloadedBytes = :downloaded, totalBytes = :total, progress = :progress,
            speedBytesPerSec = :speed, updatedAt = :now
        WHERE taskKey = :key
        """,
    )
    suspend fun updateProgress(
        key: String,
        downloaded: Long,
        total: Long,
        progress: Int,
        speed: Long,
        now: Long,
    )

    @Query(
        """
        UPDATE download_tasks
        SET status = :status, errorMessage = :error, updatedAt = :now,
            finishedAt = :finishedAt, outputUri = :outputUri
        WHERE taskKey = :key
        """,
    )
    suspend fun updateStatus(
        key: String,
        status: String,
        error: String,
        now: Long,
        finishedAt: Long,
        outputUri: String,
    )
}

/**
 * 解析缓存 DAO。
 */
@Dao
interface ParseCacheDao {

    @Query("SELECT * FROM parse_cache WHERE workId = :workId")
    suspend fun find(workId: String): ParseCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(entry: ParseCacheEntity)

    @Query("DELETE FROM parse_cache")
    suspend fun clear()

    /**
     * 删除早于 [cutoff] 的缓存行。
     *
     * 旧实现只在读到过期项时返回 null，从不删除 → parse_cache 只增不减，
     * 长期使用后表无限膨胀。读取到过期项时顺手清理。
     */
    @Query("DELETE FROM parse_cache WHERE cachedAt < :cutoff")
    suspend fun deleteOlderThan(cutoff: Long): Int
}

/**
 * 转换任务 DAO。
 */
@Dao
interface ConvertTaskDao {

    @Query("SELECT * FROM convert_tasks ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<ConvertTaskEntity>>

    @Query("SELECT * FROM convert_tasks WHERE taskKey = :key")
    suspend fun find(key: String): ConvertTaskEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(task: ConvertTaskEntity)

    @Query("DELETE FROM convert_tasks WHERE taskKey = :key")
    suspend fun delete(key: String)

    @Query("DELETE FROM convert_tasks WHERE status IN ('COMPLETED','FAILED','CANCELLED')")
    suspend fun clearFinished()

    @Query("UPDATE convert_tasks SET status = :status, progress = :progress, errorMessage = :error, updatedAt = :now WHERE taskKey = :key")
    suspend fun updateProgress(key: String, status: String, progress: Int, error: String, now: Long)

    /**
     * 进度写入（仅当任务仍在 RUNNING 时生效）。
     *
     * 转换器回调频率很高，进度落库走节流；但节流仍可能让最后一次写与终态写入竞争。
     * 这个 `AND status = 'RUNNING'` 保证晚到的进度永远不会把 COMPLETED/FAILED/CANCELLED
     * 改回 RUNNING（旧实现会触发这种"永远转换中"的 bug）。
     */
    @Query("UPDATE convert_tasks SET progress = :progress, updatedAt = :now WHERE taskKey = :key AND status = 'RUNNING'")
    suspend fun updateProgressIfRunning(key: String, progress: Int, now: Long)

    @Query("UPDATE convert_tasks SET status = :status, errorMessage = :error, outputUri = :outputUri, outputSize = :outputSize, updatedAt = :now, finishedAt = :now WHERE taskKey = :key")
    suspend fun updateFinished(
        key: String,
        status: String,
        error: String,
        outputUri: String,
        /** 产物文件大小（字节）；0 表示未知 */
        outputSize: Long,
        now: Long,
    )
}

/** 文件传输历史的读写。 */
@Dao
interface TransferHistoryDao {

    @Upsert
    suspend fun upsert(item: TransferHistoryEntity)

    /** 最近 N 条（按完成时间倒序）。 */
    @Query("SELECT * FROM transfer_history ORDER BY finishedAt DESC LIMIT :limit")
    fun observeRecent(limit: Int = 100): kotlinx.coroutines.flow.Flow<List<TransferHistoryEntity>>

    @Query("DELETE FROM transfer_history")
    suspend fun clearAll()

    @Query("DELETE FROM transfer_history WHERE taskKey = :key")
    suspend fun delete(key: String)
}

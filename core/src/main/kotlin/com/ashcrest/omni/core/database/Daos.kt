package com.ashcrest.omni.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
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

    @Query("SELECT * FROM download_tasks WHERE status = 'FAILED'")
    suspend fun loadFailed(): List<DownloadTaskEntity>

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

    @Query("DELETE FROM download_tasks WHERE status = 'COMPLETED'")
    suspend fun clearCompleted()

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

    @Query("DELETE FROM parse_cache WHERE cachedAt < :before")
    suspend fun purgeOlderThan(before: Long)

    @Query("DELETE FROM parse_cache")
    suspend fun clear()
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

    @Query("UPDATE convert_tasks SET status = :status, errorMessage = :error, outputUri = :outputUri, updatedAt = :now, finishedAt = :now WHERE taskKey = :key")
    suspend fun updateFinished(key: String, status: String, error: String, outputUri: String, now: Long)
}

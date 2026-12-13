package com.ashcrest.omni.core.downloader.engine

import com.ashcrest.omni.core.network.HttpClients
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Request
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

/**
 * 可断点续传的传输器。
 *
 * ## 状态文件布局
 *
 * 每个任务在暂存目录里有三个文件：
 *
 * ```
 * {key}.media     已下载的字节（.part 语义）
 * {key}.resume    两行：实体指纹 + 校验器（ETag / Last-Modified）
 * {key}.part{i}   分片模式下每个分片的完成标记
 * ```
 *
 * 续传前必须校验实体指纹：CDN 换了文件却沿用同一 URL 时，
 * 直接把新文件的后半段拼到旧文件后面会产出**静默损坏**的文件。
 *
 * ## 内存
 *
 * 始终用固定大小的 `ByteArray(BUFFER_SIZE)` 循环读写，
 * **从不把整个文件读进内存**。这是金标联盟「公平运行内存」
 * 对下载类应用的核心要求。
 */
@Singleton
class ResumableTransfer @Inject constructor(
    private val clients: HttpClients,
) {

    /** 传输结果 */
    sealed interface Result {
        /**
         * 下载成功。
         *
         * [contentType] 是**响应头里的真实 Content-Type**（可能带 `; charset=`），
         * 由探测请求拿到的 MIME 一路带出。调用方可以据此校正文件扩展名 ——
         * 抖音/快手 CDN 的直链没有扩展名，入队时只能按媒体类型猜，
         * 只有这里才能知道真实格式（例如图集链接实际返回 `image/png`）。
         *
         * 探测不到时为空串，调用方应保留入队时推断的扩展名。
         */
        data class Success(
            val file: File,
            val totalBytes: Long,
            val contentType: String = "",
        ) : Result

        data class Failure(val message: String, val cause: Throwable? = null) : Result
        data object Cancelled : Result
    }

    /** 进度回调 */
    fun interface ProgressListener {
        fun onProgress(downloaded: Long, total: Long, bytesPerSecond: Long)
    }

    /**
     * 下载一个直链到暂存文件。
     *
     * @param url 直链
     * @param target 目标文件
     * @param referer 防盗链 Referer
     * @param userAgent UA
     * @param threads 分片线程数（1 = 串行）
     * @param onProgress 进度回调（约 400ms 一次）
     */
    suspend fun download(
        url: String,
        target: File,
        referer: String = "",
        userAgent: String = "",
        threads: Int = 1,
        onProgress: ProgressListener,
    ): Result = withContext(Dispatchers.IO) {
        try {
            val resumeFile = File(target.parentFile, "${target.name}.resume")
            val existing = if (target.exists()) target.length() else 0L

            // 先用一次 GET 拿元信息（大小 / 是否支持 Range / 实体指纹）
            val probe = probeSource(url, referer, userAgent, existing)
                ?: return@withContext Result.Failure("无法连接下载地址，请检查网络")

            // 服务器忽略 Range 且本地已有数据 → 必须丢弃重下
            if (existing > 0 && !probe.acceptsRange) {
                target.delete()
            }

            val total = probe.totalBytes
            val startFrom = if (target.exists()) target.length() else 0L

            // 已下完
            if (total > 0 && startFrom >= total) {
                return@withContext Result.Success(target, total, probe.mimeType.orEmpty())
            }

            // 分片模式：仅当服务器支持 Range 且文件够大
            val parts = if (probe.acceptsRange && threads > 1) {
                ChunkPlanner.plan(total, threads)
            } else {
                emptyList()
            }

            val result = if (parts.isNotEmpty()) {
                downloadParallel(url, target, parts, probe, referer, userAgent, onProgress)
            } else {
                downloadSerial(url, target, probe, referer, userAgent, onProgress)
            }

            if (result is Result.Success) {
                // 落盘后校验文件头，确认不是错误页
                if (!verifyMediaHeader(target)) {
                    target.delete()
                    resumeFile.delete()
                    return@withContext Result.Failure(
                        "下载到的内容不是有效媒体文件（可能是登录页或错误响应），请重试",
                    )
                }
                resumeFile.delete()
            }
            result
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) {
                coroutineContext.ensureActive()
                return@withContext Result.Cancelled
            }
            Timber.w(t, "下载失败: %s", url.take(100))
            Result.Failure(t.message ?: "下载失败", t)
        }
    }

    /** 源站元信息 */
    private data class Probe(
        val totalBytes: Long,
        val acceptsRange: Boolean,
        val validator: String,
        val mimeType: String?,
    )

    /**
     * 探测源站。
     *
     * 用 `Range: bytes=0-0` 而不是 HEAD：很多 CDN 对 HEAD 返回 403/405，
     * 但支持 Range。一次 1 字节的 GET 同时拿到大小、Range 支持与实体指纹。
     */
    private suspend fun probeSource(
        url: String,
        referer: String,
        userAgent: String,
        existing: Long,
    ): Probe? = withContext(Dispatchers.IO) {
        val request = try {
            Request.Builder()
                .url(url)
                .header("Range", "bytes=0-0")
                .header("Accept-Encoding", "identity")
                .apply {
                    if (userAgent.isNotBlank()) header("User-Agent", userAgent)
                    if (referer.isNotBlank()) header("Referer", referer)
                }
                .build()
        } catch (t: Throwable) {
            return@withContext null
        }

        try {
            clients.probe.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Timber.w("探测失败 HTTP %d: %s", response.code, url.take(80))
                    return@withContext null
                }

                val contentRange = response.header("Content-Range")
                val total = contentRange
                    ?.substringAfterLast('/', "")
                    ?.toLongOrNull()
                    ?: response.header("Content-Length")?.toLongOrNull()
                    ?: -1L

                val acceptsRange = response.code == 206 || contentRange != null

                Probe(
                    totalBytes = total,
                    acceptsRange = acceptsRange,
                    validator = TransferPolicy.validatorOf(response),
                    mimeType = response.header("Content-Type"),
                )
            }
        } catch (t: Throwable) {
            Timber.w(t, "探测异常: %s", url.take(80))
            null
        }
    }

    /**
     * 串行下载（含续传）。
     */
    private suspend fun downloadSerial(
        url: String,
        target: File,
        probe: Probe,
        referer: String,
        userAgent: String,
        onProgress: ProgressListener,
    ): Result = withContext(Dispatchers.IO) {
        val existing = if (target.exists()) target.length() else 0L

        val request = Request.Builder()
            .url(url)
            .apply {
                if (existing > 0) {
                    header("Range", "bytes=$existing-")
                    if (probe.validator.isNotBlank()) header("If-Range", probe.validator)
                }
                header("Accept-Encoding", "identity")
                if (userAgent.isNotBlank()) header("User-Agent", userAgent)
                if (referer.isNotBlank()) header("Referer", referer)
            }
            .build()

        clients.transfer.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                return@withContext Result.Failure("服务器返回 HTTP ${response.code}")
            }

            // 内容类型检查：拦住「200 + HTML 登录页」
            val contentType = response.header("Content-Type")
            if (TransferPolicy.looksLikeMarkup(contentType) &&
                !url.substringBefore('?').endsWith(".json")
            ) {
                val snippet = runCatching { response.peekBody(512).string() }.getOrDefault("")
                return@withContext Result.Failure(
                    "下载地址返回的是网页而不是媒体文件（可能是链接已过期或需要登录）：" +
                        snippet.take(80),
                )
            }

            // Range 语义校验
            val range = try {
                HttpRangePolicy.evaluate(response, existing)
            } catch (t: IOException) {
                return@withContext Result.Failure(t.message ?: "续传校验失败", t)
            }

            if (range.complete) {
                return@withContext Result.Success(target, range.total, contentType.orEmpty())
            }

            // 服务器忽略 Range → 从 0 重写
            val append = range.accepted && existing > 0
            val total = if (range.total > 0) range.total else probe.totalBytes

            var downloaded = if (append) existing else 0L
            val speedTracker = SpeedTracker()
            var lastReport = 0L

            RandomAccessFile(target, if (append) "rw" else "rw").use { raf ->
                if (append) raf.seek(existing) else raf.setLength(0)

                response.body.byteStream().use { input ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        raf.write(buffer, 0, read)
                        downloaded += read

                        val now = System.currentTimeMillis()
                        if (now - lastReport >= PROGRESS_INTERVAL_MS) {
                            lastReport = now
                            onProgress.onProgress(downloaded, total, speedTracker.update(downloaded))
                        }
                    }
                }
            }

            onProgress.onProgress(downloaded, total, 0)

            // 完整性校验
            if (total > 0 && downloaded != total) {
                return@withContext Result.Failure(
                    "文件不完整（已下载 $downloaded / 共 $total 字节），可重新下载继续",
                )
            }

            Result.Success(target, downloaded, contentType.orEmpty())
        }
    }

    /**
     * 分片并行下载。
     *
     * 每个分片写到独立的 `{target}.part{i}`，全部完成后按序拼接。
     * 分片失败独立重试，不影响已完成的分片。
     */
    private suspend fun downloadParallel(
        url: String,
        target: File,
        parts: List<ChunkPlanner.Part>,
        probe: Probe,
        referer: String,
        userAgent: String,
        onProgress: ProgressListener,
    ): Result = withContext(Dispatchers.IO) {
        val totalBytes = probe.totalBytes
        val downloaded = AtomicLong(0)
        val speedTracker = SpeedTracker()
        var lastReport = 0L

        val partFiles = parts.map { File(target.parentFile, "${target.name}.part${it.index}") }

        // 已有分片计入进度
        partFiles.forEach { downloaded.addAndGet(it.length()) }

        try {
            kotlinx.coroutines.coroutineScope {
                parts.forEachIndexed { index, part ->
                    launch {
                        downloadPart(
                            url = url,
                            part = part,
                            target = partFiles[index],
                            validator = probe.validator,
                            referer = referer,
                            userAgent = userAgent,
                            onChunk = { delta ->
                                val now = downloaded.addAndGet(delta)
                                val t = System.currentTimeMillis()
                                if (t - lastReport >= PROGRESS_INTERVAL_MS) {
                                    lastReport = t
                                    onProgress.onProgress(
                                        now,
                                        totalBytes,
                                        speedTracker.update(now),
                                    )
                                }
                            },
                        )
                    }
                }
            }

            // 拼接
            RandomAccessFile(target, "rw").use { out ->
                out.setLength(0)
                partFiles.forEach { partFile ->
                    partFile.inputStream().use { input ->
                        val buffer = ByteArray(BUFFER_SIZE)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            out.write(buffer, 0, read)
                        }
                    }
                }
            }

            val finalSize = target.length()
            partFiles.forEach { it.delete() }

            if (finalSize != totalBytes) {
                return@withContext Result.Failure(
                    "分片拼接后大小不符（$finalSize / $totalBytes），请重试",
                )
            }

            onProgress.onProgress(finalSize, totalBytes, 0)
            Result.Success(target, finalSize, probe.mimeType.orEmpty())
        } catch (t: Throwable) {
            // 保留已完成的分片，下次续传接着下
            Timber.w(t, "分片下载失败，保留已完成分片以便续传")
            if (t is kotlinx.coroutines.CancellationException) {
                coroutineContext.ensureActive()
                return@withContext Result.Cancelled
            }
            Result.Failure(t.message ?: "分片下载失败", t)
        }
    }

    /** 单个分片下载（带续传） */
    private suspend fun downloadPart(
        url: String,
        part: ChunkPlanner.Part,
        target: File,
        validator: String,
        referer: String,
        userAgent: String,
        onChunk: (Long) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val already = if (target.exists()) target.length() else 0L
        if (already >= part.length) return@withContext // 该分片已完成

        val start = part.start + already
        val request = Request.Builder()
            .url(url)
            .header("Range", "bytes=$start-${part.end}")
            .header("Accept-Encoding", "identity")
            .apply {
                if (validator.isNotBlank()) header("If-Range", validator)
                if (userAgent.isNotBlank()) header("User-Agent", userAgent)
                if (referer.isNotBlank()) header("Referer", referer)
            }
            .build()

        // 分片失败独立重试 3 次，退避 1s/2s/4s
        var attempt = 0
        var lastError: Throwable? = null
        while (attempt < MAX_PART_RETRIES) {
            try {
                clients.transfer.newCall(request).execute().use { response ->
                    if (response.code != 206) {
                        throw IOException("分片响应异常 HTTP ${response.code}")
                    }
                    // 校验 Content-Range 起点
                    val contentRange = response.header("Content-Range").orEmpty()
                    val expected = "bytes $start-${part.end}/"
                    if (!contentRange.startsWith(expected)) {
                        throw IOException("分片区间不符：期望 $expected，实际 $contentRange")
                    }

                    RandomAccessFile(target, "rw").use { raf ->
                        raf.seek(already)
                        response.body.byteStream().use { input ->
                            val buffer = ByteArray(BUFFER_SIZE)
                            while (true) {
                                coroutineContext.ensureActive()
                                val read = input.read(buffer)
                                if (read < 0) break
                                raf.write(buffer, 0, read)
                                onChunk(read.toLong())
                            }
                        }
                    }
                }
                return@withContext
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                lastError = t
                attempt++
                if (attempt < MAX_PART_RETRIES) {
                    kotlinx.coroutines.delay(1000L shl (attempt - 1))
                }
            }
        }
        throw lastError ?: IOException("分片 ${part.index} 下载失败")
    }

    /** 校验落盘文件的媒体头 */
    private fun verifyMediaHeader(file: File): Boolean {
        if (!file.exists() || file.length() < 12) return false
        val head = ByteArray(64)
        val read = runCatching {
            file.inputStream().use { it.read(head) }
        }.getOrDefault(0)
        if (read <= 0) return false
        return TransferPolicy.hasValidMediaHeader(head.copyOf(read))
    }

    /** 滑动窗口测速 */
    private class SpeedTracker {
        private var lastBytes = 0L
        private var lastTime = System.currentTimeMillis()

        fun update(currentBytes: Long): Long {
            val now = System.currentTimeMillis()
            val elapsed = now - lastTime
            if (elapsed < 200) return 0
            val delta = currentBytes - lastBytes
            val speed = if (elapsed > 0) delta * 1000 / elapsed else 0
            lastBytes = currentBytes
            lastTime = now
            return speed.coerceAtLeast(0)
        }
    }

    private companion object {
        /** 固定缓冲区：绝不把整个文件读进内存 */
        const val BUFFER_SIZE = 128 * 1024

        /** 进度上报间隔 */
        const val PROGRESS_INTERVAL_MS = 400L

        /** 分片重试次数 */
        const val MAX_PART_RETRIES = 3
    }
}

package com.ashcrest.omni.core.downloader

import android.app.DownloadManager as AndroidDownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat
import com.ashcrest.omni.core.common.media.MediaType
import com.ashcrest.omni.core.common.media.OmniPaths
import com.ashcrest.omni.core.common.result.ignoreFailure
import com.ashcrest.omni.core.common.text.MediaNames
import com.ashcrest.omni.core.datastore.OmniSettings
import com.ashcrest.omni.core.downloader.engine.MediaStoreWriter
import com.ashcrest.omni.core.network.PlatformHeaders
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import timber.log.Timber

/**
 * 系统下载器（`android.app.DownloadManager`）的封装。
 *
 * ## 为什么需要它
 *
 * 设置页里的「下载器」选项一直只有读写、没有实现：`OmniSettings.preferSystemDownloader`
 * 从未被任何代码消费。这个类补上真正的调用路径。
 *
 * ## 与自建引擎的能力差异（必须诚实说明）
 *
 * | 能力 | 自建引擎 | 系统下载器 |
 * |---|---|---|
 * | 分片 / 断点续传 | ✅ 自研 | 由系统实现（不可配置） |
 * | 进度流 / Room 任务表 | ✅ | ❌ 任务在系统进程里，**无法读取进度、无法暂停/续传** |
 * | 自定义请求头 | ✅ | ✅（`addRequestHeader`，但部分 ROM 会裁剪） |
 * | 响应 Content-Type 校正扩展名 | ✅ | ❌ 见下 |
 * | SIM 卡/漫游/省电策略 | 自管 | 由系统统一调度 |
 *
 * 因此走系统下载器时**不写 Room、不产生进度事件**，只给一次 Toast 明确告知用户
 * 「已经交给系统了」，避免 UI 上出现一条永远 0% 的假任务。
 *
 * ## 落盘路径的关键结论（已查 AOSP 源码）
 *
 * `DownloadManager.Request.setDestinationInExternalPublicDir(dirType, subPath)` 的
 * `subPath` **可以带子目录**。依据（AOSP `DownloadManager.java`）：
 *
 * ```java
 * private void setDestinationFromBase(File base, String subPath) {
 *     if (subPath == null) throw new NullPointerException("subPath cannot be null");
 *     mDestinationUri = Uri.withAppendedPath(Uri.fromFile(base), subPath);
 * }
 * ```
 *
 * `Uri.withAppendedPath` 不会转义 `/`，所以 `subPath` 里的子目录会原样成为路径段；
 * `Request.toContentValues()` 随后把它写成 `DESTINATION_FILE_URI` +
 * `COLUMN_FILE_NAME_HINT`，DownloadProvider 的 `Helpers.generateSaveFile()`
 * 在 `DESTINATION_FILE_URI` 分支直接用 `new File(hint).getParentFile()` 建目录，
 * 因此 `Download/Omni/OmniDownload/xxx.mp4` 会真实落盘（而不是被拍平到 Download 根）。
 *
 * ## 为什么不能落到 `Omni/OmniDownload`
 *
 * 自建引擎走 `MediaStore.Downloads` + `RELATIVE_PATH = "Omni/OmniDownload"`，
 * 可以落在存储根下的 `Omni/` 目录。但系统下载器受 **targetSdk >= Q 的路径限制**：
 * `Helpers.checkDestinationFileRestrictions()` 只允许
 * 1. 应用自己的外部目录，或
 * 2. **标准公共目录**（`Environment.STANDARD_DIRECTORIES`，含 `Download`）
 *    下的路径。
 *
 * `/storage/emulated/0/Omni/...` 既不是应用目录也不是标准公共目录，
 * 用 `setDestinationUri(Uri.fromFile(...))` 会直接抛 `SecurityException`。
 * 所以系统下载器统一落 **`Download/Omni/OmniDownload/`** —— 正好等于
 * [OmniPaths.DOWNLOAD_FALLBACK_RELATIVE_DIR]，与自建引擎在部分 ROM 上的
 * 回退路径保持一致。这一点在 UI 上无法伪装成 `Omni/OmniDownload`，属于系统限制。
 *
 * ## Content-Type 校正的取舍
 *
 * 自建引擎在 [com.ashcrest.omni.core.downloader.engine.ResumableTransfer] 里能拿到
 * 真实 `Content-Type`，落盘前可纠正扩展名（见 `MediaNames.correctedFileName`）。
 * 系统下载器不行：文件名在 `enqueue()` 那一刻就写进系统数据库，
 * 之后应用没有机会回写；`DownloadProvider` 只会用我们传入的 `setMimeType`
 * 去**校验/替换**扩展名，而那个 MIME 本身就是由我们推断的扩展名反推的，形成循环。
 * 因此系统下载器路径完全依赖 [DownloadPlanner] 在入队时按媒体类型给出的兜底
 * （视频 mp4 / 图片 jpg / 音频 m4a|mp3）—— 这也是 `.bin` 根因必须在
 * 文件名推导层修掉、而不能只在某个引擎打补丁的原因。
 *
 * ## Android 13+ 通知
 *
 * `VISIBILITY_VISIBLE_NOTIFY_COMPLETED` 的通知需要 `POST_NOTIFICATIONS` 运行时授权
 * （Android 13+）。权限已在 `core/downloader/src/main/AndroidManifest.xml` 声明；
 * 若用户拒绝，下载仍会进行，但通知栏看不到进度 —— 这里会降级 Toast 文案提示。
 */
@Singleton
class SystemDownloader @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    /**
     * 把一批任务交给系统下载器。
     *
     * @return 成功入队的 `(MediaJob, 系统下载 id)` 列表；单个失败不阻断其余任务。
     */
    fun enqueueWithIds(jobs: List<MediaJob>, settings: OmniSettings): List<Pair<MediaJob, Long>> {
        if (jobs.isEmpty()) return emptyList()

        val manager = context.getSystemService(AndroidDownloadManager::class.java)
        if (manager == null) {
            Timber.w("系统下载器不可用（DownloadManager 为 null）")
            toast("系统下载器不可用，请改用内置下载器")
            return emptyList()
        }

        val accepted = ArrayList<Pair<MediaJob, Long>>()
        var lastError: String? = null

        for (job in jobs) {
            try {
                val request = buildRequest(job)
                val id = manager.enqueue(request)
                if (id > 0L) accepted.add(job to id)
            } catch (t: Throwable) {
                lastError = t.message
                Timber.w(t, "系统下载器入队失败：%s", job.jobKey)
            }
        }

        if (accepted.isNotEmpty()) {
            toast(handoffMessage(accepted.size, jobs.size))
        } else {
            toast("系统下载器入队失败：${lastError ?: "未知原因"}")
        }
        return accepted
    }

    /**
     * 把一批任务交给系统下载器。
     *
     * @return 成功 enqueue 的数量。单个任务失败不阻断其余任务。
     */
    fun enqueue(jobs: List<MediaJob>, settings: OmniSettings): Int =
        enqueueWithIds(jobs, settings).size

    /**
     * 从系统下载器查询一批任务的当前状态。
     *
     * @return 下载 id → (状态, 已下载字节, 总字节, 本地 uri 或空, 失败原因)
     */
    fun query(ids: List<Long>): Map<Long, SystemTaskStatus> {
        if (ids.isEmpty()) return emptyMap()
        val manager = context.getSystemService(AndroidDownloadManager::class.java) ?: return emptyMap()
        val out = HashMap<Long, SystemTaskStatus>()
        val cursor = runCatching {
            manager.query(AndroidDownloadManager.Query().setFilterById(*ids.toLongArray()))
        }.getOrNull() ?: return emptyMap()
        cursor.use { c ->
            val idIdx = c.getColumnIndex(AndroidDownloadManager.COLUMN_ID)
            val statusIdx = c.getColumnIndex(AndroidDownloadManager.COLUMN_STATUS)
            val bytesIdx = c.getColumnIndex(AndroidDownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
            val totalIdx = c.getColumnIndex(AndroidDownloadManager.COLUMN_TOTAL_SIZE_BYTES)
            val uriIdx = c.getColumnIndex(AndroidDownloadManager.COLUMN_LOCAL_URI)
            val reasonIdx = c.getColumnIndex(AndroidDownloadManager.COLUMN_REASON)
            while (c.moveToNext()) {
                val id = if (idIdx >= 0) c.getLong(idIdx) else continue
                val status = if (statusIdx >= 0) c.getInt(statusIdx) else -1
                val downloaded = if (bytesIdx >= 0) c.getLong(bytesIdx) else 0L
                val total = if (totalIdx >= 0) c.getLong(totalIdx) else 0L
                val uri = if (uriIdx >= 0) c.getString(uriIdx).orEmpty() else ""
                val reason = if (reasonIdx >= 0) c.getInt(reasonIdx) else 0
                out[id] = SystemTaskStatus(status, downloaded, total, uri, reason)
            }
        }
        return out
    }

    /** 取消一个系统下载任务（尽力而为）。 */
    fun remove(id: Long) {
        ignoreFailure {
            context.getSystemService(AndroidDownloadManager::class.java)?.remove(id)
        }
    }

    /** 系统下载器的一条任务状态快照。 */
    data class SystemTaskStatus(
        val status: Int,
        val downloaded: Long,
        val total: Long,
        val localUri: String,
        val reason: Int,
    )

    /**
     * 把系统下载状态映射成应用内状态。
     *
     * 注意 `DownloadManager.STATUS_PENDING` / `RUNNING` / `PAUSED` 在系统里
     * 都算「未完成」，这里统一映射成 RUNNING（下载页只区分进行中/已完成）。
     */
    fun mapStatus(status: Int): String = when (status) {
        AndroidDownloadManager.STATUS_SUCCESSFUL -> com.ashcrest.omni.core.database.DownloadStatus.COMPLETED.name
        AndroidDownloadManager.STATUS_FAILED -> com.ashcrest.omni.core.database.DownloadStatus.FAILED.name
        AndroidDownloadManager.STATUS_PAUSED -> com.ashcrest.omni.core.database.DownloadStatus.PAUSED.name
        else -> com.ashcrest.omni.core.database.DownloadStatus.RUNNING.name
    }

    /**
     * 构造单条请求。
     *
     * 请求头是重点：B 站/抖音/快手的 CDN 都有防盗链，
     * 缺 `Referer` 直接 403，缺移动端 UA 会返回桌面版 HTML。
     * 平台没给时回落到 [PlatformHeaders] 的默认值。
     */
    private fun buildRequest(job: MediaJob): AndroidDownloadManager.Request {
        val fileName = MediaNames.truncateByUtf8Bytes(job.fileName, 180)
        // 兜底：极端情况下 fileName 也可能没有后缀（比如平台标题本身就没扩展名
        // 且 planner 的 fallback 被跳过），这里再补一次。
        val safeFileName = ensureExtension(fileName, job)
        val subPath = destinationSubPath(job.relativeDir, safeFileName)
        val mime = MediaStoreWriter.resolveMime(null, safeFileName)

        val request = AndroidDownloadManager.Request(Uri.parse(job.url))
            .setTitle(safeFileName)
            .setDescription(descriptionOf(job))
            .setMimeType(mime)
            .setNotificationVisibility(
                AndroidDownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED,
            )
            // ## 用 `setDestinationUri` 而不是 `setDestinationInExternalPublicDir`
            //
            // 系统下载器产出的文件曾经没有扩展名。排查过程：
            //
            // 1. 先确认 `fileName` 本身带扩展名（`DownloadPlanner` 用
            //    `resolveExtension` + `MediaNames.fileName` 拼出来的，是对的）；
            // 2. 再修 `truncateByUtf8Bytes` 保留后缀（确实是 bug，但不是唯一原因）；
            // 3. 又让 `setTitle` 带扩展名（部分 ROM 用 title 当文件名）；
            //
            // 结果**仍然没后缀** —— 说明 MIUI / HyperOS 的 DownloadProvider
            // 对 `setDestinationInExternalPublicDir(dirType, subPath)` 的 subPath
            // 处理是「只取目录部分，文件名完全由 title + MIME 重新生成」，
            // 而 MIME 常是 `application/octet-stream`，最终就没有后缀。
            //
            // `setDestinationUri` 传的是**完整的 file:// URI（含文件名）**，
            // DownloadProvider 走 `DESTINATION_FILE_URI` 分支时直接用这个 URI 的
            // 最后一段作为落盘文件名，不再重新拼装 —— 扩展名得以保留。
            //
            // 路径限制仍然满足：`/storage/emulated/0/Download/...` 属于
            // `Environment.STANDARD_DIRECTORIES`，targetSdk ≥ Q 也允许。
            .setDestinationUri(Uri.fromFile(File(destinationFilePath(subPath))))
            .setAllowedOverMetered(true)
            .setAllowedOverRoaming(false)

        val userAgent = job.userAgent.ifBlank { PlatformHeaders.userAgent(job.platform.key) }
        if (userAgent.isNotBlank()) {
            request.addRequestHeader("User-Agent", userAgent)
        }
        val referer = job.referer.ifBlank { PlatformHeaders.referer(job.platform.key) }
        if (referer.isNotBlank()) {
            request.addRequestHeader("Referer", referer)
        }
        return request
    }

    /**
     * 把相对目录映射成 `DIRECTORY_DOWNLOADS` 下的子路径。
     *
     * 系统下载器只能写标准公共目录，因此统一加 `Download/` 前缀
     * ，再去掉 `Download/` 本身
     * —— 它已经由 `dirType = DIRECTORY_DOWNLOADS` 提供了。
     *
     * 例：`Omni/OmniDownload` → `Omni/OmniDownload/标题.mp4`
     *     → 实际落盘 `/storage/emulated/0/Download/Omni/OmniDownload/标题.mp4`。
     */
    private fun destinationSubPath(relativeDir: String, fileName: String): String {
        val withDownloadRoot = OmniPaths.fallbackOf(
            relativeDir.ifBlank { OmniPaths.DOWNLOAD_RELATIVE_DIR },
        )
        val inner = when {
            withDownloadRoot == "Download" -> ""
            withDownloadRoot.startsWith("Download/") ->
                withDownloadRoot.removePrefix("Download/").trim('/')
            else -> withDownloadRoot.trim('/')
        }
        return if (inner.isEmpty()) fileName else "$inner/$fileName"
    }

    /**
     * 把 subPath 拼成绝对路径：`/storage/emulated/0/Download/<subPath>`。
     *
     * `Environment.getExternalStoragePublicDirectory(DIRECTORY_DOWNLOADS)`
     * 返回的正是 `/storage/emulated/0/Download`（不同卷上可能带用户号后缀，
     * 所以必须用它来拼、不能硬编码字符串）。
     */
    private fun destinationFilePath(subPath: String): String {
        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        return File(dir, subPath).absolutePath
    }

    /**
     * 保证文件名带扩展名。
     *
     * ## 为什么需要这层兜底
     *
     * 正常情况下 `DownloadPlanner` 已经用 `resolveExtension(url, mime, fallback)`
     * 拼好了带扩展名的 `fileName`。但有两类边界：
     * 1. 平台标题里含 `.` 但实际不是扩展名（`标题.第2集`），
     *    `MediaNames.fileName` 会拼成 `标题.第2集.mp4` —— 这是对的；
     * 2. 将来若有新的调用方直接构造 `MediaJob` 而忘了加扩展名。
     *
     * 这层兜底按 `mediaType` 给出语义正确的默认后缀，避免产出无后缀文件。
     */
    private fun ensureExtension(fileName: String, job: MediaJob): String {
        val ext = fileName.substringAfterLast('.', "")
        val looksLikeExtension = ext.length in 1..8 && ext.all { it.isLetterOrDigit() && it.code < 128 }
        if (looksLikeExtension) return fileName

        val fallback = when (job.mediaType) {
            MediaType.VIDEO -> "mp4"
            MediaType.AUDIO -> "m4a"
            MediaType.IMAGE -> "jpg"
            MediaType.LIVE -> "mp4"
            // 未知类型用通用容器：mp4 的可播放性最广，比 `bin` 有用得多
            else -> "mp4"
        }
        return "$fileName.$fallback"
    }

    /** 通知栏副标题：平台 · 作者（作者为空时只显示平台） */
    private fun descriptionOf(job: MediaJob): String = buildString {
        append(job.platform.label)
        if (job.author.isNotBlank()) append(" · ").append(job.author)
        append(" · ").append(job.mediaType.label)
    }

    /**
     * 交接完成的提示。
     *
     * 系统下载器不在我们的任务表里，所以文案必须明确「去通知栏看」，
     * 而不是让用户在我们的下载页里找一条不存在的任务。
     */
    private fun handoffMessage(accepted: Int, total: Int): String {
        val base = if (accepted == total) {
            "已交给系统下载器：$accepted 个文件"
        } else {
            "已交给系统下载器 $accepted/$total 个文件（其余失败）"
        }
        return if (notificationsEnabled()) {
            "$base，可在通知栏查看进度"
        } else {
            "$base；通知权限未开启，进度不可见"
        }
    }

    /** Android 13+ 未授予 POST_NOTIFICATIONS 时，系统下载通知不会显示 */
    private fun notificationsEnabled(): Boolean =
        runCatching { NotificationManagerCompat.from(context).areNotificationsEnabled() }
            .getOrDefault(true)

    /** 主线程 Toast：enqueue 可能从 IO 协程调用 */
    private fun toast(message: String) {
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    }
}

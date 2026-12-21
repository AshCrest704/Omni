package com.ashcrest.omni.core.transfer

import android.content.Context
import android.net.Uri
import com.ashcrest.omni.core.common.media.OmniPaths
import com.ashcrest.omni.core.common.native.OmniNative
import com.ashcrest.omni.core.database.TransferHistoryDao
import com.ashcrest.omni.core.database.TransferHistoryEntity
import com.ashcrest.omni.core.downloader.engine.MediaStoreWriter
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber

/** 接收到的文件摘要（原生返回 `文件名|大小|sha256`）。 */
data class ReceivedFile(
    val fileName: String,
    val size: Long,
    val sha256: String,
    /** 最终落盘 URI（MediaStore `content://` 或 SAF `content://`）；写入失败时为 null。 */
    val uri: Uri? = null,
)

/**
 * 文件传输仓库：把原生传输能力包成挂起函数。
 *
 * ## 两段式落盘（安全要求）
 *
 * 原生侧只往**应用私有**暂存目录写（`cacheDir/transfer/<session>/`），
 * 校验 SHA-256 通过后才用 [MediaStoreWriter] 复制到用户可见的
 * `Download/Omni/OmniTransfer/`，最后删掉暂存文件。
 * 这样「未校验的文件」永远不会出现在用户目录里，
 * 也就不会出现「临时文件被当成完成文件」的情况（文档 18.10）。
 *
 * ## 线程约束
 *
 * 原生调用是**阻塞**的（一个会话跑完才返回），必须放在 IO 线程；
 * Rust 侧错误原因是线程局部存储，包装层已在同一线程取过原因。
 */
@Singleton
class TransferRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val identityStore: TransferIdentityStore,
    private val historyDao: TransferHistoryDao,
) {
    /** 本机指纹（没有身份时自动生成）。 */
    suspend fun ensureIdentity(): String = identityStore.ensureIdentity()

    /**
     * 目录同步的本地根目录（真实文件系统路径）。
     *
     * 为什么不用 SAF 目录：原生侧需要按路径流式读取与递归扫描，
     * `content://` 无法直接交给 Rust。这里用应用专属外部目录，
     * 卸载即清理，且不需要任何存储权限。
     */
    fun syncLocalRoot(): String {
        val dir = File(context.getExternalFilesDir(null) ?: context.filesDir, "OmniSync")
        dir.mkdirs()
        return dir.absolutePath
    }

    /** 用户可见的接收目录（仅用于展示）。 */
    fun receiveDirDisplay(): String = "${OmniPaths.DOWNLOAD_DISPLAY_PATH.replace("OmniDownload", "OmniTransfer")}"

    /**
     * 监听并接收**一个**文件（阻塞直到会话结束）。
     *
     * @param port 监听端口（建议固定，便于对端输入）
     */
    suspend fun serveOne(
        port: Int,
        deviceName: String,
        trustedClientFingerprints: List<String> = emptyList(),
    ): ReceivedFile = withContext(Dispatchers.IO) {
        val fp = identityStore.ensureIdentity()
        val cert = identityStore.certPem() ?: error("证书缺失（指纹 $fp）")
        val key = identityStore.keyPem() ?: error("私钥缺失（指纹 $fp）")

        // 1) 先落到应用私有暂存目录（对用户不可见、不会被误认为成品）
        val staging = File(context.cacheDir, "transfer/staging").apply {
            deleteRecursively()
            mkdirs()
        }
        val raw = OmniNative.transferServe(
            bindAddr = "0.0.0.0:$port",
            destDir = staging.absolutePath,
            certPem = cert,
            keyPem = key,
            deviceName = deviceName,
            trustedClientFingerprints = trustedClientFingerprints,
        )
        val parts = raw.split("|", limit = 3)
        require(parts.size == 3) { "接收结果格式异常" }
        val fileName = parts[0]
        val size = parts[1].toLongOrNull() ?: 0L
        val sha256 = parts[2]

        // 2) 校验通过后发布到用户可见目录，再清掉暂存
        val staged = File(staging, fileName)
        val uri = runCatching {
            MediaStoreWriter(context).publish(
                temp = staged,
                displayName = fileName,
                mimeType = guessMimeType(fileName),
                relativeDir = RECEIVE_RELATIVE_DIR,
            )
        }.onFailure { Timber.w(it, "发布接收文件失败：%s", fileName) }.getOrNull()
        staging.deleteRecursively()

        ReceivedFile(fileName = fileName, size = size, sha256 = sha256, uri = uri)
            .also { Timber.i("接收完成：%s（%d 字节，uri=%s）", it.fileName, it.size, it.uri) }
    }

    /**
     * 向 [host]:[port] 发送一个文件；[serverFingerprint] 必须与对端证书指纹一致。
     *
     * 指纹不匹配会直接握手失败 —— 文档 18.7 的硬性要求。
     */
    suspend fun sendOne(
        host: String,
        port: Int,
        serverFingerprint: String,
        file: File,
        deviceName: String,
    ) = withContext(Dispatchers.IO) {
        require(file.isFile) { "文件不存在：${file.name}" }
        OmniNative.transferSend(
            addr = "$host:$port",
            serverFingerprint = serverFingerprint,
            filePath = file.absolutePath,
            deviceName = deviceName,
        )
        Timber.i("发送完成：%s", file.name)
    }

    private fun guessMimeType(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "mp4" -> "video/mp4"
        "mkv" -> "video/x-matroska"
        "mov" -> "video/quicktime"
        "mp3" -> "audio/mpeg"
        "m4a" -> "audio/mp4"
        "flac" -> "audio/flac"
        "wav" -> "audio/wav"
        "pdf" -> "application/pdf"
        "zip" -> "application/zip"
        "txt" -> "text/plain"
        "json" -> "application/json"
        else -> "application/octet-stream"
    }

    // ---------------------------------------------------------------- 多文件与进度（阶段 3）

    /** 一次会话接收多个文件，返回每个文件的落盘结果。 */
    suspend fun serveMany(
        port: Int,
        deviceName: String,
        trustedClientFingerprints: List<String> = emptyList(),
        allowOverwrite: Boolean = false,
    ): List<ReceivedFile> = withContext(Dispatchers.IO) {
        val fp = identityStore.ensureIdentity()
        val cert = identityStore.certPem() ?: error("证书缺失（指纹 $fp）")
        val key = identityStore.keyPem() ?: error("私钥缺失（指纹 $fp）")

        val staging = File(context.cacheDir, "transfer/staging").apply {
            deleteRecursively()
            mkdirs()
        }
        val raw = OmniNative.transferServeMulti(
            bindAddr = "0.0.0.0:$port",
            destDir = staging.absolutePath,
            certPem = cert,
            keyPem = key,
            deviceName = deviceName,
            trustedClientFingerprints = trustedClientFingerprints,
            allowOverwrite = allowOverwrite,
        )
        val rows = raw.lines().filter { it.isNotBlank() }
        val out = mutableListOf<ReceivedFile>()
        for (row in rows) {
            val parts = row.split("|", limit = 3)
            if (parts.size != 3) continue
            val name = parts[0]
            val size = parts[1].toLongOrNull() ?: 0L
            val sha = parts[2]
            val staged = File(staging, name)
            val uri = runCatching {
                MediaStoreWriter(context).publish(
                    temp = staged,
                    displayName = name,
                    mimeType = guessMimeType(name),
                    relativeDir = RECEIVE_RELATIVE_DIR,
                )
            }.onFailure { Timber.w(it, "发布接收文件失败：%s", name) }.getOrNull()
            out += ReceivedFile(name, size, sha, uri)
        }
        staging.deleteRecursively()
        out
    }

    /** 一次会话发送多个文件。 */
    suspend fun sendMany(
        host: String,
        port: Int,
        serverFingerprint: String,
        files: List<File>,
        deviceName: String,
    ) = withContext(Dispatchers.IO) {
        require(files.isNotEmpty()) { "没有待发送的文件" }
        files.forEach { require(it.isFile) { "文件不存在：${it.name}" } }
        OmniNative.transferSendMulti(
            addr = "$host:$port",
            serverFingerprint = serverFingerprint,
            filePaths = files.map { it.absolutePath },
            deviceName = deviceName,
        )
    }

    /** 读取进度快照（phase|bytes|total|fileIndex|fileCount）。 */
    fun progressSnapshot(): String = OmniNative.transferProgress()

    /** 请求取消当前传输。 */
    fun cancel() = OmniNative.transferCancel()

    /** 暂停当前传输（挂起，连接保留）。 */
    fun pause() = OmniNative.transferPause()

    /** 继续被暂停的传输。 */
    fun resume() = OmniNative.transferResume()

    // ---------------------------------------------------------------- 目录同步（阶段 5）

    /** 一条同步变更。 */
    data class SyncChange(
        val kind: String,
        val path: String,
        val size: Long,
        val sha256: String,
    )

    /**
     * 同步预览：只读，不写任何文件。
     *
     * 返回的 `deleted` 条目**不会**被自动执行 —— 由用户决定。
     */
    suspend fun syncPreview(
        host: String,
        port: Int,
        serverFingerprint: String,
        localRoot: String,
        deviceName: String,
    ): List<SyncChange> = withContext(Dispatchers.IO) {
        OmniNative.syncPreview("$host:$port", serverFingerprint, localRoot, deviceName)
            .lines()
            .filter { it.isNotBlank() }
            .mapNotNull { line ->
                val p = line.split("|", limit = 4)
                if (p.size != 4) return@mapNotNull null
                SyncChange(
                    kind = p[0],
                    path = p[1],
                    size = p[2].toLongOrNull() ?: 0L,
                    sha256 = p[3],
                )
            }
    }

    /** 执行同步：只推送 added/modified，不删除对端文件。 */
    suspend fun syncApply(
        host: String,
        port: Int,
        serverFingerprint: String,
        localRoot: String,
        paths: List<String>,
        deviceName: String,
    ) = withContext(Dispatchers.IO) {
        OmniNative.syncApply("$host:$port", serverFingerprint, localRoot, paths, deviceName)
    }

    // ---------------------------------------------------------------- 群发（阶段 4）

    /** 群发结果（每个目标一条）。 */
    data class GroupResult(
        val taskId: String,
        val status: String,
        val error: String,
        val sentFiles: Int,
    )

    /** 群发状态快照。 */
    data class GroupProgress(
        val taskId: String,
        val phase: String,
        val bytes: Long,
        val total: Long,
        val fileIndex: Long,
        val fileCount: Long,
        val status: String,
        val error: String,
    ) {
        val fraction: Float
            get() = if (total > 0) (bytes.toFloat() / total).coerceIn(0f, 1f) else 0f
    }

    /**
     * 群发：并发向多个目标发送同一批文件。
     *
     * 每个目标必须带**用户确认过**的指纹（不允许直接用 mDNS 声称值）。
     */
    suspend fun sendGroup(
        targets: List<Pair<String, String>>,
        files: List<File>,
        deviceName: String,
    ): List<GroupResult> = withContext(Dispatchers.IO) {
        files.forEach { require(it.isFile) { "文件不存在：${it.name}" } }
        val raw = OmniNative.transferSendGroup(
            targets = targets,
            filePaths = files.map { it.absolutePath },
            deviceName = deviceName,
        )
        raw.lines().filter { it.isNotBlank() }.mapNotNull { line ->
            val p = line.split("|", limit = 4)
            if (p.size != 4) return@mapNotNull null
            GroupResult(
                taskId = p[0],
                status = p[1],
                error = p[2],
                sentFiles = p[3].toIntOrNull() ?: 0,
            )
        }
    }

    /** 读取群发进度快照。 */
    fun groupProgress(): List<GroupProgress> = runCatching {
        OmniNative.transferGroupProgress().lines()
            .filter { it.isNotBlank() }
            .mapNotNull { line ->
                val p = line.split("|")
                if (p.size != 8) return@mapNotNull null
                GroupProgress(
                    taskId = p[0],
                    phase = p[1],
                    bytes = p[2].toLongOrNull() ?: 0L,
                    total = p[3].toLongOrNull() ?: 0L,
                    fileIndex = p[4].toLongOrNull() ?: 0L,
                    fileCount = p[5].toLongOrNull() ?: 0L,
                    status = p[6],
                    error = p[7],
                )
            }
    }.getOrDefault(emptyList())

    // ---------------------------------------------------------------- 历史（阶段 3）

    /** 最近传输历史（按完成时间倒序）。 */
    fun observeHistory(limit: Int = 50) = historyDao.observeRecent(limit)

    /** 清空历史。 */
    suspend fun clearHistory() = withContext(Dispatchers.IO) { historyDao.clearAll() }

    /**
     * 记录一次传输结果。
     *
     * 单独抽出来而不是在每个调用点写：字段较多且必须一致，
     * 避免「发送成功但历史里方向写反」这种低级问题。
     */
    suspend fun recordHistory(
        direction: String,
        peerFingerprint: String,
        peerName: String,
        fileName: String,
        size: Long,
        sha256: String,
        status: String,
        errorMessage: String = "",
    ) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        historyDao.upsert(
            TransferHistoryEntity(
                taskKey = "$direction-$now-${fileName.hashCode()}",
                direction = direction,
                peerFingerprint = peerFingerprint,
                peerName = peerName,
                fileName = fileName,
                size = size,
                sha256 = sha256,
                status = status,
                errorMessage = errorMessage,
                createdAt = now,
                finishedAt = now,
            ),
        )
    }

    // ---------------------------------------------------------------- 配对（阶段 2）

    /** 生成配对码（二维码内容）。 */
    suspend fun pairingCode(host: String, port: Int, deviceName: String): String =
        withContext(Dispatchers.IO) {
            val fp = identityStore.ensureIdentity()
            OmniNative.transferPairingCode(host, port, fp, deviceName)
        }

    /**
     * 解析配对码，返回 [PairingTarget]。
     *
     * 解析失败抛 IOException（原因来自原生侧，含中文说明）。
     */
    suspend fun parsePairingCode(code: String): PairingTarget = withContext(Dispatchers.IO) {
        val raw = OmniNative.transferParsePairingCode(code)
        val parts = raw.split("|", limit = 4)
        require(parts.size == 4) { "配对码字段不足" }
        PairingTarget(
            host = parts[0],
            port = parts[1].toIntOrNull() ?: error("配对码端口非法"),
            fingerprint = parts[2],
            deviceName = parts[3],
        )
    }

    private companion object {
        /** 接收文件落在 `Download/Omni/OmniTransfer/`（与下载产物同一 Omni 根）。 */
        const val RECEIVE_RELATIVE_DIR = "Omni/OmniTransfer"
    }
}

/** 配对码解析结果。 */
data class PairingTarget(
    val host: String,
    val port: Int,
    val fingerprint: String,
    val deviceName: String,
)

/**
 * 递归收集 SAF 目录下的普通文件（阶段 3 文件夹传输）。
 *
 * ## 已知限制
 *
 * 只返回**文件名 + uri**，不保留目录层级 —— 接收端目前按文件名落盘，
 * 保留层级需要协议增加「相对路径」字段并在接收端做路径校验（阶段 4）。
 *
 * 数量上限 500、递归深度上限 8，避免用户误选超大目录时把内存和任务队列撑爆。
 */
fun collectFolderFiles(
    context: android.content.Context,
    treeUri: android.net.Uri,
): List<Pair<String, android.net.Uri>> {
    val out = mutableListOf<Pair<String, android.net.Uri>>()
    val root = androidx.documentfile.provider.DocumentFile.fromTreeUri(context, treeUri) ?: return out

    fun walk(dir: androidx.documentfile.provider.DocumentFile, depth: Int) {
        if (depth > MAX_FOLDER_DEPTH || out.size >= MAX_FOLDER_FILES) return
        val children = runCatching { dir.listFiles() }.getOrDefault(emptyArray())
        for (child in children) {
            if (out.size >= MAX_FOLDER_FILES) return
            if (child.isDirectory) {
                walk(child, depth + 1)
            } else if (child.isFile) {
                val name = child.name ?: child.uri.lastPathSegment ?: "file"
                out += name to child.uri
            }
        }
    }
    walk(root, 0)
    return out
}

private const val MAX_FOLDER_FILES = 500
private const val MAX_FOLDER_DEPTH = 8

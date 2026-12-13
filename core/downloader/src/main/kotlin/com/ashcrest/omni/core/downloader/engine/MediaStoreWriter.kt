package com.ashcrest.omni.core.downloader.engine

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import com.ashcrest.omni.core.common.media.OmniPaths
import com.ashcrest.omni.core.common.text.MediaNames
import timber.log.Timber
import java.io.File
import java.io.IOException

/**
 * 下载产物的落盘。
 *
 * ## 为什么必须用 `MediaStore.Downloads`
 *
 * 产品要求产物默认保存到 `Download/`。但 Android 的媒体集合对
 * `RELATIVE_PATH` 有**硬性白名单**，运行时抛异常强制：
 *
 * | 集合 | 允许的顶层目录 |
 * |---|---|
 * | `MediaStore.Images` | `DCIM/`、`Pictures/` |
 * | `MediaStore.Video` | `DCIM/`、`Movies/`、`Video/` |
 * | `MediaStore.Audio` | `Music/`、`Audio/`、`Podcasts/`、`Ringtones/` |
 * | `MediaStore.Downloads` | `Download/`（**接受任意 MIME**） |
 *
 * 往 Images 里写 `RELATIVE_PATH = Download/xxx` 会直接崩：
 * `IllegalArgumentException: Primary directory Download not allowed for
 * content://media/external/images/media; allowed directories are [DCIM, Pictures]`
 *
 * 所以图片 / 视频 / 音频 / 动图**全部走 Downloads**。
 *
 * ## 已知代价（诚实记录）
 *
 * 落在 Downloads 集合里的图片与视频**不会出现在系统相册**，
 * 用户要从文件管理器或「下载」入口查看。这是「全部放 Download」的必然结果，
 * 不是 bug。若将来想同时进相册，必须改成按类型拆到 Pictures/Movies/Music。
 */
class MediaStoreWriter(private val context: Context) {

    /**
     * 把临时文件搬到最终位置。
     *
     * @param temp 已下载完成的临时文件
     * @param displayName 最终文件名（含扩展名）
     * @param mimeType MIME 类型
     * @param relativeDir 相对目录（如 `Download/Omni`）；空则用 `Download/`
     * @param customTreeUri 用户自定义的 SAF 目录；非空时优先用它
     * @return 产物 URI
     */
    fun publish(
        temp: File,
        displayName: String,
        mimeType: String,
        relativeDir: String = "",
        customTreeUri: String = "",
    ): Uri {
        val safeName = MediaNames.truncateByUtf8Bytes(displayName, 200)

        // 1. 用户自定义目录（SAF）优先
        if (customTreeUri.isNotBlank()) {
            writeToTree(temp, safeName, mimeType, customTreeUri)?.let { return it }
            Timber.w("自定义目录写入失败，回落到系统下载目录")
        }

        // 2. MediaStore.Downloads
        return writeToDownloads(temp, safeName, mimeType, relativeDir)
    }

    /**
     * 写 MediaStore.Downloads。
     *
     * `IS_PENDING` 两段式：先置 1 写内容，写完置 0。
     * 这样其他应用在写入期间看不到半成品文件。
     *
     * 主路径被 ROM 拒绝时自动降级到 [OmniPaths.fallbackOf] 推导的回退路径，
     * 保证不因一次 insert 失败让用户丢掉整个下载结果。
     */
    private fun writeToDownloads(
        temp: File,
        displayName: String,
        mimeType: String,
        relativeDir: String,
    ): Uri {
        val primary = relativeDir.ifBlank { OmniPaths.DOWNLOAD_RELATIVE_DIR }

        return runCatching {
            insertIntoDownloads(temp, displayName, mimeType, primary)
        }.getOrElse { primaryError ->
            val fallback = OmniPaths.fallbackOf(primary)
            Timber.w(
                primaryError,
                "主路径 %s 写入失败，降级到 %s",
                primary,
                fallback,
            )
            runCatching {
                insertIntoDownloads(temp, displayName, mimeType, fallback)
            }.getOrElse { fallbackError ->
                // 两条路都失败才抛，并把原始错误挂上，便于定位是 ROM 限制还是磁盘问题
                fallbackError.addSuppressed(primaryError)
                throw fallbackError
            }
        }
    }

    /** 真正执行一次 MediaStore insert + 写入 */
    private fun insertIntoDownloads(
        temp: File,
        displayName: String,
        mimeType: String,
        relativeDir: String,
    ): Uri {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativeDir)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }

        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = context.contentResolver.insert(collection, values)
            ?: throw IOException("无法在下载目录创建文件")

        try {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                temp.inputStream().use { input -> input.copyTo(out, DEFAULT_BUFFER) }
            } ?: throw IOException("无法写入文件")
        } catch (t: Throwable) {
            // 失败必须回滚，否则下载目录会留下 0 字节的幽灵文件
            runCatching { context.contentResolver.delete(uri, null, null) }
            throw t
        }

        values.clear()
        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        context.contentResolver.update(uri, values, null, null)
        return uri
    }

    /**
     * 写 SAF 目录。
     *
     * 同名文件自动加 `-2` `-3` 后缀 —— SAF 的覆盖语义不如 MediaStore 明确，
     * 直接同名写会**静默覆盖**用户已有的文件。
     */
    private fun writeToTree(
        temp: File,
        displayName: String,
        mimeType: String,
        treeUri: String,
    ): Uri? = runCatching {
        val root = DocumentFile.fromTreeUri(context, treeUri.toUri()) ?: return null
        if (!root.canWrite()) return null

        val target = uniqueChild(root, mimeType, displayName)
        context.contentResolver.openOutputStream(target.uri)?.use { out ->
            temp.inputStream().use { input -> input.copyTo(out, DEFAULT_BUFFER) }
        } ?: return null
        target.uri
    }.onFailure { Timber.w(it, "SAF 写入失败") }.getOrNull()

    private fun uniqueChild(
        parent: DocumentFile,
        mimeType: String,
        displayName: String,
    ): DocumentFile {
        val base = displayName.substringBeforeLast('.', displayName)
        val ext = displayName.substringAfterLast('.', "")

        var candidate = displayName
        var index = 2
        while (parent.findFile(candidate) != null) {
            candidate = if (ext.isNotEmpty()) "$base-$index.$ext" else "$base-$index"
            index++
            if (index > 1000) {
                val stamp = System.currentTimeMillis()
                candidate = if (ext.isNotEmpty()) "$base-$stamp.$ext" else "$base-$stamp"
                break
            }
        }

        return parent.createFile(mimeType, candidate)
            ?: throw IOException("无法在所选目录创建文件，请检查该目录的写入权限")
    }

    /**
     * 检测 SAF 权限是否仍然有效。
     *
     * 用户可能在系统设置里撤销授权，此时 URI 还在但写不了。
     */
    fun hasTreePermission(treeUri: String): Boolean {
        if (treeUri.isBlank()) return false
        return runCatching {
            val root = DocumentFile.fromTreeUri(context, treeUri.toUri())
            root != null && root.exists() && root.canWrite()
        }.getOrDefault(false)
    }

    /** 默认下载目录的展示路径（省略存储根前缀） */
    fun defaultDirHint(): String = OmniPaths.DOWNLOAD_DISPLAY_PATH

    companion object {
        private const val DEFAULT_BUFFER = 128 * 1024

        /**
         * 按内容类型推导落盘 MIME。
         *
         * 部分 CDN 返回 `application/octet-stream`，直接用会让系统
         * 无法在「下载」列表里正确分类。
         *
         * 响应头可能带参数（`video/mp4; charset=utf-8`），必须先剥掉 ——
         * `MediaStore.MIME_TYPE` 不接受带参数的形态。
         */
        fun resolveMime(rawMime: String?, fileName: String): String {
            val mime = rawMime?.substringBefore(';')?.trim()?.lowercase().orEmpty()
            if (mime.isNotBlank() && mime !in GENERIC_MIME_TYPES) {
                return mime
            }
            return when (fileName.substringAfterLast('.', "").lowercase()) {
                "mp4", "m4v" -> "video/mp4"
                "mkv" -> "video/x-matroska"
                "webm" -> "video/webm"
                "ts" -> "video/mp2t"
                "mov" -> "video/quicktime"
                "mp3" -> "audio/mpeg"
                "m4a" -> "audio/mp4"
                "aac" -> "audio/aac"
                "flac" -> "audio/flac"
                "wav" -> "audio/wav"
                "ogg", "opus" -> "audio/ogg"
                "jpg", "jpeg" -> "image/jpeg"
                "png" -> "image/png"
                "webp" -> "image/webp"
                "gif" -> "image/gif"
                "heic" -> "image/heic"
                "avif" -> "image/avif"
                else -> "application/octet-stream"
            }
        }

        /**
         * 通用二进制 MIME：只能说明「是字节流」，不能说明格式。
         *
         * 与 `MediaNames.GENERIC_MIME_TYPES` 保持同一份语义：
         * 这些值不能直接写进 `MIME_TYPE`，否则系统会按「未知二进制」处理。
         */
        private val GENERIC_MIME_TYPES = setOf(
            "application/octet-stream",
            "binary/octet-stream",
            "application/binary",
            "application/download",
            "application/force-download",
            "application/unknown",
            "application/x-unknown",
        )
    }
}

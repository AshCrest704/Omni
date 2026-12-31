package com.ashcrest.omni.core.downloader.engine

import android.content.Context
import android.net.Uri
import com.ashcrest.omni.core.common.media.MediaStoreOutput
import com.ashcrest.omni.core.common.media.OmniPaths
import com.ashcrest.omni.core.common.text.MediaNames
import java.io.File
import timber.log.Timber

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
        val write: (java.io.OutputStream) -> Unit = { out ->
            temp.inputStream().use { input ->
                input.copyTo(out, MediaStoreOutput.BUFFER_SIZE)
            }
        }

        // 1. 用户自定义目录（SAF）优先
        if (customTreeUri.isNotBlank()) {
            MediaStoreOutput.writeToTree(context, customTreeUri, safeName, mimeType, write)
                ?.let { return it }
            Timber.w("自定义目录写入失败，回落到系统下载目录")
        }

        // 2. MediaStore.Downloads
        val primary = relativeDir.ifBlank { OmniPaths.DOWNLOAD_RELATIVE_DIR }
        return MediaStoreOutput.writeToDownloads(
            context = context,
            displayName = safeName,
            mimeType = mimeType,
            primaryDir = primary,
            fallbackDir = OmniPaths.fallbackOf(primary),
            write = write,
        )
    }

    companion object {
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
            if (mime.isNotBlank() && !MediaNames.isGenericMime(mime)) {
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
    }
}

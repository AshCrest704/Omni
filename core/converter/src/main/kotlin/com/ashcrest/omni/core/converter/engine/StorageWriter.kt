package com.ashcrest.omni.core.converter.engine

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import com.ashcrest.omni.core.common.text.MediaNames
import timber.log.Timber
import java.io.IOException

/**
 * 转换产物的落盘。
 *
 * ## 两条路径
 *
 * 1. **用户选了自定义目录**（SAF tree uri）→ 走 `DocumentFile`，
 *    同名文件自动加 `-2` `-3` 后缀。
 *    注意：SAF 的覆盖语义不如 MediaStore 明确，直接同名写会静默覆盖，
 *    所以这里**永不覆盖**，一律加序号。
 *
 * 2. **未选目录** → 走 `MediaStore.Downloads`，落 `Download/Omni转换/`。
 *
 * ## 为什么用 MediaStore.Downloads 而不是 Images/Video/Audio
 *
 * Android 对 `RELATIVE_PATH` 有**硬性白名单**，运行时抛异常强制：
 *
 * | 集合 | 允许的顶层目录 |
 * |---|---|
 * | `MediaStore.Images` | `DCIM/`、`Pictures/` |
 * | `MediaStore.Video` | `DCIM/`、`Movies/`、`Video/` |
 * | `MediaStore.Audio` | `Music/`、`Audio/`、`Podcasts/`、`Ringtones/` |
 * | `MediaStore.Downloads` | `Download/`（**接受任意 MIME**） |
 *
 * 往 Images 里写 `RELATIVE_PATH = Download/xxx` 会直接崩：
 * `IllegalArgumentException: Primary directory Download not allowed`。
 * 所以统一走 Downloads。
 */
object StorageWriter {

    private const val RELATIVE_DIR = "Download/Omni转换"

    /**
     * 写 Bitmap。
     *
     * @return 产物 URI
     */
    fun writeBitmap(
        context: Context,
        treeUri: String,
        displayName: String,
        mimeType: String,
        bitmap: Bitmap,
        format: Bitmap.CompressFormat,
        quality: Int,
    ): Uri {
        val safeName = MediaNames.truncateByUtf8Bytes(displayName, 200)

        if (treeUri.isNotBlank()) {
            val written = writeBitmapToTree(
                context, treeUri, safeName, mimeType, bitmap, format, quality,
            )
            if (written != null) return written
            Timber.w("自定义目录写入失败，回落到系统下载目录")
        }

        return writeBitmapToMediaStore(context, safeName, mimeType, bitmap, format, quality)
    }

    private fun writeBitmapToMediaStore(
        context: Context,
        displayName: String,
        mimeType: String,
        bitmap: Bitmap,
        format: Bitmap.CompressFormat,
        quality: Int,
    ): Uri {
        val values = android.content.ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, RELATIVE_DIR)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = context.contentResolver.insert(collection, values)
            ?: throw IOException("无法在下载目录创建文件")

        try {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                if (!bitmap.compress(format, quality, out)) {
                    throw IOException("图片编码失败")
                }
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

    private fun writeBitmapToTree(
        context: Context,
        treeUri: String,
        displayName: String,
        mimeType: String,
        bitmap: Bitmap,
        format: Bitmap.CompressFormat,
        quality: Int,
    ): Uri? = runCatching {
        val root = DocumentFile.fromTreeUri(context, treeUri.toUri()) ?: return null
        if (!root.canWrite()) return null

        val target = uniqueChild(root, mimeType, displayName)
        context.contentResolver.openOutputStream(target.uri)?.use { out ->
            bitmap.compress(format, quality, out)
        } ?: return null
        target.uri
    }.getOrNull()

    /**
     * 在 SAF 目录里找一个不冲突的文件名并创建。
     *
     * 同名时依次尝试 `name-2.ext`、`name-3.ext`…，最多 999 次
     * （再多说明目录里有上千个同名文件，属于异常情况）。
     */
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
                // 极端情况：加时间戳兜底
                candidate = if (ext.isNotEmpty()) "$base-${System.currentTimeMillis()}.$ext"
                else "$base-${System.currentTimeMillis()}"
                break
            }
        }

        return parent.createFile(mimeType, candidate)
            ?: throw IOException("无法在所选目录创建文件，请检查该目录的写入权限")
    }

    /** 默认转换输出目录的展示路径，用于设置页 */
    fun defaultOutputHint(): String =
        "${Environment.DIRECTORY_DOWNLOADS}/Omni转换"
}

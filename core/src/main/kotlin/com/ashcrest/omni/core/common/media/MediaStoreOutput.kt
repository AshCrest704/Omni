package com.ashcrest.omni.core.common.media

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import com.ashcrest.omni.core.common.result.ignoreFailure
import java.io.IOException
import java.io.OutputStream
import timber.log.Timber

/**
 * 下载与转换共用的产物落盘底层实现。
 *
 * 两条路径与各自业务语义解耦：
 * - MediaStore.Downloads：`IS_PENDING` 两段式写入 + 失败回滚 + 主/备目录降级；
 * - SAF tree：同名自动追加 `-2` `-3` 序号，永不静默覆盖。
 */
internal object MediaStoreOutput {

    /** 流式拷贝缓冲区（128 KiB） */
    const val BUFFER_SIZE = 128 * 1024

    /**
     * 写入 `MediaStore.Downloads`：先写主目录，失败自动降级到备用目录。
     */
    fun writeToDownloads(
        context: Context,
        displayName: String,
        mimeType: String,
        primaryDir: String,
        fallbackDir: String,
        write: (OutputStream) -> Unit,
    ): Uri {
        val primary = runCatching {
            insertWithRelativePath(context, primaryDir, displayName, mimeType, write)
        }

        primary.getOrNull()?.let { return it }

        val error = primary.exceptionOrNull()
        Timber.w(error, "写入 %s 失败，降级到 %s", primaryDir, fallbackDir)

        return runCatching {
            insertWithRelativePath(context, fallbackDir, displayName, mimeType, write)
        }.getOrElse { fallbackError ->
            fallbackError.addSuppressed(error ?: IllegalStateException("未知写入错误"))
            throw fallbackError
        }
    }

    /** 执行一次 `MediaStore.Downloads` insert + 写入（两段式 `IS_PENDING`） */
    private fun insertWithRelativePath(
        context: Context,
        relativeDir: String,
        displayName: String,
        mimeType: String,
        write: (OutputStream) -> Unit,
    ): Uri {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativeDir)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = context.contentResolver.insert(collection, values)
            ?: throw IOException("无法在 $relativeDir 创建文件")

        try {
            context.contentResolver.openOutputStream(uri)?.use(write)
                ?: throw IOException("无法写入文件")
        } catch (t: Throwable) {
            // 失败必须回滚，否则下载目录会留下 0 字节的幽灵文件
            ignoreFailure { context.contentResolver.delete(uri, null, null) }
            throw t
        }

        values.clear()
        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        context.contentResolver.update(uri, values, null, null)
        return uri
    }

    /**
     * 写入用户选择的 SAF 目录。
     *
     * @return 成功返回产物 URI；目录不可写或写入失败返回 null（由调用方回落到默认目录）
     */
    fun writeToTree(
        context: Context,
        treeUri: String,
        displayName: String,
        mimeType: String,
        write: (OutputStream) -> Unit,
    ): Uri? = runCatching {
        val root = DocumentFile.fromTreeUri(context, treeUri.toUri()) ?: return null
        if (!root.canWrite()) return null

        val target = uniqueChild(root, mimeType, displayName)
        context.contentResolver.openOutputStream(target.uri)?.use(write) ?: return null
        target.uri
    }.onFailure { Timber.w(it, "SAF 写入失败") }.getOrNull()

    /**
     * 在 SAF 目录里找一个不冲突的文件名并创建。
     *
     * 同名时依次尝试 `name-2.ext`、`name-3.ext`…，最多 999 次。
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
                val stamp = System.currentTimeMillis()
                candidate = if (ext.isNotEmpty()) "$base-$stamp.$ext" else "$base-$stamp"
                break
            }
        }

        return parent.createFile(mimeType, candidate)
            ?: throw IOException("无法在所选目录创建文件，请检查该目录的写入权限")
    }
}

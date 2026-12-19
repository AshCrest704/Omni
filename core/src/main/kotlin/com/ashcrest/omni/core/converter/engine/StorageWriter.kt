package com.ashcrest.omni.core.converter.engine

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import com.ashcrest.omni.core.common.media.ConvertPaths
import com.ashcrest.omni.core.common.result.ignoreFailure
import com.ashcrest.omni.core.common.text.MediaNames
import java.io.File
import java.io.IOException
import timber.log.Timber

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
 * 2. **未选目录** → 走 `MediaStore.Downloads`，落 `Omni/格式转换/`。
 *
 * ## 为什么是 `Omni/格式转换` 而不是 `Download/Omni/格式转换`
 *
 * `RELATIVE_PATH` 相对**存储卷根**（`/storage/emulated/0/`），不是相对
 * `Download/`。所以直接写 `Omni/格式转换` 就落到
 * `/storage/emulated/0/Omni/格式转换/`。完整论证见 [ConvertPaths] 的注释。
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
 * | `MediaStore.Downloads` | `Download/`，以及**任意非受保护的**顶级目录 |
 *
 * 往 Images 里写 `RELATIVE_PATH = Download/xxx` 会直接崩：
 * `IllegalArgumentException: Primary directory Download not allowed`。
 * 所以统一走 Downloads —— 它接受任意 MIME。
 */
object StorageWriter {

    /** 主路径：`Omni/格式转换` */
    private val RELATIVE_DIR = ConvertPaths.RELATIVE_DIR

    /**
     * 回退路径：`Download/Omni/格式转换`。
     *
     * 极少数 ROM 的 MediaProvider 会把 Downloads 的 `RELATIVE_PATH`
     * 强校验成必须以下载目录开头。为了不因为一次 insert 失败就丢掉
     * 整个转换结果，主路径失败时自动降级到这里。
     * UI 文案仍按 [RELATIVE_DIR] 展示（见 [ConvertPaths.displayPath]）。
     */
    private val FALLBACK_RELATIVE_DIR = ConvertPaths.FALLBACK_RELATIVE_DIR

    // ------------------------------------------------------------------ Bitmap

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
            Timber.w("自定义目录写入失败，回落到系统默认目录")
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
    ): Uri = insertIntoDownloads(context, displayName, mimeType) { out ->
        if (!bitmap.compress(format, quality, out)) {
            throw IOException("图片编码失败")
        }
    }

    // ------------------------------------------------------------------ 文件

    /**
     * 把临时文件搬进转换输出目录。
     *
     * @return 产物 URI
     */
    fun writeFile(
        context: Context,
        treeUri: String,
        temp: File,
        displayName: String,
        mimeType: String,
    ): Uri {
        val safeName = MediaNames.truncateByUtf8Bytes(displayName, 200)

        if (treeUri.isNotBlank()) {
            val written = writeFileToTree(context, treeUri, temp, safeName, mimeType)
            if (written != null) return written
            Timber.w("自定义目录写入失败，回落到系统默认目录")
        }

        return insertIntoDownloads(context, safeName, mimeType) { out ->
            temp.inputStream().use { input -> input.copyTo(out, 128 * 1024) }
        }
    }

    /**
     * 写一个纯文本文件（.txt / .md / .html）。
     *
     * 与 [writeFile] 分开是因为**不需要临时文件**：
     * 文本已经在内存里，直接写流即可。
     */
    fun writeText(
        context: Context,
        treeUri: String,
        displayName: String,
        mimeType: String,
        text: String,
    ): Uri {
        val safeName = MediaNames.truncateByUtf8Bytes(displayName, 200)
        val bytes = text.toByteArray(Charsets.UTF_8)

        if (treeUri.isNotBlank()) {
            val written = runCatching {
                val tree = android.net.Uri.parse(treeUri)
                val doc = androidx.documentfile.provider.DocumentFile.fromTreeUri(context, tree)
                    ?: return@runCatching null
                val file = doc.createFile(mimeType, safeName) ?: return@runCatching null
                context.contentResolver.openOutputStream(file.uri)?.use { it.write(bytes) }
                file.uri
            }.getOrNull()
            if (written != null) return written
            Timber.w("自定义目录写入失败，回落到系统默认目录")
        }

        return insertIntoDownloads(context, safeName, mimeType) { out -> out.write(bytes) }
    }

    /**
     * 写一个 PDF 文件。
     *
     * `PdfDocument.writeTo` 需要一个 `OutputStream`，
     * 所以这里把「拿到输出流」这件事交给调用方回调，避免先落临时文件再搬。
     */
    fun writePdf(
        context: Context,
        treeUri: String,
        displayName: String,
        write: (java.io.OutputStream) -> Unit,
    ): Uri {
        val safeName = MediaNames.truncateByUtf8Bytes(displayName, 200)
        return insertIntoDownloads(context, safeName, "application/pdf", write)
    }

    // ------------------------------------------------------------------ MediaStore

    /**
     * 往 `MediaStore.Downloads` 插一条记录并写入内容。
     *
     * 先试主路径 `Omni/格式转换`，被拒时降级到
     * `Download/Omni/格式转换`。两条都失败才抛异常。
     */
    private fun insertIntoDownloads(
        context: Context,
        displayName: String,
        mimeType: String,
        write: (java.io.OutputStream) -> Unit,
    ): Uri {
        val primary = runCatching {
            insertWithRelativePath(context, RELATIVE_DIR, displayName, mimeType, write)
        }

        primary.getOrNull()?.let { return it }

        val error = primary.exceptionOrNull()
        // insert 被拒（IllegalArgumentException）或写入失败都值得再试一次
        Timber.w(error, "写入 %s 失败，降级到 %s", RELATIVE_DIR, FALLBACK_RELATIVE_DIR)

        return runCatching {
            insertWithRelativePath(context, FALLBACK_RELATIVE_DIR, displayName, mimeType, write)
        }.getOrElse { fallbackError ->
            fallbackError.addSuppressed(error ?: IllegalStateException("未知写入错误"))
            throw fallbackError
        }
    }

    private fun insertWithRelativePath(
        context: Context,
        relativeDir: String,
        displayName: String,
        mimeType: String,
        write: (java.io.OutputStream) -> Unit,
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

    // ------------------------------------------------------------------ SAF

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

    private fun writeFileToTree(
        context: Context,
        treeUri: String,
        temp: File,
        displayName: String,
        mimeType: String,
    ): Uri? = runCatching {
        val root = DocumentFile.fromTreeUri(context, treeUri.toUri()) ?: return null
        if (!root.canWrite()) return null

        val target = uniqueChild(root, mimeType, displayName)
        context.contentResolver.openOutputStream(target.uri)?.use { out ->
            temp.inputStream().use { input -> input.copyTo(out, 128 * 1024) }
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

}

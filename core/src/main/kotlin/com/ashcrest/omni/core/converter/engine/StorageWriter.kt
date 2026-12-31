package com.ashcrest.omni.core.converter.engine

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.ashcrest.omni.core.common.media.ConvertPaths
import com.ashcrest.omni.core.common.media.MediaStoreOutput
import com.ashcrest.omni.core.common.text.MediaNames
import java.io.File
import java.io.IOException
import java.io.OutputStream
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
     */
    private val FALLBACK_RELATIVE_DIR = ConvertPaths.FALLBACK_RELATIVE_DIR

    // ------------------------------------------------------------------ Bitmap

    /** 写 Bitmap，返回产物 URI。 */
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
        val write: (OutputStream) -> Unit = { out ->
            if (!bitmap.compress(format, quality, out)) {
                throw IOException("图片编码失败")
            }
        }

        if (treeUri.isNotBlank()) {
            val written = MediaStoreOutput.writeToTree(context, treeUri, safeName, mimeType, write)
            if (written != null) return written
            Timber.w("自定义目录写入失败，回落到系统默认目录")
        }

        return MediaStoreOutput.writeToDownloads(
            context = context,
            displayName = safeName,
            mimeType = mimeType,
            primaryDir = RELATIVE_DIR,
            fallbackDir = FALLBACK_RELATIVE_DIR,
            write = write,
        )
    }

    // ------------------------------------------------------------------ 文件

    /** 把临时文件搬进转换输出目录，返回产物 URI。 */
    fun writeFile(
        context: Context,
        treeUri: String,
        temp: File,
        displayName: String,
        mimeType: String,
    ): Uri {
        val safeName = MediaNames.truncateByUtf8Bytes(displayName, 200)
        val write: (OutputStream) -> Unit = { out ->
            temp.inputStream().use { input ->
                input.copyTo(out, MediaStoreOutput.BUFFER_SIZE)
            }
        }

        if (treeUri.isNotBlank()) {
            val written = MediaStoreOutput.writeToTree(context, treeUri, safeName, mimeType, write)
            if (written != null) return written
            Timber.w("自定义目录写入失败，回落到系统默认目录")
        }

        return MediaStoreOutput.writeToDownloads(
            context = context,
            displayName = safeName,
            mimeType = mimeType,
            primaryDir = RELATIVE_DIR,
            fallbackDir = FALLBACK_RELATIVE_DIR,
            write = write,
        )
    }

    /** 写一个纯文本文件（.txt / .md / .html）。 */
    fun writeText(
        context: Context,
        treeUri: String,
        displayName: String,
        mimeType: String,
        text: String,
    ): Uri {
        val safeName = MediaNames.truncateByUtf8Bytes(displayName, 200)
        val bytes = text.toByteArray(Charsets.UTF_8)
        val write: (OutputStream) -> Unit = { it.write(bytes) }

        if (treeUri.isNotBlank()) {
            val written = MediaStoreOutput.writeToTree(context, treeUri, safeName, mimeType, write)
            if (written != null) return written
            Timber.w("自定义目录写入失败，回落到系统默认目录")
        }

        return MediaStoreOutput.writeToDownloads(
            context = context,
            displayName = safeName,
            mimeType = mimeType,
            primaryDir = RELATIVE_DIR,
            fallbackDir = FALLBACK_RELATIVE_DIR,
            write = write,
        )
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
        write: (OutputStream) -> Unit,
    ): Uri {
        val safeName = MediaNames.truncateByUtf8Bytes(displayName, 200)

        if (treeUri.isNotBlank()) {
            val written = MediaStoreOutput.writeToTree(
                context, treeUri, safeName, "application/pdf", write,
            )
            if (written != null) return written
            Timber.w("自定义目录写入失败，回落到系统默认目录")
        }

        return MediaStoreOutput.writeToDownloads(
            context = context,
            displayName = safeName,
            mimeType = "application/pdf",
            primaryDir = RELATIVE_DIR,
            fallbackDir = FALLBACK_RELATIVE_DIR,
            write = write,
        )
    }
}

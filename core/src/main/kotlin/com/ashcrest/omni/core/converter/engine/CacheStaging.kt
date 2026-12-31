package com.ashcrest.omni.core.converter.engine

import android.content.Context
import androidx.core.net.toUri
import java.io.File
import java.io.IOException

/**
 * 把 `content://` / SAF 源文件复制到应用缓存，供只接受 `File` 的引擎使用。
 *
 * 失败时清理半成品，避免 `cacheDir` 残留。
 */
internal object CacheStaging {

    fun copyUriToCache(
        context: Context,
        uriString: String,
        prefix: String,
        suffix: String = "",
        errorMessage: String = "无法读取源文件",
    ): File {
        val uri = uriString.toUri()
        val file = File(context.cacheDir, "$prefix-${System.nanoTime()}$suffix")
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                file.outputStream().use { input.copyTo(it) }
            } ?: throw IOException(errorMessage)
        } catch (t: Throwable) {
            try {
                file.delete()
            } catch (_: Throwable) {
            }
            throw t
        }
        return file
    }
}

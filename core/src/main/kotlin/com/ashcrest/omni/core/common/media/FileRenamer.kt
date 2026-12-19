package com.ashcrest.omni.core.common.media

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File

/**
 * 重命名已落盘的文件。
 *
 * 支持两类 uri：
 * - `content://`：MediaStore / SAF 文档
 * - `file://` 或无 scheme 的绝对路径
 *
 * @return 重命名后的 uri 字符串；失败返回 null
 */
suspend fun renameStoredFile(
    context: Context,
    uriString: String,
    newDisplayName: String,
): String? = withContext(Dispatchers.IO) {
    if (uriString.isBlank() || newDisplayName.isBlank()) return@withContext null
    val uri = Uri.parse(uriString)
    runCatching {
        when (uri.scheme) {
            "content" -> renameContent(context, uri, newDisplayName)?.toString()
            "file", null -> renameLocalFile(uri, newDisplayName)?.toString()
            else -> null
        }
    }.onFailure {
        Timber.w(it, "重命名失败：%s → %s", uriString, newDisplayName)
    }.getOrNull()
}

/**
 * `content://` 的改名分两条路径：
 * 1. 先试 `DocumentsContract.renameDocument`（DocumentsProvider / MediaProvider 的标准接口）；
 * 2. 不支持时退回更新 MediaStore 的 `DISPLAY_NAME` 列。
 */
private fun renameContent(context: Context, uri: Uri, newDisplayName: String): Uri? {
    val resolver = context.contentResolver

    val renamed: Uri? = try {
        DocumentsContract.renameDocument(resolver, uri, newDisplayName)
    } catch (t: Throwable) {
        null
    }
    if (renamed != null) return renamed

    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, newDisplayName)
    }
    val rows = runCatching { resolver.update(uri, values, null, null) }.getOrDefault(0)
    return if (rows > 0) uri else null
}

/** `file://` / 绝对路径：直接 `File.renameTo`，目标已存在时不覆盖 */
private fun renameLocalFile(uri: Uri, newDisplayName: String): Uri? {
    val old = File(uri.path ?: return null)
    val target = File(old.parentFile, newDisplayName)
    if (old.absolutePath == target.absolutePath) return uri
    if (target.exists()) return null
    return if (old.renameTo(target)) Uri.fromFile(target) else null
}

/**
 * 把用户输入整理成可用的文件名：
 * - 去掉首尾空白，把路径分隔符替换成下划线
 * - 为空返回 null
 * - 未写扩展名时沿用原扩展名
 * - 按 UTF-8 限制到 200 字节
 */
fun normalizeRenamedFileName(input: String, originalName: String): String? {
    val cleaned = input.trim()
        .replace('/', '_')
        .replace('\\', '_')
        .trim('.')
    if (cleaned.isBlank()) return null

    val originalExt = originalName.substringAfterLast('.', "").lowercase()
    val hasExtension = cleaned.contains('.')
    val candidate = if (!hasExtension && originalExt.isNotEmpty()) "$cleaned.$originalExt" else cleaned

    val truncated = com.ashcrest.omni.core.common.text.MediaNames.truncateByUtf8Bytes(candidate, 200)
    return truncated.takeIf { it.isNotBlank() }
}

/** 读取文件当前的显示名（用于重命名对话框的初始值） */
fun displayNameOf(context: Context, uriString: String, fallback: String): String {
    if (uriString.isBlank()) return fallback
    val uri = Uri.parse(uriString)
    val name = runCatching {
        when (uri.scheme) {
            "content" -> context.contentResolver.query(
                uri,
                arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
            "file", null -> File(uri.path ?: return fallback).name
            else -> null
        }
    }.getOrNull()
    return name?.takeIf { it.isNotBlank() } ?: fallback
}

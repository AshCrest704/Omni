package com.ashcrest.omni.core.ui.component

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import java.io.File

/** 一个待分享的文件条目：content uri + MIME 类型。 */
data class ShareFile(val uri: Uri, val mimeType: String)

/**
 * 判断一个 uri 指向的本地文件是否仍存在。
 *
 * - `content://`（MediaStore）→ 用 `openAssetFileDescriptor` 探测，能打开即存在；
 *   不要用 `query` 判 null，部分 ROM 对已删除条目仍返回游标。
 * - `file://` / 绝对路径 → 直接 `File.exists()`。
 *
 * 任何异常都当作「不存在」（权限失效时同样无法分享）。
 */
fun localFileExists(context: Context, uri: Uri): Boolean = runCatching {
    if (uri.scheme == "content") {
        context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
    } else {
        val path = uri.path ?: return@runCatching false
        File(path).exists()
    }
}.getOrDefault(false)

/** 拉起系统分享面板；没有可用目标时给出统一提示。 */
private fun launchShareChooser(context: Context, intent: Intent, chooserTitle: String) {
    runCatching {
        context.startActivity(Intent.createChooser(intent, chooserTitle))
    }.onFailure {
        Toast.makeText(context, "没有可用的分享应用", Toast.LENGTH_SHORT).show()
    }
}

/**
 * 调起系统分享面板。
 *
 * 单个文件走 `ACTION_SEND`（接收方按单文件处理，MIME 取该文件的类型）；
 * 多个文件走 `ACTION_SEND_MULTIPLE`，MIME 用通配类型交给接收方判断。
 * 统一附带 `FLAG_GRANT_READ_URI_PERMISSION`，接收方可以直接读取 content uri。
 */
fun shareFiles(
    context: Context,
    files: List<ShareFile>,
    chooserTitle: String = "分享",
) {
    if (files.isEmpty()) return
    val intent = if (files.size == 1) {
        Intent(Intent.ACTION_SEND).apply {
            type = files[0].mimeType.ifBlank { "*/*" }
            putExtra(Intent.EXTRA_STREAM, files[0].uri)
        }
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "*/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(files.map { it.uri }))
        }
    }
    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    launchShareChooser(context, intent, chooserTitle)
}

/** 以纯文本分享（例如分享尚未落盘的下载链接）。 */
fun shareText(
    context: Context,
    text: String,
    chooserTitle: String = "分享",
) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    launchShareChooser(context, intent, chooserTitle)
}

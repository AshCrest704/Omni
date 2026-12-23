package com.ashcrest.omni.core.ui.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import com.ashcrest.omni.core.ui.component.localFileExists

/**
 * 用系统应用打开一个 uri。
 *
 * ## 映射关系
 *
 * | 内容 | 打开它的系统应用 |
 * |---|---|
 * | 图片 | 相册（全屏、可缩放、可左右切换） |
 * | 视频 / 音频 | 播放器 |
 * | PDF / 文档 | 文件阅读器 |
 * | 无匹配 | 退化为通配 MIME，让系统自己挑应用 |
 *
 * ## 为什么用 `ACTION_VIEW` 而不是自建预览
 *
 * 系统相册/播放器天然支持缩放、手势、媒体切换，零维护成本，
 * 也不会因为自绘播放器引入解码兼容性问题。
 *
 * 失败（资源不存在 / 没有对应应用）时用 Toast 明确说明，不静默吞掉 ——
 * 用户点了一下没反应会以为是应用卡了。
 *
 * 文件已被删除 / 清理、或 uri 为空时统一提示「当前资源不存在」；
 * 文件存在但系统里没有能接的应用才提示「没有可以打开该文件的应用」。
 */
fun openWithSystem(context: Context, uriString: String) {
    val uri = runCatching { Uri.parse(uriString) }.getOrNull()
    if (uriString.isBlank() || uri == null || !localFileExists(context, uri)) {
        Toast.makeText(context, "当前资源不存在", Toast.LENGTH_SHORT).show()
        return
    }
    val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()

    fun build(type: String) = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, type)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    runCatching {
        context.startActivity(build(mime ?: "*/*"))
    }.onFailure {
        // 精确 MIME 没有应用能接时，退化为通配 MIME，
        // 让系统弹出「用哪个应用打开」的选择器
        runCatching {
            context.startActivity(build("*/*"))
        }.onFailure {
            Toast.makeText(context, "没有可以打开该文件的应用", Toast.LENGTH_SHORT).show()
        }
    }
}

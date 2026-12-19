package com.ashcrest.omni.core.ui.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast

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
 * 失败（没有对应应用 / uri 打不开）时用 Toast 明确说明，不静默吞掉 ——
 * 用户点了一下没反应会以为是应用卡了。
 */
fun openWithSystem(context: Context, uriString: String) {
    if (uriString.isBlank()) {
        Toast.makeText(context, "文件地址为空，可能已被清理", Toast.LENGTH_SHORT).show()
        return
    }
    val uri = Uri.parse(uriString)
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

package com.ashcrest.omni.core.downloader.service

import com.ashcrest.omni.core.common.result.ignoreFailure
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat

/**
 * 下载相关的独立通知（与前台服务的常驻通知分开）。
 *
 * ## 为什么单独一个文件
 *
 * [DownloadForegroundService] 的通知是**常驻**的（`ongoing = true`），
 * 随进度不断更新，服务停止时消失。而「系统下载器完成」是一次性的
 * **可见通知**（`autoCancel`），两者生命周期完全不同 ——
 * 混在一个 ID 上会互相覆盖（完成提示把进度条刷掉，或反之）。
 *
 * ## 通知策略
 *
 * | 下载器 | 进度通知 | 完成提示 |
 * |---|---|---|
 * | Omni 下载器 | **有**（前台服务，常驻真实进度） | 由服务自然消失 |
 * | 系统下载器 | **无**（系统自己有，我们不再叠加） | **有**（本文件） |
 */
object DownloadNotifier {

    /** 完成提示渠道：低打扰，不要声音 */
    private const val COMPLETE_CHANNEL_ID = "omni_download_complete"

    /** 完成提示的固定 ID（同类通知互相覆盖，不堆叠） */
    private const val COMPLETE_NOTIFICATION_ID = 0x4F4D_4E49 // "OMNI"

    /**
     * 提示「系统下载已完成」。
     *
     * 点击直达文件（`ACTION_VIEW`），没装对应应用时由系统兜底提示。
     */
    fun notifySystemDownloadComplete(
        context: Context,
        taskKey: String,
        fileName: String,
        localUri: String,
    ) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        ensureChannel(context, manager)

        // 点击打开文件；没有可用的 uri 就退化为只显示文字
        val contentIntent = localUri.takeIf { it.isNotBlank() }?.let { uri ->
            runCatching {
                val view = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(Uri.parse(uri), "*/*")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                PendingIntent.getActivity(
                    context,
                    taskKey.hashCode(),
                    view,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            }.getOrNull()
        }

        val notification = NotificationCompat.Builder(context, COMPLETE_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("下载完成")
            .setContentText(fileName)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .apply { contentIntent?.let { setContentIntent(it) } }
            .build()

        ignoreFailure {
            manager.notify(COMPLETE_NOTIFICATION_ID, notification)
        }
    }

    /** 渠道只需创建一次，系统会忽略重复创建 */
    private fun ensureChannel(context: Context, manager: NotificationManager) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (manager.getNotificationChannel(COMPLETE_CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(
                COMPLETE_CHANNEL_ID,
                "下载完成提醒",
                // LOW：完成提示不该打断用户，只在下拉通知栏里可见
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "系统下载器完成任务后的提醒"
                setShowBadge(false)
            },
        )
    }
}

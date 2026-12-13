package com.ashcrest.omni.core.downloader.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.ashcrest.omni.core.downloader.DownloadManager
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

/**
 * 开机 / 应用更新后恢复未完成的下载。
 *
 * ## 一个必须诚实说明的限制
 *
 * 用户「强行停止」应用后，**静态广播会被系统冻结**，
 * 本 Receiver 收不到任何事件，直到用户再次手动打开应用。
 * 这是 Android 的硬性设计，无法绕过。
 *
 * 因此恢复逻辑有**两条路径**：
 * 1. 本 Receiver（系统侧触发：开机、应用更新、快速开机）
 * 2. `OmniApp.onCreate`（用户侧触发：手动打开应用）
 *
 * 后者总能兜住 —— 即使用户曾强行停止应用，打开一次就能续上。
 */
@AndroidEntryPoint
class BootResumeReceiver : BroadcastReceiver() {

    @Inject
    lateinit var downloadManager: DownloadManager

    override fun onReceive(context: Context?, intent: Intent?) {
        val action = intent?.action.orEmpty()
        if (action !in WATCHED_ACTIONS) return

        Timber.i("收到 %s，尝试恢复未完成下载", action)

        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                downloadManager.resumeInterrupted()
            } catch (t: Throwable) {
                Timber.w(t, "开机恢复下载失败")
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        val WATCHED_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.intent.action.QUICKBOOT_POWERON",
            "com.htc.intent.action.QUICKBOOT_POWERON",
        )

        /**
         * 供 `OmniApp.onCreate` 复用的恢复入口。
         *
         * 这是比广播更可靠的路径：用户手动打开应用总能触发。
         */
        suspend fun resumeInterrupted(context: Context, manager: DownloadManager) {
            runCatching { manager.resumeInterrupted() }
                .onFailure { Timber.w(it, "启动时恢复下载任务失败") }
        }
    }
}

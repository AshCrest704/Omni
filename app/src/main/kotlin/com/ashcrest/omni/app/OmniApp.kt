package com.ashcrest.omni.app

import android.app.Application
import com.ashcrest.omni.BuildConfig
import com.ashcrest.omni.core.downloader.DownloadManager
import com.ashcrest.omni.core.downloader.service.BootResumeReceiver
import com.ashcrest.omni.core.system.MemoryPressure
import com.ashcrest.omni.core.system.MemoryPressureMonitor
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

/**
 * 应用入口。
 *
 * ## 启动时做的三件事
 *
 * 1. 初始化日志（仅 debug）
 * 2. 恢复未完成的下载任务（**用户侧触发路径**，比开机广播可靠）
 * 3. 注册内存压力监听（金标联盟「公平运行内存」）
 *
 * ## 关于「强行停止」的限制
 *
 * 用户强行停止应用后，静态广播被系统冻结，`BootResumeReceiver`
 * 收不到事件。所以这里再调一次恢复 —— 用户手动打开应用总能触发，
 * 这条路径兜住了所有场景。
 */
@HiltAndroidApp
class OmniApp : Application() {

    @Inject
    lateinit var downloadManager: DownloadManager

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()

        if (BuildConfig.DEBUG) {
            Timber.plant(Timber.DebugTree())
        }

        // 启动时恢复一次未完成任务。
        // 这条路径比开机广播更可靠：用户手动打开应用总能触发，
        // 即使之前被「强行停止」过、静态广播被冻结也不受影响。
        appScope.launch {
            BootResumeReceiver.resumeInterrupted(this@OmniApp, downloadManager)
        }

        // 启动下载管理器的常态化持久化
        downloadManager.start()

        // 公平运行内存广播监听
        registerMemoryMonitor()
    }

    /**
     * 监听内存预警 / 查杀广播。
     *
     * - 预警 → 释放非必要内存，**不中断下载**
     * - 查杀 → 3 秒内持久化现场
     *
     * 收不到广播也不影响功能：`DownloadManager` 每 5 秒常态化持久化一次。
     * 这正是金标联盟文档强调的 —— 适配核心不在「收到广播再处理」，
     * 而在于让下载状态在任意时刻都是可持久化、可恢复的。
     */
    private fun registerMemoryMonitor() {
        val receiver = MemoryPressureMonitor.register(this) { pressure ->
            when (pressure) {
                MemoryPressure.WARNING -> downloadManager.onMemoryWarning()
                MemoryPressure.KILL -> appScope.launch {
                    val ok = downloadManager.onMemoryKill()
                    Timber.w("内存查杀备份%s", if (ok) "完成" else "超时")
                }
            }
        }
        if (receiver == null) {
            Timber.d("内存压力广播未注册（不影响下载）")
        }
    }
}

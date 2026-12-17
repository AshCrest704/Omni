package com.ashcrest.omni.app

import android.app.Application
import com.ashcrest.omni.BuildConfig
import com.ashcrest.omni.core.datastore.SettingsRepository
import com.ashcrest.omni.core.downloader.DownloadManager
import com.ashcrest.omni.core.downloader.service.BootResumeReceiver
import com.ashcrest.omni.core.system.MemoryPressure
import com.ashcrest.omni.core.system.MemoryPressureMonitor
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

/**
 * 应用入口。
 *
 * ## 启动时做的四件事
 *
 * 1. 初始化日志（仅 debug）
 * 2. **应用「预测性返回手势」设置**（必须在任何窗口创建之前完成）
 * 3. 恢复未完成的下载任务（**用户侧触发路径**，比开机广播可靠）
 * 4. 注册内存压力监听（金标联盟「公平运行内存」）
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

    @Inject
    lateinit var settingsRepository: SettingsRepository

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()

        if (BuildConfig.DEBUG) {
            Timber.plant(Timber.DebugTree())
        }

        // 必须尽早：manifest 已不再静态声明 enableOnBackInvokedCallback，
        // 不在这里写一次，系统默认就按 targetSdk 的缺省行为走，
        // 用户设置等于没生效。详见 PredictiveBackSwitch 的注释。
        applyPredictiveBackSetting()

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
     * 把「预测性返回手势」设置写入当前进程的 `ApplicationInfo`。
     *
     * ## 为什么**不**在这里同步阻塞读 DataStore
     *
     * 早期实现用 `runBlocking { withTimeoutOrNull(500) { ... } }` 同步读，
     * 理由是「系统在窗口创建时读这个标志位，异步读可能太晚」。
     * 但实测冷启动 `Displayed` 达 6.35s、主线程 `Skipped 2047 frames`——
     * 主线程被 DataStore 首读（打开文件 + 解析）阻塞是主要原因之一。
     *
     * 现在的做法：
     * 1. 立即用 [PredictiveBackSwitch.DEFAULT_VALUE] 写入（几微秒，纯反射）；
     * 2. 后台协程读到真实设置后，若与默认值不同再补写一次。
     *
     * 竞态窗口是「首帧之前」，此期间系统按默认值（开启）派发返回手势。
     * `MainActivity` 首帧本来就有对账逻辑（读设置 → 必要时重写），
     * 所以用户实际感知不到差异 —— 换来的是主线程零阻塞。
     */
    private fun applyPredictiveBackSetting() {
        if (!PredictiveBackSwitch.isSupported) return

        // 1. 先按默认值写入，保证本次启动的手势行为立即可用
        val outcome = PredictiveBackSwitch.apply(
            applicationInfo,
            PredictiveBackSwitch.DEFAULT_VALUE,
        )
        PredictiveBackSwitch.recordStartupOutcome(outcome)

        // 2. 后台校准：读到真实设置后按需补写
        appScope.launch {
            val real = runCatching {
                settingsRepository.settings.first().predictiveBack
            }.getOrNull() ?: return@launch
            if (real == PredictiveBackSwitch.DEFAULT_VALUE) return@launch
            // 仅在真实值与启动默认值不同时补写，避免无谓的反射调用
            runCatching { PredictiveBackSwitch.apply(applicationInfo, real) }
                .onSuccess { Timber.i("预测性返回：启动后校准为 %s", real) }
        }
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

    private companion object {

    }
}

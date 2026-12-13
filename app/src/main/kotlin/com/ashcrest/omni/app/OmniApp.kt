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
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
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
     * ## 为什么这里同步阻塞读 DataStore
     *
     * 系统在**窗口创建时**读 `ApplicationInfo` 上的这个标志位，
     * 而 `MainActivity` 的 `onCreate` 紧接着 `Application.onCreate` 执行。
     * 如果这里改成 `appScope.launch { ... }` 异步读，DataStore 的首次读取
     * （要打开文件）很可能晚于窗口创建 —— 结果就是「这次启动的设置没生效，
     * 要等用户手动再切一次才好」，正是用户反馈的那种玄学。
     *
     * 所以用 [runBlocking] + 超时兜底：正常路径 DataStore 首读只有几毫秒
     * （小文件、页缓存热的场景），代价可以忽略；超时则退回
     * [PredictiveBackSwitch.DEFAULT_VALUE]，并记录实际写入值，
     * 由 `MainActivity` 首帧对账后补写 + 重建一次。
     */
    private fun applyPredictiveBackSetting() {
        if (!PredictiveBackSwitch.isSupported) return

        // DataStore 读失败（文件损坏 / IO 异常）不能拖垮启动，
        // 失败时同样退回默认值，由 MainActivity 首帧对账。
        val fromSettings = runCatching {
            runBlocking {
                withTimeoutOrNull(STARTUP_READ_TIMEOUT_MS) {
                    settingsRepository.settings.first().predictiveBack
                }
            }
        }.getOrElse { throwable ->
            Timber.w(throwable, "预测性返回：读取设置失败，本次启动暂用默认值")
            null
        }

        val enabled = fromSettings ?: PredictiveBackSwitch.DEFAULT_VALUE
        if (fromSettings == null) {
            Timber.w(
                "预测性返回：未能读到设置（超时 %d ms 或读取失败），本次启动暂用默认值 %s",
                STARTUP_READ_TIMEOUT_MS,
                enabled,
            )
        }

        val outcome = PredictiveBackSwitch.apply(applicationInfo, enabled)
        // 交给 MainActivity 首帧消费：失败要明确告知用户，不能静默
        PredictiveBackSwitch.recordStartupOutcome(outcome)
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
        /**
         * 启动时读 DataStore 的超时上限。
         *
         * 这是 `Application.onCreate`，阻塞太久会拖慢冷启动（首帧）。
         * 500ms 足够覆盖「DataStore 首次打开文件」的常规耗时；
         * 超时就先按默认值走，`MainActivity` 首帧会补写。
         */
        const val STARTUP_READ_TIMEOUT_MS = 500L
    }
}

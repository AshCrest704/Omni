package com.ashcrest.omni.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ashcrest.omni.core.datastore.DownloaderKind
import com.ashcrest.omni.core.datastore.OmniSettings
import com.ashcrest.omni.core.datastore.QualityPreference
import com.ashcrest.omni.core.datastore.SettingsRepository
import com.ashcrest.omni.core.datastore.ThemeMode
import com.ashcrest.omni.core.system.BackgroundGuide
import com.ashcrest.omni.core.system.MemoryInfoReader
import com.ashcrest.omni.core.system.MemoryTier
import com.ashcrest.omni.core.system.NotificationPermission
import com.ashcrest.omni.core.system.Vendor
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 设置页 ViewModel。
 *
 * 设置项全部直连 [SettingsRepository]：改一个值立刻落盘并回流到 UI，
 * 不做「本地草稿 + 保存按钮」—— 设置项没有批量提交的语义，
 * 加一层草稿只会让用户困惑「为什么改了没生效」。
 */
@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    /** 页面状态 */
    data class UiState(
        val settings: OmniSettings = OmniSettings(),
        val vendor: Vendor = Vendor.OTHER,
        val memoryTier: MemoryTier = MemoryTier.UNKNOWN,
    )

    /**
     * 通知当前是否**真正可用**（`areNotificationsEnabled()` 的现查结果）。
     *
     * ## 为什么单独一条流、不塞进 [UiState]
     *
     * [UiState] 由 `settingsRepository.settings` 派生，只在设置项变化时重算。
     * 但通知权限的开关发生在**系统设置**里：用户从本页跳到系统设置打开通知、
     * 再返回时 DataStore 一个字节都没变，UiState 不会重算，
     * summary 就会一直停在「权限未授予」——看起来像功能坏了。
     *
     * 所以这条流由页面在 `ON_RESUME` 时主动 [refreshNotificationState] 刷新。
     * 也刻意**不落盘**：权限随时可能被用户改，落盘的布尔值必然过期。
     */
    private val _notificationsEnabled = MutableStateFlow(
        NotificationPermission.canPostNotifications(context),
    )
    val notificationsEnabled: StateFlow<Boolean> = _notificationsEnabled.asStateFlow()

    /** 重新读一次系统通知状态（页面每次回到前台时调用） */
    fun refreshNotificationState() {
        _notificationsEnabled.value = NotificationPermission.canPostNotifications(context)
    }

    val state: StateFlow<UiState> = settingsRepository.settings
        .map { settings ->
            UiState(
                settings = settings,
                vendor = Vendor.detect(),
                memoryTier = MemoryInfoReader(context).tier(),
            )
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState())

    // ---- 下载 ----

    fun setConcurrency(value: Int) = launch { settingsRepository.setConcurrency(value) }

    fun setThreads(value: Int) = launch { settingsRepository.setThreadsPerFile(value) }

    fun setPreferSystemDownloader(value: Boolean) =
        launch { settingsRepository.setPreferSystemDownloader(value) }

    fun setCustomDownloadTreeUri(uri: String) =
        launch { settingsRepository.setCustomDownloadTreeUri(uri) }

    fun setDefaultDownloadVideo(value: Boolean) =
        launch { settingsRepository.setDefaultDownloadVideo(value) }

    fun setDefaultDownloadImage(value: Boolean) =
        launch { settingsRepository.setDefaultDownloadImage(value) }

    fun setDefaultDownloadLive(value: Boolean) =
        launch { settingsRepository.setDefaultDownloadLive(value) }

    fun setDefaultDownloadAudio(value: Boolean) =
        launch { settingsRepository.setDefaultDownloadAudio(value) }

    fun setUseTitleAsFileName(value: Boolean) =
        launch { settingsRepository.setUseTitleAsFileName(value) }

    fun setGroupByPlatformAuthor(value: Boolean) =
        launch { settingsRepository.setGroupByPlatformAuthor(value) }

    fun setNotifyProgress(value: Boolean) =
        launch { settingsRepository.setNotifyProgress(value) }

    fun setNotifyResult(value: Boolean) =
        launch { settingsRepository.setNotifyResult(value) }

    /**
     * 是否需要为「打开通知类开关」这个动作拉起系统权限对话框。
     *
     * 只在 13+ 且 `POST_NOTIFICATIONS` 未授予时为 true。
     * 用户已授予但又在设置里手动关了通知时这里是 false —— 那种情况系统对话框
     * 不会显示，应该引导去设置页（见 [openNotificationSettings]）。
     */
    fun shouldRequestNotificationPermission(): Boolean =
        NotificationPermission.shouldRequestRuntimePermission(context)

    /**
     * 记下「已经弹过通知权限对话框」。
     *
     * 设置页触发申请时也要置位：用户已经明确表达过意图，
     * 下次冷启动不该再被首启流程弹一次。
     */
    fun markNotificationAsked() = launch { settingsRepository.setNotificationAsked(true) }

    /** 通知当前是否真正可用（供 UI 决定 summary 文案） */
    fun canPostNotifications(): Boolean = NotificationPermission.canPostNotifications(context)

    fun setAutoReadClipboard(value: Boolean) =
        launch { settingsRepository.setAutoReadClipboard(value) }

    // ---- 外观 ----

    fun setThemeMode(mode: ThemeMode) = launch { settingsRepository.setThemeMode(mode) }

    fun setUseMonet(value: Boolean) = launch { settingsRepository.setUseMonet(value) }

    fun setMonetAccent(index: Int) = launch { settingsRepository.setMonetAccent(index) }

    fun setPaletteStyle(value: String) = launch { settingsRepository.setPaletteStyle(value) }

    fun setColorSpec(value: String) = launch { settingsRepository.setColorSpec(value) }

    fun setPureBlack(value: Boolean) = launch { settingsRepository.setPureBlack(value) }

    fun setUiScale(value: Float) = launch { settingsRepository.setUiScale(value) }

    fun setBlurEnabled(value: Boolean) = launch { settingsRepository.setBlurEnabled(value) }

    // ---- 交互 ----

    fun setPredictiveBack(value: Boolean) = launch { settingsRepository.setPredictiveBack(value) }

    fun setEdgeBackGesture(value: Boolean) =
        launch { settingsRepository.setEdgeBackGesture(value) }

    fun setPagerInterceptionMode(value: String) =
        launch { settingsRepository.setPagerInterceptionMode(value) }

    fun setBottomBarStyle(value: String) =
        launch { settingsRepository.setBottomBarStyle(value) }

    // ---- 转换 ----

    fun setConvertOutputTreeUri(uri: String) =
        launch { settingsRepository.setConvertOutputTreeUri(uri) }

    fun setConvertKeepSource(value: Boolean) =
        launch { settingsRepository.setConvertKeepSource(value) }

    // ---- 厂商引导 ----

    /** 电池优化豁免（标准 API，一定能跳） */
    fun openBatteryOptimization(onFallback: (String) -> Unit) {
        val target = BackgroundGuide.batteryOptimizationTarget(context)
        if (!BackgroundGuide.launch(context, target)) {
            onFallback(target.manualSteps)
        }
    }

    /** 自启动管理（能跳就跳，不能跳给文案） */
    fun openAutoStart(onFallback: (String) -> Unit) {
        val target = BackgroundGuide.autoStartTarget(context)
        if (!BackgroundGuide.launch(context, target)) {
            onFallback(target.manualSteps)
        }
    }

    /** 应用详情页 */
    fun openAppDetails() {
        BackgroundGuide.launch(context, BackgroundGuide.appDetailsTarget(context))
    }

    /** 通知设置 */
    fun openNotificationSettings() {
        com.ashcrest.omni.core.system.SystemAdaptation.openNotificationSettings(context)
    }

    private fun launch(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }

    /** 清晰度偏好的展示项（当前版本用不到，保留给后续扩展） */
    val qualityOptions: List<QualityPreference> = QualityPreference.entries

    /** 下载器选项 */
    val downloaderOptions: List<DownloaderKind> = DownloaderKind.entries
}

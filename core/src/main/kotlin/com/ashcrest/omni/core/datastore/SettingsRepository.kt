package com.ashcrest.omni.core.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "omni_settings")

/**
 * 用户设置仓库。
 *
 * ## 类型泄漏陷阱（踩过）
 *
 * `androidx.datastore:datastore-preferences` 在 `core:datastore` 里必须是
 * `api(...)` 而不是 `implementation(...)`，否则下游模块编译时报
 * `MISSING_DEPENDENCY_CLASS: Preferences`。
 *
 * 同时 **不要把 `Preferences` 出现在公开签名里** —— 这里所有 setter
 * 都用私有的 [store] 属性，公开 API 只有 `Flow<OmniSettings>` 与具体类型参数。
 */
@Singleton
class SettingsRepository @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val store: DataStore<Preferences> get() = context.dataStore

    val settings: Flow<OmniSettings> = store.data.map { prefs ->
        OmniSettings(
            concurrency = prefs[Keys.CONCURRENCY] ?: 0,
            threadsPerFile = prefs[Keys.THREADS] ?: 0,
            preferSystemDownloader = prefs[Keys.PREFER_SYSTEM] ?: false,
            customDownloadTreeUri = prefs[Keys.DOWNLOAD_TREE] ?: "",

            defaultDownloadVideo = prefs[Keys.DL_VIDEO] ?: true,
            defaultDownloadImage = prefs[Keys.DL_IMAGE] ?: true,
            defaultDownloadLive = prefs[Keys.DL_LIVE] ?: true,
            defaultDownloadAudio = prefs[Keys.DL_AUDIO] ?: false,

            useTitleAsFileName = prefs[Keys.USE_TITLE] ?: true,
            groupByPlatformAuthor = prefs[Keys.GROUP_DIR] ?: false,

            notifyProgress = prefs[Keys.NOTIFY_PROGRESS] ?: true,
            notifyResult = prefs[Keys.NOTIFY_RESULT] ?: true,
            notificationAsked = prefs[Keys.NOTIFICATION_ASKED] ?: false,
            autoReadClipboard = prefs[Keys.AUTO_CLIPBOARD] ?: false,

            themeMode = ThemeMode.fromStorage(prefs[Keys.THEME_MODE]),
            useMonet = prefs[Keys.USE_MONET] ?: false,
            monetAccent = prefs[Keys.MONET_ACCENT] ?: 0,
            monetPaletteStyle = prefs[Keys.PALETTE_STYLE] ?: "TonalSpot",
            monetColorSpec = prefs[Keys.COLOR_SPEC] ?: "Spec2025",
            pureBlack = prefs[Keys.PURE_BLACK] ?: false,
            uiScale = prefs[Keys.UI_SCALE] ?: 1f,
            blurEnabled = prefs[Keys.BLUR] ?: true,

            predictiveBack = prefs[Keys.PREDICTIVE_BACK] ?: true,
            edgeBackGesture = prefs[Keys.EDGE_BACK] ?: true,
            bottomBarStyle = prefs[Keys.BOTTOM_BAR] ?: "Glass",

            convertOutputTreeUri = prefs[Keys.CONVERT_TREE] ?: "",

            // 文件传输设置：必须在这里读回来，否则开关只写不读、UI 永远显示默认值
            transferAllowOverwrite = prefs[Keys.TRANSFER_OVERWRITE] ?: false,
            transferAutoReceive = prefs[Keys.TRANSFER_AUTO_RECEIVE] ?: false,
            transferVerifyFingerprint = prefs[Keys.TRANSFER_VERIFY_FINGERPRINT] ?: true,
            transferNearbyEnabled = prefs[Keys.TRANSFER_NEARBY] ?: true,
        )
    }

    // ---- 下载 ----

    /**
     * 任务并发：`0` = 智能，`-1` = 无限制，`>0` = 具体值。
     *
     * 下限放 -1 是给「无限制」留哨兵值 —— 旧的 `coerceIn(0, 6)` 会把它夹成 0，
     * 用户在下拉里选「无限制」会静默退回智能模式。
     */
    suspend fun setConcurrency(value: Int) = put(Keys.CONCURRENCY, value.coerceIn(-1, 6))

    /** 单文件分片：`0` = 智能，1..16 为具体分片数 */
    suspend fun setThreadsPerFile(value: Int) = put(Keys.THREADS, value.coerceIn(0, 16))

    suspend fun setPreferSystemDownloader(value: Boolean) = put(Keys.PREFER_SYSTEM, value)

    suspend fun setCustomDownloadTreeUri(uri: String) = put(Keys.DOWNLOAD_TREE, uri)

    // ---- 默认下载内容 ----

    suspend fun setDefaultDownloadVideo(value: Boolean) = put(Keys.DL_VIDEO, value)

    suspend fun setDefaultDownloadImage(value: Boolean) = put(Keys.DL_IMAGE, value)

    suspend fun setDefaultDownloadLive(value: Boolean) = put(Keys.DL_LIVE, value)

    suspend fun setDefaultDownloadAudio(value: Boolean) = put(Keys.DL_AUDIO, value)

    // ---- 文件名 ----

    suspend fun setUseTitleAsFileName(value: Boolean) = put(Keys.USE_TITLE, value)

    suspend fun setGroupByPlatformAuthor(value: Boolean) = put(Keys.GROUP_DIR, value)

    // ---- 通知 ----

    suspend fun setNotifyProgress(value: Boolean) = put(Keys.NOTIFY_PROGRESS, value)

    suspend fun setNotifyResult(value: Boolean) = put(Keys.NOTIFY_RESULT, value)

    /**
     * 标记「已主动申请过通知权限」。
     *
     * 只在**用户真的看到过系统对话框**之后调用（首次启动自动申请、或设置页开关触发），
     * 不做「进入设置页就置位」这种提前标记 —— 那会让首次启动的申请被静默跳过。
     */
    suspend fun setNotificationAsked(value: Boolean) = put(Keys.NOTIFICATION_ASKED, value)


    // ---- 外观 ----

    suspend fun setThemeMode(mode: ThemeMode) = put(Keys.THEME_MODE, mode.storage)

    suspend fun setUseMonet(value: Boolean) = put(Keys.USE_MONET, value)

    suspend fun setMonetAccent(index: Int) = put(Keys.MONET_ACCENT, index)

    suspend fun setPaletteStyle(value: String) = put(Keys.PALETTE_STYLE, value)

    suspend fun setColorSpec(value: String) = put(Keys.COLOR_SPEC, value)

    suspend fun setPureBlack(value: Boolean) = put(Keys.PURE_BLACK, value)

    suspend fun setUiScale(value: Float) = put(Keys.UI_SCALE, value.coerceIn(0.8f, 1.3f))

    suspend fun setBlurEnabled(value: Boolean) = put(Keys.BLUR, value)

    // ---- 交互 ----

    suspend fun setPredictiveBack(value: Boolean) = put(Keys.PREDICTIVE_BACK, value)

    suspend fun setEdgeBackGesture(value: Boolean) = put(Keys.EDGE_BACK, value)


    suspend fun setBottomBarStyle(value: String) = put(Keys.BOTTOM_BAR, value)

    // ---- 转换 ----

    suspend fun setConvertOutputTreeUri(uri: String) = put(Keys.CONVERT_TREE, uri)

    // ---- 文件传输 ----

    /** 同名文件自动覆盖（默认关闭）。 */
    suspend fun setTransferAllowOverwrite(value: Boolean) =
        put(Keys.TRANSFER_OVERWRITE, value)

    /** 后台自动接收（默认关闭）。 */
    suspend fun setTransferAutoReceive(value: Boolean) =
        put(Keys.TRANSFER_AUTO_RECEIVE, value)

    /** 是否需要核对设备指纹（默认开启）。 */
    suspend fun setTransferVerifyFingerprint(value: Boolean) =
        put(Keys.TRANSFER_VERIFY_FINGERPRINT, value)

    /** 附近设备自动发现（默认开启）。 */
    suspend fun setTransferNearbyEnabled(value: Boolean) =
        put(Keys.TRANSFER_NEARBY, value)


    private suspend fun <T> put(key: Preferences.Key<T>, value: T) {
        store.edit { it[key] = value }
    }

    private object Keys {
        val CONCURRENCY = intPreferencesKey("concurrency")
        val THREADS = intPreferencesKey("threads_per_file")
        val PREFER_SYSTEM = booleanPreferencesKey("prefer_system_downloader")
        val DOWNLOAD_TREE = stringPreferencesKey("download_tree_uri")

        val DL_VIDEO = booleanPreferencesKey("dl_video")
        val DL_IMAGE = booleanPreferencesKey("dl_image")
        val DL_LIVE = booleanPreferencesKey("dl_live")
        val DL_AUDIO = booleanPreferencesKey("dl_audio")

        val USE_TITLE = booleanPreferencesKey("use_title_as_name")
        val GROUP_DIR = booleanPreferencesKey("group_by_platform_author")

        val NOTIFY_PROGRESS = booleanPreferencesKey("notify_progress")
        val NOTIFY_RESULT = booleanPreferencesKey("notify_result")
        val NOTIFICATION_ASKED = booleanPreferencesKey("notification_asked")
        val AUTO_CLIPBOARD = booleanPreferencesKey("auto_read_clipboard")

        val THEME_MODE = stringPreferencesKey("theme_mode")
        val USE_MONET = booleanPreferencesKey("use_monet")
        val MONET_ACCENT = intPreferencesKey("monet_accent")
        val PALETTE_STYLE = stringPreferencesKey("palette_style")
        val COLOR_SPEC = stringPreferencesKey("color_spec")
        val PURE_BLACK = booleanPreferencesKey("pure_black")
        val UI_SCALE = floatPreferencesKey("ui_scale")
        val BLUR = booleanPreferencesKey("blur_enabled")

        val PREDICTIVE_BACK = booleanPreferencesKey("predictive_back")
        val EDGE_BACK = booleanPreferencesKey("edge_back_gesture")
        val BOTTOM_BAR = stringPreferencesKey("bottom_bar_style")

        val CONVERT_TREE = stringPreferencesKey("convert_tree_uri")
        val TRANSFER_OVERWRITE = booleanPreferencesKey("transfer_allow_overwrite")
        val TRANSFER_AUTO_RECEIVE = booleanPreferencesKey("transfer_auto_receive")
        val TRANSFER_VERIFY_FINGERPRINT = booleanPreferencesKey("transfer_verify_fingerprint")
        val TRANSFER_NEARBY = booleanPreferencesKey("transfer_nearby_enabled")
    }
}

package com.ashcrest.omni.feature.settings

import android.Manifest
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ashcrest.omni.core.common.media.OmniPaths
import com.ashcrest.omni.core.ui.component.PageBottomSpacer
import com.ashcrest.omni.core.ui.component.SettingsGroup
import timber.log.Timber
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.CheckboxPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference

/**
 * 设置首页。
 *
 * ## 分组结构
 *
 * 1. **下载与转换** —— 下载设置（二级页：下载器 / 任务并发 / 单文件分片 / 下载位置 /
 *    默认下载内容）/ 转换格式后保存到
 * 2. **文件组织** —— 文件名规则
 * 3. **通知** —— 进度与结果通知、通知权限
 * 4. **主题** —— 主题设置（二级页，内含深浅模式配图、Monet、界面分类）
 * 5. **后台与权限** —— 保活引导
 * 6. **关于** —— 版本信息、开源许可
 *
 * ## 为什么首页没有「界面」组
 *
 * 界面相关开关（模糊 / 界面缩放 / 悬浮底栏 / 预测性返回 / 横移返回）
 * 全部住在「主题 → 主题设置」里，作为该页的 `SmallTitle`「界面」分类。
 * 首页再放一份会让同一批开关出现两次，用户会困惑「哪边才是准的」。
 */
@Composable
fun SettingsScreen(
    contentPadding: PaddingValues,
    blurEnabled: Boolean,
    onOpenTheme: () -> Unit,
    onOpenAbout: () -> Unit,
    onOpenDownloadSettings: () -> Unit,
    onOpenTransferSettings: () -> Unit,
    onOpenBackgroundSettings: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // state 为 null = DataStore 还没读完，此时不渲染设置项（否则首帧闪默认值）
    val settings = state?.settings ?: return
    // 通知权限在系统设置里改，回到本页必须重查一次，否则 summary 会停在旧状态
    val notificationsEnabled by viewModel.notificationsEnabled.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.refreshNotificationState()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // 转换输出位置（从「转换设置」二级页移出来）
    val convertOutputDropdown = rememberDropdownState()
    val convertOutputItems = DOWNLOAD_LOCATION_ITEMS

    val convertOutputIndex = if (settings.convertOutputTreeUri.isBlank()) 0 else 1

    // 转换输出目录选择（写进 convertOutputTreeUri）
    val convertTreePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }.onFailure { Timber.w(it, "转换目录持久化授权失败") }
            viewModel.setConvertOutputTreeUri(uri.toString())
        }
    }

    // 通知权限申请（13+ 的 POST_NOTIFICATIONS 运行时权限）。
    //
    // 只在用户**主动打开**通知类开关时触发，关闭时不申请 —— 关掉通知本来就不需要权限。
    // 结果回调里不改开关状态：用户的意图是「我要这个功能」，权限被拒应该体现在
    // summary 提示上，而不是把开关弹回去让用户以为没点中。
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        Timber.i("设置页通知权限申请结果：granted=%s", granted)
    }

    /**
     * 打开通知类开关时的统一处理：先落盘用户意图，再按需拉起权限对话框。
     *
     * 顺序刻意是「先落盘、后申请」：申请对话框会打断页面，
     * 若先申请再落盘，用户在对话框上按返回时开关状态可能还没写进 DataStore，
     * 看起来像没生效。
     */
    fun onNotifySwitchChanged(value: Boolean, persist: (Boolean) -> Unit) {
        persist(value)
        if (!value) return
        if (viewModel.shouldRequestNotificationPermission()) {
            viewModel.markNotificationAsked()
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    SettingsPage(
        title = "设置",
        blurEnabled = blurEnabled,
        // 首页是 pager 里的一页，底部要给悬浮底栏让位
        extraBottomPadding = contentPadding.calculateBottomPadding(),
        popups = { backdrop ->
            // 转换输出位置
            DropdownPopup(
                state = convertOutputDropdown,
                backdrop = backdrop,
                items = convertOutputItems,
                selectedIndex = convertOutputIndex,
                onSelect = { index ->
                    if (index == 0) {
                        viewModel.setConvertOutputTreeUri("")
                    } else {
                        convertTreePicker.launch(null)
                    }
                },
            )
        },
    ) {
        item(key = "download") {
            SettingsGroup(title = "下载与转换") {
                ArrowPreference(
                    title = "下载设置",
                    summary = "自定义更多下载选择",
                    onClick = onOpenDownloadSettings,
                )
                // ## 「转换格式后保存到」直接放在设置主页
                //
                // 原来是「转换设置」二级页入口，需要点进去才能改输出位置。
                // 现在把它移出来 —— 输出位置和上面的「下载设置」是同一层级的概念，
                // 放在一起更好找，也省掉一次跳转。
                DropdownSettingRow(
                    title = "转换格式后保存到",
                    value = convertOutputItems[convertOutputIndex],
                    summary = OmniPaths.displayPath(
                        treeUri = settings.convertOutputTreeUri,
                        defaultDisplay = OmniPaths.CONVERT_DISPLAY_PATH,
                    ),
                    state = convertOutputDropdown,
                )
            }
        }

        item(key = "files") {
            SettingsGroup(title = "文件组织") {
                SwitchPreference(
                    title = "用作品文案作文件名",
                    summary = "关闭后使用「平台_作品ID」",
                    checked = settings.useTitleAsFileName,
                    onCheckedChange = viewModel::setUseTitleAsFileName,
                )
                SwitchPreference(
                    title = "按平台与作者分目录",
                    summary = "保存到 Download/平台/作者/",
                    checked = settings.groupByPlatformAuthor,
                    onCheckedChange = viewModel::setGroupByPlatformAuthor,
                )
            }
        }

        item(key = "transfer") {
            SettingsGroup(title = "文件传输") {
                ArrowPreference(
                    title = "文件传输设置",
                    summary = "自定义更多文件传输选择",
                    onClick = onOpenTransferSettings,
                )
            }
        }

        item(key = "notify") {
            SettingsGroup(title = "通知") {
                SwitchPreference(
                    title = "显示下载进度",
                    // 权限未授予时明确告诉用户「开关是开的，但通知发不出来」，
                    // 而不是静默失效 —— 这是本任务最核心的可用性要求。
                    summary = if (notificationsEnabled) {
                        "通知栏实时显示速度与进度"
                    } else {
                        "通知权限未授予，通知不会显示"
                    },
                    checked = settings.notifyProgress,
                    onCheckedChange = { value ->
                        onNotifySwitchChanged(value, viewModel::setNotifyProgress)
                    },
                )
                SwitchPreference(
                    title = "下载完成提醒",
                    summary = if (notificationsEnabled) {
                        "任务结束后推送结果通知"
                    } else {
                        "通知权限未授予，提醒不会送达"
                    },
                    checked = settings.notifyResult,
                    onCheckedChange = { value ->
                        onNotifySwitchChanged(value, viewModel::setNotifyResult)
                    },
                )
                ArrowPreference(
                    title = "通知权限",
                    summary = if (notificationsEnabled) {
                        "已开启 · 在系统设置中管理"
                    } else {
                        "未开启 · 点此前往系统设置"
                    },
                    onClick = viewModel::openNotificationSettings,
                )
            }
        }

        item(key = "theme") {
            SettingsGroup(title = "主题") {
                ArrowPreference(
                    title = "主题设置",
                    summary = "自定义更多主题选项",
                    onClick = onOpenTheme,
                )
            }
        }

        item(key = "background") {
            SettingsGroup(title = "后台与权限") {
                ArrowPreference(
                    title = "后台运行管理",
                    summary = "${state?.vendor?.label ?: "设备"} · 保证下载不被系统中断",
                    onClick = onOpenBackgroundSettings,
                )
                ArrowPreference(
                    title = "电池优化",
                    summary = "允许后台持续下载",
                    onClick = { viewModel.openBatteryOptimization { } },
                )
            }
        }

        item(key = "about") {
            SettingsGroup(title = "关于", bottomPadding = 0.dp) {
                ArrowPreference(
                    title = "关于 Omni",
                    summary = "版本信息、致谢与开放源代码许可",
                    onClick = onOpenAbout,
                )
            }
        }

        item(key = "bottom") { PageBottomSpacer() }
    }
}

/**
 * 「下载设置」二级页。
 *
 * 原「下载与转换」组里的四个卡片（下载器 / 任务并发 / 单文件分片 / 下载位置）
 * 与「默认下载内容」二级页的四个勾选（视频 / 图片 / 实况动图 / 音频）合并到这里：
 *
 * - 分类一 **下载方式**：下载器 / 任务并发 / 单文件分片 / 下载位置
 * - 分类二 **默认下载内容**：解析后默认勾选的资源类型（多选，用 `CheckboxPreference`
 *   而不是 `SwitchPreference` —— 勾选语义是「要下载哪几类资源」）
 *
 * 入口有两个：设置首页「下载与转换」的「下载设置」行、下载页右上角菜单的「下载设置」。
 */
@Composable
fun DownloadSettingsScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val settings = state?.settings ?: return
    val context = LocalContext.current

    // 四个下拉行各自持有独立的锚点状态，互不干扰
    val downloaderDropdown = rememberDropdownState()
    val concurrencyDropdown = rememberDropdownState()
    val threadsDropdown = rememberDropdownState()
    val downloadLocationDropdown = rememberDropdownState()

    val downloaderItems = DOWNLOADER_ITEMS
    val concurrencyItems = CONCURRENCY_ITEMS
    val threadsItems = THREAD_ITEMS
    val downloadLocationItems = DOWNLOAD_LOCATION_ITEMS

    // 存储值 → 下拉下标（-1 / 0 这类语义值不能直接当 index 用）
    val concurrencyIndex = CONCURRENCY_VALUES.indexOf(settings.concurrency).takeIf { it >= 0 } ?: 0
    val threadsIndex = THREAD_VALUES.indexOf(settings.threadsPerFile).takeIf { it >= 0 } ?: 0
    val downloadLocationIndex = if (settings.customDownloadTreeUri.isBlank()) 0 else 1

    // SAF 目录选择：用户选完后持久化读写权限，否则进程重启后 uri 失效
    val downloadTreePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }.onFailure { Timber.w(it, "下载目录持久化授权失败") }
            viewModel.setCustomDownloadTreeUri(uri.toString())
        }
    }

    SettingsPage(
        title = "下载设置",
        onBack = onBack,
        popups = { backdrop ->
            DropdownPopup(
                state = downloaderDropdown,
                backdrop = backdrop,
                items = downloaderItems,
                selectedIndex = if (settings.preferSystemDownloader) 1 else 0,
                onSelect = { index -> viewModel.setPreferSystemDownloader(index == 1) },
            )
            DropdownPopup(
                state = concurrencyDropdown,
                backdrop = backdrop,
                items = concurrencyItems,
                selectedIndex = concurrencyIndex,
                onSelect = { index -> viewModel.setConcurrency(CONCURRENCY_VALUES[index]) },
            )
            DropdownPopup(
                state = threadsDropdown,
                backdrop = backdrop,
                items = threadsItems,
                selectedIndex = threadsIndex,
                onSelect = { index -> viewModel.setThreads(THREAD_VALUES[index]) },
            )
            DropdownPopup(
                state = downloadLocationDropdown,
                backdrop = backdrop,
                items = downloadLocationItems,
                selectedIndex = downloadLocationIndex,
                onSelect = { index ->
                    if (index == 0) {
                        // 默认：清掉自定义 uri，回到 Omni/Download
                        viewModel.setCustomDownloadTreeUri("")
                    } else {
                        // 自定义：立即拉起 SAF 选择器，选完再落库
                        downloadTreePicker.launch(null)
                    }
                },
            )
        },
    ) {
        item(key = "mode") {
            SettingsGroup(title = "下载方式") {
                DropdownSettingRow(
                    title = "下载器",
                    value = downloaderItems[if (settings.preferSystemDownloader) 1 else 0],
                    summary = downloaderSummary(settings.preferSystemDownloader),
                    state = downloaderDropdown,
                )
                DropdownSettingRow(
                    title = "任务并发",
                    value = concurrencyItems[concurrencyIndex],
                    summary = concurrencySummary(CONCURRENCY_VALUES[concurrencyIndex]),
                    state = concurrencyDropdown,
                )
                DropdownSettingRow(
                    title = "单文件分片",
                    value = threadsItems[threadsIndex],
                    summary = threadsSummary(THREAD_VALUES[threadsIndex]),
                    state = threadsDropdown,
                )
                DropdownSettingRow(
                    title = "下载位置",
                    value = downloadLocationItems[downloadLocationIndex],
                    summary = OmniPaths.displayPath(
                        treeUri = settings.customDownloadTreeUri,
                        defaultDisplay = OmniPaths.DOWNLOAD_DISPLAY_PATH,
                    ),
                    state = downloadLocationDropdown,
                )
            }
        }

        item(key = "defaultContent") {
            SettingsGroup(title = "默认下载内容") {
                CheckboxPreference(
                    title = "视频",
                    summary = "解析到视频时默认勾选",
                    checked = settings.defaultDownloadVideo,
                    onCheckedChange = viewModel::setDefaultDownloadVideo,
                )
                CheckboxPreference(
                    title = "图片",
                    summary = "图集作品的静态图片",
                    checked = settings.defaultDownloadImage,
                    onCheckedChange = viewModel::setDefaultDownloadImage,
                )
                CheckboxPreference(
                    title = "实况动图",
                    summary = "实况照片会同时保存原图、视频与合成动图",
                    checked = settings.defaultDownloadLive,
                    onCheckedChange = viewModel::setDefaultDownloadLive,
                )
                CheckboxPreference(
                    title = "音频",
                    summary = "背景音乐或独立音轨（多数场景不需要）",
                    checked = settings.defaultDownloadAudio,
                    onCheckedChange = viewModel::setDefaultDownloadAudio,
                )
            }
        }

        item(key = "bottom") { PageBottomSpacer() }
    }
}

/**
 * 「文件传输设置」二级页。
 *
 * 把原先散在设置首页「文件传输」组里的两个开关收进来：
 * - 自动覆盖同名文件（默认关闭）
 * - 后台自动接收（默认关闭）
 *
 * 两者**互相独立**，不得隐式联动（文档 1.2）：开启后台自动接收不代表允许覆盖，
 * 开启自动覆盖也不代表允许陌生设备绕过确认。
 */
@Composable
fun TransferSettingsScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val settings = state?.settings ?: return

    SettingsPage(
        title = "文件传输设置",
        onBack = onBack,
    ) {
        item(key = "transferSafety") {
            SettingsGroup(title = "接收安全") {
                SwitchPreference(
                    title = "自动覆盖同名文件",
                    summary = if (settings.transferAllowOverwrite) {
                        "危险：接收时同名文件会被直接替换"
                    } else {
                        "默认关闭；关闭时同名文件会被拒绝"
                    },
                    checked = settings.transferAllowOverwrite,
                    onCheckedChange = viewModel::setTransferAllowOverwrite,
                )
                SwitchPreference(
                    title = "后台自动接收",
                    summary = if (settings.transferAutoReceive) {
                        "仅对已信任设备按规则自动接收"
                    } else {
                        "默认关闭；开启后陌生设备仍需确认"
                    },
                    checked = settings.transferAutoReceive,
                    onCheckedChange = viewModel::setTransferAutoReceive,
                )
            }
        }

        item(key = "transferNearby") {
            SettingsGroup(title = "局域网设备") {
                SwitchPreference(
                    title = "局域网设备",
                    summary = if (settings.transferNearbyEnabled) {
                        "自动发现同一 Wi-Fi 下的手机、平板与电脑"
                    } else {
                        "已关闭：传输页不再自动搜索附近设备"
                    },
                    checked = settings.transferNearbyEnabled,
                    onCheckedChange = viewModel::setTransferNearbyEnabled,
                )
            }
        }

        item(key = "transferFingerprint") {
            SettingsGroup(title = "设备核验") {
                SwitchPreference(
                    title = "核对设备指纹",
                    summary = if (settings.transferVerifyFingerprint) {
                        "连接时自动核对对端证书指纹（二维码 / 附近设备自动带入）"
                    } else {
                        "已关闭：不再核对对端身份，存在被中间人攻击的风险"
                    },
                    checked = settings.transferVerifyFingerprint,
                    onCheckedChange = viewModel::setTransferVerifyFingerprint,
                )
            }
        }

        item(key = "bottom") { PageBottomSpacer() }
    }
}

// ---------------------------------------------------------------- 内部常量与小工具

private val DOWNLOADER_ITEMS = listOf("Omni 下载器", "系统下载器")

/** 下载位置的两个选项：默认 / 自定义（自定义会拉起 SAF 目录选择器） */
private val DOWNLOAD_LOCATION_ITEMS = listOf("默认", "自定义")

/**
 * 任务并发的落盘取值：`0` = 智能，`-1` = 无限制，`>0` = 具体任务数。
 *
 * 显示下标与落盘值**不再一一对应**（-1 排在 0 后面），
 * 所以凡是把下标往回调的地方都必须过一遍 [CONCURRENCY_VALUES]。
 */
private val CONCURRENCY_VALUES = listOf(0, 1, 2, 3, 4, 5, 6, -1)
private val CONCURRENCY_ITEMS = listOf("智能") + CONCURRENCY_VALUES.drop(1).dropLast(1).map { it.toString() } + listOf("无限制")

/** 分片的合法取值；下拉显示文案与落盘值一一对应 */
private val THREAD_VALUES = listOf(0, 1, 2, 4, 6, 8, 16)
private val THREAD_ITEMS = listOf("智能") + THREAD_VALUES.drop(1).map { it.toString() }

/**
 * 任务并发的小字。
 *
 * 入参是**落盘值**而不是下拉下标：`0` = 智能、`-1` = 无限制、`1..6` = 具体任务数。
 * 「无限制」的文案由用户指定为「所有任务同时进行」，不要改动；
 * 真正的安全上限在代码注释里说明，不塞进小字，免得一行太长被截断。
 */
private fun concurrencySummary(value: Int): String = when (value) {
    0 -> "根据网络与文件大小自动决定"
    -1 -> "所有任务同时进行"
    1 -> "逐个下载，最省流量"
    else -> "同时下载 $value 个任务"
}

/**
 * 单文件分片的小字。
 *
 * 入参是落盘值：`0` = 智能、`1` = 不分片、`2/4/6/8/16` = 并行段数。
 */
private fun threadsSummary(value: Int): String = when (value) {
    0 -> "根据网络与文件大小自动决定"
    1 -> "不分片，单连接下载"
    else -> "拆成 $value 段并行下载"
}

/** 下载器的小字：自建 / 系统两条路线各说清取舍 */
private fun downloaderSummary(preferSystem: Boolean): String =
    if (preferSystem) {
        "由系统下载器接管"
    } else {
        "支持分片与断点续传"
    }

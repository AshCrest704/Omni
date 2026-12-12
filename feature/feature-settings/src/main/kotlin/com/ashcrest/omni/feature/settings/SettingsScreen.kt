package com.ashcrest.omni.feature.settings

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ashcrest.omni.core.datastore.OmniSettings
import com.ashcrest.omni.core.datastore.ThemeMode
import com.ashcrest.omni.core.ui.component.PageBottomSpacer
import com.ashcrest.omni.core.ui.component.SettingsGroup
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.CheckboxPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference

/**
 * 设置首页。
 *
 * ## 分组结构
 *
 * 1. **下载与转换** —— 默认下载内容（二级页）/ 下载器 / 任务并发 / 单文件分片 / 转换设置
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
    onOpenDefaultContent: () -> Unit,
    onOpenConvertSettings: () -> Unit,
    onOpenBackgroundSettings: () -> Unit,
    onOpenLicenses: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val settings = state.settings

    // 三个下拉行各自持有独立的锚点状态，互不干扰
    val downloaderDropdown = rememberDropdownState()
    val concurrencyDropdown = rememberDropdownState()
    val threadsDropdown = rememberDropdownState()

    val downloaderItems = DOWNLOADER_ITEMS
    val concurrencyItems = CONCURRENCY_ITEMS
    val threadsItems = THREAD_ITEMS

    SettingsPage(
        title = "设置",
        blurEnabled = blurEnabled,
        // 首页是 pager 里的一页，底部要给悬浮底栏让位
        extraBottomPadding = contentPadding.calculateBottomPadding(),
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
                selectedIndex = settings.concurrency.coerceIn(0, 6),
                onSelect = { index -> viewModel.setConcurrency(index) },
            )
            DropdownPopup(
                state = threadsDropdown,
                backdrop = backdrop,
                items = threadsItems,
                selectedIndex = THREAD_VALUES.indexOf(settings.threadsPerFile).takeIf { it >= 0 } ?: 0,
                onSelect = { index -> viewModel.setThreads(THREAD_VALUES[index]) },
            )
        },
    ) {
        item(key = "download") {
            SettingsGroup(title = "下载与转换") {
                ArrowPreference(
                    title = "默认下载内容",
                    summary = defaultContentSummary(settings),
                    onClick = onOpenDefaultContent,
                )
                DropdownSettingRow(
                    title = "下载器",
                    value = downloaderItems[if (settings.preferSystemDownloader) 1 else 0],
                    state = downloaderDropdown,
                )
                DropdownSettingRow(
                    title = "任务并发",
                    value = concurrencyItems[settings.concurrency.coerceIn(0, 6)],
                    state = concurrencyDropdown,
                )
                DropdownSettingRow(
                    title = "单文件分片",
                    value = threadsItems[THREAD_VALUES.indexOf(settings.threadsPerFile).takeIf { it >= 0 } ?: 0],
                    state = threadsDropdown,
                )
                ArrowPreference(
                    title = "转换设置",
                    summary = "输出位置与格式偏好",
                    onClick = onOpenConvertSettings,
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

        item(key = "notify") {
            SettingsGroup(title = "通知") {
                SwitchPreference(
                    title = "显示下载进度",
                    summary = "通知栏实时显示速度与进度",
                    checked = settings.notifyProgress,
                    onCheckedChange = viewModel::setNotifyProgress,
                )
                SwitchPreference(
                    title = "下载完成提醒",
                    summary = "任务结束后推送结果通知",
                    checked = settings.notifyResult,
                    onCheckedChange = viewModel::setNotifyResult,
                )
                ArrowPreference(
                    title = "通知权限",
                    summary = "在系统设置中管理",
                    onClick = viewModel::openNotificationSettings,
                )
            }
        }

        item(key = "theme") {
            SettingsGroup(title = "主题") {
                ArrowPreference(
                    title = "主题设置",
                    summary = buildString {
                        append(
                            when (settings.themeMode) {
                                ThemeMode.SYSTEM -> "跟随系统"
                                ThemeMode.LIGHT -> "浅色"
                                ThemeMode.DARK -> "深色"
                            },
                        )
                        if (settings.useMonet) append(" · Monet 动态色彩")
                    },
                    onClick = onOpenTheme,
                )
            }
        }

        item(key = "background") {
            SettingsGroup(title = "后台与权限") {
                ArrowPreference(
                    title = "后台运行管理",
                    summary = "${state.vendor.label} · 保证下载不被系统中断",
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
                    summary = "版本信息与致谢",
                    onClick = onOpenAbout,
                )
                ArrowPreference(
                    title = "开源许可",
                    summary = "使用的开源组件与许可证",
                    onClick = onOpenLicenses,
                )
            }
        }

        item(key = "bottom") { PageBottomSpacer() }
    }
}

/**
 * 「默认下载内容」二级页。
 *
 * 用 `CheckboxPreference` 而不是 `SwitchPreference`：这里是**多选**语义
 * （勾选要下载哪几类资源），而开关的观感是「某个功能开 / 关」。
 */
@Composable
fun DefaultContentScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val settings = state.settings

    SettingsPage(title = "默认下载内容", onBack = onBack) {
        item(key = "content") {
            SettingsGroup(title = "解析后默认勾选") {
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

// ---------------------------------------------------------------- 内部常量与小工具

private val DOWNLOADER_ITEMS = listOf("自建下载器", "系统下载")

/** 索引即并发数：0 = 智能，1..6 = 具体任务数 */
private val CONCURRENCY_ITEMS = listOf("智能") + (1..6).map { it.toString() }

/** 分片的合法取值；下拉显示文案与落盘值一一对应 */
private val THREAD_VALUES = listOf(0, 1, 2, 4, 6, 8)
private val THREAD_ITEMS = listOf("智能") + THREAD_VALUES.drop(1).map { it.toString() }

/** 把四个勾选状态压成一行摘要，让二级页里的值在首页也能看见 */
private fun defaultContentSummary(settings: OmniSettings): String {
    val parts = buildList {
        if (settings.defaultDownloadVideo) add("视频")
        if (settings.defaultDownloadImage) add("图片")
        if (settings.defaultDownloadLive) add("实况")
        if (settings.defaultDownloadAudio) add("音频")
    }
    return if (parts.isEmpty()) "全部不勾选" else parts.joinToString(" · ")
}

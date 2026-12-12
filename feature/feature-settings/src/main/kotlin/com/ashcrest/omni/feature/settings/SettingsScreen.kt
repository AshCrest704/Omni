package com.ashcrest.omni.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ashcrest.omni.core.datastore.ThemeMode
import com.ashcrest.omni.core.ui.component.GroupGutter
import com.ashcrest.omni.core.ui.component.PageBottomSpacer
import com.ashcrest.omni.core.ui.component.SettingsGroup
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

/**
 * 设置页。
 *
 * ## 结构（按 Miuix 规范）
 *
 * `SmallTitle` **在 `Card` 外部且紧邻其前**，卡片水平 `12.dp`、
 * 组间底部 `12.dp`，只赋值一次（[SettingsGroup] 已封装）。
 *
 * ## 分组
 *
 * 下载 · 默认内容 · 文件组织 · 通知 · 外观 · 后台与权限 · 关于
 */
@Composable
fun SettingsScreen(
    contentPadding: PaddingValues,
    blurEnabled: Boolean,
    onOpenTheme: () -> Unit,
    onOpenAbout: () -> Unit,
    onOpenDownloadSettings: () -> Unit,
    onOpenConvertSettings: () -> Unit,
    onOpenBackgroundSettings: () -> Unit,
    onOpenLicenses: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val settings = state.settings
    val scrollBehavior = MiuixScrollBehavior()

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MiuixTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                title = "设置",
                scrollBehavior = scrollBehavior,
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .scrollEndHaptic()
                .overScrollVertical()
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = PaddingValues(
                top = innerPadding.calculateTopPadding(),
                bottom = contentPadding.calculateBottomPadding(),
            ),
        ) {
            // ---- 下载 ----
            item(key = "download") {
                SettingsGroup(title = "下载") {
                    ArrowPreference(
                        title = "下载设置",
                        summary = buildString {
                            append(if (settings.concurrency == 0) "智能并发" else "${settings.concurrency} 并发")
                            append(" · ")
                            append(if (settings.threadsPerFile == 0) "智能分片" else "${settings.threadsPerFile} 分片")
                        },
                        onClick = onOpenDownloadSettings,
                    )
                    ArrowPreference(
                        title = "转换设置",
                        summary = if (settings.convertKeepSource) "保留源文件" else "转换后删除源文件",
                        onClick = onOpenConvertSettings,
                    )
                }
            }

            // ---- 默认下载内容 ----
            item(key = "content") {
                SettingsGroup(title = "默认下载内容") {
                    SwitchPreference(
                        title = "视频",
                        summary = "解析到视频时默认勾选",
                        checked = settings.defaultDownloadVideo,
                        onCheckedChange = viewModel::setDefaultDownloadVideo,
                    )
                    SwitchPreference(
                        title = "图片",
                        summary = "图集作品的静态图片",
                        checked = settings.defaultDownloadImage,
                        onCheckedChange = viewModel::setDefaultDownloadImage,
                    )
                    SwitchPreference(
                        title = "实况动图",
                        summary = "实况照片会同时保存原图、视频与合成动图",
                        checked = settings.defaultDownloadLive,
                        onCheckedChange = viewModel::setDefaultDownloadLive,
                    )
                    SwitchPreference(
                        title = "音频",
                        summary = "背景音乐或独立音轨（多数场景不需要）",
                        checked = settings.defaultDownloadAudio,
                        onCheckedChange = viewModel::setDefaultDownloadAudio,
                    )
                }
            }

            // ---- 文件组织 ----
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

            // ---- 通知 ----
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

            // ---- 外观 ----
            item(key = "appearance") {
                SettingsGroup(title = "外观") {
                    ArrowPreference(
                        title = "主题",
                        summary = when (settings.themeMode) {
                            ThemeMode.SYSTEM -> "跟随系统"
                            ThemeMode.LIGHT -> "浅色"
                            ThemeMode.DARK -> "深色"
                        },
                        onClick = onOpenTheme,
                    )
                    SwitchPreference(
                        title = "玻璃模糊效果",
                        summary = "关闭可提升低端机型流畅度",
                        checked = settings.blurEnabled,
                        onCheckedChange = viewModel::setBlurEnabled,
                    )
                }
            }

            // ---- 后台与权限 ----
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
                        onClick = {
                            viewModel.openBatteryOptimization { }
                        },
                    )
                }
            }

            // ---- 关于 ----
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
}

/**
 * 主题设置（二级页）。
 */
@Composable
fun ThemeSettingsScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val settings = state.settings
    val scrollBehavior = MiuixScrollBehavior()

    val themeModes = ThemeMode.entries.toList()
    val accents = com.ashcrest.omni.core.ui.theme.MonetAccent.entries.toList()
    val palettes = com.ashcrest.omni.core.ui.theme.PaletteStyleOption.entries.toList()

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MiuixTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                title = "主题",
                scrollBehavior = scrollBehavior,
                navigationIcon = {
                    top.yukonga.miuix.kmp.basic.IconButton(
                        onClick = onBack,
                    ) {
                        Text(text = "返回", style = MiuixTheme.textStyles.body1)
                    }
                },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .scrollEndHaptic()
                .overScrollVertical()
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = PaddingValues(top = innerPadding.calculateTopPadding()),
        ) {
            item(key = "mode") {
                SettingsGroup(title = "深浅模式") {
                    themeModes.forEach { mode ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = mode.label,
                                style = MiuixTheme.textStyles.body1,
                                color = if (settings.themeMode == mode) {
                                    MiuixTheme.colorScheme.primary
                                } else {
                                    MiuixTheme.colorScheme.onSurfaceContainer
                                },
                                modifier = Modifier.weight(1f),
                            )
                            if (settings.themeMode == mode) {
                                Text(
                                    text = "✓",
                                    style = MiuixTheme.textStyles.body1,
                                    color = MiuixTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
            }

            item(key = "monet") {
                SettingsGroup(title = "动态取色") {
                    SwitchPreference(
                        title = "跟随壁纸取色",
                        summary = "从系统壁纸提取配色（Android 12+）",
                        checked = settings.useMonet,
                        onCheckedChange = viewModel::setUseMonet,
                    )
                    SwitchPreference(
                        title = "深色纯黑背景",
                        summary = "OLED 屏幕更省电",
                        checked = settings.pureBlack,
                        onCheckedChange = viewModel::setPureBlack,
                    )
                }
            }

            if (settings.useMonet) {
                item(key = "accent") {
                    SettingsGroup(title = "强调色") {
                        accents.forEachIndexed { index, accent ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = accent.label,
                                    style = MiuixTheme.textStyles.body1,
                                    color = if (settings.monetAccent == index) {
                                        MiuixTheme.colorScheme.primary
                                    } else {
                                        MiuixTheme.colorScheme.onSurfaceContainer
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                                if (settings.monetAccent == index) {
                                    Text(
                                        text = "✓",
                                        style = MiuixTheme.textStyles.body1,
                                        color = MiuixTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }
                    }
                }

                item(key = "palette") {
                    SettingsGroup(title = "色彩风格") {
                        palettes.forEach { palette ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = palette.label,
                                    style = MiuixTheme.textStyles.body1,
                                    color = if (settings.monetPaletteStyle == palette.storage) {
                                        MiuixTheme.colorScheme.primary
                                    } else {
                                        MiuixTheme.colorScheme.onSurfaceContainer
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                                if (settings.monetPaletteStyle == palette.storage) {
                                    Text(
                                        text = "✓",
                                        style = MiuixTheme.textStyles.body1,
                                        color = MiuixTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item(key = "bottom") { PageBottomSpacer() }
        }
    }
}

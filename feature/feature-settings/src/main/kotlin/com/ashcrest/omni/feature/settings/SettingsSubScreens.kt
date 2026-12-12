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
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ashcrest.omni.core.ui.component.GroupGutter
import com.ashcrest.omni.core.ui.component.PageBottomSpacer
import com.ashcrest.omni.core.ui.component.SettingsGroup
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

/**
 * 二级页通用骨架。
 *
 * 二级页都长一个样：顶栏（带返回）+ 滚动内容。
 * 抽成骨架避免 6 个页面各写一遍 Scaffold 与滚动配置。
 */
@Composable
private fun SecondaryPage(
    title: String,
    onBack: () -> Unit,
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    val scrollBehavior = MiuixScrollBehavior()

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MiuixTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                title = title,
                scrollBehavior = scrollBehavior,
                navigationIcon = {
                    IconButton(onClick = onBack) {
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
            content = content,
        )
    }
}

/** 下载设置 */
@Composable
fun DownloadSettingsScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val settings = state.settings

    SecondaryPage(title = "下载设置", onBack = onBack) {
        item(key = "concurrency") {
            SettingsGroup(title = "任务并发") {
                listOf(0, 1, 2, 3, 4, 5, 6).forEach { value ->
                    SelectRow(
                        label = if (value == 0) "智能（推荐）" else "$value 个任务",
                        selected = settings.concurrency == value,
                        onClick = { viewModel.setConcurrency(value) },
                    )
                }
            }
        }

        item(key = "threads") {
            SettingsGroup(title = "单文件分片") {
                listOf(0, 1, 2, 4, 6, 8).forEach { value ->
                    SelectRow(
                        label = if (value == 0) "智能（推荐）" else "$value 个分片",
                        selected = settings.threadsPerFile == value,
                        onClick = { viewModel.setThreads(value) },
                    )
                }
            }
        }

        item(key = "hint") {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = GroupGutter)
                    .padding(bottom = GroupGutter),
                cornerRadius = CardDefaults.CornerRadius,
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "关于并发",
                        style = MiuixTheme.textStyles.subtitle,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "智能模式会按任务数量、文件大小与网络带宽取最小值，" +
                            "避免在弱网下开高并发反而更慢。分片只对支持 Range 的服务器生效。",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
        }

        item(key = "bottom") { PageBottomSpacer() }
    }
}

/** 转换设置 */
@Composable
fun ConvertSettingsScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val settings = state.settings

    SecondaryPage(title = "转换设置", onBack = onBack) {
        item(key = "keep") {
            SettingsGroup(title = "文件处理") {
                SwitchPreference(
                    title = "保留源文件",
                    summary = "关闭后转换成功会删除原文件",
                    checked = settings.convertKeepSource,
                    onCheckedChange = viewModel::setConvertKeepSource,
                )
            }
        }

        item(key = "output") {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = GroupGutter)
                    .padding(bottom = GroupGutter),
                cornerRadius = CardDefaults.CornerRadius,
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "输出位置",
                        style = MiuixTheme.textStyles.subtitle,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = if (settings.convertOutputTreeUri.isBlank()) {
                            "默认：Download/Omni转换"
                        } else {
                            "自定义目录：${settings.convertOutputTreeUri.take(48)}…"
                        },
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            text = "恢复默认",
                            onClick = { viewModel.setConvertOutputTreeUri("") },
                            enabled = settings.convertOutputTreeUri.isNotBlank(),
                        )
                    }
                }
            }
        }

        item(key = "bottom") { PageBottomSpacer() }
    }
}

/** 后台与权限 */
@Composable
fun BackgroundSettingsScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    SecondaryPage(title = "后台与权限", onBack = onBack) {
        item(key = "vendor") {
            SettingsGroup(title = "设备信息") {
                InfoRow("厂商", state.vendor.label)
                InfoRow("内存档位", state.memoryTier.label)
            }
        }

        item(key = "guide") {
            SettingsGroup(title = "保活引导") {
                ArrowRow(
                    title = "电池优化白名单",
                    summary = "允许应用在后台持续下载",
                    onClick = { viewModel.openBatteryOptimization { } },
                )
                ArrowRow(
                    title = "自启动管理",
                    summary = "允许开机后自动恢复未完成的任务",
                    onClick = { viewModel.openAutoStart { } },
                )
                ArrowRow(
                    title = "应用详情页",
                    summary = "手动管理权限与通知",
                    onClick = viewModel::openAppDetails,
                )
            }
        }

        item(key = "explain") {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = GroupGutter)
                    .padding(bottom = GroupGutter),
                cornerRadius = CardDefaults.CornerRadius,
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "为什么需要这些设置",
                        style = MiuixTheme.textStyles.subtitle,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "各厂商系统会在后台清理长时间运行的应用。" +
                            "把 Omni 加入白名单可以避免下载被中途中断。" +
                            "「强行停止」应用后系统会冻结广播，此时重新打开一次应用即可恢复任务。",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
        }

        item(key = "bottom") { PageBottomSpacer() }
    }
}

/** 关于 */
@Composable
fun AboutScreen(
    versionName: String,
    versionCode: Long,
    onBack: () -> Unit,
) {
    SecondaryPage(title = "关于", onBack = onBack) {
        item(key = "hero") {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = GroupGutter)
                    .padding(bottom = GroupGutter),
                cornerRadius = CardDefaults.CornerRadius,
            ) {
                Column(modifier = Modifier.padding(24.dp)) {
                    Text(
                        text = "Omni",
                        style = MiuixTheme.textStyles.title1,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "全能媒体下载与转换",
                        style = MiuixTheme.textStyles.body1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = "版本 $versionName ($versionCode)",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
        }

        item(key = "thanks") {
            SettingsGroup(title = "开源致谢") {
                TextBlock(
                    "Miuix",
                    "HyperOS 设计语言的 Compose 组件库，本应用的全部 UI 基于它构建。",
                )
                TextBlock(
                    "OkHttp / kotlinx.serialization / Jsoup",
                    "网络请求、JSON 解析与 HTML 抓取。",
                )
                TextBlock(
                    "Coil",
                    "图片加载与缓存。",
                )
            }
        }

        item(key = "disclaimer") {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = GroupGutter)
                    .padding(bottom = GroupGutter),
                cornerRadius = CardDefaults.CornerRadius,
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "免责声明",
                        style = MiuixTheme.textStyles.subtitle,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "本应用仅提供技术工具，不存储、不分发任何内容。" +
                            "请仅下载您拥有权利或已获授权的内容，并遵守各平台的服务条款。" +
                            "因使用本应用产生的任何法律责任由使用者自行承担。",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
        }

        item(key = "bottom") { PageBottomSpacer() }
    }
}

/** 开源许可 */
@Composable
fun LicensesScreen(onBack: () -> Unit) {
    SecondaryPage(title = "开源许可", onBack = onBack) {
        item(key = "list") {
            SettingsGroup(title = "组件清单") {
                LicenseBlock("Miuix", "Apache License 2.0", "Compose Multiplatform UI 组件库")
                LicenseBlock("OkHttp", "Apache License 2.0", "HTTP 客户端")
                LicenseBlock("kotlinx.serialization", "Apache License 2.0", "JSON 序列化")
                LicenseBlock("kotlinx.coroutines", "Apache License 2.0", "协程运行时")
                LicenseBlock("Jsoup", "MIT License", "HTML 解析")
                LicenseBlock("Coil", "Apache License 2.0", "图片加载")
                LicenseBlock("Timber", "Apache License 2.0", "日志封装")
                LicenseBlock("Room", "Apache License 2.0", "本地数据库")
                LicenseBlock("DataStore", "Apache License 2.0", "偏好设置存储")
                LicenseBlock("Hilt / Dagger", "Apache License 2.0", "依赖注入")
            }
        }
        item(key = "bottom") { PageBottomSpacer() }
    }
}

// ---------------------------------------------------------------- 小工具

@Composable
private fun SelectRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text(
            text = label,
            style = MiuixTheme.textStyles.body1,
            color = if (selected) {
                MiuixTheme.colorScheme.primary
            } else {
                MiuixTheme.colorScheme.onSurfaceContainer
            },
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Text(
                text = "✓",
                style = MiuixTheme.textStyles.body1,
                color = MiuixTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text(
            text = label,
            style = MiuixTheme.textStyles.body1,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}

@Composable
private fun ArrowRow(title: String, summary: String, onClick: () -> Unit) {
    ArrowPreference(
        title = title,
        summary = summary,
        onClick = onClick,
    )
}

@Composable
private fun TextBlock(title: String, body: String) {
    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(text = title, style = MiuixTheme.textStyles.subtitle)
        Spacer(Modifier.height(2.dp))
        Text(
            text = body,
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}

@Composable
private fun LicenseBlock(name: String, license: String, desc: String) {
    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row {
            Text(
                text = name,
                style = MiuixTheme.textStyles.subtitle,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = license,
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = desc,
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}

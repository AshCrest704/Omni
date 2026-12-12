package com.ashcrest.omni.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ashcrest.omni.core.ui.component.GroupGutter
import com.ashcrest.omni.core.ui.component.PageBottomSpacer
import com.ashcrest.omni.core.ui.component.SettingsGroup
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 二级页骨架（过渡期兼容入口）。
 *
 * **已废弃**：新代码请直接用 [SettingsPage]。
 *
 * 保留它只为让尚未迁移的页面（当前是 `ConvertSettingsScreen`，
 * 由另一个任务整体重写）继续编译。它内部已经走玻璃材质 ——
 * `GlassTopAppBar` + `GlassIconButton`，不再显示「返回」文字，
 * 所以调用方无需任何改动就能拿到新的顶栏。
 *
 * 所有调用点迁移完成后，删掉这个函数。
 */
@Deprecated(
    message = "直接用 SettingsPage",
    replaceWith = ReplaceWith("SettingsPage(title, list, onBack = onBack)"),
)
@Composable
private fun SecondaryPage(
    title: String,
    onBack: () -> Unit,
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    SettingsPage(title = title, onBack = onBack, list = content)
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

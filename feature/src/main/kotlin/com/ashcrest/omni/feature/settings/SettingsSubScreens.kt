package com.ashcrest.omni.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.ashcrest.omni.core.system.DeviceIdentity
import com.ashcrest.omni.core.ui.component.GroupGutter
import com.ashcrest.omni.core.ui.component.PageBottomSpacer
import com.ashcrest.omni.core.ui.component.SettingsGroup
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference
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
    // 设备代号 / 型号是编译期常量（Build.*），进程内不会变：
    // remember 一次即可，不值得为它加 ViewModel 字段或 Flow。
    val identity = remember { DeviceIdentity.read() }

    SecondaryPage(title = "后台与权限", onBack = onBack) {
        // 「设备代号」单独一张卡，放在设备信息之上 ——
        // 代号是排障时最常被问到的一项（提 issue / 对 ROM 适配都靠它）。
        item(key = "codename") {
            SettingsGroup(title = "设备代号") {
                InfoRow("代号", identity.codeName)
            }
        }

        item(key = "device") {
            SettingsGroup(title = "设备") {
                // displayModel 在「型号只是内部编号」时会自动补上厂商前缀，
                // 否则一行 `SM-G991B` / `22127RK46C` 对用户毫无意义。
                InfoRow("设备型号", identity.displayModel)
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

// ---------------------------------------------------------------- 小工具

/**
 * 一行「标签 — 值」，用于只读的设备信息展示。
 *
 * ## 为什么用 `BasicComponent` 而不是自己拼 `Row`
 *
 * 早期实现是 `Row + 两个 Text + weight(1f)`，结果卡片被撑得很窄、行高也没有跟随
 * 设计系统（用户反馈「卡片这么窄」）。Miuix 的 `BasicComponent` 自带：
 * - 正确的行高与内边距（`BasicComponentDefaults.InsideMargin`）
 * - 标题 / 副标题的字体阶梯
 * - `endActions` 槽放右侧的值（`RowScope`，天然靠右对齐）
 *
 * 右侧的值用 `endActions` 而不是 `summary`：`summary` 会换到标题**下方**，
 * 而这种「标签……值」的布局要求两者在同一行两端。
 */
@Composable
private fun InfoRow(label: String, value: String) {
    BasicComponent(
        title = label,
        endActions = {
            Text(
                text = value,
                fontSize = MiuixTheme.textStyles.body2.fontSize,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
    )
}

@Composable
private fun ArrowRow(title: String, summary: String, onClick: () -> Unit) {
    ArrowPreference(
        title = title,
        summary = summary,
        onClick = onClick,
    )
}

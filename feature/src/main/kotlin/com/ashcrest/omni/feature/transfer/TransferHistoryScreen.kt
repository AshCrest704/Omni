package com.ashcrest.omni.feature.transfer

import androidx.compose.foundation.layout.Column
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
import com.ashcrest.omni.core.common.text.Formats
import com.ashcrest.omni.core.ui.component.PageBottomSpacer
import com.ashcrest.omni.core.ui.component.SettingsGroup
import com.ashcrest.omni.feature.settings.SettingsPage
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 「传输历史」二级页。
 *
 * 从传输主页迁移过来的「传输记录」：
 * 只记录已完成的传输（发出 / 收到），实时状态仍以主页会话为准。
 */
@Composable
fun TransferHistoryScreen(
    onBack: () -> Unit,
    blurEnabled: Boolean = true,
    viewModel: TransferViewModel = hiltViewModel(),
) {
    val history by viewModel.history.collectAsStateWithLifecycle(initialValue = emptyList())

    SettingsPage(
        title = "传输历史",
        onBack = onBack,
        blurEnabled = blurEnabled,
    ) {
        item(key = "history") {
            SettingsGroup(title = "传输记录") {
                BasicComponent(
                    title = if (history.isEmpty()) "暂无记录" else "最近 ${history.size} 条",
                    summary = "只记录已完成的传输；实时状态以当前会话为准",
                    endActions = {
                        if (history.isNotEmpty()) {
                            TextButton(text = "清空", onClick = viewModel::clearHistory)
                        }
                    },
                )
                history.forEach { item ->
                    BasicComponent(
                        title = "${if (item.direction == "send") "发送" else "接收"} · ${item.fileName}",
                        summary = buildString {
                            append(Formats.bytes(item.size))
                            append(" · ")
                            append(if (item.status == "done") "校验通过" else item.status)
                            if (item.peerName.isNotBlank()) append(" · ${item.peerName}")
                        },
                    )
                }
            }
        }

        item(key = "bottom") { PageBottomSpacer() }
    }
}

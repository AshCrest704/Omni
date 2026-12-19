package com.ashcrest.omni.core.ui.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Checkbox as MiuixCheckbox
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 批量删除确认弹窗：文案随选中数量变化，附带「同时删除本地文件」开关。
 *
 * 下载页与转换记录页共用同一套交互，因此抽成共享组件。
 */
@Composable
fun DeleteTasksDialog(
    show: Boolean,
    count: Int,
    backdrop: Backdrop?,
    deleteWithLocalFiles: Boolean,
    onToggleDeleteLocalFiles: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    GlassDialog(
        show = show,
        onDismissRequest = onDismiss,
        backdrop = backdrop,
        title = "删除",
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = if (count > 1) {
                    "确定要删除所选的${count}个文件吗？"
                } else {
                    "确定要删除该文件吗？"
                },
                style = MiuixTheme.textStyles.body1,
                color = MiuixTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(16.dp))

            // 整行可点，不显示按压叠加层；勾选框自身的 onClick 置空，点击交给整行处理。
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = null,
                        indication = null,
                        onClick = { onToggleDeleteLocalFiles(!deleteWithLocalFiles) },
                    )
                    .padding(vertical = 8.dp),
            ) {
                MiuixCheckbox(
                    state = if (deleteWithLocalFiles) ToggleableState.On else ToggleableState.Off,
                    onClick = null,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "同时删除本地文件",
                    style = MiuixTheme.textStyles.body1,
                )
            }

            Spacer(Modifier.height(20.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                GlassDialogButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(text = "取消", style = MiuixTheme.textStyles.button)
                }
                GlassDialogButton(
                    onClick = onConfirm,
                    role = GlassDialogButtonRole.Destructive,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(text = "删除", style = MiuixTheme.textStyles.button)
                }
            }
        }
    }
}

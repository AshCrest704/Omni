package com.ashcrest.omni.core.ui.component

import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import top.yukonga.miuix.kmp.blur.Backdrop

/**
 * 重命名弹窗：单行输入框 + 取消 / 确定按钮。
 *
 * 输入状态由调用方持有（`TextFieldState`），打开前把当前文件名写进去即可。
 */
@Composable
fun RenameDialog(
    show: Boolean,
    backdrop: Backdrop?,
    textState: TextFieldState,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    TextInputDialog(
        show = show,
        backdrop = backdrop,
        title = "重命名",
        textState = textState,
        onDismiss = onDismiss,
        onConfirm = onConfirm,
        lineLimits = TextFieldLineLimits.SingleLine,
    )
}

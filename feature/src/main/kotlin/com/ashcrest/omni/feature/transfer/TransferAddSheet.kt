package com.ashcrest.omni.feature.transfer

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Dialer
import top.yukonga.miuix.kmp.icon.symbol.Document
import top.yukonga.miuix.kmp.icon.symbol.File
import top.yukonga.miuix.kmp.icon.symbol.Folder
import top.yukonga.miuix.kmp.icon.symbol.Image
import top.yukonga.miuix.kmp.icon.symbol.ScreenCapture
import top.yukonga.miuix.kmp.symbol.toImageVector

/**
 * 「添加」 BottomSheet：按顺序列出六种选择入口。
 *
 * 媒体 / 文件 / 应用 / 剪贴板 / 文本 / 文件夹。
 *
 * rc06 的 miuix 没有公开的 `GlassHalfBottomSheet` 组件，
 * 需求里的「GlassHalfBottomSheet」对应的就是半屏高度的玻璃 BottomSheet，
 * 这里用 Miuix 的 `GlassBottomSheet` 实现（内容 6 行，高度约半屏）。
 */
@Composable
fun TransferAddSheet(
    show: Boolean,
    onDismiss: () -> Unit,
    backdrop: Backdrop?,
    onPickMedia: () -> Unit,
    onPickFile: () -> Unit,
    onPickApp: () -> Unit,
    onPickClipboard: () -> Unit,
    onPickText: () -> Unit,
    onPickFolder: () -> Unit,
) {
    GlassBottomSheet(
        onDismissRequest = onDismiss,
        show = show,
        backdrop = backdrop,
        title = "添加",
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
        ) {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                AddRow(
                    label = "媒体",
                    icon = remember { MiuixIcons.Symbol.Image.toImageVector(defaultSize = 24.dp) },
                    onClick = onPickMedia,
                )
                AddRow(
                    label = "文件",
                    icon = remember { MiuixIcons.Symbol.File.toImageVector(defaultSize = 24.dp) },
                    onClick = onPickFile,
                )
                AddRow(
                    label = "应用",
                    icon = remember { MiuixIcons.Symbol.Dialer.toImageVector(defaultSize = 24.dp) },
                    onClick = onPickApp,
                )
                AddRow(
                    label = "剪贴板",
                    icon = remember { MiuixIcons.Symbol.ScreenCapture.toImageVector(defaultSize = 24.dp) },
                    onClick = onPickClipboard,
                )
                AddRow(
                    label = "文本",
                    icon = remember { MiuixIcons.Symbol.Document.toImageVector(defaultSize = 24.dp) },
                    onClick = onPickText,
                )
                AddRow(
                    label = "文件夹",
                    icon = remember { MiuixIcons.Symbol.Folder.toImageVector(defaultSize = 24.dp) },
                    onClick = onPickFolder,
                )
            }
        }
    }
}

@Composable
private fun AddRow(label: String, icon: ImageVector, onClick: () -> Unit) {
    BasicComponent(
        title = label,
        startAction = {
            Icon(imageVector = icon, contentDescription = null)
        },
        onClick = onClick,
    )
}

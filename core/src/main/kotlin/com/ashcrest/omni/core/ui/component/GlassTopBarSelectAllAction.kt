package com.ashcrest.omni.core.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.SelectAll
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 多选页顶栏的「全选 / 取消全选」按钮。
 *
 * 全选后图标转主色；数据源（全部任务或当前筛选页可见项）由调用方通过 [allSelected]
 * 与 [onToggleSelectAll] 注入。
 */
@Composable
fun GlassTopBarSelectAllAction(
    allSelected: Boolean,
    enabled: Boolean = true,
    onToggleSelectAll: () -> Unit,
) {
    GlassIconButton(onClick = { if (enabled) onToggleSelectAll() }) {
        Icon(
            imageVector = remember { MiuixIcons.Symbol.SelectAll.toImageVector(defaultSize = 28.dp) },
            contentDescription = if (allSelected) "取消全选" else "全选",
            tint = if (allSelected) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface,
        )
    }
}

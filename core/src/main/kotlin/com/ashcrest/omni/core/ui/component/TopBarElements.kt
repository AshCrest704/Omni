package com.ashcrest.omni.core.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 顶栏图标按钮：**左上角与右上角共用同一个元素**。
 *
 * 背景：`GlassTopAppBar` 的 `navigationIcon` / `actions` 都是无间距的 Row，
 * 各页面自己写 `GlassIconButton { Icon(...) }` 时，按钮尺寸、图标尺寸（28dp）、
 * 玻璃材质各写各的；更常见的是多个动作按钮直接并排，**贴在一起没有间距**。
 * 现在统一走这个组件（图标按钮） + [TopBarActionRow]（按钮组之间的 8.dp 间距）。
 *
 * @param iconModifier 需要挂 `glassPopupAnchorContent(anchor)` 的按钮传这个，
 *   不要塞进 [modifier]（锚点内容修饰符必须加在 Icon 上）。
 */
@Composable
fun TopBarIconButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconModifier: Modifier = Modifier,
    tint: Color = MiuixTheme.colorScheme.onSurface,
) {
    GlassIconButton(onClick = onClick, modifier = modifier) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = iconModifier,
        )
    }
}

/** 顶栏动作按钮之间的统一间距（Miuix 官方 GlassPage 示例同样取 8.dp）。 */
val TopBarActionGap: Dp = 8.dp

/**
 * 顶栏右侧动作按钮组：多个按钮之间显式留 [TopBarActionGap]（8.dp）。
 *
 * 所有右上角有 ≥2 个按钮的页面都必须用这个包一层，避免「两个按钮挨得太近」。
 */
@Composable
fun TopBarActionRow(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(TopBarActionGap),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

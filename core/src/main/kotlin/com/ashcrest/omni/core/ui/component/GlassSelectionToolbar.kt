package com.ashcrest.omni.core.ui.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import top.yukonga.miuix.kmp.anim.folmeSpring
import androidx.compose.ui.unit.dp

/**
 * 多选浮动工具栏：底部居中的玻璃条 + 进出场动画。
 *
 * ## 为什么抽成共享组件
 *
 * 下载页与转换记录页的工具栏**长得一样、动画一样、位置也该一样**，
 * 但之前各写一份，底部间距 24dp / 32dp 对不齐（用户截图指出）。
 * 抽出来后只有一个常量 [BottomSpacing]，以后改一处两边同步。
 *
 * ## 为什么外层要自己包 `AnimatedVisibility`
 *
 * Miuix 的 `GlassFloatingToolbar` **自身不带进出场动画**，
 * 官方示例也是在调用点自己包。这里统一提供：
 * - 进入：底部滑入 + 淡入（`folmeSpring(0.85f, 0.32f)` / `folmeSpring(1f, 0.26f)`）
 * - 退出：滑出 + 淡出（都用 `folmeSpring(1f, 0.26f)`，比进入更快更干脆）
 *
 * 这套 spring 参数与 Miuix 浮层的动效语言一致，不是随手取的。
 *
 * @param visible 是否显示（通常是「多选态且已选中至少一项」）
 * @param content 工具栏内容，**不要**再自己加外层 `Row` 的 padding ——
 *   用 [GlassToolbarRow] 保持一致的内边距与项间距。
 */
@Composable
fun GlassSelectionToolbar(
    visible: Boolean,
    modifier: Modifier = Modifier,
    bottomSpacing: Dp = SelectionToolbarBottomSpacing,
    content: @Composable () -> Unit,
) {
    // ## 布局：底部居中，但**不占满整屏**
    //
    // 早期根节点是 `fillMaxSize()` 的 Box，只为把工具栏摆到底部居中。
    // 那个写法让这个容器覆盖整屏 —— 虽然 Compose 的纯布局节点本身不参与
    // 命中测试，但它会让父级（Scaffold content）的测量/裁剪区域变得极大，
    // 边缘手势更容易被 `AnimatedVisibility` 的裁剪层吃掉。
    //
    // 改为「底部一条」：`fillMaxWidth` + `wrapContentHeight` + 底部对齐，
    // 容器只占工具栏本体高度 + 间距，语义与触摸区域都更准确。
    Box(
        modifier = modifier
            .fillMaxWidth()
            .wrapContentSize(Alignment.BottomCenter)
            .padding(bottom = bottomSpacing),
        contentAlignment = Alignment.BottomCenter,
    ) {
        AnimatedVisibility(
            visible = visible,
            enter = slideInVertically(
                initialOffsetY = { it },
                animationSpec = folmeSpring(damping = 0.85f, response = 0.32f),
            ) + fadeIn(
                animationSpec = folmeSpring(damping = 1f, response = 0.26f),
            ),
            exit = slideOutVertically(
                targetOffsetY = { it },
                animationSpec = folmeSpring(damping = 1f, response = 0.26f),
            ) + fadeOut(
                animationSpec = folmeSpring(damping = 1f, response = 0.26f),
            ),
        ) {
            content()
        }
    }
}

/**
 * 工具栏内部的 `Row`：统一内边距 8dp、项间距 8dp。
 *
 * 对照 Miuix `GlassFloatingToolbarDemo`：内容 `padding(8.dp)` +
 * `Arrangement.spacedBy(8.dp)`。两个页面必须用同一份，否则图标间距会差一像素。
 */
@Composable
fun GlassToolbarRow(content: @Composable RowScope.() -> Unit) {
    Row(
        modifier = Modifier.padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/**
 * 工具栏距屏幕底部的间距。
 *
 * **以下载页的 24dp 为准**（用户指定）。记录页原先写 32dp，
 * 导致同一交互在两个页面位置不一致。
 */
val SelectionToolbarBottomSpacing: Dp = 24.dp
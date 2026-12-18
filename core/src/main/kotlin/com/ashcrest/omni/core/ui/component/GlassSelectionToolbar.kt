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
    // ## 布局：撑满父级，内容贴底居中
    //
    // 必须 `fillMaxSize()` —— 这个 Box 的作用是「给工具栏一个参考系」，
    // 让 `Alignment.BottomCenter` 能把它推到父级底部。若改成
    // `fillMaxWidth() + wrapContentSize`，容器高度会收缩成内容高度，
    // 于是被父级按顶部对齐 → 工具栏飞到屏幕顶部（已踩过这个坑）。
    //
    // 关于「会不会挡住返回手势」：**不会**。Compose 的纯布局节点
    // （没有 `pointerInput` / `clickable` 的 Box）不参与命中测试，
    // 触摸会直接落到下面的内容上。早先怀疑它抢触摸是误判 ——
    // 返回手势失灵的真因是 `BackInterceptor` 的 handler 被覆盖
    // 与 `ModalOverlay` 计数泄漏，已在对应文件里修正。
    Box(
        modifier = modifier
            .fillMaxSize()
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
 * ## 必须为 0：间距由 `GlassFloatingToolbar` 自带的 `outSidePadding` 提供
 *
 * `GlassFloatingToolbarDefaults.OutSidePadding = PaddingValues(12.dp, 8.dp)` ——
 * 也就是说组件**自己**已经留了水平 12dp、垂直 8dp 的外扩空间。
 *
 * 早期这里又叠了 24dp 的 `Modifier.padding(bottom = ...)`，导致工具栏
 * 离屏幕底部的距离比 Miuix 官方示例高一截（用户对比截图指出）。
 * 现在把额外间距归零，位置完全由组件自身的 padding 决定，
 * 与官方 `GlassFloatingToolbarDemo` 一致。
 *
 * 若将来确实需要抬高工具栏（例如避开底栏），改这个值而不是加在新的地方。
 */
val SelectionToolbarBottomSpacing: Dp = 0.dp
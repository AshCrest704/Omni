package com.ashcrest.omni.core.ui.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.anim.folmeSpring
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.symbol.SymbolWeights
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 多选浮动工具栏：底部居中的玻璃条 + 进出场动画。
 *
 * ## 为什么抽成共享组件
 *
 * 下载页与转换记录页的工具栏**长得一样、动画一样、位置也该一样**，
 * 但之前各写一份，底部间距 24dp / 32dp 对不齐。
 * 抽出来后只有一个常量 [SelectionToolbarBottomSpacing]，以后改一处两边同步。
 *
 * ## 底部间距：必须**自己**扣系统导航栏 inset
 *
 * 标准做法是把工具栏放进 `Scaffold` 的 `floatingToolbar` 槽位，
 * 由 `ScaffoldLayout` 负责定位，它内部做的是
 * （`Scaffold.kt` L288-300）：
 *
 * ```kotlin
 * availableHeight = layoutHeight - topBarHeight - topInset - bottomInset
 * position = alignment.align(size, availableHeight, ...)   // 在可用高度内居底
 * y = topBarHeight + topInset + position.y - FloatingToolbarSpacing   // 再让出 4dp
 * ```
 *
 * 也就是说官方**自动扣掉了 `bottomInset`（系统手势条/导航栏高度）**，
 * 再额外留 4dp。本项目是在 `Scaffold` 的 **content** 里用
 * `Box + Alignment.BottomCenter` 自己摆的，content 区域本身不扣导航栏 ——
 * 于是工具栏直接贴底、几乎压在手势条上。
 *
 * 这里补回官方的那两层：`WindowInsets.navigationBars` 的底部高度 +
 * `FloatingToolbarSpacing`(4dp)。这样不需要把整块内容搬进
 * `floatingToolbar` 槽位（那条路要求把 `GlassDialog` 一起迁走，
 * 会牵动已有的层级修复），效果等价。
 *
 * ## 为什么外层要自己包 `AnimatedVisibility`
 *
 * Miuix 的 `GlassFloatingToolbar` **自身不带进出场动画**，
 * 调用点在外部包一层 `AnimatedVisibility`。这里统一提供：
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
    // ## 补上官方 `Scaffold` 帮我们扣掉的那层底部 inset
    //
    // 官方走 `floatingToolbar` 槽位，`ScaffoldLayout` 会扣 `bottomInset`
    // 再让出 4dp；本项目在 content 里手工摆放，content 本身不扣导航栏，
    // 于是工具栏贴底压在手势条上。
    //
    // 这里直接读 `WindowInsets.navigationBars` 的底部高度补回来。
    // 用 `getBottom(density)` 而不是转成 dp：它是**当前真实**的手势条高度，
    // 随设备/横竖屏/三键导航而变化。
    val density = LocalDensity.current
    val navBarBottom = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }
    val totalBottomSpacing = navBarBottom + bottomSpacing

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
    // 返回手势失灵的真因是 `BackHandler` 的 `enabled` 冻结在首次注册值，
    // 已在 `MainActivity` 里修正。
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(bottom = totalBottomSpacing),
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
 * 多选工具栏里的一个操作项：图标 + 无障碍标签，圆形触摸区 40dp、图标 24dp。
 *
 * 尺寸与 Miuix `IconButtonDefaults` 对齐（底栏里的图标按钮也是 40dp）。
 * `enabled = false` 时降低图标透明度并禁用点击。
 */
@Composable
fun GlassToolbarAction(
    icon: VariableSymbol,
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = remember(icon) {
                icon.toImageVector(weight = SymbolWeights.Regular, defaultSize = 24.dp)
            },
            contentDescription = label,
            tint = if (enabled) {
                MiuixTheme.colorScheme.onSurface
            } else {
                MiuixTheme.colorScheme.onSurface.copy(alpha = 0.35f)
            },
            modifier = Modifier.size(24.dp),
        )
    }
}

/**
 * 工具栏在系统底部 inset **之上**的额外间距。
 *
 * 这个值对应 Miuix `Scaffold` 内部的 `FloatingToolbarSpacing = 4.dp`
 * （`Scaffold.kt` L472，`private val`），含义是「工具栏底边再往上让 4dp」。
 *
 * 注意它**不是**全部间距：真正的底部距离 = 系统导航栏/手势条高度（由
 * [GlassSelectionToolbar] 里的 `WindowInsets.navigationBars` 实时读取）
 * - 本值。两者相加才与官方 `floatingToolbar` 槽位的效果一致。
 *
 * 历史教训：早期这里写 24dp / 32dp，后来又误改成 0 —— 前者偏高、
 * 后者直接贴底压住手势条。正确做法是「系统 inset + 4dp」，
 * 既不写死也不归零。
 */
val SelectionToolbarBottomSpacing: Dp = 4.dp

package com.ashcrest.omni.core.ui.component.liquid

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset

/**
 * 底栏最小底部留白：**21dp**。
 *
 * 对齐 Miuix 参考源码（`miuix-ui/.../internal/NavigationBarInsets.kt`）：
 * `NavigationBarMinimumBottomPadding = 21.dp`，与原生 iPhone 标签栏 21pt 的间隙一致。
 *
 * 注意：Miuix 0.9.5-rc06 的**发布产物**里该常量仍是 24dp（`javap` 验证），
 * 较新源码（参考项目）已改为 21dp。`navigationBarBottomPadding` 在 Miuix 中是
 * `internal`，跨模块不可见，所以普通底栏的留白也由本文件提供（见
 * [rememberMiuixNavBottomPadding]），调用方关闭 `GlassNavigationBar` 的默认 insets。
 */
internal val LiquidNavMinimumBottomPadding = 21.dp

/**
 * iOS 风格底栏相对系统导航栏底部 inset 的**缩减量：13dp**。
 *
 * 对齐 Miuix 参考源码（`miuix-glass/.../iosMain/GlassNavigationBarInsets.ios.kt`）：
 *
 * > iPhone 主页指示器的内边距是 34dp，而实测悬浮 Glass 胶囊与原生标签栏的间隙是 21pt，
 * > 胶囊比目标高出 13dp —— 于是把 `navigationBars` 的底部 inset 排除 13dp，
 * > 再用 21dp 作为下限兜底；`displayCutout` 的底部内边距保持完整（不参与缩减）。
 *
 * 原式：`navigationBars.exclude(WindowInsets(bottom = 13.dp))
 *        .union(WindowInsets(bottom = 21.dp)).union(displayCutout).only(Bottom)`
 * 等价于：`max(navigationBars.bottom - 13dp, 21dp, displayCutout.bottom)`。
 */
internal val IosNavBottomPaddingReduction = 13.dp

/**
 * 计算底栏的底部留白（像素），取以下四者的最大值：
 *
 * - [minimum]：最小留白（21dp，见 [LiquidNavMinimumBottomPadding]）
 * - `navigationBars.bottom - navBarReduction`：iOS 风格扣 13dp；普通风格不扣
 * - `displayCutout.bottom`：**完整保留**，不参与缩减
 * - `captionBar.bottom`（带 300ms 动画）：Android 特有，普通 / iOS 风格都保留
 */
@Composable
private fun rememberNavBottomInset(
    minimum: Dp,
    navBarReduction: Dp,
): Density.() -> Int {
    val navigationBars = WindowInsets.navigationBars
    val displayCutout = WindowInsets.displayCutout
    val captionBar = WindowInsets.captionBar
    val captionBottom = animateDpAsState(
        targetValue = with(LocalDensity.current) { captionBar.getBottom(this).coerceAtLeast(0).toDp() },
        animationSpec = tween(durationMillis = 300),
        label = "navCaptionInset",
    )
    return remember(navigationBars, displayCutout, captionBottom, minimum, navBarReduction) {
        {
            val reducedNavBottom = (navigationBars.getBottom(this) - navBarReduction.roundToPx())
                .coerceAtLeast(0)
            maxOf(
                minimum.roundToPx(),
                reducedNavBottom,
                displayCutout.getBottom(this),
                captionBottom.value.roundToPx(),
            )
        }
    }
}

/**
 * 把底部留白并入布局高度（而不是 `padding()`）：
 * 子内容先按减去留白的高度测量，再整体撑高留白量 —— 底栏内容不会因为留白被压缩，
 * 手势区也覆盖到系统导航栏下方。
 */
private fun navBottomPaddingLayout(bottomInset: Density.() -> Int): Modifier =
    Modifier.layout { measurable, constraints ->
        val padding = bottomInset(this)
        val placeable = measurable.measure(constraints.offset(vertical = -padding))
        layout(placeable.width, constraints.constrainHeight(placeable.height + padding)) {
            placeable.placeRelative(0, 0)
        }
    }

/**
 * 普通（HyperOS / Miuix 风格）悬浮底栏的底部留白。
 *
 * 等值于 Miuix 参考实现的 `navigationBarBottomPadding(enabled)`：
 * `max(21dp, navigationBars.bottom, displayCutout.bottom, captionBar.bottom)`。
 *
 * 为什么自己实现：Miuix 里这个函数是 `internal`，且 0.9.5-rc06 发布产物的最小值
 * 是 24dp（源码已改 21dp）。调用 `GlassNavigationBar` 时传
 * `defaultWindowInsetsPadding = false`，再用本 Modifier 提供底部留白，
 * 横向缺口留白由调用方另行 `windowInsetsPadding(displayCutout ∪ navigationBars, Horizontal)`。
 */
@Composable
fun rememberMiuixNavBottomPadding(enabled: Boolean = true): Modifier {
    if (!enabled) return Modifier
    val bottomInset = rememberNavBottomInset(LiquidNavMinimumBottomPadding, 0.dp)
    return remember(bottomInset) { navBottomPaddingLayout(bottomInset) }
}

/**
 * iOS 风格悬浮底栏的底部留白。
 *
 * 在 Miuix 参考实现的 iOS 公式基础上，额外保留 Android 的 `captionBar` 底部 inset
 * （Android 特有；不参与 13dp 缩减）。公式：
 *
 * `max(21dp, navigationBars.bottom - 13dp, displayCutout.bottom, captionBar.bottom)`
 *
 * 例：主页指示器 inset 34dp → 34 - 13 = 21dp（与 iPhone 标签栏 21pt 间隙一致）；
 * 系统导航栏 inset 24dp → max(11, 21) = 21dp。
 */
@Composable
internal fun rememberLiquidNavBottomPadding(enabled: Boolean = true): Modifier {
    if (!enabled) return Modifier
    val bottomInset = rememberNavBottomInset(LiquidNavMinimumBottomPadding, IosNavBottomPaddingReduction)
    return remember(bottomInset) { navBottomPaddingLayout(bottomInset) }
}

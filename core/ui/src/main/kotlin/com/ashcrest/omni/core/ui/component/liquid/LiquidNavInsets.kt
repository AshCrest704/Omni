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
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset

/**
 * 底栏最小底部留白。
 *
 * 与 Miuix 内部实现同值（`24.dp`），但那是个 `internal` 常量，跨模块不可见，
 * 这里自己定义一份。
 */
internal val LiquidNavMinimumBottomPadding = 24.dp

/**
 * 悬浮底栏的底部留白：取「导航栏 / 显示挖孔 / 字幕栏」三者底部的最大值，
 * 且不小于 [LiquidNavMinimumBottomPadding]。
 *
 * ## 为什么不用 Miuix 的 `navigationBarBottomPadding()`
 *
 * Miuix 0.9.5-rc05 的发布产物里**没有** `top.yukonga.miuix.kmp.internal` 这个包
 * （`InternalNavigationBarApi` / `navigationBarBottomPadding` 只存在于更新的
 * Miuix 源码树，未随 rc05 一起发布）。实测编译会报
 * `Unresolved reference 'internal'`。
 *
 * 这里按 Miuix 同款算法复刻：留白参与布局高度（而不是 `padding()`），
 * 子内容先按减去留白的高度测量，再整体撑高留白量 —— 这样底栏内容不会因为
 * 留白而被压缩，手势区也覆盖到系统导航栏下方。
 */
@Composable
internal fun rememberLiquidNavBottomPadding(enabled: Boolean = true): Modifier {
    if (!enabled) return Modifier
    val navigationBars = WindowInsets.navigationBars
    val displayCutout = WindowInsets.displayCutout
    val captionBar = WindowInsets.captionBar
    val captionBottom = animateDpAsState(
        targetValue = with(LocalDensity.current) { captionBar.getBottom(this).coerceAtLeast(0).toDp() },
        animationSpec = tween(durationMillis = 300),
        label = "liquidNavCaptionInset",
    )
    val bottomInset: Density.() -> Int = remember(navigationBars, displayCutout, captionBottom) {
        {
            maxOf(
                navigationBars.getBottom(this),
                displayCutout.getBottom(this),
                captionBottom.value.roundToPx(),
            )
        }
    }
    return remember(bottomInset) {
        Modifier.layout { measurable, constraints ->
            val padding = maxOf(LiquidNavMinimumBottomPadding.roundToPx(), bottomInset(this))
            val placeable = measurable.measure(constraints.offset(vertical = -padding))
            layout(placeable.width, constraints.constrainHeight(placeable.height + padding)) {
                placeable.placeRelative(0, 0)
            }
        }
    }
}

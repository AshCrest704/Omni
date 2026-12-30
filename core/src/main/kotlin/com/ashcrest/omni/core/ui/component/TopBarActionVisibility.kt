package com.ashcrest.omni.core.ui.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.LayerOutsets
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.glass.GlassMotion
import top.yukonga.miuix.kmp.material.GlassShadow
import top.yukonga.miuix.kmp.material.GlassShadows

/**
 * 顶栏动作按钮自身的显隐动画，复刻 Miuix `GlassActionBar` 的进出场：
 * - 透明度：`tween(150ms, LinearEasing)`；
 * - 位移：`springOf(0.82f, 0.3f)`，隐藏态下沉 15dp、可见态归零；
 * - 自身模糊：按 `(1 - alpha) * 18dp` 渐变；
 * - `outsets`：动画中保留玻璃阴影绘制空间，完全显示后归零。
 *
 * 用于 `GlassTopAppBar` 的 alternate 槽位内部：当页面仍处于多选态、但切换筛选页导致
 * 可全选条目为空时，外层槽位可见状态不变，需要由按钮自己完成消失/出现过渡。
 */
@Composable
internal fun TopBarActionVisibility(
    visible: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val presented = remember { MutableTransitionState(false) }
    LaunchedEffect(visible) {
        presented.targetState = visible
    }
    AnimatedVisibility(
        visibleState = presented,
        modifier = modifier,
        enter = EnterTransition.None,
        exit = ExitTransition.None,
    ) {
        val opacity = transition.animateFloat(
            transitionSpec = { tween(durationMillis = 150, easing = LinearEasing) },
            label = "topBarActionOpacity",
        ) { state -> if (state == EnterExitState.Visible) 1f else 0f }
        val offset = transition.animateFloat(
            transitionSpec = { GlassMotion.springOf(0.82f, 0.3f) },
            label = "topBarActionOffset",
        ) { state -> if (state == EnterExitState.Visible) 0f else 15f }
        val density = LocalDensity.current
        val shadowOutsets = remember(density) {
            with(density) { topBarShadowOutsets(GlassShadows.Regular) }
        }
        if (!visible && opacity.value <= 0f) return@AnimatedVisibility

        Box(
            modifier = Modifier
                .graphicsLayer {
                    val alphaValue = opacity.value.coerceIn(0f, 1f)
                    outsets = if (alphaValue < 1f) shadowOutsets else LayerOutsets.Zero
                    alpha = alphaValue
                    translationY = offset.value.dp.toPx()
                    val blurPx = ((1f - alphaValue) * 18f).dp.toPx()
                    renderEffect = if (blurPx > 0.5f) {
                        BlurEffect(blurPx, blurPx, TileMode.Decal)
                    } else {
                        null
                    }
                }
                .then(if (visible) Modifier else Modifier.clearAndSetSemantics {}),
        ) {
            content()
        }
    }
}

private fun topBarShadowOutsets(shadow: GlassShadow?): LayerOutsets {
    if (shadow == null) return LayerOutsets.Zero
    val reach = shadow.radius.coerceAtLeast(1f)
    val x = shadow.offsetX
    val y = shadow.offsetY
    return LayerOutsets(
        left = (reach - x).coerceAtLeast(0f).dp,
        top = (reach - y).coerceAtLeast(0f).dp,
        right = (reach + x).coerceAtLeast(0f).dp,
        bottom = (reach + y).coerceAtLeast(0f).dp,
    )
}

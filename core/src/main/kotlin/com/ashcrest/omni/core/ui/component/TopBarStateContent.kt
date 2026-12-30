package com.ashcrest.omni.core.ui.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.LayerOutsets
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.glass.GlassMotion
import top.yukonga.miuix.kmp.material.GlassShadow
import top.yukonga.miuix.kmp.material.GlassShadows

/**
 * 顶栏「普通态 ↔ 多选态」的图标切换动画。
 *
 * ## 为什么不用 `AnimatedContent` 自带的 fadeIn/scaleIn
 *
 * `AnimatedContent` 的默认/自定义 `transitionSpec` 会作用在**整个内容**上，
 * 而内容是带玻璃材质与圆形阴影的按钮 —— 缩放与淡出会把阴影裁成方块
 * （`AnimatedContent` 的内容层默认按 bounds 裁剪）。
 *
 * 这里的做法：
 * 1. `AnimatedContent` 的进出场设为 **`None`**（不做任何变换），
 *    只用来「同时保留新旧两棵子树」并切换各自的 `EnterExitState`；
 * 2. 用 `transition.animateFloat` 读每个子树自己的可见度（0→1），
 *    再通过 `graphicsLayer { alpha / translationY }` 手动驱动；
 * 3. `graphicsLayer.outsets` 按阴影半径外扩绘制层，
 *    让阴影有地方画，**不会被裁切**；
 * 4. `SizeTransform(clip = false)` 让尺寸变化也不裁剪。
 *
 * ## 动画规格：与 Miuix `GlassActionBar` 同款
 *
 * `GlassActionBar` 的进出场（`GlassMotion.actionBarFade` / `actionBarSlide` 是
 * 包内私有，这里用等价的公开 API 复刻）：
 * - 透明度：`tween(150ms, LinearEasing)`（进场 0→1，退场 1→0）；
 * - 位移：`springOf(0.82f, 0.3f)`，隐藏态偏移 [ACTION_BAR_OFFSET_DP]（15dp）、可见态 0。
 * 两者叠加就是「淡入 + 轻微上浮」，和底部多选操作栏出现/消失的节奏一致。
 *
 * ## 与「标题动画」的分工
 *
 * 标题（String）走 `titleAlpha`（见 `AnimatedTopBarTitle.kt`），
 * 因为 Miuix 的 `GlassTopAppBar.title` 只接受 `String`，没有可组合槽位。
 */
@Composable
fun TopBarStateContent(
    state: Any?,
    modifier: Modifier = Modifier,
    contentAlignment: Alignment = Alignment.Center,
    label: String,
    content: @Composable (Any?) -> Unit,
) {
    val density = LocalDensity.current
    // 按 Regular 阴影（`offsetY = 2, radius = 64`）预留绘制空间
    val shadowOutsets = remember(density) {
        with(density) { glassShadowOutsets(GlassShadows.Regular) }
    }

    AnimatedContent(
        targetState = state,
        modifier = modifier,
        contentAlignment = contentAlignment,
        transitionSpec = {
            (EnterTransition.None togetherWith ExitTransition.None)
                .using(SizeTransform(clip = false))
        },
        label = label,
    ) { active ->
        // 透明度：与 GlassActionBar 的 `actionBarFade` 同款（150ms 线性）
        val opacity = transition.animateFloat(
            transitionSpec = { tween(durationMillis = ACTION_BAR_FADE_MS, easing = LinearEasing) },
            label = "${label}Opacity",
        ) { state -> if (state == EnterExitState.Visible) 1f else 0f }
        // 位移：与 GlassActionBar 的 `actionBarSlide` 同款（springOf(0.82f, 0.3f)）
        val offset = transition.animateFloat(
            transitionSpec = { GlassMotion.springOf(0.82f, 0.3f) },
            label = "${label}Offset",
        ) { state -> if (state == EnterExitState.Visible) 0f else ACTION_BAR_OFFSET_DP }

        Box(
            modifier = Modifier.graphicsLayer {
                val alphaValue = opacity.value.coerceIn(0f, 1f)
                // 与 GlassActionBar 的 graphicsLayer 一致：
                // 动画过程中按 (1 - alpha) 的比例做模糊，淡出前后台更自然。
                val blurPx = ((1f - alphaValue) * ACTION_BAR_BLUR_DP).dp.toPx()
                renderEffect = if (blurPx > 0.5f) {
                    BlurEffect(blurPx, blurPx, TileMode.Decal)
                } else {
                    null
                }
                // 与 GlassActionBar 一致：完全可见时不需要额外绘制空间，动画中用阴影外扩
                outsets = if (alphaValue < 1f) shadowOutsets else LayerOutsets.Zero
                alpha = alphaValue
                // 底部对齐的位移：隐藏态在下、可见态归零，与 GlassActionBar 同款
                translationY = offset.value.dp.toPx()
            },
        ) {
            content(active)
        }
    }
}

/** `GlassActionBar` 的 `actionBarFade`：150ms 线性淡入淡出。 */
private const val ACTION_BAR_FADE_MS = 150

/** `GlassActionBar` 的 `actionBarSlide` 隐藏态位移（对应 `GlassMotion.ACTION_BAR_OFFSET_DP`）。 */
private const val ACTION_BAR_OFFSET_DP = 15f

/** `GlassActionBar` 动画过程中的模糊半径（px，按 1 - alpha 线性缩放）。 */
private const val ACTION_BAR_BLUR_DP = 18f

/**
 * 按阴影参数算出绘制层需要外扩多少。
 *
 * 阴影会向四周扩散 `radius`，再加上 `offsetX/offsetY` 的位移，
 * 每一边取「该方向实际需要的最大距离」。
 *
 * 与 Miuix `popupShadowOutsets` 同一套算法，但这里是**公开**工具：
 * 项目内多处需要用同一份计算，不能各写一遍。
 */
fun glassShadowOutsets(shadow: GlassShadow?): LayerOutsets {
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

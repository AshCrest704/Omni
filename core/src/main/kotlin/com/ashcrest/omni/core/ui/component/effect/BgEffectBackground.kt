// Copyright 2026, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0
//
// 移植自 Miuix 官方示例：
// example/shared/src/commonMain/kotlin/component/effect/BgEffectBackground.kt
//
// ## Omni 侧的适配点（原文件依赖 example 私有工具，不能照抄 import）
//
// 1. `ui.isInDarkTheme()` —— example 读的是自己的 `LocalColorMode` 枚举。
//    Omni 侧改为**从 `MiuixTheme.colorScheme.surface` 的亮度反推**：
//    这是唯一在纯黑、Monet、静态三套配色下都成立的判据（见本文件下方函数）。
// 2. `utils.shouldShowSplitPane()` —— example 用 `LocalWindowInfo` 的容器尺寸 +
//    宽高比做三档判定。Omni 只用两档（手机 / 平板），按 `LocalConfiguration.screenWidthDp >= 600`
//    判定，与项目里 `MainShell` 的宽屏断点保持一致，避免「侧栏出现了但背景还是手机配色」。

package com.ashcrest.omni.core.ui.component.effect

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.floor

/**
 * OS2 / OS3 动态着色器背景（HyperOS 同款色斑）。
 *
 * ## 降级分支（必须保留）
 *
 * `RuntimeShader` 需要 API 33+ 的 AGSL 支持。不支持时**直接退化成普通 `Box`**：
 * 只画 `content`，不铺任何背景 —— 页面自身（`LazyColumn.background`）已经有 surface 底色，
 * 所以视觉上是「没有动态背景的设置页」，而不是白底/黑底。
 *
 * @param dynamicBackground 是否播放颜色循环动画（关掉后仍静态显示色斑）
 * @param isFullSize 色斑铺满整屏（true）还是只铺下半屏（false，Miuix 示例的默认观感）
 * @param isOs3Effect true 用 HyperOS 3 配色，false 用 HyperOS 2
 * @param alpha 背景整体不透明度；**在绘制阶段读取**，滚动驱动它不会触发重组
 * @param bgModifier 施加在着色器层上的修饰符，通常传
 *   `Modifier.layerBackdrop(backdrop)` —— 让上层的 `textureBlur`（logo / 顶栏）能采样到这块动态背景
 */
@Composable
fun BgEffectBackground(
    dynamicBackground: Boolean,
    modifier: Modifier = Modifier,
    bgModifier: Modifier = Modifier,
    isFullSize: Boolean = false,
    effectBackground: Boolean = true,
    isOs3Effect: Boolean = true,
    alpha: () -> Float = { 1f },
    content: @Composable (BoxScope.() -> Unit),
) {
    val shaderSupported = remember { isRuntimeShaderSupported() }
    if (!shaderSupported) {
        // 降级：完全没有 AGSL 的机器上就是普通容器
        Box(modifier = modifier, content = content)
        return
    }
    Box(
        modifier = modifier,
    ) {
        val surface = MiuixTheme.colorScheme.surface
        val deviceType = if (shouldShowSplitPane()) DeviceType.PAD else DeviceType.PHONE
        val isDarkTheme = isInDarkTheme()
        val painter = remember(isOs3Effect) { BgEffectPainter(isOs3Effect) }

        val preset = remember(deviceType, isDarkTheme, isOs3Effect) {
            BgEffectConfig.get(deviceType, isDarkTheme, isOs3Effect)
        }

        val colorStage = remember { Animatable(0f) }

        LaunchedEffect(dynamicBackground, preset) {
            if (!dynamicBackground) return@LaunchedEffect
            val animatesColors = preset.colors1 !== preset.colors2 || preset.colors2 !== preset.colors3
            if (!animatesColors) return@LaunchedEffect

            var targetStage = floor(colorStage.value) + 1f
            while (isActive) {
                // colorInterpPeriod 的单位是「半秒」，乘 500 得到毫秒
                delay((preset.colorInterpPeriod * 500).toLong())
                colorStage.animateTo(
                    targetValue = targetStage,
                    animationSpec = spring(dampingRatio = 0.9f, stiffness = 35f),
                )
                targetStage += 1f
            }
        }

        Spacer(
            modifier = Modifier
                .fillMaxSize()
                .then(bgModifier)
                .bgEffectDraw(
                    painter = painter,
                    preset = preset,
                    deviceType = deviceType,
                    isDarkTheme = isDarkTheme,
                    surface = surface,
                    effectBackground = effectBackground,
                    isFullSize = isFullSize,
                    playing = dynamicBackground,
                    colorStage = { colorStage.value },
                    alpha = alpha,
                ),
        )
        content()
    }
}

/**
 * 当前主题是否为深色（适配 example 的 `ui.isInDarkTheme()`）。
 *
 * 为什么不用 `isSystemInDarkTheme()`：Omni 允许用户强制浅色 / 深色，
 * 系统深浅与界面深浅可以不一致；此时按系统值挑配色会让「深色主题 + 浅色色斑」。
 *
 * 为什么不用 Miuix 的某个 isDark 标志：rc06 没有公开该值。
 * `surface` 的亮度是最稳的替代判据 —— 三套配色（静态 / 纯黑 / Monet）下它都在
 * 0（纯黑）~0.97（浅色）之间，0.5 这条线不会误判。
 */
@Composable
internal fun isInDarkTheme(): Boolean {
    val surface = MiuixTheme.colorScheme.surface
    return remember(surface) { surface.luminance() < 0.5f }
}

/**
 * 是否按平板形态取色斑数据（适配 example 的 `utils.shouldShowSplitPane()`）。
 *
 * 断点 600dp 与项目里宽屏侧栏（`GlassNavigationRail`）一致。
 * `screenWidthDp` 在分屏 / 小窗下就是本应用窗口的宽度，所以窄窗口会自然回落到手机配色。
 */
@Composable
internal fun shouldShowSplitPane(): Boolean {
    val configuration = LocalConfiguration.current
    return configuration.screenWidthDp >= SplitPaneBreakpointDp
}

private const val SplitPaneBreakpointDp = 600

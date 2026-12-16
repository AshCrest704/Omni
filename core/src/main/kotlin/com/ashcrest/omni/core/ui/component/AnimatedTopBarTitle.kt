package com.ashcrest.omni.core.ui.component

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import top.yukonga.miuix.kmp.glass.GlassMotion

/**
 * 顶栏标题的过渡状态。
 *
 * ## 为什么用 `titleAlpha` 而不是 `AnimatedContent`
 *
 * Miuix `GlassTopAppBar` 的 `title` 参数类型是 `String`（0.9.5-rc06 的 AAR 里
 * 两个重载都只有 `String` 版本），没有可组合标题槽位，无法直接在标题位置放
 * `AnimatedContent`。
 *
 * 它暴露的标题外观旋钮只有 `titleAlpha: () -> Float`。所以这里用
 * 「先淡出 → 换文本 → 再淡入」实现真正的过渡，时长取 Miuix 的
 * `GlassMotion.fadeIn()`（80ms）/`fadeOut()`（150ms）—— 与顶栏右侧功能按钮
 * 切换用的是同一套规格。
 *
 * 调用方把返回的 alpha 与 `LocalTopAppBarTitleAlpha.current()` 相乘传入
 * `titleAlpha`，这样侧栏收起时的标题淡出逻辑不受影响。
 */
@Composable
fun rememberAnimatedTopBarTitle(target: String): Pair<String, () -> Float> {
    var displayed by remember { mutableStateOf(target) }
    val alpha = remember { Animatable(1f) }

    LaunchedEffect(target) {
        if (target == displayed) return@LaunchedEffect
        // 旧标题先淡出，再替换文本、新标题淡入。
        alpha.animateTo(0f, GlassMotion.fadeOut())
        displayed = target
        alpha.animateTo(1f, GlassMotion.fadeIn())
    }

    return displayed to { alpha.value }
}

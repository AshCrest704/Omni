package com.ashcrest.omni.core.ui.component

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import top.yukonga.miuix.kmp.glass.GlassMotion

/**
 * 顶栏标题的过渡状态。
 *
 * ## 为什么用 `titleAlpha` 而不是 `AnimatedContent`
 *
 * Miuix `GlassTopAppBar` 的 `title` 参数类型是 `String`（0.9.5-rc06 的 AAR 里
 * 两个重载都只有 `String` 版本），没有可组合标题槽位，无法直接在标题位置放
 * `AnimatedContent`。它暴露的标题外观旋钮只有 `titleAlpha: () -> Float`。
 *
 * 所以这里用「先淡出 → 换文本 → 再淡入」实现过渡，时长取 Miuix 的
 * `GlassMotion.fadeOut()`（150ms）/`fadeIn()`（80ms）—— 与顶栏右侧功能按钮
 * 切换用的是同一套规格。
 *
 * ## 关键：只有「阶段」变化才播动画，数量变化直接替换
 *
 * 多选态标题是「已选择 X 项」，每勾选一项就变一次。若每次变化都播淡出淡入，
 * 连续勾选时标题会持续闪烁。
 *
 * 所以用 [animateOn] 显式指定「什么变化才播动画」：
 * - 页面传 `selectionMode`（是否处于多选态）；
 * - 普通态 ↔ 多选态：`animateOn` 翻转 → 播过渡；
 * - 多选态内 1 → 2 → 3 项：`animateOn` 不变 → 文本直接替换，无动画。
 *
 * ## 为什么必须用 `rememberUpdatedState`
 *
 * `snapshotFlow` 的 lambda 在 `LaunchedEffect(Unit)` 里只创建一次，
 * 会**捕获创建时的参数值**。若直接读 `animateOn` / `target`，
 * 后续重组传入的新值它看不到 —— 表现就是「标题永远不跟着变」。
 * 用 [rememberUpdatedState] 包一层，lambda 内读到的是最新值。
 *
 * @param target 当前应显示的标题文本
 * @param animateOn 只有该值的**变化**会触发过渡动画
 */
@Composable
fun rememberAnimatedTopBarTitle(
    target: String,
    animateOn: Any?,
): Pair<String, () -> Float> {
    val displayed = remember { mutableStateOf(target) }
    val alpha = remember { Animatable(1f) }

    // 包装成 state，让 LaunchedEffect(Unit) 内的 lambda 读到最新值
    val latestTarget by rememberUpdatedState(target)
    val latestKey by rememberUpdatedState(animateOn)

    // 上一次性阶段 key：首次记录，之后用于判断「阶段是否真的切换」
    val lastKey = remember { mutableStateOf(animateOn) }

    LaunchedEffect(Unit) {
        snapshotFlow { latestKey to latestTarget }.collect { (key, text) ->
            val prevKey = lastKey.value
            lastKey.value = key
            if (key != prevKey) {
                // 阶段切换（进入 / 退出多选）：淡出 → 换字 → 淡入
                alpha.animateTo(0f, GlassMotion.fadeOut())
                displayed.value = text
                alpha.animateTo(1f, GlassMotion.fadeIn())
            } else {
                // 同阶段内文本变化（勾选数量 +1 / -1）：直接替换，不播动画
                displayed.value = text
            }
        }
    }

    return displayed.value to { alpha.value }
}

/**
 * 多选页的顶栏标题：普通态显示 [baseTitle]；多选态显示「已选择 N 项」，
 * 一项没选时显示「请选择项目」。
 *
 * 只有进入 / 退出多选时才播淡出淡入过渡，多选态内数量变化直接替换文本。
 */
@Composable
fun rememberSelectionTopBarTitle(
    baseTitle: String,
    selectionMode: Boolean,
    selectedCount: Int,
): Pair<String, () -> Float> {
    val target = when {
        !selectionMode -> baseTitle
        selectedCount == 0 -> "请选择项目"
        else -> "已选择 $selectedCount 项"
    }
    return rememberAnimatedTopBarTitle(target, animateOn = selectionMode)
}

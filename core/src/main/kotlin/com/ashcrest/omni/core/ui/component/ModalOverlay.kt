package com.ashcrest.omni.core.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * 「二级页当前有模态浮层打开」的应用级标志。
 *
 * ## 为什么需要它
 *
 * 二级页的**横移返回手势**由 `NavDisplay` 的 `swipeDismiss` 控制，
 * 而那个值是在 `entry<Route>(swipeDismiss = …)` 注册时**一次性给定**的，
 * 页面内部拿不到、也改不了。
 *
 * 于是出现一个问题：下载页打开 More 菜单（或删除确认弹窗）后，
 * 用户手指在菜单上横向一划，`NavDisplay` 仍然把整页往右拖 ——
 * 菜单悬在原地、页面却开始返回，观感就是「菜单开着还能横滑返回」。
 *
 * 这个标志把「浮层是否打开」从页面内部**上报**到外壳：
 * 页面在浮层打开时调 [ModalOverlayHost]，外壳读 [LocalModalOverlay] 决定
 * 要不要禁掉 `swipeDismiss`。
 *
 * ## 用法
 *
 * ```kotlin
 * // 外壳：浮层打开时禁用横滑返回
 * val modalOpen = LocalModalOverlay.current?.count ?: 0
 * val swipe = if (edgeBackGesture && modalOpen == 0) LeftToRight else None
 *
 * // 页面：把浮层状态同步上去
 * ModalOverlayHost(active = moreMenuOpen || deleteDialogOpen)
 * ```
 *
 * 用**计数**而不是布尔：同一页面可能有多个浮层同时/交替存在，
 * 布尔会让「A 关闭、B 仍开着」时误判成已全部关闭。
 */
@Stable
class ModalOverlayState {

    /**
     * 已获得但未释放的 token 集合。
     *
     * 用**集合 + token** 而不是整数计数：整数在「漏一次 release」或
     * 「重复 release」时会永久失衡，而集合天然幂等 —— 同一个 token
     * 释放两次只会被忽略，不会把别人的名额一起减掉。
     */
    private val tokens = LinkedHashSet<Long>()
    private var nextToken = 0L

    /**
     * 当前处于打开状态的模态浮层数量（0 = 无浮层，允许横滑返回）。
     *
     * 用 `mutableIntStateOf` 持有，供外壳在组合外读取并驱动重组。
     */
    var count by mutableIntStateOf(0)
        private set

    internal fun acquire(): Long {
        val token = nextToken++
        tokens.add(token)
        count = tokens.size
        return token
    }

    internal fun release(token: Long) {
        if (tokens.remove(token)) count = tokens.size
    }
}

/**
 * 向最近的外壳上报「本页浮层状态」。为 `null` 时表示外壳不支持（页面独立预览等），
 * 此时 [ModalOverlayHost] 退化为空操作。
 */
val LocalModalOverlay = staticCompositionLocalOf<ModalOverlayState?> { null }

/**
 * 由**外壳**（`MainActivity` 的 `NavDisplay` 外层）提供一份状态容器。
 */
@Composable
fun ModalOverlayProvider(content: @Composable () -> Unit) {
    val state = remember { ModalOverlayState() }
    androidx.compose.runtime.CompositionLocalProvider(
        LocalModalOverlay provides state,
        content = content,
    )
}

/**
 * 由**页面**调用：把「当前是否有模态浮层」同步给外壳。
 *
 * 只在 `active` 变化时增减计数，`onDispose` 会兜底释放
 * （页面被销毁时不至于把计数永久留在 1）。
 */
@Composable
fun ModalOverlayHost(active: Boolean) {
    val state = LocalModalOverlay.current ?: return
    // ## 用 token 而不是布尔增减
    //
    // 早期实现 `if (active) acquire(); onDispose { if (active) release() }` ——
    // 依赖「acquire 与 release 严格配对」。但只要写错了 key、或者在
    // `active` 快速翻转时漏了一次 dispose，计数就会**永久停在 >0**，
    // 外壳据此把 `swipeDismiss` 一直算成 `None`，
    // 结果就是「全局返回手势突然不能用」（用户多次反馈的症状）。
    //
    // 现在每次 `active` 为 true 都生成一个 token，dispose 时按 token 移除。
    // 即使漏了某次 dispose，也不会让某个无关的 token 被重复释放。
    DisposableEffect(state, active) {
        if (active) {
            val token = state.acquire()
            onDispose { state.release(token) }
        } else {
            onDispose { }
        }
    }
}
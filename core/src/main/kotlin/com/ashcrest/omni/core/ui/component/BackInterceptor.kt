package com.ashcrest.omni.core.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * 「页面优先处理返回」的登记处。
 *
 * ## 为什么需要它
 *
 * 二级页有**两条**返回路径，控制权都在外壳、页面拿不到：
 *
 * | 路径 | 处理方 |
 * |---|---|
 * | 系统返回键 / 预测性返回 | 页面可注册 `NavigationBackHandler` |
 * | **边缘横滑返回** | `NavDisplay` 的 `navSwipeDismiss` 直接调 `onBack()` |
 *
 * 第二条**绕过所有 `NavigationBackHandler`** —— `NavDisplay` 在手势 `onCommit`
 * 里直接调用它构造时拿到的 `onBack`。所以「多选态横滑应当取消选择」这件事，
 * 页面自己做不到。
 *
 * 这个登记处把「页面是否要拦截返回」上报给外壳，外壳的 `onBack` 先问
 * [consume]，被消费就不出栈。
 */
@Stable
class BackInterceptorState {

    /** 当前页面的拦截器；返回 true 表示已消费这次返回 */
    internal var handler: (() -> Boolean)? = null

    /**
     * 询问当前页面是否消费这次返回。
     *
     * @return `true` 已消费（不要出栈）；`false` 交还外壳正常返回
     */
    fun consume(): Boolean = handler?.invoke() ?: false
}

/** 由外壳提供；为 `null` 时页面独立预览，[BackInterceptorHost] 退化为空操作。 */
val LocalBackInterceptor = staticCompositionLocalOf<BackInterceptorState?> { null }

/**
 * 由**页面**调用：登记「返回时我想先处理」。
 *
 * [onBack] 通过 `rememberUpdatedState` 始终取最新闭包，
 * 因此能读到当前的多选 / 弹窗状态，而不是首次组合时的旧值。
 */
@Composable
fun BackInterceptorHost(onBack: () -> Boolean) {
    val state = LocalBackInterceptor.current ?: return
    val latest = rememberUpdatedState(onBack)
    DisposableEffect(state) {
        state.handler = { latest.value() }
        onDispose { state.handler = null }
    }
}

/** 外壳用：记住一份登记处 */
@Composable
fun rememberBackInterceptorState(): BackInterceptorState = remember { BackInterceptorState() }
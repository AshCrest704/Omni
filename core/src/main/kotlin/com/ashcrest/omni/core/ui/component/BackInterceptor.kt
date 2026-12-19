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
 * 里直接调用它构造时拿到的 `onBack`。
 *
 * ## 关键：用「栈」而不是单一 handler
 *
 * 早期实现只存一个 `handler` 字段。`NavDisplay` 切换页面时，
 * 新页面的 `DisposableEffect` 先执行、旧页面的 `onDispose` 后执行 ——
 * 结果**新页面的 handler 被旧页面的清理逻辑抹掉**，外壳从此拦不到任何东西。
 * 表现为「返回手势整体失灵、点了没反应」。
 *
 * 现在用有序栈：每个页面 push 自己的一条，`onDispose` 只移除**自己那条**，
 * 与顺序无关。消费时从栈顶往下问，第一个返回 true 的生效。
 */
@Stable
class BackInterceptorState {

    /**
     * 登记栈。用 `LinkedHashMap` 保证「后注册的优先级更高」，
     * key 是自增 token，value 是「是否消费这次返回」。
     */
    private val handlers = LinkedHashMap<Long, () -> Boolean>()
    private var nextToken = 0L

    /** 登记一条，返回移除用的 token */
    internal fun register(block: () -> Boolean): Long {
        val token = nextToken++
        handlers[token] = block
        return token
    }

    /** 只移除自己那条 —— 不会误删别的页面 */
    internal fun unregister(token: Long) {
        handlers.remove(token)
    }

    /**
     * 询问当前页面是否消费这次返回。
     *
     * 从**最后注册**的面开始问（最上层页面优先）。
     *
     * @return `true` 已消费（不要出栈）；`false` 交还外壳正常返回
     */
    fun consume(): Boolean {
        // 复制一份再遍历：handler 内部可能触发重组、改动这个表
        val snapshot = handlers.values.toList()
        for (i in snapshot.indices.reversed()) {
            if (runCatching { snapshot[i].invoke() }.getOrDefault(false)) return true
        }
        return false
    }

    /** 是否有页面登记了拦截（供调试 / 测试） */
    val size: Int get() = handlers.size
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
        val token = state.register { latest.value() }
        onDispose { state.unregister(token) }
    }
}

/** 外壳用：记住一份登记处 */
@Composable
fun rememberBackInterceptorState(): BackInterceptorState = remember { BackInterceptorState() }

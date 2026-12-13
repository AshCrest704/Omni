package com.ashcrest.omni.core.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import kotlinx.coroutines.flow.distinctUntilChanged
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.utils.overScrollVertical as miuixOverScrollVertical

/**
 * 把 Miuix 的过滚位移**回写**到 [ScrollBehavior.state]。
 *
 * ## 这是「上滑不触发悬浮控件」的另一个根因，容易被漏掉
 *
 * `TopAppBarState.overscrollOffset` 只是**一个普通字段**，Miuix 不会自动写它 ——
 * 官方文档明确要求调用方自己从 `overScrollVertical(onOffsetChanged = ...)` 灌进去
 * （`bars-scroll-and-navigation.md` 的 Topology B，Mishka 的
 * `Modifier.overScrollVertical(scrollBehavior)` 就是这个作用）。
 *
 * 本项目此前所有页面都写成 `.overScrollVertical()`（**不传回调**），
 * 于是 `state.overscrollOffset` **恒为 0f**：
 * - 上一版的 `overscrollOffset != 0f` 条件永远不成立；
 * - 换成语义正确的 `overscrollOffset < -1f` 也一样不成立；
 * - 只有「内容真的能滚动」时的 `contentOffset < -1f` 生效 ——
 *   这正是用户说的「解析一条视频后长度够了，再往上滑就可以触发」。
 *
 * 所以修复分两步，缺一不可：**先回写**（本函数），**再判定**（[rememberIsContentScrolled]）。
 *
 * ## 符号约定（rc06 源码核实）
 *
 * `OverscrollNode.applyDrag(delta)` 里 `delta` 就是 `onPostScroll` 的 `available.y`，
 * 手指上滑 → `available.y < 0` → `offset < 0`。所以：
 * - **负值** = 向上过滚（手指上滑越过边界）→ 触发悬浮
 * - **正值** = 顶部下拉过滚（下拉刷新方向）→ 视为回到静止态
 */
fun Modifier.overScrollVertical(scrollBehavior: ScrollBehavior): Modifier {
    val state = scrollBehavior.state
    return this.miuixOverScrollVertical(
        onOffsetChanged = { offset -> state.overscrollOffset = offset },
    )
}

/**
 * 顶栏「控件已浮起」判定：**Mishka 同款阈值 + 粘滞语义**。
 *
 * ## 上一版为什么看不到悬浮玻璃
 *
 * 上一版写的是 `contentOffset < -1f || overscrollOffset != 0f`，两个条件在
 * 「内容不足一屏」的页面上都撑不住：
 *
 * - `contentOffset < -1f` 需要列表**真的能滚动**。内容不够一屏时它恒为 0，
 *   永远不成立（`listState.canScrollBackward` 同理，甚至更早失效）。
 * - `overscrollOffset != 0f` 在**当时**恒不成立 —— 因为页面根本没把过滚位移
 *   回写进 `scrollBehavior.state`（见 [overScrollVertical]）。即使回写了，
 *   它也只在过滚瞬间成立，松手回弹就归零，肉眼只看到「闪一下」。
 *
 * Mishka 的 `AdaptiveTopAppBar` 用的是 `overscrollOffset < -1f`（**负值**才是向上过滚，
 * `!= 0f` 会把下拉过滚也算进去）。这里对齐它，并额外补上**粘滞**：
 * 过滚触发后把状态**记住**，而不是跟着手指回弹一起归零。
 *
 * ## 粘滞的复位条件
 *
 * | 事件 | 处理 | 理由 |
 * | --- | --- | --- |
 * | `overscrollOffset < -1f`（向上过滚） | `sticky = true` | 核心触发点：内容不足一屏时唯一能感知到的「上滑」信号 |
 * | `overscrollOffset > 1f`（顶部下拉过滚） | `sticky = false` | 用户明确在往回拉，语义上就是「回到静止态」 |
 * | `contentOffset` 由 `< -1f` 回到 `>= -1f` | `sticky = false` | **长列表**场景：滚回顶部时按钮必须归位，否则会一直浮着 |
 *
 * 第三条用「本次是否真的滚动过内容」（`sawContentScroll`）来限定，
 * 因此**不会**误伤短页面：短页面的 `contentOffset` 从来没到过 `-1f` 以下，
 * 这条复位分支不会执行，粘滞状态得以保留 —— 这正是「即使页面没有内容，
 * 上滑一下也能一直看到悬浮控件」的实现方式。
 *
 * ## 为什么不直接在这层读 `contentOffset` 做判定
 *
 * `contentOffset` / `overscrollOffset` 是 `mutableFloatStateOf`，滚动时**每帧**都在变。
 * 在组合阶段读它们（上一版的写法）会让整页（含列表）逐帧重组；
 * `computedStateOf` 也一样，只是把逐帧读取换了个地方。这里改成在
 * [snapshotFlow] 里读、`distinctUntilChanged` 后**只在布尔翻转时**写一次
 * [mutableStateOf]，页面在一次滚动手势里最多重组 2 次。
 *
 * 返回的是一个稳定 `Boolean`，直接喂给 `GlassTopAppBar(isContentScrolled = ...)`。
 */
@Composable
fun rememberIsContentScrolled(scrollBehavior: ScrollBehavior): Boolean {
    val state = scrollBehavior.state
    val floating = remember(scrollBehavior) { mutableStateOf(false) }

    LaunchedEffect(scrollBehavior) {
        // 过滚粘滞：一次向上过滚之后保持，直到复位条件成立
        var sticky = false
        // 本次「浮起」期间是否真的把内容滚动过（用于区分长列表 / 短页面）
        var sawContentScroll = false

        snapshotFlow {
            ScrollSignal(
                // 向上滚动过（第一项被顶出视口）
                contentScrolled = state.contentOffset < -1f,
                // 向上过滚（手指上滑越过边界）— 负值，不能用 != 0f
                overscrollUp = state.overscrollOffset < -1f,
                // 顶部下拉过滚 — 用户想回到静止态
                overscrollDown = state.overscrollOffset > 1f,
            )
        }
            .distinctUntilChanged()
            .collect { signal ->
                if (signal.overscrollUp) sticky = true
                if (signal.overscrollDown) sticky = false

                if (signal.contentScrolled) {
                    sawContentScroll = true
                } else if (sawContentScroll) {
                    // 内容滚回顶部：撤销粘滞（短页面走不到这里，见上文）
                    sawContentScroll = false
                    sticky = false
                }

                floating.value = signal.contentScrolled || sticky
            }
    }

    return floating.value
}

/** 三个布尔合成一个可比较的帧信号，避免 `snapshotFlow` 每帧都向下游发射。 */
private data class ScrollSignal(
    val contentScrolled: Boolean,
    val overscrollUp: Boolean,
    val overscrollDown: Boolean,
)

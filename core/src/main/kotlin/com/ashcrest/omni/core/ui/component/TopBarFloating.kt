package com.ashcrest.omni.core.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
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
 * 顶栏「控件已浮起」判定：**直接反映当前滚动位置 + 过滚方向**，不再使用一次性粘滞布尔。
 *
 * ## 上一版为什么「下滑回原位仍保持悬浮」（用户报的 bug）
 *
 * 上一版用了一个粘滞变量 `sticky`，只有 `sawContentScroll == true`（即
 * `contentOffset` 曾低于 `-1f`）时才在回顶时把 `sticky` 清掉。
 * 而**短页面**（内容不足一屏，比如空下载列表、只有一张输入卡的首页）的
 * `contentOffset` 永远是 `0f`，从来不会低于 `-1f` —— 于是 `sawContentScroll`
 * 恒为 false，复位分支永远不执行：用户上滑一次浮起后，**再怎么下滑回原位也落不下来**。
 *
 * 根因不是阈值大小，而是**语义错了**：`sticky` 记住的是「曾经上滑过」，
 * 而用户要的是「现在是否还在原位」。把历史状态当成了当前状态。
 *
 * ## 现在的语义（对齐 HyperOS / GlassIconButton「滚到顶栏下面才浮起」）
 *
 * | 信号 | 含义 | 处理 |
 * | --- | --- | --- |
 * | `contentOffset < -1f` | 内容真的滚到顶栏下方了（长列表） | 立即浮起 |
 * | `overscrollOffset < -4f` | 向上过滚（短页面唯一能感知的上滑） | 立即浮起 |
 * | `overscrollOffset > +2f` | 顶部下拉过滚 —— 用户已经把内容拉回原位并继续下拉 | **立即落下**（这就是用户要的「下滑回原位」） |
 * | 向上过滚结束且内容仍未滚动 | 松手后的弹簧回弹 | 保持 [ReleaseHoldMillis] 再按**当前真实位置**回落，避免回弹瞬间闪一下 |
 *
 * 这里没有「粘滞」：浮起状态**永远**可以在下一次滚动位置变化时被撤销。
 * 短页面上滑会浮起，下滑回原位（过滚变正）立刻落下；长列表滚回顶部也立刻落下。
 *
 * ## 迟滞（hysteresis）
 *
 * 浮起进入阈值是 `-4px`、退出阈值是 `-1px`，中间 `(-4, -1)` 是死区：
 * 状态在死区内保持原值。这样手指轻微抖动、弹簧越过零点时的 ±1px 噪声
 * 不会让玻璃材质反复开关。
 *
 * ## 性能
 *
 * `snapshotFlow` 里读 `contentOffset` / `overscrollOffset` 这两个
 * `mutableFloatStateOf`，但只在**三个布尔信号翻转**时向下游发射（`distinctUntilChanged`），
 * 组合层只在浮起布尔真正翻转时重组一次，滚动过程中不会逐帧重组整页。
 *
 * 返回的是一个稳定 `Boolean`，直接喂给 `GlassTopAppBar(isContentScrolled = ...)`。
 */
@Composable
fun rememberIsContentScrolled(scrollBehavior: ScrollBehavior): Boolean {
    val state = scrollBehavior.state
    val floating = remember(scrollBehavior) { mutableStateOf(false) }

    LaunchedEffect(scrollBehavior) {
        // 迟滞用的内部状态：不是组合状态，只在 snapshotFlow 内部翻转
        var overScrollUp = false
        // 松手回弹的短时保持任务
        var holdJob: Job? = null

        fun cancelHold() {
            holdJob?.cancel()
            holdJob = null
        }

        var previous = ScrollSignal(contentScrolled = false, overScrollUp = false, pullDown = false)

        snapshotFlow {
            val overscroll = state.overscrollOffset
            // 迟滞：进入需要 -4px，退出只需回到 -1px，中间死区保持
            if (!overScrollUp) {
                if (overscroll < -OverScrollEnterPx) overScrollUp = true
            } else {
                if (overscroll > -OverScrollExitPx) overScrollUp = false
            }
            ScrollSignal(
                // 内容真的被滚到顶栏下方（长列表）
                contentScrolled = state.contentOffset < -1f,
                overScrollUp = overScrollUp,
                // 顶部下拉过滚：用户已经把内容拉回原位并继续往回拉
                pullDown = overscroll > PullDownPx,
            )
        }
            .distinctUntilChanged()
            .collect { signal ->
                val wasScrolled = previous.contentScrolled
                val wasOverscroll = previous.overScrollUp
                previous = signal

                when {
                    // 1. 内容确实滚过 → 浮起，并撤销待执行的回落
                    //
                    // ## 为什么不能只看 `overScrollUp`（用户反馈的误触发）
                    //
                    // 短列表（转换记录只有一两张卡）时内容不足一屏，`contentOffset`
                    // 恒为 0（没有可滚动余量）。用户手指在列表上滑一下就会产生
                    // overscroll，但**内容根本没被滚动** —— 顶栏却浮起并叠加
                    // 渐进式模糊，观感就是「卡片和顶部太近，把模糊顶上来了」。
                    //
                    // 所以这里的判据只保留 `contentScrolled`：
                    // - **短列表**：`contentOffset` 永远是 0 → 条件不成立 → 不误触；
                    // - **长列表**：用户上滑时 `contentOffset` 会立刻变负 → 正常浮起，
                    //   时序上比 overscroll 更早，不会漏触发。
                    //
                    // 换句话说 `overScrollUp` 在「内容已滚到底继续拉」时才需要，
                    // 而那种场景 `contentScrolled` 早已为 true，无需单独判断。
                    signal.contentScrolled -> {
                        cancelHold()
                        floating.value = true
                    }

                    // 2. 用户下拉回原位 → 立即落下（用户报的 bug 就在这里被修正）
                    signal.pullDown -> {
                        cancelHold()
                        floating.value = false
                    }

                    // 3. 刚刚结束「向上过滚」（松手弹簧回弹）→ 短时保持，避免闪一下
                    wasOverscroll && !wasScrolled && floating.value -> {
                        if (holdJob == null) {
                            holdJob = launch {
                                delay(ReleaseHoldMillis)
                                holdJob = null
                                // 保持窗口结束：按**当前真实位置**决定，而不是无条件下落
                                if (state.overscrollOffset > -OverScrollExitPx && state.contentOffset >= -1f) {
                                    floating.value = false
                                }
                            }
                        }
                    }

                    // 4. 长列表滚回顶部 → 立即落下（不等保持窗口）
                    wasScrolled -> {
                        cancelHold()
                        floating.value = false
                    }

                    // 5. 其余情况（含从未浮起）保持现状
                    else -> Unit
                }
            }
    }

    return floating.value
}

/** 向上过滚的**进入**阈值（像素，阻尼后的位移）：超过它才浮起。 */
private const val OverScrollEnterPx = 4f

/** 向上过滚的**退出**阈值（像素）：回到它以内就退出过滚态，与进入阈值形成迟滞死区。 */
private const val OverScrollExitPx = 1f

/** 顶部下拉过滚阈值：超过它视为「已回到原位并继续下拉」，立即落下。 */
private const val PullDownPx = 2f

/**
 * 松手回弹的短时保持时长。
 *
 * 手指抬起后 Miuix 的 `SpringEngine` 会把 `overscrollOffset` 弹回 0，
 * 这段时间内容仍在动，按钮必须还浮着，否则会「闪一下」。
 * 250ms 覆盖绝大多数回弹，又短到用户下滑回原位时不会觉得「赖着不走」。
 */
private const val ReleaseHoldMillis = 250L

/** 三个布尔合成一个可比较的帧信号，避免 `snapshotFlow` 每帧都向下游发射。 */
private data class ScrollSignal(
    val contentScrolled: Boolean,
    val overScrollUp: Boolean,
    val pullDown: Boolean,
)

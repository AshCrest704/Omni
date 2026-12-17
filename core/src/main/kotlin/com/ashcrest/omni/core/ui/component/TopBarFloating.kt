package com.ashcrest.omni.core.ui.component

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.utils.overScrollVertical as miuixOverScrollVertical

/**
 * 把 Miuix 的过滚位移回写到 [ScrollBehavior.state]。
 *
 * Miuix 的 `TopAppBarState.overscrollOffset` 不会自己更新，必须由页面从
 * `overScrollVertical(onOffsetChanged = ...)` 回写，否则 `GlassTopAppBar`
 * 内部的过滚判定（`overscrollOffset < -1f`）永远不成立。
 */
fun Modifier.overScrollVertical(scrollBehavior: ScrollBehavior): Modifier {
    val state = scrollBehavior.state
    return this.miuixOverScrollVertical(
        onOffsetChanged = { offset -> state.overscrollOffset = offset },
    )
}

/**
 * 顶栏按钮是否处于「浮起」状态。
 *
 * ## 用 `LazyListState.canScrollBackward`，不要用 `contentOffset`
 *
 * `TopAppBarState.contentOffset` 是 Miuix 滚动行为累加出来的值，在
 * **内容只比一屏高一点点**的页面上会失真：实测转换页只能滚 9px，
 * 上滑后 `contentOffset = -9f`，下滑回到顶部时它仍停在 `-9f`
 * （滚动被顶部栏展开消耗掉了，没有回写到这个累加值）。
 * 若拿它做浮起判定，按钮就永远不落下来。
 *
 * `canScrollBackward` 是列表**当前真实位置**的派生值：在顶部为 false，
 * 只要还能往上滚就是 true。Miuix 文档也建议用它作为
 * `GlassTopAppBar(isContentScrolled = ...)` 的参数。
 *
 * @param listState 当前页面滚动列表的状态
 */
@Composable
fun rememberIsContentScrolled(listState: LazyListState): Boolean {
    val scrolled by remember(listState) {
        derivedStateOf { listState.canScrollBackward }
    }
    return scrolled
}

/**
 * 兼容旧调用：仍接收 `ScrollBehavior` 的页面在未传列表状态时退回
 * `contentOffset` 判定（不推荐，内容只比一屏高一点时会失真）。
 */
@Composable
fun rememberIsContentScrolled(
    scrollBehavior: ScrollBehavior,
    listState: LazyListState? = null,
): Boolean {
    val scrolled by remember(scrollBehavior, listState) {
        derivedStateOf {
            if (listState != null) {
                listState.canScrollBackward
            } else {
                scrollBehavior.state.contentOffset < -1f
            }
        }
    }
    return scrolled
}

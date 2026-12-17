package com.ashcrest.omni.core.ui.component

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.computedStateOf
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
 * 顶栏按钮是否处于「浮起」状态（内容是否压在顶栏下方）。
 *
 * 与 Miuix 官方 `GlassPage` 示例的 `contentUnderTopBar` 完全一致：
 *
 * ```kotlin
 * val contentUnderTopBar = remember(listState, scrollBehavior) {
 *     computedStateOf {
 *         listState.canScrollBackward || scrollBehavior.state.overscrollOffset < -1f
 *     }
 * }
 * ```
 *
 * - `listState.canScrollBackward`：列表**当前真实位置**还能否向上滚 ——
 *   滚回顶部立刻为 false，不会像累加型 `contentOffset` 在短列表上失真；
 * - `overscrollOffset < -1f`：到底后继续上拉的即时反馈，松手回弹后归零。
 */
@Composable
fun rememberIsContentScrolled(
    scrollBehavior: ScrollBehavior,
    listState: LazyListState,
): Boolean {
    val scrolled by remember(scrollBehavior, listState) {
        computedStateOf {
            listState.canScrollBackward || scrollBehavior.state.overscrollOffset < -1f
        }
    }
    return scrolled
}

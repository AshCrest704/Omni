package com.ashcrest.omni.core.ui.component

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.flow.first
import kotlin.math.abs
import top.yukonga.miuix.kmp.basic.ScrollBehavior

/**
 * 把 Miuix 顶栏的滚动状态对齐到 LazyList 当前的实际位置。
 *
 * ## 为什么需要
 *
 * Miuix `GlassTopAppBar` 的折叠进度（`ScrollBehavior.state.heightOffset`）**只会**
 * 被 nestedScroll 回调驱动 —— 也就是只有「用户手指滚动」时才会更新。
 * 但列表位置还会因为别的原因变化，而这时候不会 dispatch nestedScroll：
 *
 * - 排序 / 过滤重排后 `LazyColumn` 按 key 锚定，首个可见项被拉到新顺序里的位置；
 * - 从二级页返回、或列表内容被插入新项时，`rememberLazyListState` 恢复了滚动位置；
 * - 这些情况下 `ScrollBehavior` 还是旧值（常见是展开态 0）→ 顶栏大标题照画、
 *   内容却已经滚到下面 → 「大标题压在内容上、没有渐进式模糊」。
 *
 * 在布局完成后调用本函数（[trigger] 变化时重新对齐）：
 * - 列表还能往上滚（`canScrollBackward`）→ 顶栏收起（`heightOffset = heightOffsetLimit`）；
 * - 否则 → 顶栏展开（0）。
 *
 * 只做「失配时的纠正」：如果当前 `heightOffset` 已经和目标一致，则什么都不做，
 * 不会干扰用户滚动过程中的渐进折叠动画。
 *
 * @param trigger 触发重新对齐的键（如排序/过滤条件、内容版本号）
 */
@Composable
fun rememberTopBarScrollSync(
    scrollBehavior: ScrollBehavior,
    listState: LazyListState,
    trigger: Any? = Unit,
) {
    LaunchedEffect(scrollBehavior, listState, trigger) {
        val state = scrollBehavior.state
        // 顶栏 onSizeChanged 之后才知道 heightOffsetLimit（初始是 -Float.MAX_VALUE）
        if (!isUsableOffsetLimit(state.heightOffsetLimit)) {
            snapshotFlow { state.heightOffsetLimit }.first(::isUsableOffsetLimit)
        }
        // 等这一轮的布局落定（重排 / key 锚定 / 恢复滚动位置都发生在接下来的帧里）
        withFrameNanos { }
        withFrameNanos { }
        val target = if (listState.canScrollBackward) state.heightOffsetLimit else 0f
        if (abs(state.heightOffset - target) > 1f) {
            state.heightOffset = target
            state.contentOffset = if (target != 0f) target else 0f
            state.overscrollOffset = 0f
        }
    }
}

private fun isUsableOffsetLimit(limit: Float): Boolean =
    limit.isFinite() && limit > -1_000_000f

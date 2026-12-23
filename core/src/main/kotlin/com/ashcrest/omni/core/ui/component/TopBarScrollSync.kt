package com.ashcrest.omni.core.ui.component

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.glass.GlassMotion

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
 * 不会干扰用户滚动过程中的渐进折叠动画；失配时用 Miuix 顶栏自己的弹簧
 * （`GlassMotion.barCollapse` / `barExpand`）平滑过渡，不再瞬间赋值，
 * 用户一旦开始滚动就取消动画、交还 nestedScroll。
 *
 * @param trigger 触发重新对齐的键（如排序/过滤条件、内容版本号）
 * @param expandWhenAtTop 列表已回顶时是否要强制展开顶栏。
 *   TransferScreen 传 false：用户在短列表上手动拖动把顶栏收起后，切到别的 Tab 再回来
 *   应保持收起样式，不应被这里的自动展开改回去。
 */
@Composable
fun rememberTopBarScrollSync(
    scrollBehavior: ScrollBehavior,
    listState: LazyListState,
    trigger: Any? = Unit,
    expandWhenAtTop: Boolean = true,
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
        val target = when {
            listState.canScrollBackward -> state.heightOffsetLimit
            expandWhenAtTop -> 0f
            // 列表不可回滚时保持当前折叠程度（不强行把用户收起的顶栏展开）
            else -> state.heightOffset
        }
        if (abs(state.heightOffset - target) <= 1f) return@LaunchedEffect

        // 直接赋值会让顶栏在切页 / 过滤后「瞬移」（标题、渐进模糊、按钮浮起一起跳）。
        // 用 Miuix 的顶栏展开 / 收起弹簧把 heightOffset 平滑过渡到目标
        // （barCollapse / barExpand 就是 Miuix 为顶栏准备的两种手感），
        // contentOffset 同步过渡（它决定 isContentScrolled 的浮起判定与 overlappedFraction）。
        // 用户开始拖动列表时立刻取消动画，把控制权还给 nestedScroll ——
        // 否则动画会和用户滚动抢同一个 heightOffset。
        val spec = if (target != 0f) GlassMotion.barCollapse<Float>() else GlassMotion.barExpand<Float>()
        state.overscrollOffset = 0f
        val height = Animatable(state.heightOffset)
        val content = Animatable(state.contentOffset)
        coroutineScope {
            val heightJob = launch { height.animateTo(target, spec) { state.heightOffset = value } }
            val contentJob = launch { content.animateTo(target, spec) { state.contentOffset = value } }
            // 用户一旦开始拖动列表，立刻停掉同步动画，把 heightOffset 的控制权还给 nestedScroll。
            // 不等动画结束（也不在动画 block 里抢写）：取消后由 nestedScroll 按手指进度接管。
            val watcher = launch {
                snapshotFlow { listState.isScrollInProgress }.first { it }
                heightJob.cancel()
                contentJob.cancel()
            }
            heightJob.join()
            contentJob.join()
            watcher.cancel()
        }
    }
}

private fun isUsableOffsetLimit(limit: Float): Boolean =
    limit.isFinite() && limit > -1_000_000f

package com.ashcrest.omni.core.ui.component

import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.utils.springAnimateToPage

/**
 * Tab 与 Pager 的选中协调器（底栏 / Rail / 下载页筛选条共用同一份实现）。
 *
 * ## 为什么需要它（而不是直接把 `pagerState.currentPage` 传给 Tab 组件）
 *
 * 直接传 `currentPage` 会**抽动**：弹簧动画过程中 `currentPage` 会在两页之间反复翻转
 * （越过中点就变），Tab 指示器跟着来回跑；快速连点两下更会让两个动画同时抢 pager。
 *
 * 正确做法（Mishka / Eta / Melox 三家一致）：
 * - 点击时**立即**把 `selectedPage` 置为目标页（同步，不等动画）
 * - 动画期间置 `isNavigating = true`，期间不把 `currentPage` 同步回来
 * - 动画结束后用实际页校正
 * - 新点击取消上一个 job，避免两个动画同时跑
 *
 * 这套逻辑原本写在 `MainShell` 里；下载页的 `GlassSegmentedTabRow` + `HorizontalPager`
 * 需要**逐字一致**的手感，所以抽到 `core/ui`，两处共用，避免各写一版慢慢漂移。
 *
 * ## 意图锁
 *
 * 用 `navJob == myJob` 判断「我是不是最新的那个任务」，
 * 防止已取消的旧任务在 `finally` 里把新任务的锁清掉。
 *
 * ## 为什么还要 `syncPage()`
 *
 * 用户横向手势翻页时没有「点击」，`selectedPage` 必须跟随手指（否则指示器停在旧页）。
 * 由 [rememberTabPagerState] 订阅 `currentPage` 调用；导航动画期间它自己会跳过。
 */
@Stable
class TabPagerState(
    val pagerState: PagerState,
    private val scope: CoroutineScope,
) {
    var selectedPage by mutableIntStateOf(pagerState.currentPage)
        private set

    var isNavigating by mutableStateOf(false)
        private set

    private var navJob: Job? = null

    /**
     * 切到 [targetIndex]：先同步选中态，再跑 Miuix 的弹簧翻页。
     *
     * 同一个目标重复调用是**幂等**的（直接 return），所以「点击回调 + 外部状态回灌」
     * 两条路径同时触发也不会重复起动画。
     */
    fun animateToPage(targetIndex: Int) {
        if (targetIndex == selectedPage) return
        if (targetIndex !in 0 until pagerState.pageCount) return
        navJob?.cancel()
        selectedPage = targetIndex
        isNavigating = true
        navJob = scope.launch {
            val myJob = coroutineContext[Job]
            try {
                pagerState.springAnimateToPage(targetIndex)
            } finally {
                // 只有最新的任务才有权解锁
                if (navJob == myJob) {
                    isNavigating = false
                    if (pagerState.currentPage != targetIndex) {
                        selectedPage = pagerState.currentPage
                    }
                }
            }
        }
    }

    /** 手势滑动后同步选中项（导航动画期间不覆盖，避免指示器被中途页拽回去） */
    fun syncPage() {
        if (!isNavigating && selectedPage != pagerState.currentPage) {
            selectedPage = pagerState.currentPage
        }
    }

    /** 用户开始拖动时立刻解锁，让 Tab 指示器跟随手指 */
    fun onUserDragStarted() {
        navJob?.cancel()
        navJob = null
        isNavigating = false
        selectedPage = pagerState.currentPage
    }
}

/**
 * 记住一份 [TabPagerState]，并自动把**手势翻页**的结果同步回选中态。
 *
 * 底栏与下载页都用这个入口，保证两处的「立即选中 + 动画期锁定 + 手势跟随」行为一致。
 */
@Composable
fun rememberTabPagerState(pagerState: PagerState): TabPagerState {
    val scope = rememberCoroutineScope()
    val state = remember(pagerState, scope) { TabPagerState(pagerState, scope) }
    LaunchedEffect(pagerState, state) {
        snapshotFlow { pagerState.currentPage }.collect { state.syncPage() }
    }
    // 手指按下开始横向拖动的瞬间解锁，让指示器跟手（否则上一个弹簧动画的锁会压住手指位置）
    LaunchedEffect(pagerState, state) {
        snapshotFlow { pagerState.interactionSource.interactions }
            .filterIsInstance<DragInteraction.Start>()
            .collect { state.onUserDragStarted() }
    }
    return state
}

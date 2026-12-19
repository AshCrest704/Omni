package com.ashcrest.omni.feature.download

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ashcrest.omni.core.common.media.MediaType
import com.ashcrest.omni.core.common.text.Formats
import com.ashcrest.omni.core.database.DownloadStatus
import com.ashcrest.omni.core.ui.util.openWithSystem
import com.ashcrest.omni.core.ui.component.GroupGutter
import com.ashcrest.omni.core.ui.component.rememberAnimatedTopBarTitle
import top.yukonga.miuix.kmp.icon.symbol.Close1
import com.ashcrest.omni.core.ui.component.BackInterceptorHost
import com.ashcrest.omni.core.ui.component.TopBarStateContent
import com.ashcrest.omni.core.ui.component.GlassSelectionToolbar
import com.ashcrest.omni.core.ui.component.GlassToolbarRow
import com.ashcrest.omni.core.ui.component.ModalOverlayHost
import com.ashcrest.omni.core.ui.component.TopLayer
import com.ashcrest.omni.core.ui.component.TopLayerHostScope
import com.ashcrest.omni.core.ui.component.MediaThumbnail
import com.ashcrest.omni.core.ui.component.PageBottomSpacer
import com.ashcrest.omni.core.ui.component.overScrollVertical
import com.ashcrest.omni.core.ui.component.rememberAllowProgressiveBlur
import com.ashcrest.omni.core.ui.component.rememberIsContentScrolled
import com.ashcrest.omni.core.ui.component.LocalTopAppBarCenterObstructionStart
import com.ashcrest.omni.core.ui.component.LocalTopAppBarTitleAlpha
import com.ashcrest.omni.core.ui.component.topBarStartInset
import com.ashcrest.omni.core.ui.component.rememberTopAppBarExpandable
import com.ashcrest.omni.core.ui.component.rememberSidebarStartInset
import com.ashcrest.omni.core.ui.component.rememberTabPagerState
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Checkbox as MiuixCheckbox
import androidx.compose.ui.state.ToggleableState
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.glass.GlassFloatingToolbar
import top.yukonga.miuix.kmp.glass.GlassPopupItem
import top.yukonga.miuix.kmp.glass.GlassTransformPopup
import top.yukonga.miuix.kmp.glass.glassPopupAnchor
import top.yukonga.miuix.kmp.glass.glassPopupAnchorContent
import top.yukonga.miuix.kmp.glass.rememberGlassPopupAnchor
import top.yukonga.miuix.kmp.icon.symbol.SelectAll
import top.yukonga.miuix.kmp.icon.symbol.More
import top.yukonga.miuix.kmp.icon.symbol.Share
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import top.yukonga.miuix.kmp.symbol.SymbolWeights
import top.yukonga.miuix.kmp.anim.folmeSpring
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import top.yukonga.miuix.kmp.glass.GlassMotion
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import kotlinx.coroutines.launch
import com.ashcrest.omni.core.downloader.engine.MediaStoreWriter
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassSegmentedTabRow
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Delete
import top.yukonga.miuix.kmp.icon.symbol.Edit
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import com.ashcrest.omni.core.ui.component.RenameDialog
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

/**
 * 下载任务中心。
 *
 * ## 布局
 *
 * - 玻璃顶栏 + 右上角玻璃按钮（清理已完成）
 * - 顶栏 `bottomContent` 里放 `GlassSegmentedTabRow`（全部 / 进行中 / 已完成）
 * - 任务卡片：封面、标题、状态、进度条、速度、操作按钮
 *
 * ## 空状态必须可滚动（重点）
 *
 * 旧实现用 `Column(verticalArrangement = Center)` 直接 return，
 * 空列表时**没有任何滚动容器**，`overScrollVertical()` 与 `scrollEndHaptic()`
 * 都失效 —— 用户下拉没有任何回弹与触感，观感像「页面卡死」。
 *
 * 现在**始终**渲染 `LazyColumn`，空状态作为普通 item，
 * 用 `fillParentMaxHeight(0.6f)` 撑出高度让视觉居中，
 * 同时列表本身仍可滚动 → 越界回弹与滚动结束触感都正常生效。
 *
 * ## 底栏留白
 *
 * 通过 `contentPadding.bottom` 传递，不占 modifier padding ——
 * 否则列表滚不到底栏下方，玻璃底栏就没有内容可以透出来。
 *
 * ## Tab 切换动画
 *
 * 筛选内容区用 `HorizontalPager`，切页走 Miuix 的 `springAnimateToPage`
 * ——和点击底栏切换一级页是**同一套**（`TabPagerState`，共用 `core/ui` 那一份实现），
 * 连弹簧参数都是同一个 `PagerNavigationSpringSpec`，所以手感逐帧一致。
 *
 * 上一轮用 `AnimatedContent` 做交叉淡化（后被改成 pager + 裸 `LaunchedEffect`），
 * 问题是缺了底栏那三件套：
 *
 * 1. **立即置选中态**：点击的下一帧指示器就在新位置，不等 pager 动画；
 * 2. **动画期锁定**（`isNavigating`）：弹簧过程中 `currentPage` 会在两页间反复翻转，
 *    不锁的话指示器会被中途页拽回去，出现「先回弹再前进」的假动作；
 * 3. **意图锁**（`navJob == myJob`）：快速连点时取消旧动画，旧协程的 `finally`
 *    不会误清新任务的锁。
 *
 * 现在这三条都由共用的 `TabPagerState` 提供，两处不可能再漂移。
 *
 * ## 为什么 pager 的每一页要各自持有一份 `LazyListState`
 *
 * 弹簧动画期间新旧两页会同时存在于组合树中（`HorizontalPager` 会同时放相邻页）。
 * 共用同一个 `LazyListState` 会让两页互相拽滚动位置，切换后列表跳到奇怪的地方。
 */
@Composable
fun DownloadScreen(
    onBack: () -> Unit,
    blurEnabled: Boolean,
    viewModel: DownloadViewModel = hiltViewModel(),
) {
    // ## 兜底提供 TopLayer 宿主（关键）
    //
    // 下载页是 `NavDisplay` 压栈的**二级页**，在组合树上是 `MainShell` 的
    // **兄弟节点**而不是子节点。`CompositionLocal` 只向下传递，所以这里
    // 看不到 `MainShell` 里 `LocalTopLayer` 提供的宿主 ——
    // 页内 `TopLayer { GlassTransformPopup(...) }` 会退化成就地渲染，
    // 于是「More 菜单被自己的 `GlassSegmentedTabRow` 盖住」。
    //
    // `TopLayerHostScope`（与 `SettingsScaffold` 同一套做法）会在检测到
    // 没有父宿主时**自建**一个全屏、不裁剪的宿主管家，排在整页之后渲染，
    // 浮层因此在 DOM 意义上位于 topBar / TabRow 之上。
    TopLayerHostScope {
        DownloadScreenContent(
            onBack = onBack,
            blurEnabled = blurEnabled,
            viewModel = viewModel,
        )
    }
}

/** [DownloadScreen] 的实际骨架；拆出来只为让 [TopLayerHostScope] 包在整页最外层。 */
@Composable
private fun DownloadScreenContent(
    onBack: () -> Unit,
    blurEnabled: Boolean,
    viewModel: DownloadViewModel,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // `PaddingValues` 的 start/end 要按布局方向解算（RTL 下互换）
    val layoutDirection = LocalLayoutDirection.current
    // 宽屏侧边栏让位宽度。窄屏 / 非 MainShell 场景下 LocalSidebarStartInset
    // 的默认值是 `{ 0.dp }`，这里恒为 0，等于空操作。
    val sidebarStartInset = rememberSidebarStartInset()

    val backdrop = rememberLayerBackdrop(backgroundColor = MiuixTheme.colorScheme.surface)
    val scrollBehavior = MiuixScrollBehavior()

    // 「滚动后才浮起」：判定来自 `rememberIsContentScrolled`（直接反映当前滚动位置，
    // 短页面上滑浮起、下滑回原位落下；含迟滞避免抖动反复切换）。

    val filters = remember { DownloadViewModel.Filter.entries.toList() }
    // 筛选内容区的 pager：与底栏切换一级页共用 TabPagerState / springAnimateToPage。
    val filterPagerState = rememberPagerState(pageCount = { filters.size })
    val filterTabState = rememberTabPagerState(filterPagerState)

    // 每个筛选页各持一份 LazyListState；顶部按钮浮起用「当前页是否还能往上滚」
    // 判定（listState.canScrollBackward），避免 Miuix contentOffset 在
    // 内容只比一屏高一点的页面上失真。
    val filterListStates = remember(filters.size) { List(filters.size) { LazyListState() } }
    val currentFilterListState =
        filterListStates.getOrNull(filterPagerState.currentPage) ?: filterListStates.first()
    val isContentScrolled = rememberIsContentScrolled(scrollBehavior, currentFilterListState)
    // ---- 批量操作菜单（右上角 More）----
    val moreAnchor = rememberGlassPopupAnchor()
    var moreMenuOpen by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // ---- 多选（长按进入）----
    //
    // 用 `mutableStateMapOf` 而不是 `Set`：勾选变化要能触发重组，
    // 而 `Set` 的引用比较在 in-place 修改时不会失效。
    var selectionMode by remember { mutableStateOf(false) }
    val selectedKeys = remember { mutableStateMapOf<String, Boolean>() }

    // ---- 删除确认弹窗 ----
    //
    // 声明在 `NavigationBackHandler` **之前**：那个 handler 要读
    // `deleteDialogOpen` 决定是否拦截返回事件，顺序不能反。
    var deleteDialogOpen by remember { mutableStateOf(false) }
    var deleteWithLocalFiles by remember { mutableStateOf(false) }

    // ---- 重命名弹窗 ----
    var renameDialogOpen by remember { mutableStateOf(false) }
    var renameTaskKey by remember { mutableStateOf<String?>(null) }
    val renameTextState = rememberTextFieldState()

    fun openRenameDialog() {
        val key = selectedKeys.keys.firstOrNull() ?: return
        val task = state.tasks.firstOrNull { it.entity.taskKey == key } ?: return
        renameTaskKey = key
        renameTextState.setTextAndPlaceCursorAtEnd(task.entity.fileName)
        renameDialogOpen = true
    }

    // 把「浮层是否打开」上报给外壳，让 `NavDisplay` 在浮层期间禁掉横滑返回。
    //
    // ## 多选态也必须禁用横滑
    //
    // 看起来「多选态允许横滑、由 BackInterceptorHost 取消选择」更自然，
    // 但实测不可行：`NavDisplay` 的 `navSwipeDismiss` 在手势过程中就把
    // `animatedTop` 推到中途了，等 `onCommit` 调 `onBack` 时才被拦截，
    // 页面会**卡在半滑出的位置**（既没返回也没回弹）。
    //
    // 所以多选态从一开始就禁用横滑，返回走系统返回键 ——
    // 那条路径由 `BackInterceptorHost` 在事件派发前拦截。
    ModalOverlayHost(active = moreMenuOpen || deleteDialogOpen || renameDialogOpen || selectionMode)

    // 退出多选：清空选中并收起工具栏
    fun exitSelection() {
        selectionMode = false
        selectedKeys.clear()
    }

    // 顶栏标题三态 + 淡出→换字→淡入过渡：
    // 多选态有选中项「已选择 X 项」，一项没选「请选择项目」，普通态「下载」。
    val titleTarget = when {
        !selectionMode -> "下载"
        selectedKeys.isEmpty() -> "请选择项目"
        else -> "已选择 ${selectedKeys.size} 项"
    }
    // 只有「进入/退出多选」时播标题过渡；多选态内数量变化直接替换文本，
// 否则每勾选一项标题都会淡出淡入地闪一下。
    val (animatedTitle, animatedTitleAlpha) =
        rememberAnimatedTopBarTitle(titleTarget, animateOn = selectionMode)

    // ## 返回：弹窗 → 多选 → 上一级
    //
    // 用 `BackInterceptorHost` 而不是 `NavigationBackHandler`：后者只接
    // 系统返回键，**接不到边缘横滑**（横滑由 NavDisplay 的 navSwipeDismiss
    // 直接调 onBack，绕过所有 handler）。登记到外壳后两条路径统一处理。
    //
    // 顺序按心理模型：弹窗是最上层临时浮层先关它；再退多选；最后返回上一级。
    BackInterceptorHost {
        when {
            renameDialogOpen -> { renameDialogOpen = false; true }
            deleteDialogOpen -> { deleteDialogOpen = false; true }
            selectionMode -> { exitSelection(); true }
            else -> false
        }
    }
    // 用一个本地记住的「已应用下标」做去重，避免 StateFlow 的重复发射把动画重启。
    val selectedIndex = filters.indexOf(state.filter).coerceAtLeast(0)
    val appliedFilter = remember(filterPagerState) { mutableIntStateOf(filterTabState.selectedPage) }
    LaunchedEffect(selectedIndex, filterPagerState) {
        if (selectedIndex != appliedFilter.intValue) {
            appliedFilter.intValue = selectedIndex
            filterTabState.animateToPage(selectedIndex)
        }
    }
    // 手势横向滑页 / 动画落位后把结果回写 ViewModel，保证两边不漂移
    LaunchedEffect(filterTabState) {
        snapshotFlow { filterTabState.selectedPage }
            .collect { page ->
                appliedFilter.intValue = page
                val filter = filters.getOrNull(page) ?: return@collect
                if (filter != state.filter) viewModel.setFilter(filter)
            }
    }

    // 小窗 / 分屏**不再关闭**渐进式模糊：上一轮的多窗口门控是误判，
    // 只剩「窗口高度 < 200dp 的极端小窗」一档兜底降级（见 rememberAllowProgressiveBlur）。
    val allowProgressiveBlur = rememberAllowProgressiveBlur()

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MiuixTheme.colorScheme.surface,
        topBar = {
            val baseTitleAlpha = LocalTopAppBarTitleAlpha.current
            GlassTopAppBar(
                // 标题三态：普通态「下载」；多选态有选中项「已选择 X 项」、
                // 一项没选「请选择项目」。切换走淡出→换字→淡入的过渡
                // （Miuix GlassTopAppBar 的 title 只接受 String，无法放
                // AnimatedContent；用 titleAlpha 做过渡，时长取 GlassMotion 规格）。
                title = animatedTitle,
                // 渐进式模糊：顶栏顶部最强（32dp）、向下渐变到清晰。
                // 需要非空 backdrop + 运行时 shader 支持，否则自动回退渐变 band。
                // 小窗/分屏保持开启，只有极端小窗口才降级（见 allowProgressiveBlur 注释）。
                progressiveBlur = blurEnabled && allowProgressiveBlur,
                // 宽屏有侧栏时关闭大标题：侧栏已指示当前页，大标题只会把内容压低
                expandable = rememberTopAppBarExpandable(),
                // Rail 展开时整个顶栏内容右移，避开面板；收起时标题避开居中胶囊
                contentModifier = Modifier.topBarStartInset(),
                centerObstructionStart = LocalTopAppBarCenterObstructionStart.current,
                // 收起侧栏后标题淡出：此时整条内容横贯屏幕，标题多余
                titleAlpha = { baseTitleAlpha() * animatedTitleAlpha() },
                backdrop = if (blurEnabled) backdrop else null,
                scrollBehavior = scrollBehavior,
                // 玻璃按钮「滚动后浮起」：此参数只驱动按钮材质进度，**不门控** backdrop 采样。
                // 判定来自 rememberIsContentScrolled。
                isContentScrolled = isContentScrolled,
                navigationIcon = {
                    // 普通态：返回上一级；多选态：退出多选（icon 换 Close1）。
                    //
                    // 动画交给 `TopBarStateContent`：它把进出场设为 None，
                    // 只用手动 `graphicsLayer` 驱动 alpha/scale，并按阴影半径
                    // 外扩绘制层（`outsets`）—— 这样玻璃按钮的圆形阴影
                    // 不会在缩放过程中被裁成方块（此前把整个 GlassIconButton
                    // 塞进 AnimatedContent 就会这样）。
                    TopBarStateContent(
                        state = selectionMode,
                        contentAlignment = Alignment.CenterStart,
                        label = "downloadTopBarNav",
                ) { raw ->
                    val inSelection = raw == true
                        GlassIconButton(
                            onClick = { if (inSelection) exitSelection() else onBack() },
                        ) {
                            Icon(
                                imageVector = remember(inSelection) {
                                    (if (inSelection) {
                                        MiuixIcons.Symbol.Close1
                                    } else {
                                        MiuixIcons.Symbol.ChevronBackward
                                    }).toImageVector(defaultSize = 28.dp)
                                },
                                contentDescription = if (inSelection) "取消选择" else "返回",
                                tint = MiuixTheme.colorScheme.onSurface,
                            )
                        }
                    }
                },
                actions = {
                    // ## 三种状态
                    //
                    // 1. **普通态**：`More` → 批量操作菜单（全部开始 / 全部暂停）
                    // 2. **多选态**：`SelectAll` → 全选当前页可见项
                    // 3. **「已完成」页普通态**：**完全隐藏**
                    //
                    // 第 3 条的原因：「已完成」页没有任何可开始/暂停的任务，
                    // 那个 More 菜单点开全是空操作。
                    // 但长按卡片进入多选后仍要能全选（清空记录/删除），
                    // 所以只隐藏普通态的 More，不动多选态的 SelectAll。
                    val visibleKeys = state.tasksFor(state.filter).map { it.entity.taskKey }
                    val allSelected = visibleKeys.isNotEmpty() &&
                        visibleKeys.all { selectedKeys[it] == true }
                    val canSelectAll = visibleKeys.isNotEmpty()
                    // 「已完成」页普通态不显示任何按钮
                    val hideInDoneTab = state.filter == DownloadViewModel.Filter.DONE && !selectionMode

                    // ## 动画 key 必须把「是否隐藏」也算进去
                    //
                    // 早先 `hideInDoneTab` 只在内容里做 `if`，`AnimatedContent`
                    // 的 targetState 仍是 `selectionMode && canSelectAll` ——
                    // 切到「已完成」时 targetState 没变，组件不认为需要过渡，
                    // 于是按钮**直接消失、没有动画**。
                    //
                    // 现在把这个布尔并进 key：hidden 态也成为一个独立的
                    // target，进出场自然走同一套 alpha/scale 过渡。
                    val showSelectAllButton = selectionMode && canSelectAll
                    val actionState = when {
                        showSelectAllButton -> 1
                        hideInDoneTab -> 2
                        else -> 0
                    }

                    TopBarStateContent(
                        state = actionState,
                        contentAlignment = Alignment.CenterEnd,
                        label = "downloadTopBarActions",
                    ) { stateKey ->
                        when (stateKey) {
                            1 -> {
                                GlassIconButton(
                                    onClick = {
                                        if (allSelected) {
                                            selectedKeys.clear()
                                        } else {
                                            visibleKeys.forEach { selectedKeys[it] = true }
                                        }
                                    },
                                ) {
                                    Icon(
                                        imageVector = remember {
                                            MiuixIcons.Symbol.SelectAll.toImageVector(defaultSize = 28.dp)
                                        },
                                        contentDescription = if (allSelected) "取消全选" else "全选",
                                        // 全选后转主色（蓝），未全选时保持常态色
                                        tint = if (allSelected) {
                                            MiuixTheme.colorScheme.primary
                                        } else {
                                            MiuixTheme.colorScheme.onSurface
                                        },
                                    )
                                }
                            }

                            0 -> {
                                GlassIconButton(
                                    onClick = { moreMenuOpen = true },
                                    modifier = Modifier.glassPopupAnchor(moreAnchor, cornerRadius = 24.dp),
                                ) {
                                    Icon(
                                        imageVector = remember {
                                            MiuixIcons.Symbol.More.toImageVector(defaultSize = 28.dp)
                                        },
                                        contentDescription = "更多操作",
                                        tint = MiuixTheme.colorScheme.onSurface,
                                        modifier = Modifier.glassPopupAnchorContent(moreAnchor),
                                    )
                                }
                            }

                            // 2 = 「已完成」页普通态：什么都不画。
                            // 仍保留一个 0 尺寸占位，让 AnimatedContent 有
                            // 一个「空态」可过渡（否则会退回 0 尺寸被裁切）。
                            else -> Unit
                        }
                    }
                },
                bottomContent = {
                    // GlassSegmentedTabRow 的 backdrop 参数是**非空** Backdrop（不是 Backdrop?），
                    // 因此这里始终传同一个 LayerBackdrop；关闭模糊时不传 null，
                    // 而是用 surfaceAlpha = 0f 关掉材质管线（选中态/静止轨道/点击都保留）。
                    //
                    // 选中态用 `filterTabState.selectedPage`（立即更新）而不是
                    // `state.filter`（经 ViewModel 绕一圈，慢一帧）——这正是与底栏对齐的关键。
                    GlassSegmentedTabRow(
                        tabs = filters.map { it.label },
                        selectedIndex = filterTabState.selectedPage,
                        onSelect = { index -> filterTabState.animateToPage(index) },
                        backdrop = backdrop,
                        surfaceAlpha = if (blurEnabled) 1f else 0f,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = GroupGutter)
                            .padding(bottom = 8.dp),
                    )
                },
            )
        },
    ) { innerPadding ->
        // 录制层提到最外层：pager 的邻页也会同时绘制，
        // 若把 layerBackdrop 挂在每个 LazyColumn 上，玻璃顶栏会采到「邻页」而闪一下。
        Box(
            modifier = Modifier
                .fillMaxSize()
                .layerBackdrop(backdrop),
        ) {
            HorizontalPager(
                state = filterPagerState,
                modifier = Modifier.fillMaxSize(),
                verticalAlignment = Alignment.Top,
                // 下拉菜单 / 删除确认弹窗打开时禁止横滑切页。
                //
                // 之前没有门控：横移返回手势开着时，用户在 More 菜单上横滑
                // 会直接把 pager 切到别的 Tab，菜单还悬在原地、锚点错位，
                // 观感就是「菜单开着还能切页」。弹窗同理 —— 模态期间
                // 底层 pager 不该响应任何手势。
                userScrollEnabled = !moreMenuOpen && !deleteDialogOpen,
                // 关闭 pager 自身的横向 overscroll 位移，子列表的纵向 overscroll 不受影响
                overscrollEffect = null,
                // 与底栏一样：用户横滑时立即解锁指示器，让 Tab 跟手
                key = { filters[it].name },
            ) { page ->
                val filter = filters[page]
                // 每页各持一份列表状态：动画期间相邻页同时在场，共用会被互相拽动
                val filterListState = filterListStates[page]
                val tasks = state.tasksFor(filter)

                // 始终用 LazyColumn：空状态也是 item，保证滚动/回弹/触感始终生效
                LazyColumn(
                    state = filterListState,
                    modifier = Modifier
                        .fillMaxSize()
                        .scrollEndHaptic()
                        .overScrollVertical(scrollBehavior)
                        .nestedScroll(scrollBehavior.nestedScrollConnection),
                    contentPadding = PaddingValues(
                        top = innerPadding.calculateTopPadding(),
                        // 二级页没有悬浮底栏，底部直接用 Scaffold 给的 inset
                        // （一级页时代这里接的是 MainShell 传进来的 contentPadding）。
                        bottom = innerPadding.calculateBottomPadding(),
                        // 横屏缺口 / 侧边导航栏：Scaffold 的 contentWindowInsets 已包含
                        // displayCutout 并 exclude 掉祖先消费过的部分，start/end 直接用即可。
                        // 之前只取 top/bottom，横屏时内容会压到挖孔下。
                        start = innerPadding.calculateStartPadding(layoutDirection) + sidebarStartInset,
                        end = innerPadding.calculateEndPadding(layoutDirection),
                    ),
                ) {
                    if (tasks.isEmpty()) {
                        item(key = "empty") {
                            EmptyState(
                                filter = filter,
                                modifier = Modifier.fillParentMaxHeight(0.6f),
                            )
                        }
                    } else {
                        // 汇总条
                        if (state.activeCount > 0) {
                            item(key = "summary") {
                                SummaryRow(
                                    activeCount = state.activeCount,
                                    totalSpeed = state.totalSpeed,
                                )
                            }
                        }

                        // ## 多行拼成一张卡
                        //
                        // `LazyColumn` 的 `items` 无法被子容器包住，所以不能用
                        // 「外层一张 Card + 内部多行」的写法。
                        //
                        // 改用**首尾行负责圆角**的方案：
                        // - 第一行 / 最后一行各自带一侧圆角
                        // - 中间行圆角为 0
                        // - 行间无间距、无分隔线
                        //
                        // 多行拼起来就是一个完整的圆角大卡，与
                        // 「一张 Card 包多行」视觉等价，且完全符合 LazyColumn 的
                        // item 复用模型（不会因为一次性组合所有行而丢虚拟化）。
                        itemsIndexed(tasks, key = { _, task -> task.entity.taskKey }) { index, task ->
                            val key = task.entity.taskKey
                            val checked = selectedKeys[key] == true
                            TaskCard(
                                // 删除/新增时淡入淡出 + 位移。`key` 已在 itemsIndexed 指定，
                                // animateItem 才能区分「消失的那一项」与「剩下的项」。
                                modifier = Modifier.animateItem(),
                                task = task,
                                selectionMode = selectionMode,
                                checked = checked,
                                isFirst = index == 0,
                                isLast = index == tasks.lastIndex,
                                onPause = { viewModel.pause(key) },
                                onResume = { viewModel.resume(key) },
                                onRetry = { viewModel.retry(key) },
                                // 长按进入多选并勾选当前项
                                onLongPress = {
                                    if (!selectionMode) selectionMode = true
                                    selectedKeys[key] = true
                                },
                                // 多选状态下点击卡片切换勾选；否则不响应
                                onToggleChecked = {
                                    if (checked) selectedKeys.remove(key) else selectedKeys[key] = true
                                },
                            )
                        }
                        // 「清理已结束任务」按钮已删除：它属于一次性清理动作，
                        // 与新的批量操作（全部开始 / 全部暂停）语义不同，
                        // 放进 More 菜单会混淆，直接移除。
                    }

                    item(key = "bottom") { PageBottomSpacer() }
                }
            }

        }
        // ---- 浮层区 ----
        //
        // ## 两个必须满足的约束
        //
        // 1. **必须在 `layerBackdrop` 录制层之外**：
        //    早期把菜单 / 工具栏 / 弹窗放在录制层内部，它们自己也被录进采样源，
        //    玻璃组件采样到「自己」，渲染成灰黑涂抹。
        //
        // 2. **必须提交到 `TopLayer`**：
        //    `Scaffold` 的绘制顺序是 content → topBar → bottomBar → popupHost。
        //    浮层若只画在 content 里，会被 topBar 下沿的 `bottomContent`
        //    被 `GlassSegmentedTabRow` 盖住 ——
        //    「下拉菜单在 TabRow 之下」的现象。
        //    `TopLayer` 把内容提交到 `MainShell` 最外层的 `TopLayerHost` 渲染，
        //    天然位于所有 Scaffold 槽位之上。
        TopLayer {
            // ---- 批量操作菜单（GlassTransformPopup）----
            //
            // 用 `GlassTransformPopup` 而不是 `GlassDropdownPopup`：
            // 需求明确要「只保留点击效果、不要选中状态」的菜单形态，
            // TransformPopup 天然没有 selected 概念，从 More 图标处形变展开。
            //
            // `stacked = false`：这是唯一一层浮层，不需要压栈语义。
            // `simplified = true`：纯操作列表，不需要分组标题等复杂排版。
            GlassTransformPopup(
                    show = moreMenuOpen,
                    onDismissRequest = { moreMenuOpen = false },
                    anchor = moreAnchor,
                    backdrop = if (blurEnabled) backdrop else null,
                    anchorContent = {
                        Icon(
                            imageVector = remember {
                                MiuixIcons.Symbol.More.toImageVector(defaultSize = 28.dp)
                            },
                            contentDescription = null,
                        )
                    },
                    simplified = true,
                    horizontalAlignment = Alignment.End,
                    gap = 8.dp,
                ) {
                    GlassPopupItem(
                        text = "全部开始",
                        onClick = {
                            moreMenuOpen = false
                            viewModel.resumeAll { count ->
                                scope.launch {
                                    if (count > 0) {
                                        Toast.makeText(context, "已开始 $count 个任务", Toast.LENGTH_SHORT).show()
                                    } else {
                                        Toast.makeText(context, "没有可开始的任务", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        },
                    )
                    GlassPopupItem(
                        text = "全部暂停",
                        onClick = {
                            moreMenuOpen = false
                            viewModel.pauseAll { count ->
                                scope.launch {
                                    if (count > 0) {
                                        Toast.makeText(context, "已暂停 $count 个任务", Toast.LENGTH_SHORT).show()
                                    } else {
                                        Toast.makeText(context, "没有正在下载的任务", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        },
                    )
                }
        }

        // ---- 多选浮动工具栏 ----
        //
        // ## 为什么不放在 TopLayer 里
        //
        // `TopLayer` 的宿主 `TopLayerHost` 位于 `Scaffold` **之外**、绘制更晚，
        // 因此提交到那里的浮层会盖住 `Scaffold.popupHost` 里的 `GlassDialog`
        // 。
        //
        // 这里改为直接画在 `Scaffold` 的 content 里：
        // Miuix `ScaffoldLayout` 的 place 顺序是
        // `content -> topBar -> ... -> floatingToolbar -> fab -> popup`，
        // content 在 popup 之前 ⇒ 对话框自然压在工具栏之上。
        //
        // 工具栏在屏幕底部，不会被 topBar 的 `bottomContent`（TabRow）遮挡。
                // ---- 多选浮动工具栏（GlassFloatingToolbar）----
                // ---- 多选浮动工具栏 ----
                //
                // 进出场动画、底部间距、内边距全部由 `GlassSelectionToolbar`
                // 统一提供（与转换记录页共享同一份实现，间距不会再对不齐）。
                GlassSelectionToolbar(
                    visible = selectionMode && selectedKeys.isNotEmpty(),
                ) {
                    GlassFloatingToolbar(
                        backdrop = if (blurEnabled) backdrop else null,
                        // `cornerRadius = 20.dp`（带文字时两端不宜过圆）
                        cornerRadius = 20.dp,
                    ) {
                        GlassToolbarRow {
                                ToolbarAction(
                                    icon = MiuixIcons.Symbol.Edit,
                                    label = "重命名",
                                    enabled = selectedKeys.size == 1,
                                    onClick = { openRenameDialog() },
                                )
                                // 分享：调系统分享面板。只在选中一项时可用 ——
                                // 多文件分享需要 ACTION_SEND_MULTIPLE 与一堆 MIME 处理，
                                // 这里保持简单：多选时禁用，避免分享出一个空 intent。
                                val shareEnabled = selectedKeys.size == 1
                                ToolbarAction(
                                    icon = MiuixIcons.Symbol.Share,
                                    label = "分享",
                                    enabled = shareEnabled,
                                    onClick = {
                                        val key = selectedKeys.keys.firstOrNull() ?: return@ToolbarAction
                                        val task = state.tasks.firstOrNull { it.entity.taskKey == key }
                                            ?: return@ToolbarAction
                                        shareTask(context, task)
                                    },
                                )
                                ToolbarAction(
                                    icon = MiuixIcons.Symbol.Delete,
                                    label = "删除",
                                    enabled = selectedKeys.isNotEmpty(),
                                    onClick = {
                                        // 每次打开都把「同时删除本地文件」重置为未选中 ——
                                        // 这是破坏性选项，不该记住上次的选择。
                                        deleteWithLocalFiles = false
                                        deleteDialogOpen = true
                                    },
                                )
                            }
                        }
                    }

        // ---- 删除确认弹窗（GlassDialog）----
        //
        // ## 为什么**不能**放在上面的 `TopLayer` 里（这是「删除点了没反应」的根因）
        //
        // `TopLayer` 会把内容提交给 `TopLayerHost` 渲染，那是一个裸 `Box` ——
        // **没有 `Scaffold`**。而 `GlassDialog` 默认 `renderInRootScaffold = true`，
        // 它依赖 `MiuixPopupHost`（由 `Scaffold` 提供宿主）。
        //
        // 放进 `TopLayer` 后宿主缺失，对话框根本不会显示 ——
        // 用户看到的就是「点删除→什么都没发生」。
        //
        // 正确分工：
        // - `GlassTransformPopup` / `GlassFloatingToolbar` 是 `BoxScope` 浮层，
        //   没有 popup 宿主也能画，放在 `TopLayer` 里才能盖住 TabRow；
        // - `GlassDialog` 走 `MiuixPopupHost`，必须留在 `Scaffold` 的内容作用域内。
                GlassDialog(
                    show = deleteDialogOpen,
                    onDismissRequest = { deleteDialogOpen = false },
                    backdrop = if (blurEnabled) backdrop else null,
                    title = "删除",
                    // title / summary 都是居中显示
                    content = {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                // 文案随选中数量变化：
                                // 单个 → 「确定要删除该文件吗？」
                                // 多个 → 「确定要删除所选的 N 个文件吗？」
                                text = if (selectedKeys.size > 1) {
                                    "确定要删除所选的${selectedKeys.size}个文件吗？"
                                } else {
                                    "确定要删除该文件吗？"
                                },
                                style = MiuixTheme.textStyles.body1,
                                // 用主文字色而非 `onSurfaceVariantSummary`（次级色太暗淡），
                                // 这是删除确认的核心问句，必须清晰可读。
                                color = MiuixTheme.colorScheme.onSurface,
                                textAlign = TextAlign.Center,
                            )
                            Spacer(Modifier.height(16.dp))

                            // 「同时删除本地文件」：整行可点，但**不需要压暗效果**
                            // —— `clickable` 的 indication 传 null，
                            // 整行可点但不显示任何按压叠加层；
                            // 勾选框自身 onClick 置 null，点击交给整行统一处理。
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(
                                        interactionSource = null,
                                        indication = null,
                                        onClick = { deleteWithLocalFiles = !deleteWithLocalFiles },
                                    )
                                    .padding(vertical = 8.dp),
                            ) {
                                MiuixCheckbox(
                                    state = if (deleteWithLocalFiles) {
                                        ToggleableState.On
                                    } else {
                                        ToggleableState.Off
                                    },
                                    onClick = null,
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "同时删除本地文件",
                                    style = MiuixTheme.textStyles.body1,
                                )
                            }
    
                            Spacer(Modifier.height(20.dp))
    
                            // 两个按钮：左「取消」（中性），右「删除」（红色）
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                GlassDialogButton(
                                    onClick = { deleteDialogOpen = false },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(text = "取消", style = MiuixTheme.textStyles.button)
                                }
                                GlassDialogButton(
                                    onClick = {
                                        val keys = selectedKeys.keys.toList()
                                        deleteDialogOpen = false
                                        exitSelection()
                                        viewModel.deleteTasks(keys, deleteWithLocalFiles) { count ->
                                            scope.launch {
                                                Toast.makeText(
                                                    context,
                                                    if (count > 0) "已删除 $count 个任务" else "删除失败",
                                                    Toast.LENGTH_SHORT,
                                                ).show()
                                            }
                                        }
                                    },
                                    // `Destructive` 角色会自动把文字与底色换成红色
                                    // ，不需要手写 colors。
                                    role = GlassDialogButtonRole.Destructive,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(text = "删除", style = MiuixTheme.textStyles.button)
                                }
                            }
                        }
                    },
                )

                // ---- 重命名弹窗 ----
                RenameDialog(
                    show = renameDialogOpen,
                    backdrop = if (blurEnabled) backdrop else null,
                    textState = renameTextState,
                    onDismiss = { renameDialogOpen = false },
                    onConfirm = {
                        val key = renameTaskKey
                        val newName = renameTextState.text.toString()
                        renameDialogOpen = false
                        if (key != null) {
                            viewModel.rename(key, newName) { ok ->
                                scope.launch {
                                    Toast.makeText(
                                        context,
                                        if (ok) "已重命名" else "重命名失败",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            }
                        }
                    },
                )
    }
}

/** 汇总行 */
@Composable
private fun SummaryRow(activeCount: Int, totalSpeed: Long) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = GroupGutter + 16.dp)
            .padding(bottom = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = "$activeCount 个任务进行中",
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        Text(
            text = Formats.speed(totalSpeed),
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.primary,
        )
    }
}

/**
 * 空状态。
 *
 * 高度由调用方用 `fillParentMaxHeight` 撑开，内部居中；
 * 因为它是 `LazyColumn` 的 item，列表仍可上下拖动产生越界回弹。
 */
@Composable
private fun EmptyState(
    filter: DownloadViewModel.Filter,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = when (filter) {
                    DownloadViewModel.Filter.ALL -> "还没有下载任务"
                    DownloadViewModel.Filter.ACTIVE -> "没有进行中的任务"
                    DownloadViewModel.Filter.DONE -> "还没有已完成的任务"
                },
                style = MiuixTheme.textStyles.headline2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "在首页粘贴作品链接即可开始下载",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/**
 * 单条任务卡片。
 *
 * ## 为什么用 `BasicComponent` 而不是自己拼 Row
 *
 * Miuix 的 `BasicComponent` 就是为「一行信息项」设计的，槽位与设计稿一一对应：
 *
 * | 设计稿位置 | `BasicComponent` 槽位 |
 * |---|---|
 * | 左侧封面 | `startAction` |
 * | 文件名 | `title` |
 * | 已下载/总大小 + 速度 | `summary` |
 * | 下方细进度条 | `bottomAction` |
 * | 右侧暂停按钮 | `endActions` |
 *
 * 自己用 Row/Column 拼会丢掉 Miuix 的行高、内边距、按压涟漪与无障碍语义，
 * 而且不同 Miuix 版本的行间距会漂移 —— 用组件则自动跟随设计系统。
 *
 * ## 排版细节
 *
 * - 「已下载/总大小」与「速度」放进同一个 `summary` 字符串，
 *   用 ` · ` 分隔（Miuix 的 summary 是单行 String，不是 Composable）。
 * - 进度条放 `bottomAction`，它会渲染在 summary 下方、与文字左对齐。
 * - 右侧只放**一个**主操作（暂停 / 继续 / 重试三选一），
 *   与设计稿的「单颗胶囊按钮」一致。
 * - 取消是低频破坏性操作，单独放在卡片外的一行，避免挤压主操作。
 */
@Composable
private fun TaskCard(
    task: DownloadViewModel.TaskUi,
    selectionMode: Boolean,
    checked: Boolean,
    isFirst: Boolean,
    isLast: Boolean,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRetry: () -> Unit,
    onLongPress: () -> Unit,
    onToggleChecked: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val entity = task.entity
    val context = LocalContext.current
    // 已完成且有落盘地址的任务，点击可交给系统应用预览
    val canPreview = !selectionMode &&
        task.status == DownloadStatus.COMPLETED &&
        entity.outputUri.isNotBlank()
    val primaryAction: Pair<String, () -> Unit>? = when {
        task.canPause -> "暂停" to onPause
        task.canResume -> "继续" to onResume
        task.canRetry -> "重试" to onRetry
        else -> null
    }

    // ## 这是「一行」，由外层 `TaskListCard` 统一包一张卡
    //
    // 早期每个任务都是独立的 `Card`（各自圆角、各自间距），视觉上是碎片。
    // 现在：**外层一张卡 + 行间细分隔线**，与 Miuix 设置页的分组写法一致。
    //
    // 交互仍由每行自己的 `Card` 提供（`onClick` / `onLongPress` / `holdDownState`
    // / 涟漪），但**圆角为 0、无外边距** —— 让它与外层容器融为一体。
    // 涟漪仍会被裁剪到这一行的矩形内，效果正确。
    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = GroupGutter, end = GroupGutter)
            // 整组只有首行上留白、尾行下留白
            .padding(top = if (isFirst) GroupGutter else 0.dp)
            .padding(bottom = if (isLast) GroupGutter else 0.dp)
            // ## 首尾行各自带一侧圆角，中间行为 0
            //
            // `LazyColumn` 的 items 不能被外层容器包住，所以用「首行圆上角、
            // 尾行圆下角、中间直角」拼出整组圆角 —— 视觉上等价于一张大卡，
            // 同时保留 LazyColumn 的虚拟化（不会一次性组合所有行）。
            //
            // `Card` 只支持统一 `cornerRadius`，所以四角差异由外层 `clip` 实现；
            // `Card` 自身圆角设为 0，避免与 clip 打架。
            .clip(
                RoundedCornerShape(
                    topStart = if (isFirst) RowCornerRadius else 0.dp,
                    topEnd = if (isFirst) RowCornerRadius else 0.dp,
                    bottomStart = if (isLast) RowCornerRadius else 0.dp,
                    bottomEnd = if (isLast) RowCornerRadius else 0.dp,
                ),
            ),
        cornerRadius = 0.dp,
        // 不要下沉效果
        pressFeedbackType = PressFeedbackType.None,
        // Miuix 涟漪（裁剪到本行矩形内）
        showIndication = true,
        // 多选且已勾选时保持按下态 → 持续压暗
        holdDownState = selectionMode && checked,
        onClick = {
            if (selectionMode) {
                onToggleChecked()
            } else if (canPreview) {
                openWithSystem(context, entity.outputUri)
            }
        },
        onLongPress = onLongPress,
    ) {
        // 用 **content 槽**版本而不是 title/summary 参数版本。
        //
        // 原因：`BasicComponent` 内部对 `title` 只是普通 `Text`，**没有 maxLines** ——
        // 长文件名（抖音标题动辄几十字）会换行成 5 行，卡片被撑得很高。
        // 用 content 槽自己放 Text 才能限制单行 + 省略号。
        BasicComponent(
            // 左：封面
            startAction = {
                MediaThumbnail(
                    url = entity.cover,
                    size = 52.dp,
                    cornerRadius = 12.dp,
                    contentDescription = entity.title,
                    modifier = Modifier.clickable(enabled = canPreview) {
                        openWithSystem(context, entity.outputUri)
                    },
                )
            },
            // 右：多选态显示勾选框，否则显示操作胶囊按钮
            //
            // ## 出现动画用「宽度展开 + 淡入」，而不是缩放
            //
            // `scaleIn` 是「从小变大地盖上去」，勾选框会与右侧边缘短暂重叠；
            // 而这里需要的是**内容避让** —— 勾选框占位、左侧内容自然左移让出空间。
            // `expandHorizontally(expandFrom = Alignment.End)` 让宽度从右往左展开，
            // 配合 `fadeIn` 就是 Miuix 列表项增删的观感。
            //
            // 用 `folmeSpring` 物理弹簧，而不是 tween 线性。
            //
            // ## 优先级
            //
            // 多选态下操作按钮**让位**给勾选框：此时用户的目标是「选哪些任务」，
            // 逐个操作暂停/继续反而会造成误触。
// ## 为什么用「常驻容器 + AnimatedContent」而不是条件渲染
            //
            // 早期写成 `endActions = if (selectionMode) { … } else if (…) { … }` ——
            // 整个 lambda 在**组合期**就被替换掉了，`AnimatedVisibility` 连同它的
            // 动画状态一起被销毁，进场没有起点、出场没有机会播 —— 观感就是
            // 「勾选框生硬地直接出现/消失」。
            //
            // 现在 `endActions` 恒定存在，内部用 `AnimatedContent` 在
            // 「勾选框」和「操作按钮」两个状态间做**交叉淡入淡出 + 宽度过渡**：
            // 勾选框从右往左展开占位，操作按钮同步收窄，左侧内容因此**平滑左移**
            // 让出空间，而不是瞬间跳位。
            endActions = {
                // ## 用「交叉淡入淡出 + SizeTransform(clip = false)」而非 expand/shrink
                //
                // 之前用 `expandHorizontally` / `shrinkHorizontally` 做宽度过渡，
                // 它们会**在水平方向裁剪自己的内容** —— 勾选框在展开过程中被切掉一半，
                // 再加上 `AnimatedContent` 默认 `contentAlignment = TopStart`，
                // 右侧对齐的勾选框会在动画中露出半截。
                //
                // 现在改为：
                // - 内容交叉淡入淡出（Miuix 的 fadeIn / fadeOut 规格）
                // - 尺寸变化走 `SizeTransform(clip = false)`，**不裁剪内容**，
                //   宽度变化仍然平滑，左侧内容因此自然左移让位
                // - `contentAlignment = CenterEnd`：右侧对齐，宽度变化时锚点固定
                AnimatedContent(
                    targetState = if (selectionMode) TaskAction.CHECKBOX else TaskAction.PRIMARY,
                    transitionSpec = {
                        (fadeIn(animationSpec = GlassMotion.fadeIn()) togetherWith
                            fadeOut(animationSpec = GlassMotion.fadeOut()))
                            .using(
                                SizeTransform(clip = false) { _, _ ->
                                    GlassMotion.springOf(0.85f, 0.3f)
                                },
                            )
                    },
                    contentAlignment = Alignment.CenterEnd,
                    label = "taskEndAction",
                ) { action ->
                    when (action) {
                        TaskAction.CHECKBOX -> {
                            MiuixCheckbox(
                                state = if (checked) ToggleableState.On else ToggleableState.Off,
                                // 点击交给外层 `Card` 的 `onClick`，这里只做显示，
                                // 避免勾选框与卡片各自消费一次点击
                                onClick = null,
                            )
                        }

                        TaskAction.PRIMARY -> {
                            if (primaryAction != null) {
                                // ## 尺寸取 Miuix `ButtonDefaults` 的精确值
                                //
                                // | 项 | 值 | 来源 |
                                // |---|---|---|
                                // | `minWidth` | **58.dp** | `ButtonDefaults.MinWidth` |
                                // | `minHeight` | **40.dp** | `ButtonDefaults.MinHeight` |
                                // | `cornerRadius` | **16.dp** | `ButtonDefaults.CornerRadius` |
                                //
                                // 之前手写的是 72 / 36 / 18 —— 宽度比官方宽 14dp，
                                // 在「暂停 / 继续 / 重试」这类两字文案下会撑成一个
                                // 明显偏胖的方块。
                                //
                                // 高度从 36 → 40：官方值，也让两字文字在胶囊里有
                                // 正确的上下呼吸感（36dp 时文字贴边）。
                                TextButton(
                                    text = primaryAction.first,
                                    onClick = primaryAction.second,
                                    minWidth = ButtonDefaults.MinWidth,
                                    minHeight = ButtonDefaults.MinHeight,
                                    cornerRadius = ButtonDefaults.CornerRadius,
                                    // ## 统一用次要色（浅底 + 同色系文字）
                                    //
                                    // 早先「继续 / 重试」用 `textButtonColorsPrimary()`（主色实心蓝），
                                    // 「暂停」用 `textButtonColors()`，统一成后者 ——
                                    // 卡片右侧这颗胶囊是**行内次级操作**，实心主色过于抢眼，
                                    // 一排卡片下来整列都是蓝块。
                                    //
                                    // `textButtonColors()` 的配色来自
                                    // `secondaryVariant` / `onSecondaryVariant`，
                                    // 属于「浅底 + 同色系深字」的柔和风格。
                                    colors = ButtonDefaults.textButtonColors(),
                                )
                            }
                        }
                    }
                }
            },
            insideMargin = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        ) {
            // 文件名：**单行 + 中间省略**（`你好……更好.mp3` 那种）。
            //
            // 不能用 `TextOverflow.Ellipsis`（尾部省略）：文件名末尾是扩展名
            // （.mp4 / .jpg / .mp3），尾部省略会把它切掉，用户就看不出文件类型了。
            // `MiddleEllipsis` 同时保留开头（可辨识）和结尾（扩展名），
            // 正好符合设计稿的 `9.3.95.4405...2279af.apk`。
            Text(
                text = entity.fileName,
                fontSize = MiuixTheme.textStyles.body1.fontSize,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
            Spacer(Modifier.height(3.dp))
            // 大小与速度：**同一行两端对齐**（设计稿排版）。
            //
            // 左「190.7 MB | 314.6 MB」、右「18.9 MB/s」，中间用 weight 撑开。
            // 速度只在真正下载中显示 —— 暂停/排队时右侧留空，
            // 不用 ` · ` 拼成一整行（那样两者会挤在一起，失去「左右分栏」的观感）。
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = buildString {
                        if (task.status == DownloadStatus.COMPLETED) {
                            // 已完成：显示「文件总大小 | 下载时间」
                            //
                            // 「下载时间」是**完成的时刻**（如 `今天 14:32` / `12月13日 09:15`），
                            // 不是耗时时长 —— 用户想看的是「这个文件什么时候下的」。
                            //
                            // 为什么不显示「已下载/总大小」：已完成时两者相等，
                            // 「6.73 MB/6.73 MB」是冗余信息。
                            append(Formats.bytes(task.total.takeIf { it > 0 } ?: task.downloaded))
                            val finishedAt = task.entity.finishedAt
                            if (finishedAt > 0) {
                                append(" | ")
                                append(Formats.timestamp(finishedAt))
                            }
                        } else {
                            append(Formats.bytes(task.downloaded))
                            append(" | ")
                            append(if (task.total > 0) Formats.bytes(task.total) else "--")
                        }
                    },
                    fontSize = MiuixTheme.textStyles.footnote2.fontSize,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.weight(1f))
                if (task.speed > 0 && task.status == DownloadStatus.RUNNING) {
                    Text(
                        text = Formats.speed(task.speed),
                        fontSize = MiuixTheme.textStyles.footnote2.fontSize,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = 1,
                    )
                }
            }

            // 进度条：放在**内容列**里（不是 `bottomAction`）。
            //
            // `bottomAction` 横跨整行、位于封面下方，进度条会从卡片最左边延伸到最右边；
            // 设计稿要求它只占「封面右侧、操作按钮左侧」这一段的宽度。
            // 放进 content 列后天然与文件名左对齐、右端止于按钮。
            if (task.isActive) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { task.fraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(ProgressBarHeight),
                )
            }
        }

        // 失败原因
        if (entity.errorMessage.isNotBlank() && task.status == DownloadStatus.FAILED) {
            Text(
                text = entity.errorMessage,
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.error,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
            )
        }
    }
}

/**
 * 任务卡片里进度条的高度。
 *
 * 设计稿是很细的一条（约 6dp），不是 Miuix 默认的进度条厚度 ——
 * 卡片本身只有两行文字，粗进度条会把视觉重心抢走。
 */
private val ProgressBarHeight = 6.dp

/**
 * 浮动工具栏里的一个操作项：图标 + 文字，竖排。
 *
 * `enabled = false` 时整体降透明度并吃掉点击 —— 用于「分享」在
 * 多选超过一项时不可用（`ACTION_SEND` 只接受单个 URI）。
 */
@Composable
private fun ToolbarAction(
    icon: VariableSymbol,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val tint = if (enabled) {
        MiuixTheme.colorScheme.onSurface
    } else {
        MiuixTheme.colorScheme.onSurface.copy(alpha = 0.35f)
    }
    // ## 纯图标按钮
    //
    // 尺寸取 **Miuix `IconButtonDefaults` 的精确值**（不是目测估计）：
    // - `MinWidth = MinHeight = 40.dp`（触摸区 / 可见区）
    // - `CornerRadius = 40.dp`（即圆形）
    // - 图标 24dp
    //
    // 之前用 48dp + 26dp 图标，实际比官方大了一圈 ——
    // 这就是 `GlassFloatingToolbar` 长宽高与 Miuix 不一致的根源。
    // Miuix 的 `GlassFloatingToolbarDemo` 直接放 `IconButton`，
    // 所以工具栏内部按钮的视觉尺寸就是 40dp。
    //
    // ## `clickable` 必须在 `padding` **之后**（踩过的坑）
    //
    // 早期写成 `.clip().clickable().padding()` —— `clickable` 作用在 padding
    // **之外**的 0 尺寸区域，实际只有内容能点，触摸目标极小，
    // 表现就是「点了没反应」。
    //
    // 正确顺序：先 `size`（固定触摸区）→ 再 `clip`（涟漪裁剪）
    // → 再 `clickable`（整个 size 区域可点）。
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = remember(icon) {
                icon.toImageVector(weight = SymbolWeights.Regular, defaultSize = 24.dp)
            },
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(24.dp),
        )
    }
}

/**
 * 调起系统分享面板分享该任务的文件。
 *
 * 优先用**已落盘的 content URI**（`outputUri`）—— 那是 MediaStore 里的真实条目，
 * 其它应用能直接读。若还没落盘（任务未完成），退回分享**下载链接**，
 * 让接收方自己去取 —— 这比什么都不分享更有用。
 */
private fun shareTask(context: Context, task: DownloadViewModel.TaskUi) {
    val entity = task.entity

    // ## 本地文件已不存在时用系统 Toast 提示
    //
    // 记录还在数据库里，但用户可能在文件管理器里删掉了落盘文件，
    // 或者存储卡被卸载。此时如果照常拉起分享面板，
    // 接收方会拿到一个**打不开的 uri** —— 表现为「分享成功」但对方报错。
    //
    // 所以先校验存在性，缺失就直接 Toast 并返回，不发 intent。
    if (entity.outputUri.isNotBlank()) {
        val uri = Uri.parse(entity.outputUri)
        if (!localFileExists(context, uri)) {
            Toast.makeText(context, "该资源不存在", Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = MediaStoreWriter.resolveMime(null, entity.fileName)
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching {
            context.startActivity(Intent.createChooser(intent, "分享"))
        }.onFailure {
            Toast.makeText(context, "没有可用的分享目标", Toast.LENGTH_SHORT).show()
        }
        return
    }

    // 还没落盘：退化为分享源链接（纯文本），这是有效的分享内容
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, entity.url)
    }
    runCatching {
        context.startActivity(Intent.createChooser(intent, "分享"))
    }.onFailure {
        Toast.makeText(context, "没有可用的分享目标", Toast.LENGTH_SHORT).show()
    }
}

/**
 * 判断一个 uri 指向的本地文件是否仍存在。
 *
 * 两类 uri 各用各的判定方式：
 * - `content://`（MediaStore）→ 用 `openAssetFileDescriptor` 探测，能打开即存在；
 *   不要用 `query` 判 null，部分 ROM 对已删除条目仍返回游标。
 * - `file://` / 绝对路径 → 直接 `File.exists()`。
 *
 * 任何异常都当作「不存在」—— 权限失效（SAF 授权被撤销）时
 * 分享同样会失败，提前拦住体验更好。
 */
private fun localFileExists(context: Context, uri: Uri): Boolean = runCatching {
    if (uri.scheme == "content") {
        context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
    } else {
        val path = uri.path ?: return@runCatching false
        java.io.File(path).exists()
    }
}.getOrDefault(false)

/**
 * 任务组首/尾行的圆角。
 *
 * 与 `CardDefaults.CornerRadius` 保持一致 —— 首行圆上角、尾行圆下角，
 * 拼起来等价于一张完整的圆角大卡。
 */
private val RowCornerRadius = 16.dp

/**
 * 任务卡片右侧操作区的两种形态。
 *
 * 用枚举而不是布尔：`AnimatedContent` 的 `targetState` 需要**可比较的稳定值**，
 * 这样状态切换时它才知道该播哪个方向的过渡。用两个布尔（`selectionMode` /
 * `hasPrimary`）会组合出 4 种状态，语义也更含糊。
 */
private enum class TaskAction {
    /** 多选态：显示勾选框 */
    CHECKBOX,

    /** 普通态：显示暂停 / 继续 / 重试按钮 */
    PRIMARY,
}

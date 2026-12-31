package com.ashcrest.omni.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ashcrest.omni.core.ui.component.LocalTopAppBarCenterObstructionStart
import com.ashcrest.omni.core.ui.component.TopBarIconButton
import com.ashcrest.omni.core.ui.component.LocalTopAppBarTitleAlpha
import com.ashcrest.omni.core.ui.component.ModalOverlayHost
import com.ashcrest.omni.core.ui.component.TopLayer
import com.ashcrest.omni.core.ui.component.TopLayerHostScope
import com.ashcrest.omni.core.ui.component.overScrollVertical
import com.ashcrest.omni.core.ui.component.rememberAllowProgressiveBlur
import com.ashcrest.omni.core.ui.component.rememberIsContentScrolled
import com.ashcrest.omni.core.ui.component.rememberSidebarStartInset
import com.ashcrest.omni.core.ui.component.rememberTopAppBarExpandable
import com.ashcrest.omni.core.ui.component.topBarStartInset
import com.ashcrest.omni.core.ui.component.pageTopPadding
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.DropdownArrowEndAction
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassDropdownPopup
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassPopupAnchor
import top.yukonga.miuix.kmp.glass.GlassPopupItem
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.glass.glassPopupAnchorRow
import top.yukonga.miuix.kmp.glass.glassPopupAnchorValue
import top.yukonga.miuix.kmp.glass.rememberGlassPopupAnchor
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

/**
 * 设置模块统一的页面骨架（Miuix 玻璃材质）。
 *
 * ## 背景采样链
 *
 * 只有 `LazyColumn` 这一层挂 `Modifier.layerBackdrop(backdrop)`，
 * `GlassTopAppBar` 与玻璃按钮都在它**外面**采样：
 *
 * ```
 * Scaffold
 *   ├─ GlassTopAppBar(backdrop)      ← 采样方，不参与录制
 *   └─ Box
 *        ├─ LazyColumn.layerBackdrop ← 录制方（同时画 surface 底色）
 *        └─ popups(...)              ← 下拉浮层，必须留在录制层外
 * ```
 *
 * 这条链路和 Miuix 官方 `GlassDropdownPopupDemo` 一致。两个坑：
 *
 * 1. **录制层必须同时画不透明背景**。只录制透明层时玻璃采样到「什么都没有」，
 *    模糊会退化成黑色涂抹块。
 * 2. **下拉浮层不能放在录制层里**。`GlassDropdownPopup` 自己也要采样 backdrop，
 *    若它本身被录进去就会自采样（浮层边缘出现拖影）。
 *
 * @param onBack 为 null 时不显示返回按钮（设置首页）
 * @param popups 下拉浮层插槽；在录制层之外，收到本页的 backdrop
 * @param dialogs 对话框插槽；同样在录制层之外（`GlassDialog` 由 Scaffold 托管）
 * @param extraBottomPadding 额外底部留白（首页需要给悬浮底栏让位）
 * @param list 列表内容
 */
@Composable
internal fun SettingsPage(
    title: String,
    onBack: (() -> Unit)? = null,
    blurEnabled: Boolean = true,
    extraBottomPadding: Dp = 0.dp,
    // 标题透明度：默认沿用外壳的 `LocalTopAppBarTitleAlpha`；
    // 多选/搜索等需要「标题随状态淡入淡出」的页面可自行提供。
    titleAlpha: (() -> Float)? = null,
    // 返回图标：默认是 ChevronBackward；多选页可通过 GlassTopAppBar 的 alternateNavigationIcon 替换。
    navigationIcon: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    popups: @Composable BoxScope.(Backdrop?) -> Unit = {},
    dialogs: @Composable (Backdrop?) -> Unit = {},
    // 列表滚动状态：默认内部 remember；需要「排序/筛选后滚回顶部」的页面可传自己的进来
    listState: LazyListState = rememberLazyListState(),
    // 顶栏滚动状态：默认内部创建；需要在程序化滚动后手动校正顶栏（如排序回顶）的页面可传自己的进来
    scrollBehavior: ScrollBehavior? = null,
    // list 必须放最后：调用点用尾随 lambda 传列表内容
    list: LazyListScope.() -> Unit,
) {
    // 兜底提供 TopLayer 宿主。
    //
    // 一级页（设置 Tab）在 `MainShell` 内部，已经有一份宿主，这里会**直接复用**
    // （TopLayerHostScope 在检测到父宿主后不再自建，避免双份宿主导致浮层提交错层）。
    // 二级页（主题设置 / 关于 / 转换设置 …）由 `NavDisplay` 整页压栈，
    // 是 `MainShell` 的**兄弟节点**，看不到它的 CompositionLocal —— 此时这里自建
    // 一份全屏宿主，保证「强调色」这类玻璃下拉依旧渲染在页面所有兄弟元素之上。
    TopLayerHostScope {
        SettingsPageContent(
            title = title,
            onBack = onBack,
            blurEnabled = blurEnabled,
            extraBottomPadding = extraBottomPadding,
            titleAlpha = titleAlpha,
            navigationIcon = navigationIcon,
            actions = actions,
            popups = popups,
            dialogs = dialogs,
            listState = listState,
            externalScrollBehavior = scrollBehavior,
            list = list,
        )
    }
}

/** [SettingsPage] 的实际骨架；拆出来只为让 [TopLayerHostScope] 包在整页外层。 */
@Composable
private fun SettingsPageContent(
    title: String,
    onBack: (() -> Unit)?,
    blurEnabled: Boolean,
    extraBottomPadding: Dp,
    titleAlpha: (() -> Float)?,
    navigationIcon: (@Composable () -> Unit)?,
    actions: @Composable RowScope.() -> Unit,
    popups: @Composable BoxScope.(Backdrop?) -> Unit,
    dialogs: @Composable (Backdrop?) -> Unit,
    listState: LazyListState,
    externalScrollBehavior: ScrollBehavior?,
    list: LazyListScope.() -> Unit,
) {
    val defaultScrollBehavior = MiuixScrollBehavior()
    val scrollBehavior = externalScrollBehavior ?: defaultScrollBehavior
    // `PaddingValues` 的 start/end 要按布局方向解算（RTL 下互换），所以需要布局方向
    val layoutDirection = LocalLayoutDirection.current
    // 宽屏侧边栏让位宽度。窄屏 / 非 MainShell 场景下 LocalSidebarStartInset
    // 的默认值是 `{ 0.dp }`，这里恒为 0，等于空操作。
    val sidebarStartInset = rememberSidebarStartInset()
    // 采样源自带不透明底色：单趟不透明填充，避免录制到透明层后玻璃采到黑块
    val backdrop = rememberLayerBackdrop(backgroundColor = MiuixTheme.colorScheme.surface)

    // 「滚动后才浮起」的判定：
    // `rememberIsContentScrolled` 内部用 `contentOffset < -1f`、`overscrollOffset < -1f`
    // 判过滚，并把「向上过滚」的状态**记住**，松手回弹后不归零 ——
    // 内容不足一屏的页面（关于 / 开源许可 / 后台与权限）也能稳定看到悬浮玻璃按钮。
    // 判定状态用 snapshotFlow + 布尔 state 承载，滚动过程中不会逐帧重组整页。
    val isContentScrolled = rememberIsContentScrolled(scrollBehavior, listState)

    // 关闭模糊时把 backdrop 传成 null：GlassTopAppBar / GlassIconButton 会回落到
    // 不透明填充色，而不是「采样一个空层」导致黑块。
    val samplingBackdrop: Backdrop? = if (blurEnabled) backdrop else null

    // 小窗 / 分屏**不再关闭**渐进式模糊：上一轮的多窗口门控是误判（band 高度跟随顶栏自身高度，
    // 不会越过顶栏把内容截断），详见 rememberAllowProgressiveBlur 的注释。
    // 现在只剩「窗口高度 < 200dp 的极端小窗」这一档兜底降级。
    val allowProgressiveBlur = rememberAllowProgressiveBlur()

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        // 透明容器：底色由录制层自己画，避免转场时遮住下层页面
        containerColor = Color.Transparent,
        topBar = {
            GlassTopAppBar(
                title = title,
                // 渐进式模糊：顶栏顶部最强（32dp）、向下渐变到清晰。
                // 需要非空 backdrop + 运行时 shader 支持，否则自动回退渐变 band。
                // 只有窗口高度 < 200dp 的极端小窗才降级（见 allowProgressiveBlur 注释）。
                progressiveBlur = blurEnabled && allowProgressiveBlur,
                // 宽屏有侧栏时关闭大标题：侧栏已指示当前页，大标题只会把内容压低
                expandable = rememberTopAppBarExpandable(),
                // Rail 展开时整个顶栏内容右移，避开面板；收起时标题避开居中胶囊
                contentModifier = Modifier.topBarStartInset(),
                centerObstructionStart = LocalTopAppBarCenterObstructionStart.current,
                // 收起侧栏后标题淡出：此时整条内容横贯屏幕，标题多余
                titleAlpha = titleAlpha ?: LocalTopAppBarTitleAlpha.current,
                // 悬浮玻璃按钮：**滚动后才出现**。
                //
                // 语义见 `rememberIsContentScrolled`：`contentOffset < -1f` /
                // `overscrollOffset < -1f` 阈值 + **粘滞**，向上过滚触发后松手不归零，
                // 因此内容不足一屏的二级页（关于 / 开源许可）上滑一次也能稳定浮起。
                // 注意**不能**恒传 true —— 那会让按钮在页面静止时就带玻璃底，
                // 看起来像「常驻悬浮」，与 HyperOS 的「滚动才浮起」不符。
                isContentScrolled = isContentScrolled,
                backdrop = samplingBackdrop,
                scrollBehavior = scrollBehavior,
                navigationIcon = navigationIcon ?: {
                    if (onBack != null) {
                        // 左上角返回按钮与右上角动作共用 TopBarIconButton
                        TopBarIconButton(
                            icon = remember {
                                MiuixIcons.Symbol.ChevronBackward.toImageVector(defaultSize = 28.dp)
                            },
                            contentDescription = "返回",
                            onClick = onBack,
                        )
                    }
                },
                actions = actions,
            )
        },
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    // 记录次序：layerBackdrop 在外、background 在内，所以底色也进录制层。
                    // 底色同时在采样源的 backgroundColor 里给了一份（模糊关闭时由这里的
                    // .background 兜底），保证任何分支下玻璃都不会采到透明层。
                    .then(if (blurEnabled) Modifier.layerBackdrop(backdrop) else Modifier)
                    .background(MiuixTheme.colorScheme.surface)
                    .scrollEndHaptic()
                    .overScrollVertical(scrollBehavior)
                    .nestedScroll(scrollBehavior.nestedScrollConnection),
                // 与 overScrollVertical 配套：关掉 Compose 默认过滚，避免两套效果叠加
                overscrollEffect = null,
                contentPadding = PaddingValues(
                    top = pageTopPadding(innerPadding),
                    bottom = extraBottomPadding,
                    // 横屏缺口 / 侧边导航栏：**必须把 Scaffold 给的 start/end 也用上**。
                    //
                    // Miuix `Scaffold` 的 `contentWindowInsets` 默认是
                    // `systemBars ∪ displayCutout`，并且已经 `exclude` 掉祖先消费过的 inset，
                    // 所以 `innerPadding` 的 start/end 就是「本页还需要避让的横向安全区」。
                    // 之前只取 top/bottom、把 start/end 丢掉，正是横屏内容压到挖孔下的原因。
                    //
                    // 用 `contentPadding` 而不是 modifier padding：底色仍然铺满全宽，
                    // 缺口下方不会出现一条空白色带；列表也仍能滚到缺口区域之外。
                    // 一级页（设置 Tab）在 MainShell 里，缺口已被 reserveRailSpace 消费，
                    // 这里算出来就是 0，不会叠加第二遍。
                    start = innerPadding.calculateStartPadding(layoutDirection) + sidebarStartInset,
                    end = innerPadding.calculateEndPadding(layoutDirection),
                ),
                content = list,
            )

            // 浮层留在录制层之外，且必须保持 composed（内部用 show 控制显隐）
            popups(samplingBackdrop)

            // GlassDialog 由 Scaffold 的 MiuixPopupHost 托管，同样不能进录制层
            dialogs(samplingBackdrop)
        }
    }
}

// ---------------------------------------------------------------- 下拉选择行

/**
 * 下拉行的显隐 / 锚点状态。
 *
 * 由页面持有，同时喂给 [DropdownSettingRow]（录制锚点范围）与
 * [DropdownPopup]（按锚点定位面板）。
 */
@Stable
internal class DropdownState(val anchor: GlassPopupAnchor) {
    var show by mutableStateOf(false)
    var anchorBounds by mutableStateOf(Rect.Zero)
}

@Composable
internal fun rememberDropdownState(): DropdownState {
    val anchor = rememberGlassPopupAnchor()
    return remember(anchor) { DropdownState(anchor) }
}

/**
 * 一行「标题 + 当前值 + 下拉箭头」的玻璃下拉入口。
 *
 * `glassPopupAnchorRow` 记录整行范围用于面板定位，`glassPopupAnchorValue`
 * 让面板与右侧的值对齐。
 *
 * 触感反馈照抄 Miuix `GlassDropdownPreference` 的标准做法：
 * 打开面板时 `ContextClick`，选中项时 `Confirm`（见 [DropdownPopup]）。
 * Miuix 的 `GlassPopupItem` / `BasicComponent` 自身**不内置**任何 haptic，
 * 只有 `*DropdownPreference` / `*DropdownMenu` 系列在调用点自己发，
 * 所以自绘下拉行必须由调用方补上。
 */
@Composable
internal fun DropdownSettingRow(
    title: String,
    value: String,
    state: DropdownState,
    summary: String? = null,
) {
    val actionColor = MiuixTheme.colorScheme.onSurfaceVariantActions
    val hapticFeedback = LocalHapticFeedback.current

    BasicComponent(
        title = title,
        summary = summary,
        modifier = Modifier
            .glassPopupAnchorRow(state.anchor)
            .onGloballyPositioned { state.anchorBounds = it.boundsInWindow() },
        onClick = {
            state.show = true
            hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
        },
        onClickLabel = title,
        // 与 GlassDropdownPreference 一致：面板展开期间保持按下态反馈
        role = Role.DropdownList,
        holdDownState = state.show,
        endActions = {
            Row(
                modifier = Modifier.glassPopupAnchorValue(state.anchor),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = value,
                    modifier = Modifier.padding(end = 8.dp),
                    fontSize = MiuixTheme.textStyles.body2.fontSize,
                    color = actionColor,
                )
                DropdownArrowEndAction(actionColor = actionColor)
            }
        },
    )
}

/**
 * 玻璃下拉面板。
 *
 * 必须作为 [SettingsPage] 的 `popups` 插槽内容（BoxScope 且位于录制层外）。
 * 不要用 `if (state.show)` 包裹调用 —— 组件靠 `show` 参数跑离场动画。
 *
 * ## 为什么包一层 [TopLayer]
 *
 * `GlassDropdownPopup` 是 **`BoxScope` 浮层**（不是 `Scaffold` 托管的
 * `MiuixPopupHost` 家族），写在页面 content 里就必然被 `Scaffold` 的
 * `bottomBar` 盖住 —— `Scaffold` 的放置顺序是 content 先、bottomBar 后。
 * 表现就是「设置页点『强调色』，菜单下半部分被悬浮底栏吃掉」。
 *
 * 提交到 [TopLayer] 后，面板由 `MainShell` 最外层的 [TopLayerHost] 渲染，
 * 位于底栏之上。注意以下几点不能动：
 * - **`backdrop` 必须显式传参**（不能从 CompositionLocal 隐式摸）：
 *   浮层要采样的是**本页**的 backdrop，而宿主在录制层之外，拿不到页面的隐式值。
 * - **`anchorBounds` 仍是窗口坐标**（`boundsInWindow()`），
 *   `TopLayerHost` 是贴窗口原点的全屏 Box，所以对位不变。
 * - **保持 `show` 驱动、不要 `if (show)` 包裹**：离场动画依赖组件一直留在组合里。
 *
 * 选中项的 `Confirm` 触感属于本组件的职责：`GlassPopupItem` 只做
 * `selectable`，没有任何 haptic（Miuix 把触感交给上层容器）。
 */
@Composable
internal fun BoxScope.DropdownPopup(
    state: DropdownState,
    backdrop: Backdrop?,
    items: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    val hapticFeedback = LocalHapticFeedback.current

    // ## 展开期间禁用横滑返回
    //
    // `GlassDropdownPopup` 是自绘浮层，`NavDisplay` 完全不知道它开着 ——
    // 用户手指落在面板上横向一划，整页就开始返回、菜单悬在原地。
    //
    // 这里把展开状态上报给外壳（`ModalOverlayHost` → `LocalModalOverlay`），
    // 外壳据此把 `swipeDismiss` 切成 `None`。
    //
    // 放在 `DropdownPopup` 里而不是每个页面手写：全项目有十几处下拉，
    // 逐处补必然漏。这里一处覆盖全部。
    ModalOverlayHost(active = state.show)

    TopLayer {
        GlassDropdownPopup(
            show = state.show,
            onDismissRequest = { state.show = false },
            anchorBounds = state.anchorBounds,
            backdrop = backdrop,
            anchor = state.anchor,
        ) {
            items.forEachIndexed { index, text ->
                GlassPopupItem(
                    text = text,
                    selected = index == selectedIndex,
                    onClick = {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.Confirm)
                        onSelect(index)
                        state.show = false
                    },
                )
            }
        }
    }
}

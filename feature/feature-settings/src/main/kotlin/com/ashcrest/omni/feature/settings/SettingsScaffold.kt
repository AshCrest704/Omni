package com.ashcrest.omni.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.DropdownArrowEndAction
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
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
import top.yukonga.miuix.kmp.utils.overScrollVertical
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
    actions: @Composable RowScope.() -> Unit = {},
    popups: @Composable BoxScope.(Backdrop?) -> Unit = {},
    dialogs: @Composable (Backdrop?) -> Unit = {},
    // list 必须放最后：调用点用尾随 lambda 传列表内容
    list: LazyListScope.() -> Unit,
) {
    val scrollBehavior = MiuixScrollBehavior()
    val listState = rememberLazyListState()
    // 采样源自带不透明底色：单趟不透明填充，避免录制到透明层后玻璃采到黑块
    val backdrop = rememberLayerBackdrop(backgroundColor = MiuixTheme.colorScheme.surface)

    // 关闭模糊时把 backdrop 传成 null：GlassTopAppBar / GlassIconButton 会回落到
    // 不透明填充色，而不是「采样一个空层」导致黑块。
    val samplingBackdrop: Backdrop? = if (blurEnabled) backdrop else null

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        // 透明容器：底色由录制层自己画，避免转场时遮住下层页面
        containerColor = Color.Transparent,
        topBar = {
            GlassTopAppBar(
                title = title,
                // 渐进式模糊：顶栏顶部最强（32dp）、向下渐变到清晰。
                // 需要非空 backdrop + 运行时 shader 支持，否则自动回退渐变 band。
                progressiveBlur = blurEnabled,
                // 玻璃按钮常驻（关键修复）：
                // 该参数只驱动按钮材质进度，**不门控** backdrop 采样。
                // 传常量 true 而不是 listState.canScrollBackward —— 后者在内容不足一屏时
                // 恒为 false，导致返回按钮没有玻璃底，表现为「只有长列表才有玻璃」。
                isContentScrolled = true,
                backdrop = samplingBackdrop,
                scrollBehavior = scrollBehavior,
                navigationIcon = {
                    if (onBack != null) {
                        GlassIconButton(onClick = onBack) {
                            Icon(
                                imageVector = MiuixIcons.Symbol.ChevronBackward.toImageVector(
                                    defaultSize = 28.dp,
                                ),
                                contentDescription = "返回",
                                tint = MiuixTheme.colorScheme.onSurface,
                            )
                        }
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
                    .overScrollVertical()
                    .nestedScroll(scrollBehavior.nestedScrollConnection),
                contentPadding = PaddingValues(
                    top = innerPadding.calculateTopPadding(),
                    bottom = extraBottomPadding,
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
 * 让面板与右侧的值对齐（与 MIUI 下拉偏好观感一致）。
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

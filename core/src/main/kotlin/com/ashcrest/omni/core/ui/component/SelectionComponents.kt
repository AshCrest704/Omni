package com.ashcrest.omni.core.ui.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Checkbox as MiuixCheckbox
import top.yukonga.miuix.kmp.glass.GlassMotion
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.Close1
import top.yukonga.miuix.kmp.symbol.toImageVector

/**
 * 多选页共享元素：把「下载页 / 转换记录页 / 应用选择页」重复了 3 份的多选零件收成一处。
 *
 * 包含：
 * - [rememberSelectionTopBar]：顶栏标题（普通标题 ↔ 已选择 N 项）+ 返回/取消选择两态图标 +
 *   全选动作，配合 `GlassTopAppBar` 的 `alternateNavigationIcon` / `alternateActions`
 *   原生进出场动画使用；
 * - [SelectionActionBar]：底部操作栏（Miuix `GlassActionBar`），进出场动画与底部 inset
 *   由组件负责，两个多选页共用同一份；
 * - [SelectionSystemHost]：返回键逐级处理（弹窗 → 多选 → 上一级）+ 模态遮罩登记；
 * - [SelectionCheckboxTransition]：行尾「普通内容 ↔ 勾选框」的出现/消失动画；
 * - [animatedListItem]：列表卡片出现/消失/移动的过渡动画（animateItem）。
 */

/**
 * 记住一份多选页顶栏：[SelectionUiState] + 标题文案 + 返回图标 + 全选动作。
 *
 * ```kotlin
 * val topBar = rememberSelectionTopBar(selection, "下载", visibleKeys)
 * GlassTopAppBar(
 *     title = topBar.title,
 *     titleAlpha = { baseTitleAlpha() * topBar.titleAlpha() },
 *     navigationIcon = { topBar.RegularNavigationIcon(onBack) },
 *     actions = { NormalActions() },
 *     showAlternateButtons = selection.selectionMode,
 *     alternateNavigationIcon = { topBar.AlternateNavigationIcon() },
 *     alternateActions = { topBar.AlternateActions() },
 * )
 * ```
 *
 * @param selectableKeys 当前可全选的 key 列表（受筛选影响，通常是当前页可见项）
 */
@Composable
fun rememberSelectionTopBar(
    selection: SelectionUiState,
    baseTitle: String,
    selectableKeys: List<String>,
): SelectionTopBar {
    val (title, titleAlpha) = rememberSelectionTopBarTitle(
        baseTitle = baseTitle,
        selectionMode = selection.selectionMode,
        selectedCount = selection.selectedKeys.size,
    )
    return SelectionTopBar(
        selection = selection,
        title = title,
        titleAlpha = titleAlpha,
        selectableKeys = selectableKeys,
    )
}

/** [rememberSelectionTopBar] 返回的顶栏零件集合。 */
class SelectionTopBar internal constructor(
    val selection: SelectionUiState,
    val title: String,
    val titleAlpha: () -> Float,
    private val selectableKeys: List<String>,
) {
    /** 顶栏左侧普通态：返回箭头。动画由 `GlassTopAppBar` 的 alternate 槽位驱动。 */
    @Composable
    fun RegularNavigationIcon(onBack: () -> Unit) {
        TopBarIconButton(
            icon = remember { MiuixIcons.Symbol.ChevronBackward.toImageVector(defaultSize = 28.dp) },
            contentDescription = "返回",
            onClick = onBack,
        )
    }

    /** 顶栏左侧多选态：取消选择。 */
    @Composable
    fun AlternateNavigationIcon() {
        TopBarIconButton(
            icon = remember { MiuixIcons.Symbol.Close1.toImageVector(defaultSize = 28.dp) },
            contentDescription = "取消选择",
            onClick = selection::exitSelection,
        )
    }

    /**
     * 顶栏右侧多选态：全选 / 取消全选。
     *
     * 外层 `alternateActions` 只负责「普通态 ↔ 多选态」的槽位切换；多选态期间切换筛选标签
     * 造成可全选条目为空时，外层可见状态不变，因此按钮自身的显隐由 [TopBarActionVisibility]
     * 按 `GlassActionBar` 的进出场动画处理。
     */
    @Composable
    fun AlternateActions() {
        val hasSelectable = selectableKeys.isNotEmpty()
        val selectedKeys = selection.selectedKeys
        val allSelected = hasSelectable && selectableKeys.all { selectedKeys[it] == true }
        val retained = remember { object { var allSelected = false } }
        if (hasSelectable) retained.allSelected = allSelected

        TopBarActionVisibility(visible = hasSelectable) {
            GlassTopBarSelectAllAction(
                allSelected = if (hasSelectable) allSelected else retained.allSelected,
                enabled = hasSelectable,
                onToggleSelectAll = {
                    if (allSelected) {
                        selectedKeys.clear()
                    } else {
                        selectableKeys.forEach { selectedKeys[it] = true }
                    }
                },
            )
        }
    }
}

/**
 * 多选页共享的「系统返回 + 模态遮罩」登记。
 *
 * @param extraModalActive 额外的模态态（如页面自己的菜单打开）
 * @param beforeBack 返回键优先拦截（如搜索浮层打开时先关搜索）；返回 true 表示已处理
 */
@Composable
fun SelectionSystemHost(
    selection: SelectionUiState,
    extraModalActive: Boolean = false,
    beforeBack: () -> Boolean = { false },
) {
    ModalOverlayHost(
        active = extraModalActive ||
            selection.selectionMode ||
            selection.deleteDialogOpen ||
            selection.renameDialogOpen,
    )
    BackInterceptorHost {
        if (beforeBack()) true else selection.handleBack()
    }
}

/**
 * 行尾「普通内容 ↔ 勾选框」过渡动画（与下载页 / 转换记录页的历史实现同一套规格）。
 *
 * ## 为什么不能用 `AnimatedVisibility`
 *
 * 多选态在 `endActions` 这类 slot 里往往是 `if (selectionMode) {...} else null`，
 * 首次组合时 `AnimatedVisibility` 的 `visible` 已是 true —— 进场动画不会播。
 * 这里用 `AnimatedContent` **始终组合**：普通态渲染 [normalContent]，
 * 多选态渲染 `MiuixCheckbox`，切换时 `fadeIn/fadeOut` + `SizeTransform(clip = false)`
 * 让宽度弹开、内容自然让位。
 *
 * @param normalContent 普通态的行尾内容（下载页是「暂停/继续/重试」按钮，其余页为空）
 * @param checkboxStartGap 勾选框前留白（自绘 Row 的页面用；BasicComponent 的 endActions 无需）
 */
@Composable
fun SelectionCheckboxTransition(
    selectionMode: Boolean,
    checked: Boolean,
    modifier: Modifier = Modifier,
    label: String = "selectionCheckbox",
    checkboxStartGap: Dp = 0.dp,
    normalContent: @Composable () -> Unit = {},
) {
    AnimatedContent(
        modifier = modifier,
        targetState = selectionMode,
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
        label = label,
    ) { inSelection ->
        if (inSelection) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (checkboxStartGap > 0.dp) {
                    Spacer(Modifier.size(checkboxStartGap))
                }
                MiuixCheckbox(
                    state = if (checked) ToggleableState.On else ToggleableState.Off,
                    // 点击交给外层 Card，避免一次点击被消费两次
                    onClick = null,
                )
            }
        } else {
            normalContent()
        }
    }
}

/**
 * 列表卡片出现 / 消失 / 移动的共享过渡（`LazyItemScope.animateItem()`）。
 *
 * 下载页 / 转换记录页删除、新增任务时用的就是这套默认 `animateItem()`；
 * 应用选择页的搜索、排序、过滤导致的增删与换位也复用这一份，
 * 不在每个页面各自写 `Modifier.animateItem()`。
 */
fun LazyItemScope.animatedListItem(base: Modifier = Modifier): Modifier = base.animateItem()

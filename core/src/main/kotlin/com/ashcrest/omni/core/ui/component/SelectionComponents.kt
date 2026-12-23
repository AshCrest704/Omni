package com.ashcrest.omni.core.ui.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Checkbox as MiuixCheckbox
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassFloatingToolbar
import top.yukonga.miuix.kmp.glass.GlassMotion

/**
 * 多选页共享元素：把「下载页 / 转换记录页 / 应用选择页」重复了 3 份的多选零件收成一处。
 *
 * 包含：
 * - [rememberSelectionTopBar]：顶栏标题（普通标题 ↔ 已选择 N 项）+ 返回/取消选择两态图标 +
 *   全选动作，三个页面同一份实现；
 * - [SelectionFloatingToolbar]：底部浮动工具栏（GlassSelectionToolbar + GlassFloatingToolbar
 *   + GlassToolbarRow），进出场动画与间距统一；
 * - [SelectionSystemHost]：返回键逐级处理（弹窗 → 多选 → 上一级）+ 模态遮罩登记；
 * - [SelectionCheckboxTransition]：行尾「普通内容 ↔ 勾选框」的出现/消失动画；
 * - [animatedListItem]：列表卡片出现/消失/移动的过渡动画（animateItem）。
 */

/**
 * 记住一份多选页顶栏：[SelectionUiState] + 标题文案 + 返回图标 + 全选动作。
 *
 * ```kotlin
 * val topBar = rememberSelectionTopBar(selection, "下载", visibleKeys, "downloadTopBar")
 * GlassTopAppBar(
 *     title = topBar.title,
 *     titleAlpha = { baseTitleAlpha() * topBar.titleAlpha() },
 *     navigationIcon = { topBar.NavigationIcon(onBack) },
 *     actions = { topBar.Actions { NormalActions() } },
 * )
 * ```
 *
 * @param selectableKeys 当前可全选的 key 列表（受筛选影响，通常是当前页可见项）
 * @param label 无障碍/过渡动画的稳定标识前缀，每页不同
 */
@Composable
fun rememberSelectionTopBar(
    selection: SelectionUiState,
    baseTitle: String,
    selectableKeys: List<String>,
    label: String,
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
        label = label,
    )
}

/** [rememberSelectionTopBar] 返回的顶栏零件集合。 */
class SelectionTopBar internal constructor(
    val selection: SelectionUiState,
    val title: String,
    val titleAlpha: () -> Float,
    private val selectableKeys: List<String>,
    private val label: String,
) {
    /** 顶栏左侧：普通态返回箭头 / 多选态取消选择（[GlassTopBarNavIcon]）。 */
    @Composable
    fun NavigationIcon(onBack: () -> Unit) {
        GlassTopBarNavIcon(
            selectionMode = selection.selectionMode,
            onBack = onBack,
            onExitSelection = selection::exitSelection,
            label = "${label}Nav",
        )
    }

    /**
     * 顶栏右侧：多选态显示全选 / 取消全选；普通态显示 [normalActions]
     * （[normalVisible] 为 false 时普通态什么都不显示，例如转换记录页）。
     *
     * @param keepNormalActionsInSelection 多选态是否仍显示 [normalActions]
     *   （例如「选择应用」页需要保留搜索 / 排序 / 更多过滤）。
     *   为 true 时多选态渲染为 `全选 + normalActions` 同一行。
     */
    @Composable
    fun Actions(
        normalVisible: Boolean = true,
        keepNormalActionsInSelection: Boolean = false,
        normalActions: @Composable () -> Unit,
    ) {
        val selectionMode = selection.selectionMode
        val selectedKeys = selection.selectedKeys
        val hasSelectable = selectableKeys.isNotEmpty()
        val allSelected = hasSelectable && selectableKeys.all { selectedKeys[it] == true }

        val actionState = when {
            selectionMode && hasSelectable -> 1 // 全选
            selectionMode || !normalVisible -> 2 // 空（仅占位过渡）
            else -> 0 // 普通动作
        }
        TopBarStateContent(
            state = actionState,
            contentAlignment = Alignment.CenterEnd,
            label = "${label}Actions",
        ) { stateKey ->
            when (stateKey) {
                1 -> {
                    val selectAll: @Composable () -> Unit = {
                        GlassTopBarSelectAllAction(
                            allSelected = allSelected,
                            onToggleSelectAll = {
                                if (allSelected) {
                                    selectedKeys.clear()
                                } else {
                                    selectableKeys.forEach { selectedKeys[it] = true }
                                }
                            },
                        )
                    }
                    if (keepNormalActionsInSelection) {
                        // 多选态仍保留普通动作（如应用选择页的搜索 / 排序 / 过滤）：
                        // 全选在最右，normalActions 放在它左边；按钮组间距沿用 TopBarActionRow。
                        TopBarActionRow {
                            selectAll()
                            normalActions()
                        }
                    } else {
                        selectAll()
                    }
                }

                0 -> normalActions()
                else -> Unit
            }
        }
    }
}

/**
 * 多选底部浮动工具栏容器：`GlassSelectionToolbar`（进出场 + 底部 inset）
 * + `GlassFloatingToolbar` + `GlassToolbarRow`。三个页面共用同一套间距与圆角。
 */
@Composable
fun SelectionFloatingToolbar(
    visible: Boolean,
    backdrop: Backdrop?,
    content: @Composable RowScope.() -> Unit,
) {
    GlassSelectionToolbar(visible = visible) {
        GlassFloatingToolbar(
            backdrop = backdrop,
            cornerRadius = 20.dp,
        ) {
            GlassToolbarRow(content = content)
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

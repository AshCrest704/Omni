package com.ashcrest.omni.core.ui.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassActionBar
import top.yukonga.miuix.kmp.glass.GlassNavigationItem
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.symbol.SymbolWeights
import top.yukonga.miuix.kmp.symbol.VariableSymbol

/**
 * 多选操作栏里的一个动作项。
 *
 * `GlassActionBar` 的 item 只能描述「图标 + 文案」，没有禁用态与点击回调，
 * 所以这里把 [onClick] 与 [enabled] 一起带上，由 [SelectionActionBar] 统一转成
 * `GlassNavigationItem` 并在 `onAction` 里分发。
 *
 * @param label 动作名称，同时作为 `GlassNavigationItem.label` 与无障碍描述
 * @param enabled 为 false 时点击无效（`GlassActionBar` 没有禁用态，只保留图标外观）
 */
data class SelectionAction(
    val icon: VariableSymbol,
    val label: String,
    val enabled: Boolean = true,
    val onClick: () -> Unit,
)

/**
 * 多选底部操作栏：Miuix 官方 `GlassActionBar`。
 *
 * 取代早先自造的 `GlassSelectionToolbar + GlassFloatingToolbar + GlassToolbarRow +
 * GlassToolbarAction` 组合 —— rc07 起 Miuix 自带 `GlassActionBar`，进出场动画
 * （`GlassMotion.actionBarFade` / `actionBarSlide`）、底部布局、圆角材质与
 * 无障碍语义都由组件负责，项目不再自己写 `AnimatedVisibility` 与底部 inset。
 *
 * ## 为什么外层还要包一层 `Box`
 *
 * 页面把操作栏放在 `Scaffold` 的 content 里（`TopLayer` 会盖住 `GlassDialog`），
 * `GlassActionBar` 在 content 里需要贴底居中：
 * - 外层 `Box(fillMaxSize)` 提供参考系，`Alignment.BottomCenter` 把它推到底部；
 * - `padding(bottom = innerPadding.calculateBottomPadding())` 让出系统导航栏 / 手势条
 *   （`GlassActionBar` 自身只处理水平 cutout/navigationBar，不扣底部 inset），
 *   与列表底部 `contentPadding` 用的是同一个 `innerPadding`。
 *
 * `visible = false` 时 `GlassActionBar` 内部 `AnimatedVisibility` 仍会播完退场动画，
 * 所以调用点**不要**用 `if (visible)` 包裹。
 *
 * @param visible 是否显示（通常是「多选态且已选中至少一项」）
 * @param actions 动作列表，顺序即栏内顺序
 * @param bottomPadding 底部额外留白，一般传 `innerPadding.calculateBottomPadding()`
 */
@Composable
fun SelectionActionBar(
    visible: Boolean,
    backdrop: Backdrop?,
    actions: List<SelectionAction>,
    bottomPadding: Dp,
    modifier: Modifier = Modifier,
) {
    val items = actions.map { action ->
        GlassNavigationItem(
            icon = action.icon.toImageVector(weight = SymbolWeights.Regular, defaultSize = 24.dp),
            label = action.label,
            contentDescription = action.label,
            badge = null,
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(bottom = bottomPadding),
        contentAlignment = Alignment.BottomCenter,
    ) {
        // 用 Miuix 默认的进入延迟（100ms）：多选栏从底栏位置接替出现，不闪现。
        GlassActionBar(
            items = items,
            onAction = { index ->
                val action = actions.getOrNull(index) ?: return@GlassActionBar
                if (action.enabled) action.onClick()
            },
            backdrop = backdrop,
            visible = visible,
        )
    }
}


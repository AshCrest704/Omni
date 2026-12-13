package com.ashcrest.omni.core.ui.component.liquid

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.blur
import top.yukonga.miuix.kmp.blur.drawBackdrop
import top.yukonga.miuix.kmp.glass.GlassNavigationItem
import top.yukonga.miuix.kmp.material.EdgeLightSource
import top.yukonga.miuix.kmp.material.EdgePeak
import top.yukonga.miuix.kmp.material.EdgeStroke
import top.yukonga.miuix.kmp.material.drawEdgeStroke
import androidx.compose.ui.graphics.vector.ImageVector
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.SidebarCollapse
import top.yukonga.miuix.kmp.icon.symbol.SidebarExpand
import top.yukonga.miuix.kmp.symbol.SymbolWeights
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 折叠态胶囊宽度。 */
private val CollapsedRailWidth = 56.dp

/** 展开态面板宽度（与 `GlassNavigationRailDefaults.ExpandedWidth` 一致）。 */
private val ExpandedRailWidth = 250.dp

/** 面板与窗口边缘的间距（与 `GlassNavigationRailDefaults.Margin` 一致）。 */
private val RailMargin = 12.dp

/** 面板圆角。 */
private val RailCornerRadius = 28.dp

/** 单个导航行的高度。 */
private val RailRowHeight = 48.dp

/**
 * iOS 液态玻璃风格的宽屏侧边导航栏（AndroidLiquidGlass 绘制方案）。
 *
 * ## 为什么不用 `GlassNavigationRail` 换材质
 *
 * 试过两条路，都拿不到折射：
 * 1. `material = GlassMaterials.dialogGlass(...)` → 一块死板的磨砂矩形
 *    （`GlassMaterial` 只有 `blurRadius` + 三层混色，**不含折射**）；
 * 2. `material = null` + `style = GlassStyles.Bold` → 仍无折射
 *    （`GlassStyle` 着色器管线在这台设备上没有产出折射效果）。
 *
 * 而**竖屏 iOS 底栏有效**，因为它走的是另一套：AndroidLiquidGlass 的
 * `drawBackdrop { vibrancy(); blur(); lens() }` —— 绘制阶段直接对 backdrop
 * 采样并做折射，不依赖 `GlassStyle`。
 *
 * 所以这里改为自绘面板视觉，用与竖屏底栏**完全相同**的效果链。
 *
 * ## 与 `GlassNavigationRail` 的分工
 *
 * 状态机（展开/折叠动画）仍由外部的 `GlassNavigationRailState` 驱动，
 * 本组件只从 `progress` 读取进度。这样：
 * - `LocalSidebarStartInset` 的内容让位与面板宽度天然同步；
 * - 顶栏的 `topBarStartInset` / `titleAlpha` 也共用同一个 `progress`。
 *
 * ## progress 的读取时机
 *
 * **不在组合期读**。`progress()` 在以下两处求值：
 * - `Modifier.layout` 里决定宽度（布局阶段）
 * - `graphicsLayer` 里决定文字透明度（绘制阶段）
 *
 * 两者都不触发重组，因此 morph 动画期间整个侧边栏不会逐帧重组。
 */
@Composable
fun IosLiquidGlassNavigationRail(
    items: List<GlassNavigationItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    backdrop: Backdrop?,
    progress: () -> Float,
    expanded: Boolean,
    /** 点击面板顶部的切换按钮时回调（`GlassNavigationRailState.expanded` 取反即可）。 */
    onToggleExpanded: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    val isDark = MiuixTheme.colorScheme.background.luminance() < 0.5f
    val accent = MiuixTheme.colorScheme.primary
    val surfaceContainer = MiuixTheme.colorScheme.surfaceContainer
    // 关闭模糊时退化为不透明容器色（与竖屏底栏一致的降级策略）
    val containerColor = if (backdrop != null) surfaceContainer.copy(alpha = 0.4f) else surfaceContainer

    val panelShape = remember { RoundedCornerShape(RailCornerRadius) }

    Box(
        modifier = modifier
            .fillMaxSize()
            // 缺口 / 系统栏让位：只让起始边（侧边栏贴着左边）
            .windowInsetsPadding(
                WindowInsets.displayCutout.union(WindowInsets.navigationBars)
                    .only(WindowInsetsSides.Start),
            )
            .padding(start = RailMargin),
        contentAlignment = Alignment.TopStart,
    ) {
        Column(
            modifier = Modifier
                // 宽度在布局阶段由 progress 决定 —— 不参与重组
                .railWidth(progress)
                .clip(panelShape)
                .dropShadow(
                    shape = panelShape,
                    shadow = Shadow(
                        radius = 12.dp,
                        color = Color.Black,
                        alpha = if (isDark) 0.24f else 0.12f,
                    ),
                )
                .then(
                    if (backdrop != null) {
                        Modifier.drawBackdrop(
                            backdrop = backdrop,
                            shape = { panelShape },
                            effects = {
                                padding = maxOf(padding, 48.dp.toPx())
                                vibrancy()
                                blur(4.dp.toPx(), 4.dp.toPx())
                                // 折射：这是「液态」感的来源，参数与竖屏 iOS 底栏一致
                                lens(
                                    refractionHeight = 24.dp.toPx(),
                                    refractionAmount = 24.dp.toPx(),
                                )
                            },
                            onDrawFront = {
                                drawEdgeStroke(
                                    shape = panelShape,
                                    stroke = railSpecular,
                                    alpha = 0.75f,
                                )
                            },
                            onDrawSurface = { drawRect(containerColor) },
                        )
                    } else {
                        Modifier.background(containerColor, panelShape)
                    },
                )
                .padding(4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            // 顶部切换按钮：展开 / 折叠面板（与 GlassNavigationRail 的 showToggle 对应）。
            // 自绘面板不会自动带这个按钮，必须显式提供，否则用户无法折叠侧边栏。
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(RailRowHeight)
                    .clip(RoundedCornerShape(24.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClick = onToggleExpanded,
                    )
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    modifier = Modifier.size(24.dp),
                    imageVector = rememberSidebarToggleIcon(expanded),
                    contentDescription = if (expanded) "折叠侧边栏" else "展开侧边栏",
                    tint = MiuixTheme.colorScheme.onSurface,
                )
            }

            items.forEachIndexed { index, item ->
                val isSelected = index == selectedIndex
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(RailRowHeight)
                        .clip(RoundedCornerShape(24.dp))
                        .then(
                            if (isSelected) {
                                Modifier.background(
                                    accent.copy(alpha = if (isDark) 0.20f else 0.12f),
                                )
                            } else {
                                Modifier
                            },
                        )
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Tab,
                            onClick = { onSelect(index) },
                        )
                        .semantics { selected = isSelected }
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        modifier = Modifier.size(24.dp),
                        imageVector = item.icon,
                        contentDescription = item.contentDescription ?: item.label,
                        tint = if (isSelected) accent else MiuixTheme.colorScheme.onSurface,
                    )
                    // 文字：折叠态被面板宽度裁掉，用绘制阶段的 alpha 做淡出
                    Text(
                        text = item.label.orEmpty(),
                        fontSize = MiuixTheme.textStyles.body1.fontSize,
                        color = if (isSelected) accent else MiuixTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.graphicsLayer {
                            // 绘制阶段读 progress，不触发重组
                            alpha = progress().coerceIn(0f, 1f)
                        },
                    )
                }
            }
        }
    }
}

/**
 * 由 [progress] 决定面板宽度（布局阶段求值）。
 *
 * 用 `layout` 而不是 `width(dp)`：后者需要在组合期把 `progress()` 读成具体 Dp，
 * 会导致 morph 动画每帧重组整个侧边栏。`layout` 里读值只触发重新测量。
 */
private fun Modifier.railWidth(progress: () -> Float): Modifier = layout { measurable, constraints ->
    val p = progress().coerceIn(0f, 1f)
    val widthDp = CollapsedRailWidth.value + (ExpandedRailWidth.value - CollapsedRailWidth.value) * p
    val widthPx = widthDp.dp.roundToPx().coerceIn(0, constraints.maxWidth)
    val placeable = measurable.measure(
        constraints.copy(minWidth = widthPx, maxWidth = widthPx),
    )
    layout(widthPx, placeable.height) {
        placeable.place(0, 0)
    }
}

/**
 * 侧边栏面板的边缘高光参数（对齐竖屏 iOS 底栏的 `iosIndicatorSpecular`）。
 *
 * 与竖屏底栏的区别：这里**不做重力旋转**。侧边栏是竖向长条，
 * 高光沿左右两边分布，旋转光源方向反而会让两边亮度不均衡。
 */
private val railSpecular = EdgeStroke(
    width = 1.dp,
    bevel = 2.dp,
    color = Color.White.copy(alpha = 0.12f),
    primary = EdgeLightSource(
        x = 0.5f,
        y = -0.3f,
        z = -0.05f,
        color = Color.White,
        intensity = 1f,
    ),
    secondary = EdgeLightSource(
        x = 0.5f,
        y = 0.8f,
        z = -0.5f,
        color = Color.White,
        intensity = 0.4f,
    ),
    peak = EdgePeak.Axial,
)

/**
 * 切换按钮的图标：展开时显示「折叠」图标，收起时显示「展开」图标。
 *
 * 用 Miuix 的 `SidebarCollapse` / `SidebarExpand`（语义明确，且与
 * `GlassNavigationRail` 内置切换按钮的图标一致）。
 */
@Composable
private fun rememberSidebarToggleIcon(expanded: Boolean): ImageVector {
    val symbol = if (expanded) MiuixIcons.Symbol.SidebarCollapse else MiuixIcons.Symbol.SidebarExpand
    return remember(symbol) {
        symbol.toImageVector(
            weight = SymbolWeights.Regular,
            defaultSize = 24.dp,
        )
    }
}
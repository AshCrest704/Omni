package com.ashcrest.omni.core.ui.component.liquid

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassNavigationItem
import top.yukonga.miuix.kmp.glass.GlassNavigationRail
import top.yukonga.miuix.kmp.glass.GlassNavigationRailState
import top.yukonga.miuix.kmp.material.GlassMaterials
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * iOS 液态玻璃风格的宽屏侧边导航栏。
 *
 * ## 为什么不自己画一个
 *
 * 侧边栏的复杂度不在于「画一个圆角矩形」，而在于：
 * - **展开 / 折叠的 morph 动画**（宽度、圆角、行布局三者的连续插值）
 * - 折叠态的**居中胶囊**定位与行飞行动画
 * - 逐行图标的**非线性位移**（每一行从列位置飞到胶囊槽位）
 * - 面板的**缺口 / 系统栏 inset** 处理
 * - 无障碍语义、点击热区、滚动
 *
 * 这些 `GlassNavigationRail` 已经完整实现。复用它、只替换**视觉参数**
 * （材质 / 描边 / 阴影 / 指示器），既得到 iOS 观感，又不重复实现一遍动画逻辑。
 *
 * ## 与默认（HyperOS）版侧边栏的差异
 *
 * | 方面 | HyperOS 版 | iOS 版（本组件） |
 * |---|---|---|
 * | 面板材质 | `puredThinGlass`（默认） | `dialogGlass`（更厚、更接近 iOS 的磨砂） |
 * | 选中指示器 | 主题色 tint（6%~12%） | **主色实心**（与 iOS 底栏的一致） |
 * | 阴影 | `GlassShadows.Float` | 更轻，贴近 iOS 的悬浮胶囊 |
 *
 * 之所以选 `dialogGlass` 而不是新的材质：iOS 底栏的观感是「厚磨砂 + 强折射」，
 * Miuix 现有材质里 `dialogGlass` 最接近；`puredThinGlass` 太薄、透得像一层薄膜。
 *
 * @param items 导航项（与底栏 / 默认侧边栏共用同一份 `GlassNavigationItem`）
 * @param selectedIndex 当前选中项
 * @param onSelect 点击回调
 * @param backdrop 玻璃采样源；`null` 时退化为纯色填充
 * @param state 展开/折叠状态（与默认侧边栏共用同一个 `rememberGlassNavigationRailState`，
 *   这样在设置里来回切风格时展开态能保持）
 */
@Composable
fun IosLiquidGlassNavigationRail(
    items: List<GlassNavigationItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    backdrop: Backdrop?,
    state: GlassNavigationRailState,
    modifier: Modifier = Modifier,
) {
    val isDark = MiuixTheme.colorScheme.background.luminance() < 0.5f
    val accent = MiuixTheme.colorScheme.primary

    // iOS 观感：厚磨砂面板 + 主色实心指示器。
    //
    // 用 `dialogGlass` 而不是默认的 `puredThinGlass`：后者太薄、透得像一层薄膜，
    // 而 iOS 液态玻璃的观感是「厚磨砂 + 强折射」，现有材质里 dialogGlass 最接近。
    val material = remember(isDark) { GlassMaterials.dialogGlass(isDark) }
    GlassNavigationRail(
        items = items,
        selectedIndex = selectedIndex,
        onSelect = onSelect,
        backdrop = backdrop,
        state = state,
        modifier = modifier.fillMaxSize(),
        material = material,
        // 选中项用主色实心，与 iOS 底栏的折射玻璃指示器保持同一强调色
        selectedColor = accent,
        unselectedColor = MiuixTheme.colorScheme.onSurface,
        // 指示器底色用主色低透明度（iOS 底栏是独立折射层，侧边栏用平铺近似）
        indicatorColor = accent.copy(alpha = if (isDark) 0.20f else 0.12f),
        indicatorPressedColor = accent.copy(alpha = if (isDark) 0.30f else 0.20f),
        labelStyle = MiuixTheme.textStyles.body1,
    )
}

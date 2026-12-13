package com.ashcrest.omni.core.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeColorSpec
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.theme.ThemePaletteStyle

/** 主题模式（与 DataStore 的 [com.ashcrest.omni.core.datastore.ThemeMode] 对应） */
enum class OmniThemeMode {
    SYSTEM,
    LIGHT,
    DARK,
}

/**
 * Monet 强调色。
 *
 * 索引与设置页的「强调色」下拉一一对应，0 表示跟随系统壁纸取色。
 * 种子色取自 Material 3 的标准 tonal spot 种子，保证对比度合规。
 */
enum class MonetAccent(val label: String, val seed: Color?) {
    Default("跟随壁纸", null),
    Blue("蓝色", Color(0xFF3482FF)),
    Purple("紫色", Color(0xFF6750A4)),
    Pink("粉色", Color(0xFFB0006D)),
    Red("红色", Color(0xFFBA1A1A)),
    Orange("橙色", Color(0xFFB65D00)),
    Yellow("黄色", Color(0xFF7D5700)),
    Green("绿色", Color(0xFF006D3B)),
    Teal("青色", Color(0xFF006A6A)),
    ;

    companion object {
        fun fromIndex(index: Int): MonetAccent = entries.getOrElse(index) { Default }
    }
}

/** 色彩标准 */
enum class MonetColorSpecOption(val storage: String, val label: String) {
    Spec2021("Spec2021", "2021 标准"),
    Spec2025("Spec2025", "2025 标准"),
    ;

    companion object {
        fun fromStorage(value: String?): MonetColorSpecOption =
            entries.firstOrNull { it.storage == value } ?: Spec2025
    }
}

/** 色彩风格（TonalSpot 是 Miuix 默认，最接近 HyperOS 观感） */
enum class PaletteStyleOption(val storage: String, val label: String) {
    TonalSpot("TonalSpot", "柔和"),
    Neutral("Neutral", "中性"),
    Vibrant("Vibrant", "鲜艳"),
    Expressive("Expressive", "表现力"),
    Content("Content", "内容取色"),
    ;

    companion object {
        fun fromStorage(value: String?): PaletteStyleOption =
            entries.firstOrNull { it.storage == value } ?: TonalSpot
    }
}

/**
 * Omni 主题（Miuix / HyperOS 设计语言）。
 *
 * ## 只有一个主题根，内部允许双层嵌套
 *
 * **整个应用只能有一个 `MiuixTheme` 主题根。**
 *
 * 曾经在 `if (pureBlack) MiuixTheme(...) else MiuixTheme(...)` 两个分支里各写一次，
 * Compose 把它们当成两个不同的调用位置 —— 切换纯黑背景时整棵子树被销毁重建，
 * 导航栈随之丢失，页面跳回首页。
 *
 * 所以「按条件分支」是不允许的；但**固定的双层嵌套**是必须的，两者不冲突：
 *
 * ```
 * MiuixTheme(controller = controller) {       // 外层：建立 ThemeController 上下文
 *     MiuixTheme(colors = effectiveColors) {  // 内层：只做 pureBlack 之类的局部覆盖
 *         content
 *     }
 * }
 * ```
 *
 * ### 为什么必须双层（「开了 Monet 但 Glass 组件没变色」的根因）
 *
 * Miuix 的 `MiuixTheme` 有两个重载，它们提供的 CompositionLocal **并不一样**：
 *
 * | 重载 | `LocalColors` | `LocalColorSchemeMode` |
 * | --- | --- | --- |
 * | `MiuixTheme(controller = ...)` | 提供 | **提供** |
 * | `MiuixTheme(colors = ...)` | 提供 | **不提供** |
 *
 * `LocalColorSchemeMode` 是 Miuix 内部的 CompositionLocal，默认值 `null`。
 * 公开的 `MiuixTheme.isDynamicColor` 就是读它来判断「当前是不是 Monet 模式」。
 *
 * Glass 系列组件大量用 `MiuixTheme.isDynamicColor` 在**两套完全不同的材质**之间分支，
 * 例如 `GlassCardDefaults.color()`、`dynamicGlassMaterial()`、
 * `GlassNavigationBar` / `GlassNavigationRail` 的选中色、
 * `GlassTabRow` 的 indicator 与选中态、`GlassBottomSheetDefaults` 的卡片不透明度、
 * `GlassDialogButtonDefaults` 的 tonal 取色等。
 *
 * 只调 `colors =` 重载时，颜色 token 本身是对的（`LocalColors` 有下发），
 * 但 `isDynamicColor` 恒为 `false`，Glass 全部落进「静态配色」分支，
 * 于是表现为「开了 Monet，玻璃控件却跟没开一样」。
 *
 * 外层改用 `controller` 重载后 `LocalColorSchemeMode` 才被正确下发，Glass 才会走 Monet 分支；
 * 内层再用 `colors` 覆盖，只是为了让 pureBlack 这类局部调整仍然生效。
 *
 * @param mode 深浅模式
 * @param dynamicColor 是否启用 Monet 壁纸取色
 * @param accentIndex 强调色（仅在 Monet 开启时生效）
 * @param paletteStyle 色彩风格
 * @param colorSpec 色彩标准
 * @param pureBlack 深色模式下纯黑背景（OLED 省电）
 */
@Composable
fun OmniTheme(
    mode: OmniThemeMode = OmniThemeMode.SYSTEM,
    /**
     * Monet 动态取色。
     *
     * **默认 false**：动态配色由壁纸决定，用户无法预期；
     * 且部分 OEM 的取色会把强调色拉到极低饱和，导致主按钮对比不足。
     * 静态配色观感稳定，与 HyperOS 一致。
     */
    dynamicColor: Boolean = false,
    accentIndex: Int = 0,
    paletteStyle: String = "TonalSpot",
    colorSpec: String = "Spec2025",
    pureBlack: Boolean = false,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val isDark = when (mode) {
        OmniThemeMode.SYSTEM -> systemDark
        OmniThemeMode.LIGHT -> false
        OmniThemeMode.DARK -> true
    }

    val monetSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val useMonet = dynamicColor && monetSupported

    val colorSchemeMode = when {
        useMonet -> when (mode) {
            OmniThemeMode.SYSTEM -> ColorSchemeMode.MonetSystem
            OmniThemeMode.LIGHT -> ColorSchemeMode.MonetLight
            OmniThemeMode.DARK -> ColorSchemeMode.MonetDark
        }

        else -> when (mode) {
            OmniThemeMode.SYSTEM -> ColorSchemeMode.System
            OmniThemeMode.LIGHT -> ColorSchemeMode.Light
            OmniThemeMode.DARK -> ColorSchemeMode.Dark
        }
    }

    // 强调色种子：Default 传 null，让 Miuix 走系统壁纸取色
    val keyColor = if (useMonet) MonetAccent.fromIndex(accentIndex).seed else null

    val resolvedPalette = remember(paletteStyle) {
        runCatching { ThemePaletteStyle.valueOf(paletteStyle) }
            .getOrDefault(ThemePaletteStyle.TonalSpot)
    }
    val resolvedSpec = remember(colorSpec) {
        when (MonetColorSpecOption.fromStorage(colorSpec)) {
            MonetColorSpecOption.Spec2021 -> ThemeColorSpec.Spec2021
            MonetColorSpecOption.Spec2025 -> ThemeColorSpec.Spec2025
        }
    }

    val controller = remember(colorSchemeMode, keyColor, resolvedPalette, resolvedSpec) {
        ThemeController(
            colorSchemeMode = colorSchemeMode,
            keyColor = keyColor,
            colorSpec = resolvedSpec,
            paletteStyle = resolvedPalette,
        )
    }

    // 纯黑背景：只在深色 + 开启时生效。
    val pureBlackActive = pureBlack && isDark

    // 系统栏图标明暗随主题切换。
    // 透明与内容延伸由 enableEdgeToEdge 负责，这里只管图标颜色，
    // 否则深色主题下状态栏图标会是黑的，看不见。
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !isDark
                isAppearanceLightNavigationBars = !isDark
            }
        }
    }

    // 双层主题根（顺序不可颠倒，详见上方 KDoc）。
    // 外层走 controller 重载：只有它会下发 LocalColorSchemeMode，
    // Glass 组件的 MiuixTheme.isDynamicColor 依赖该值才能进入 Monet 材质分支。
    MiuixTheme(controller = controller) {
        // 内层基于**外层**已下发的 colorScheme 做覆盖。
        // 不用 controller.currentColors()：那是另一次独立计算，
        // 与外层真正下发的 Colors 可能不是同一份取值（Monet 平台取色另有状态缓存）。
        //
        // 这里刻意不做 remember：外层 MiuixTheme 内部是 `remember { rawColors.copy() }`
        // 再 `updateColorsFrom(rawColors)` **原地改写**同一个 Colors 实例，
        // 所以按实例身份做 key 的 remember 在配色切换后会拿到过期副本。
        val outerColors = MiuixTheme.colorScheme
        val effectiveColors = if (pureBlackActive) {
            outerColors.copy(background = Color.Black, surface = Color.Black)
        } else {
            // 未开启纯黑时原样透传，零额外分配
            outerColors
        }
        MiuixTheme(colors = effectiveColors, content = content)
    }
}

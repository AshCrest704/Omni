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
 * ## 唯一调用点原则（踩过的坑）
 *
 * **整个应用只能有一个 `MiuixTheme(...)` 调用点。**
 *
 * 曾经在 `if (pureBlack) MiuixTheme(...) else MiuixTheme(...)` 两个分支里各写一次，
 * Compose 把它们当成两个不同的调用位置 —— 切换纯黑背景时整棵子树被销毁重建，
 * 导航栈随之丢失，页面跳回首页。
 *
 * 现在统一走 `colors =` 重载，只在一处调用，组合结构保持不变。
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
    // 必须走 Colors 重载才能覆盖具体配色，且只能有一个调用点（见 KDoc）。
    val colors = controller.currentColors()
    val pureBlackActive = pureBlack && isDark
    val effectiveColors = remember(colors, pureBlackActive) {
        if (pureBlackActive) {
            colors.copy(background = Color.Black, surface = Color.Black)
        } else {
            colors
        }
    }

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

    MiuixTheme(colors = effectiveColors, content = content)
}

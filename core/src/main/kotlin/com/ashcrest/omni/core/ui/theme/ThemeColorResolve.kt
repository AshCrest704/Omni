package com.ashcrest.omni.core.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.Colors
import top.yukonga.miuix.kmp.theme.ThemeColorSpec
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.theme.ThemePaletteStyle

/**
 * 把落盘的字符串解析成 Miuix 的色彩风格枚举。
 *
 * 复用点：[OmniTheme] 与主题配图预览共用同一套解析，
 * 避免「预览用 A 风格、实际应用用 B 风格」这种不一致。
 */
fun parsePaletteStyle(value: String?): ThemePaletteStyle =
    runCatching { ThemePaletteStyle.valueOf(value.orEmpty()) }
        .getOrDefault(ThemePaletteStyle.TonalSpot)

/** 把落盘的字符串解析成 Miuix 的色彩标准枚举 */
fun parseColorSpec(value: String?): ThemeColorSpec =
    when (MonetColorSpecOption.fromStorage(value)) {
        MonetColorSpecOption.Spec2021 -> ThemeColorSpec.Spec2021
        MonetColorSpecOption.Spec2025 -> ThemeColorSpec.Spec2025
    }

/**
 * 解析出「任意模式」下的一套配色，供主题配图预览使用。
 *
 * ## 为什么不能直接用 MiuixTheme.colorScheme
 *
 * 配图要**同时**画出浅色和深色两张卡片，而 `MiuixTheme.colorScheme`
 * 只有当前生效的那一套。所以这里按传入的 [isDark] 单独构造一个
 * [ThemeController] 取色 —— 走的是和 `OmniTheme` 完全相同的取色路径，
 * 因此预览里的颜色与用户真正切换后的观感一致。
 *
 * ## keyColor 为 null 的含义
 *
 * [MonetAccent] 的「跟随壁纸」项 `seed` 为 null，此时 `keyColor` 传 null，
 * `ThemeController` 会走 `platformDynamicColors(dark)` 取系统壁纸色。
 * 这与实际应用主题的行为一致，不是遗漏。
 *
 * @param useMonet 未开启时返回的是静态配色（Light / Dark），
 *   调用方通常应据此传 `monetColors = null` 改画固定渐变，见配图实现。
 */
@Composable
fun rememberIllustrationColors(
    useMonet: Boolean,
    isDark: Boolean,
    accentIndex: Int,
    paletteStyle: String,
    colorSpec: String,
): Colors {
    // 模式由 useMonet + isDark 共同决定；两者变化都会让 mode 变化，
    // 进而让下面的 remember 失效并重新取色 —— 开关切换时配图立即重绘。
    val mode = when {
        useMonet && isDark -> ColorSchemeMode.MonetDark
        useMonet -> ColorSchemeMode.MonetLight
        isDark -> ColorSchemeMode.Dark
        else -> ColorSchemeMode.Light
    }
    val keyColor = if (useMonet) MonetAccent.fromIndex(accentIndex).seed else null
    val palette = remember(paletteStyle) { parsePaletteStyle(paletteStyle) }
    val spec = remember(colorSpec) { parseColorSpec(colorSpec) }

    val controller = remember(mode, keyColor, palette, spec) {
        ThemeController(
            colorSchemeMode = mode,
            keyColor = keyColor,
            colorSpec = spec,
            paletteStyle = palette,
        )
    }
    return controller.currentColors()
}

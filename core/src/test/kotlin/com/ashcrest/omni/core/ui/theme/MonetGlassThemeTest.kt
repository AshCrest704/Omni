package com.ashcrest.omni.core.ui.theme

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composition
import androidx.compose.runtime.Recomposer
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.Colors
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeColorSpec
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.theme.ThemePaletteStyle

/**
 * 回归测试：Glass 组件能否拿到 Monet 配色。
 *
 * ## 背景
 *
 * `OmniTheme` 曾经只调 `MiuixTheme(colors = ...)`（colors 重载）。
 * Miuix 的 `MiuixTheme` 有两个重载，提供的 CompositionLocal 并不一样：
 *
 * - `MiuixTheme(controller = ...)`：提供 `LocalColors` **和** `LocalColorSchemeMode`
 * - `MiuixTheme(colors = ...)`：只提供 `LocalColors`，**不提供** `LocalColorSchemeMode`
 *
 * `MiuixTheme.isDynamicColor` 读的就是 `LocalColorSchemeMode`（默认 null → false）。
 * Glass 系列（`GlassCardDefaults.color()`、`dynamicGlassMaterial()`、
 * `GlassNavigationBar` 选中色、`GlassTabRow` indicator、`GlassBottomSheetDefaults`、
 * `GlassDialogButtonDefaults` 等）全靠 `isDynamicColor` 在「Monet 材质」与「静态材质」
 * 两套分支之间切换。所以只用 colors 重载时，颜色 token 是对的，但
 * `isDynamicColor` 恒为 false，Glass 全部落进静态分支 —— 表现为「开了 Monet 也跟没开一样」。
 *
 * ## 本测试覆盖什么
 *
 * 1. `colors` 重载**不**下发 `LocalColorSchemeMode`（复现根因）
 * 2. `OmniTheme` 现在的双层嵌套**会**下发（验证修复）
 * 3. controller 在 Monet / 静态模式下产出的 token 确实不同
 *
 * ## 不能覆盖什么（需真机验证）
 *
 * 这里用的是显式的 `keyColor` 种子色，走的是 `colorsFromSeed` 纯计算路径。
 * 真实设备上 `keyColor == null` 时会走 `platformDynamicColors()` 从系统壁纸取色，
 * 那条路径依赖 Android 平台 API（`Settings.Secure`、`system_accent*` 资源），
 * 纯 JVM 单测拿不到，**必须真机验证**。
 */
class MonetGlassThemeTest {

    /** 一个不做任何事的 Applier —— 我们只关心 CompositionLocal 的取值，不关心节点树。 */
    private class NoopApplier : AbstractApplier<Any>(Unit) {
        override fun insertTopDown(index: Int, instance: Any) = Unit
        override fun insertBottomUp(index: Int, instance: Any) = Unit
        override fun remove(index: Int, count: Int) = Unit
        override fun move(from: Int, to: Int, count: Int) = Unit
        override fun onClear() = Unit
    }

    /**
     * 跑一段最小组合。
     *
     * 手写 [Recomposer] 驱动，避免引入 Robolectric / compose-ui-test：
     * 本测试只需要 `androidx.compose.runtime`，不需要 Android 平台实现。
     *
     * 注意 [content] 是 `() -> Unit`：Miuix 的 content 参数就是 Unit 返回，
     * 取值必须靠闭包写入外部变量，不能当表达式返回。
     */
    private fun runComposition(content: @androidx.compose.runtime.Composable () -> Unit) {
        runBlocking {
            val recomposer = Recomposer(BroadcastFrameClock() + Dispatchers.Unconfined)
            val composition = Composition(NoopApplier(), recomposer)
            composition.setContent { content() }
            composition.dispose()
        }
    }

    /**
     * 构造一个 controller。
     *
     * 必须传显式 [keyColor]：`keyColor == null` 时 Miuix 会走
     * `platformDynamicColors()` 读 Android 系统壁纸，纯 JVM 环境不可用。
     * 传了种子色则走纯 Kotlin 的 `colorsFromSeed`，可以在 JVM 上验证。
     */
    private fun controller(mode: ColorSchemeMode): ThemeController = ThemeController(
        colorSchemeMode = mode,
        keyColor = Color(0xFF6750A4),
        colorSpec = ThemeColorSpec.Spec2025,
        paletteStyle = ThemePaletteStyle.TonalSpot,
    )

    /**
     * 根因复现：只用 `colors` 重载时 `isDynamicColor` 为 false。
     *
     * 这条断言一旦变红，说明 Miuix 的行为变了（或有人把玻璃代码改回了单层），
     * 需要重新审视 `OmniTheme` 的结构。
     */
    @Test
    fun `colors 重载不下发颜色模式 因此 isDynamicColor 为 false`() {
        val monetController = controller(ColorSchemeMode.MonetDark)
        var isDynamic = true
        runComposition {
            MiuixTheme(colors = monetController.currentColors()) {
                isDynamic = MiuixTheme.isDynamicColor
            }
        }
        assertFalse(
            "colors 重载不下发 LocalColorSchemeMode，isDynamicColor 应该为 false",
            isDynamic,
        )
    }

    /**
     * 修复验证：双层嵌套（先 controller 再 colors）会让 `isDynamicColor` 为 true。
     *
     * 这正是 `OmniTheme` 现在的结构，也是 Glass 进入 Monet 材质分支的前提。
     */
    @Test
    fun `双层嵌套下发颜色模式 Monet 下 isDynamicColor 为 true`() {
        val monetController = controller(ColorSchemeMode.MonetDark)
        var isDynamic = false
        runComposition {
            MiuixTheme(controller = monetController) {
                MiuixTheme(colors = MiuixTheme.colorScheme) {
                    isDynamic = MiuixTheme.isDynamicColor
                }
            }
        }
        assertTrue(
            "外层 controller 重载应该下发 LocalColorSchemeMode，Monet 下 isDynamicColor 应为 true",
            isDynamic,
        )
    }

    /** 静态模式（Dark）下 `isDynamicColor` 必须仍是 false，不能把静态配色误判成 Monet。 */
    @Test
    fun `双层嵌套在静态模式下 isDynamicColor 为 false`() {
        val staticController = controller(ColorSchemeMode.Dark)
        var isDynamic = true
        runComposition {
            MiuixTheme(controller = staticController) {
                MiuixTheme(colors = MiuixTheme.colorScheme) {
                    isDynamic = MiuixTheme.isDynamicColor
                }
            }
        }
        assertFalse("静态 Dark 模式不应该被判定为 Monet", isDynamic)
    }

    /**
     * controller 在 Monet 与静态模式下产出的 token 确实不同。
     *
     * 说明 controller 本身有在算不同的配色，不是「两种模式算出同一套色」。
     * 注意：这里比较的是**同一 mode 家族**（MonetDark vs Dark）的对应 token，
     * 真实壁纸取色的具体数值仍需真机验证。
     */
    @Test
    fun `Monet 与静态模式的背景与容器 token 不同`() {
        val monet = controller(ColorSchemeMode.MonetDark)
        val static = controller(ColorSchemeMode.Dark)

        var monetColors: Colors? = null
        var staticColors: Colors? = null
        runComposition {
            monetColors = monet.currentColors()
            staticColors = static.currentColors()
        }
        val monetResolved = requireNotNull(monetColors) { "MonetDark 配色未取到" }
        val staticResolved = requireNotNull(staticColors) { "Dark 配色未取到" }

        assertNotEquals(
            "MonetDark 的 background 应该与 Dark 的 background 不同",
            staticResolved.background,
            monetResolved.background,
        )
        assertNotEquals(
            "MonetDark 的 surfaceContainer 应该与 Dark 的 surfaceContainer 不同",
            staticResolved.surfaceContainer,
            monetResolved.surfaceContainer,
        )
        assertNotEquals(
            "MonetDark 的 primary 应该与 Dark 的 primary 不同",
            staticResolved.primary,
            monetResolved.primary,
        )
    }

    /**
     * 纯黑背景覆盖后，`surfaceContainer` 等其它 token 仍然保留 Monet 的取值。
     *
     * 对应 `OmniTheme` 内层 `copy(background = Color.Black, surface = Color.Black)` 的行为：
     * 只改这两项，不动其它 token。
     */
    @Test
    fun `纯黑覆盖只改 background 与 surface`() {
        val monetController = controller(ColorSchemeMode.MonetDark)
        var original: Colors? = null
        var overridden: Colors? = null
        runComposition {
            val colors = monetController.currentColors()
            original = colors
            overridden = colors.copy(background = Color.Black, surface = Color.Black)
        }
        val before = requireNotNull(original) { "原始配色未取到" }
        val after = requireNotNull(overridden) { "纯黑覆盖后配色未取到" }

        assertNotEquals("原始 background 不该是纯黑", Color.Black, before.background)
        assertTrue("覆盖后 background 应为纯黑", after.background == Color.Black)
        assertTrue("覆盖后 surface 应为纯黑", after.surface == Color.Black)
        assertTrue(
            "surfaceContainer 不应被纯黑覆盖影响",
            after.surfaceContainer == before.surfaceContainer,
        )
        assertTrue("primary 不应被纯黑覆盖影响", after.primary == before.primary)
    }
}

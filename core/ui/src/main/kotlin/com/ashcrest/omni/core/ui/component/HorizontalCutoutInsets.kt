package com.ashcrest.omni.core.ui.component

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier

/**
 * 横屏左右两侧必须避让的 inset：屏幕缺口（挖孔 / 刘海 / 侧边摄像头）+ 侧边系统导航栏。
 *
 * ## 为什么取 `displayCutout ∪ navigationBars`
 *
 * 只算 `displayCutout` 会漏掉「横屏三键导航把导航栏摆在侧边」的机型（此时缺口在左、
 * 导航栏在右，两侧都要让）。Mishka 的 `LiquidGlassNavigationBar`
 * （`windowInsetsPadding(displayCutout.union(navigationBars).only(Horizontal))` 那行）
 * 与 `horizontalCutoutPadding()` 用的是同一个并集，这里保持一致。
 *
 * ## 为什么不判断横屏、为什么不写死 dp
 *
 * - 竖屏时 `displayCutout` / `navigationBars` 的**左右分量恒为 0**，取
 *   `only(WindowInsetsSides.Horizontal)` 后整套逻辑在竖屏就是空操作，
 *   不需要再写 `LocalConfiguration.orientation == LANDSCAPE`（横屏判断还会在折叠屏
 *   展开、自由窗口拖拽时判错）。
 * - 缺口宽度随机型变化（0 / 30 / 44 dp …），且转屏、分屏、折叠屏展开时由系统实时改写，
 *   写死任何 dp 都必然在某些机型上错位。
 *
 * ## 实现注意（踩过的坑）
 *
 * `WindowInsets.displayCutout` / `WindowInsets.navigationBars` 是 **`@Composable` getter**
 * （Compose 1.9+ 的 `WindowInsets.Companion` 扩展属性），必须在**组合上下文**里取值，
 * 不能写进 `remember { }` 的 lambda（那不是 composable 上下文，编译直接报
 * `COMPOSABLE_INVOCATION`）。所以先在外面取值，`remember` 只负责缓存并集对象。
 */
@Composable
fun rememberHorizontalCutoutInsets(): WindowInsets {
    val displayCutout = WindowInsets.displayCutout
    val navigationBars = WindowInsets.navigationBars
    // 两个 WindowInsets 在配置不变时是稳定实例，key 用它们即可避免每次组合重建并集
    return remember(displayCutout, navigationBars) {
        displayCutout.union(navigationBars).only(WindowInsetsSides.Horizontal)
    }
}

/**
 * 让内容避开横屏缺口 / 侧边导航栏。
 *
 * 注意 `Modifier.windowInsetsPadding` 会**消费**这些 inset：同一个子树里再调一次
 * [horizontalCutoutPadding] 会拿到 0。这正是我们想要的 —— `MainShell` 在 pager 外层
 * 用 [rememberHorizontalCutoutInsets] 统一避让一次，页面内部就不会叠加第二遍。
 *
 * 适用场景：
 * - **独立页面**（不在 `MainShell` 里的二级页，例如关于 / 开源许可 / 主题设置）的滚动容器；
 * - `MainShell` 的 NavDisplay 外层与 pager 外层（四个一级页由它统一避让）。
 *
 * 只加左右 padding，不改上下 —— 顶部由顶栏自己的 `defaultWindowInsetsPadding` 处理，
 * 底部由 `PageBottomSpacer` / `navigationBarsPadding()` 处理，三者不重叠。
 */
@Composable
fun Modifier.horizontalCutoutPadding(): Modifier =
    this.windowInsetsPadding(rememberHorizontalCutoutInsets())

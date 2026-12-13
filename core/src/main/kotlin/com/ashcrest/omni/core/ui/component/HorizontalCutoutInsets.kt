package com.ashcrest.omni.core.ui.component

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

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
 * 顶栏内容区的起始让位宽度（`progress` 驱动的动态值）。
 *
 * 宽屏 Rail 展开时，顶栏（标题 + 右侧操作按钮）整体要推到面板右侧；
 * 否则标题会被面板压住、按钮被遮住。
 *
 * 与 [LocalSidebarStartInset] 数值相同、同样是 `() -> Dp`，
 * 但用途不同：这个是给 `contentModifier.topBarStartInset()` 用的
 * （让顶栏自己的内容让位），后者是给页面滚动容器的 `contentPadding` 用的。
 */
val LocalTopBarStartInset = compositionLocalOf<() -> Dp> { { 0.dp } }

/**
 * 顶栏标题容器的透明度（0..1），由宽屏侧边栏的 morph 进度驱动。
 *
 * ## 为什么需要它（Mishka 的 `LocalTopAppBarTitleAlpha` 同款）
 *
 * - Rail **展开**（progress = 1）→ 标题不透明。此时面板在左侧、标题已通过
 *   [LocalTopBarStartInset] 右移到面板右侧，两者并排显示，标题起到页名提示作用。
 * - Rail **收起**（progress = 0）→ 标题**透明**。收起后只剩一颗居中胶囊，
 *   页面内容整条横贯屏幕，此时再在左上角（或居中）显示标题会显得多余，
 *   且与胶囊、右上角操作按钮挤在一起（用户反馈的「折叠后左上角还有标题」）。
 *
 * 窄屏没有 Rail，恒为 1（始终显示）。
 *
 * 传 lambda 让读取发生在 draw 阶段 —— morph 期间顶栏不重组。
 */
val LocalTopAppBarTitleAlpha = compositionLocalOf<() -> Float> { { 1f } }

/**
 * 宽屏 Rail **收起态**下，居中胶囊的起始 x 坐标（窗口坐标）。
 *
 * ## 为什么需要它
 *
 * `GlassNavigationRail` 收起后不是贴左边，而是一颗**居中悬浮的胶囊**
 * （`collapsedStart = (viewportWidth - capsuleWidth) / 2`）。
 * 顶栏标题若按默认方式居中排版，会正好压在胶囊上 —— 两者都在屏幕水平中央。
 *
 * 把这个坐标传给 `GlassTopAppBar(centerObstructionStart = ...)`，
 * 标题就会避开障碍物、向右侧空余区靠拢。**Rail 展开时传 `Dp.Unspecified`**
 * （此时标题已经整体右移到面板右边，不存在遮挡）。
 *
 * 这是 Mishka 的 `LocalTopAppBarCenterObstructionStart` 同款做法。
 */
val LocalTopAppBarCenterObstructionStart = compositionLocalOf<Dp> { Dp.Unspecified }

/**
 * 宽屏侧边导航栏占用的起始边宽度（`progress` 驱动的动态值）。
 *
 * ## 为什么是「动态值」而不是常量
 *
 * `GlassNavigationRail` 展开/收起是**逐帧 morph 动画**。内容要让位的宽度必须跟着
 * 动画走，否则要么让位过早（内容突然跳开）、要么过晚（被面板压住）。
 * 这个类型让调用方把「读状态」推迟到 layout/draw 阶段 —— 只读
 * [LocalSidebarStartInset] 拿到的是 `() -> Dp`，**组合期不订阅状态**，
 * morph 期间页面不会逐帧重组。
 *
 * ## 宽屏收起态为什么让 0
 *
 * Miuix 的 Rail 收起后不是贴左边，而是一颗**居中悬浮的胶囊**
 * （`collapsedStart = (viewportWidth - capsuleWidth) / 2`），
 * 与悬浮底栏同性质 —— 它是浮在内容上方的，内容不需要让位。
 */
val LocalSidebarStartInset = compositionLocalOf<() -> Dp> { { 0.dp } }

/**
 * 让内容避开宽屏侧边导航栏（Mishka `sidebarStartInset()` 同款）。
 *
 * ## 实现要点（踩过的坑）
 *
 * 不能用 `padding(start = ...)` —— 那会把内容**压窄**，Rail 底下露出纯背景，
 * 视觉上是一条与页面断开的色带。
 *
 * 正确做法是「**整体右移但不收窄**」：
 * 1. 测量时把可用宽度**收窄** `insetPx`（假装右边少一块），子节点按这个宽度布局；
 * 2. 布局容器宽度**补回** `placeable.width + insetPx`（即原始全宽）；
 * 3. 最后 `place(insetPx, 0)` 把内容推到面板右侧。
 *
 * 容器始终是全宽 → 不会溢出父级被裁切；内容宽度不变 → 不会被压窄变形。
 *
 * 用绝对 `place` 而非 `placeRelative`：Miuix 的 Rail 用绝对偏移把面板固定在
 * 物理左边（RTL 下也不换边），内容要让出的同样是物理左边。
 */
/**
 * 顶栏内容区的起始让位（`contentModifier.topBarStartInset()` 用）。
 *
 * 与 [sidebarStartInset] 同样的「收窄测量 + 容器补宽 + 右移」手法，
 * 只是消费的是 [LocalTopBarStartInset] 而不是页面级的让位值。
 *
 * 为什么不直接给顶栏加 `padding(start = ...)`：padding 会把顶栏可用宽度压窄，
 * 标题与按钮的分布随之改变（标题偏左、按钮挤在一起）。
 * 这个实现保持顶栏原有宽度、只整体右移。
 */
@Composable
fun Modifier.topBarStartInset(): Modifier {
    val startInset = LocalTopBarStartInset.current
    return layout { measurable, constraints ->
        val insetPx = startInset().roundToPx().coerceIn(0, constraints.maxWidth)
        if (insetPx == 0) {
            val placeable = measurable.measure(constraints)
            layout(placeable.width, placeable.height) { placeable.place(0, 0) }
        } else {
            val narrowed = constraints.copy(
                minWidth = (constraints.minWidth - insetPx).coerceAtLeast(0),
                maxWidth = (constraints.maxWidth - insetPx).coerceAtLeast(0),
            )
            val placeable = measurable.measure(narrowed)
            layout(placeable.width + insetPx, placeable.height) {
                placeable.place(insetPx, 0)
            }
        }
    }
}

@Composable
fun Modifier.sidebarStartInset(): Modifier {
    val startInset = LocalSidebarStartInset.current
    return layout { measurable, constraints ->
        val insetPx = startInset().roundToPx().coerceIn(0, constraints.maxWidth)
        if (insetPx == 0) {
            val placeable = measurable.measure(constraints)
            layout(placeable.width, placeable.height) { placeable.place(0, 0) }
        } else {
            val narrowed = constraints.copy(
                minWidth = (constraints.minWidth - insetPx).coerceAtLeast(0),
                maxWidth = (constraints.maxWidth - insetPx).coerceAtLeast(0),
            )
            val placeable = measurable.measure(narrowed)
            layout(placeable.width + insetPx, placeable.height) {
                placeable.place(insetPx, 0)
            }
        }
    }
}

/**
 * 读取宽屏侧边栏让位宽度，供 `contentPadding` / `PaddingValues` 使用。
 *
 * ## 与 [sidebarStartInset] 的分工
 *
 * - **滚动容器**（`LazyColumn` / `verticalScroll`）用本函数：
 *   内边距必须作为 `contentPadding` 传入（不能是 modifier padding，
 *   否则内容永远滚不到底栏/侧栏下方）。`contentPadding` 是组合期求值的
 *   `PaddingValues`，无法推迟到 layout 阶段 —— 所以这里直接读值。
 *   morph 动画期间会触发本页重组，但只影响一个滚动容器的 padding，代价可接受。
 *
 * - **普通容器**（Box / Column，不需要「内容能滚到侧栏下方」）用
 *   [sidebarStartInset]：它把读取推迟到 layout 阶段，morph 期间不重组。
 *
 * 两者返回同一个数值（`(Margin + ExpandedWidth) * progress`），只是求值时机不同。
 */
@Composable
fun rememberSidebarStartInset(): Dp = LocalSidebarStartInset.current()

/**
 * 顶栏是否应该「展开式」（大标题 + 滚动收起）。
 *
 * 宽屏有侧边栏时**必须关闭**：
 * - 侧栏本身已经承担了「我在哪一页」的指示；
 * - 大标题在宽屏下会占据内容区顶部一大块，把页面内容压得很低（用户反馈的问题）；
 * - Mishka 的做法就是 `expandable = !rememberIsWideScreen()`。
 *
 * 窄屏保持开启 —— 大标题是 HyperOS / iOS 风格的标志性元素，滚动时收进顶栏。
 */
@Composable
fun rememberTopAppBarExpandable(): Boolean =
    LocalConfiguration.current.screenWidthDp < WideScreenBreakpointDp

/**
 * 宽屏断点：窗口宽度达到此值改用侧边导航栏。
 *
 * 与 `MainShell` 里的判断保持同一个数字（600dp 是 Material 的通用断点，
 * 也是 Mishka 的取值）。放在 core/ui 是因为顶栏与页面都要用它。
 */
private const val WideScreenBreakpointDp = 600

/**
 * 让内容避开横屏缺口 / 侧边导航栏，**并**避开宽屏侧边栏（若启用）。
 *
 * ## 与缺口 inset 的关系
 *
 * `Modifier.windowInsetsPadding` 会**消费**这些 inset：同一个子树里再调一次
 * [horizontalCutoutPadding] 会拿到 0。所以：
 * - **一级页**由 `MainShell` 的 pager 外层统一避让缺口，页面内部只补
 *   `sidebarStartInset()`（`applySidebarInset` 默认 true，缺口已被消费为 0）；
 * - **二级页**（不在 MainShell 里）自己调用本函数，缺口与侧栏都要处理。
 *
 * 只加左右 padding，不改上下 —— 顶部由顶栏自己的 `defaultWindowInsetsPadding` 处理，
 * 底部由 `PageBottomSpacer` / `navigationBarsPadding()` 处理，三者不重叠。
 *
 * @param applySidebarInset 是否叠加宽屏侧边栏让位。一级页内部传 false 时
 *   只让缺口；传 true（默认）则两者都让。
 */
@Composable
fun Modifier.horizontalCutoutPadding(applySidebarInset: Boolean = true): Modifier {
    val withCutout = this.windowInsetsPadding(rememberHorizontalCutoutInsets())
    return if (applySidebarInset) withCutout.sidebarStartInset() else withCutout
}

package com.ashcrest.omni.core.ui.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import top.yukonga.miuix.kmp.basic.Scaffold
import androidx.compose.ui.Modifier

/**
 * 应用级「顶层浮层」机制。
 *
 * ## 为什么必须有它
 *
 * Miuix 的 `Scaffold` 是 `SubcomposeLayout`，放置顺序是
 * **content → topBar → snackbar → bottomBar → floatingToolbar → fab → popupHost**，
 * 也就是说 **bottomBar 在 content 之后绘制**，天然盖在页面内容上
 * （这正是悬浮底栏「内容从它下方流过」的设计）。
 *
 * 而 `GlassDropdownPopup` / `GlassPopup` 这类 **`BoxScope` 浮层**不是
 * `Scaffold` 托管的（只有 `Overlay*` / `GlassDialog` / `GlassBottomSheet` 才走
 * `MiuixPopupHost`），它们只能画在页面自己的 content 里 —— 于是
 * 「设置页点『强调色』下拉，菜单下半部分被悬浮底栏遮住」。
 *
 * 解法（与 Mishka 同款）：页面不直接渲染浮层，而是通过 [TopLayer] 把浮层
 * **提交**给一个位于应用最外层、且在底栏**之后**绘制的宿主 [TopLayerHost]，
 * 浮层于是在 DOM 意义上就位于底栏之上，层级问题不再依赖任何 z-index 猜测。
 *
 * ## 坐标契约（关键）
 *
 * `GlassDropdownPopup` 的 `anchorBounds` 是 **窗口坐标**（
 * `boundsInWindow()`），`GlassPopupSurface` 内部还用它减去宿主自身的
 * `positionInWindow()` 得到局部坐标。因此 [TopLayerHost] **必须是全屏、贴在
 * 窗口原点的 `Box`** —— 否则锚点错位，菜单会飘到屏幕外面。
 *
 * ## 背景采样（backdrop）
 *
 * 浮层需要采样页面自己的 `Backdrop` 才能呈现玻璃质感。[TopLayer] **不会**
 * 帮你从 CompositionLocal 里摸 `backdrop` —— 由页面把 `backdrop` 作为参数
 * 显式传进浮层组合（各页面的 `DropdownPopup` 都是这么做的）。
 * 这既避免了隐式依赖，也保证「浮层不能被录进它自己采样的录制层」这条
 * Miuix 铁律不被破坏：宿主在所有录制层之外。
 */
@Stable
class TopLayerState {

    /** 已提交的浮层；顺序即绘制顺序（后提交的在上）。 */
    internal val entries = mutableStateListOf<TopLayerEntry>()

    private var nextId = 0

    internal fun allocateId(): Int = nextId++
}

internal class TopLayerEntry(
    val id: Int,
    content: @Composable BoxScope.() -> Unit,
) {
    /**
     * 用 `mutableStateOf` 持有内容而不是直接存 val：
     * 页面每次重组都会产生新的 lambda（可能捕获了新的 `items` / `selectedIndex`），
     * 宿主必须读到最新那份，否则下拉列表会停在旧数据上。
     */
    var content by mutableStateOf(content)
}

/**
 * 提交浮层的入口。为 `null` 时表示当前上下文没有宿主 —— 此时 [TopLayer]
 * **就地渲染**（`fillMaxSize` 的 `Box`），行为与直接把浮层写在页面里等价，
 * 保证组件在预览、单页测试等没有 `MainShell` 的场景下依然可用。
 */
val LocalTopLayer = staticCompositionLocalOf<TopLayerState?> { null }

/**
 * 把 [content] 提升到 [TopLayerHost] 渲染。
 *
 * 用法（页面侧，与浮层原有的「保持 composed、靠 `show` 驱动」约定完全兼容）：
 * ```
 * TopLayer {
 *     GlassDropdownPopup(show = state.show, ..., backdrop = backdrop)
 * }
 * ```
 *
 * **不要**用 `if (show) { TopLayer { ... } }` 包裹：浮层靠 `show` 参数跑
 * 离场动画，一旦在 `show == false` 时就把它移出组合，退出动画会被直接吞掉。
 * 这与 Miuix「popup 必须保持 composed」的规则是同一条。
 */
@Composable
fun TopLayer(content: @Composable BoxScope.() -> Unit) {
    val layer = LocalTopLayer.current
    if (layer == null) {
        Box(modifier = Modifier.fillMaxSize(), content = content)
        return
    }
    val entry = remember(layer) { TopLayerEntry(layer.allocateId(), content) }
    // 提交/更新要放到 composition 之后（SideEffect / DisposableEffect）：
    // 在组合过程中写会被宿主读取的 state 属于「组合期写状态」，轻则多一次重组，
    // 重则在同一帧内自我失效。
    SideEffect { entry.content = content }
    DisposableEffect(layer, entry) {
        layer.entries.add(entry)
        onDispose { layer.entries.remove(entry) }
    }
}

/**
 * 渲染所有通过 [TopLayer] 提交的浮层。
 *
 * **必须放在导航外壳（`Scaffold`，含 `bottomBar`）之后**，且宿主自身必须是
 * 全屏、不裁剪的 `Box`（见文件头「坐标契约」）。
 *
 * ## 为什么内部要再套一层 `Scaffold`（关键）
 *
 * `GlassDialog` 这类走 `MiuixPopupHost` 的组件需要两层东西才能显示：
 * 1. **状态容器** `LocalDialogStates` / `LocalPopupStates` —— 由 `Scaffold` 提供；
 * 2. **渲染宿主** `MiuixPopupHost()` —— 也由 `Scaffold` 的 `popupHost` 槽位渲染。
 *
 * 页面自己的 `Scaffold` 已经提供了这两样，但它渲染在 **`TopLayerHost` 之前**
 * （`Scaffold` 的 popupHost 在 bottomBar/floatingToolbar 之后、却仍在页面内部）。
 * 结果就是「对话框被 `GlassFloatingToolbar` 盖住」（用户截图里的层级问题）。
 *
 * 解法：在宿主这里**再开一层只带 popupHost 的 `Scaffold`** ——
 * 它排在所有 `TopLayer` 浮层**之后**，所以对话框永远在最上层。
 *
 * 这层 `Scaffold` 不设 topBar/bottomBar（全部用默认空实现），
 * 也不画背景（`containerColor = Color.Transparent`），
 * 只是借用它的 popup 状态容器与渲染槽位 —— 视觉上不产生任何影响。
 *
 * 注意：内层 `Scaffold` 会读到外层传下来的 `LocalRootDialogStates`
 * （Miuix 的 `Scaffold` 在 `parentRootDialogStates ?: dialogStates` 时复用父容器），
 * 所以页面里 `GlassDialog` 注册的状态与这里渲染的是**同一份**列表。
 */
@Composable
fun TopLayerHost(
    state: TopLayerState,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxSize()) {
        // key 绑定 entry.id：浮层的进出场动画 / 滚动位置不会因为兄弟浮层增删而错位
        state.entries.forEach { entry ->
            key(entry.id) { entry.content(this) }
        }

        // 最后一层：专门承载 `GlassDialog` / `GlassBottomSheet` 的 popup 宿主。
        // 排在所有 TopLayer 浮层之后 ⇒ 对话框永远盖住悬浮工具栏与菜单。
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = Color.Transparent,
        ) { _ ->
            // 内容留空：这层只为了拿 `popupHost`
        }
    }
}

/**
 * 给 [content] 提供一层可用的 TopLayer：**上方已有宿主就复用，没有就自建**。
 *
 * ## 为什么需要「有就复用」
 *
 * 应用里有两类页面：
 * - **一级页**（`MainShell` 的 4 个 Tab）在同一个 `Scaffold` 内，共享 `bottomBar`；
 * - **二级页**（主题设置 / 关于 / …）由 `NavDisplay` 整页压栈，是 `MainShell`
 *   的**兄弟节点而不是子节点** —— 组合树上的 `CompositionLocal` 只向下传递，
 *   所以二级页根本看不到 `MainShell` 里 `LocalTopLayer` 提供的值。
 *
 * 若不处理，二级页里的 `TopLayer { ... }` 会退化成就地渲染（[TopLayer] 的
 * `null` 分支），「浮层盖住底栏 / 盖住兄弟浮层」的诉求在二级页上失效。
 *
 * 因此统一用本组件包住页面骨架：一级页 `forceOwnHost = true`（它就是根宿主），
 * 二级页用默认值（有父宿主就复用，没有就自建一个全屏宿主）。
 *
 * ## 约束
 *
 * 自建的宿主同样排在 [content] **之后**、`fillMaxSize()` 且不裁剪，
 * 这样 `anchorBounds`（窗口坐标）才能正确对位。
 */
@Composable
fun TopLayerHostScope(
    forceOwnHost: Boolean = false,
    content: @Composable () -> Unit,
) {
    val parent = LocalTopLayer.current
    val ownState = remember(parent, forceOwnHost) {
        if (parent != null && !forceOwnHost) null else TopLayerState()
    }
    if (ownState == null) {
        // 已经有宿主（一级页共享的那份），直接渲染即可
        content()
        return
    }
    Box(modifier = Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalTopLayer provides ownState) {
            content()
        }
        TopLayerHost(state = ownState)
    }
}

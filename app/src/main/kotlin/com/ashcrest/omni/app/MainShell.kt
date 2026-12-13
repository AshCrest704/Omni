package com.ashcrest.omni.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.ashcrest.omni.core.datastore.SettingsRepository
import com.ashcrest.omni.core.ui.component.BottomBarStyle
import com.ashcrest.omni.core.ui.component.FloatingBarSpace
import com.ashcrest.omni.core.ui.component.TopLayerHostScope
import com.ashcrest.omni.core.ui.component.liquid.IosLiquidGlassNavigationBar
import com.ashcrest.omni.core.ui.component.rememberHorizontalCutoutInsets
import com.ashcrest.omni.feature.convert.ConvertScreen
import com.ashcrest.omni.feature.download.DownloadScreen
import com.ashcrest.omni.feature.home.HomeScreen
import com.ashcrest.omni.feature.settings.SettingsScreen
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassNavigationBar
import top.yukonga.miuix.kmp.glass.GlassNavigationItem
import top.yukonga.miuix.kmp.glass.GlassNavigationRail
import top.yukonga.miuix.kmp.glass.GlassNavigationRailDefaults
import top.yukonga.miuix.kmp.glass.GlassNavigationRailState
import top.yukonga.miuix.kmp.glass.rememberGlassNavigationRailState
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ConvertFile
import top.yukonga.miuix.kmp.icon.symbol.Download
import top.yukonga.miuix.kmp.icon.symbol.HomeScreen
import top.yukonga.miuix.kmp.icon.symbol.Settings
import top.yukonga.miuix.kmp.symbol.SymbolWeights
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.springAnimateToPage

/**
 * Tab 与 Pager 的选中协调器。
 *
 * ## 为什么需要它（而不是直接用 `pagerState.currentPage`）
 *
 * 直接把它传给底栏会导致**抽动**：弹簧动画过程中 `currentPage`
 * 会在两页之间反复翻转（越过中点就变），底栏指示器跟着来回跑。
 *
 * 正确做法（Mishka / Eta / Melox 三家一致）：
 * - 点击时**立即**把 `selectedPage` 置为目标页（同步，不等动画）
 * - 动画期间置 `isNavigating = true`，期间不同步
 * - 动画结束后用实际页校正
 * - 新点击取消上一个 job，避免两个动画同时跑
 *
 * ## 意图锁
 *
 * 用 `navJob == myJob` 判断「我是不是最新的那个任务」，
 * 防止已取消的旧任务在 `finally` 里把新任务的锁清掉。
 */
@Stable
class TabPagerState(
    val pagerState: PagerState,
    private val scope: CoroutineScope,
) {
    var selectedPage by mutableIntStateOf(pagerState.currentPage)
        private set

    var isNavigating by mutableStateOf(false)
        private set

    private var navJob: Job? = null

    fun animateToPage(targetIndex: Int) {
        if (targetIndex == selectedPage) return
        if (targetIndex !in 0 until pagerState.pageCount) return
        navJob?.cancel()
        selectedPage = targetIndex
        isNavigating = true
        navJob = scope.launch {
            val myJob = coroutineContext[Job]
            try {
                pagerState.springAnimateToPage(targetIndex)
            } finally {
                // 只有最新的任务才有权解锁
                if (navJob == myJob) {
                    isNavigating = false
                    if (pagerState.currentPage != targetIndex) {
                        selectedPage = pagerState.currentPage
                    }
                }
            }
        }
    }

    /** 手势滑动后同步选中项（导航动画期间不覆盖） */
    fun syncPage() {
        if (!isNavigating && selectedPage != pagerState.currentPage) {
            selectedPage = pagerState.currentPage
        }
    }

    /** 用户开始拖动时立刻解锁，让底栏跟随手指 */
    fun onUserDragStarted() {
        navJob?.cancel()
        navJob = null
        isNavigating = false
        selectedPage = pagerState.currentPage
    }
}

/**
 * 底栏样式的独立 ViewModel。
 *
 * 为什么不塞进 `ShellViewModel`（`MainActivity.kt`）：
 * 那个类只负责主题参数，且 `MainActivity.kt` 归另一个任务所有；
 * 底栏样式是 `MainShell` 自己的关注点，就近持有更内聚。
 */
@HiltViewModel
class BottomBarStyleViewModel @Inject constructor(
    settingsRepository: SettingsRepository,
) : ViewModel() {

    val bottomBarStyle: StateFlow<BottomBarStyle> = settingsRepository.settings
        .map { BottomBarStyle.fromStorage(it.bottomBarStyle) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, BottomBarStyle.DEFAULT)
}

/** 宽屏断点：窗口宽度达到此值改用侧边导航栏（平板 / 横屏手机 / 展开态折叠屏）。 */
private val WideScreenMinWidthDp = 600

/**
 * 为侧边导航栏 + 横屏缺口让出起始边的空间。
 *
 * ## 为什么用自定义 `layout` 而不是 `padding(start = animatedDp)`
 *
 * 官方文档明确要求把 `railState.progress` 读在 **layout / draw** 阶段：progress 每帧都在变，
 * 若在组合阶段读它，morph 期间整棵内容树（4 个 Tab 页 + 各自的列表）会逐帧重组。
 * 这里只在测量阶段读，进度变化最多让这一层重新测量，页面内容不参与重组。
 *
 * ## 两段让位（顺序不能换）
 *
 * 1. **横屏缺口 / 侧边导航栏**（`displayCutout ∪ navigationBars` 的左右分量）：
 *    Rail 自己是用 `defaultWindowInsetsPadding` 站到缺口右边的（`GlassNavigationRail`
 *    内部会 `systemBars ∪ captionBar ∪ displayCutout` 全向 padding），
 *    而内容此前只按 `progress` 收窄、**没算这段缺口**，于是 Rail 右移了、内容没右移，
 *    两者叠加正好把左侧内容盖住（用户截图里的「被工具栏挡住」）。
 *    这里必须同样右移 `cutoutLeft` 才能对齐。
 *    顺带的作用是**消费**掉这些 inset：页面内部再调 `horizontalCutoutPadding()`
 *    会拿到 0，不会叠加第二遍。
 * 2. **Rail 面板宽度**：内容再收窄 `(Margin + ExpandedWidth) * progress` 并右移同样的距离。
 *
 * ## 语义
 *
 * 内容**收窄**后整体右移，背景层（调用方那个画 surface 的 Box）保持全宽，
 * 所以 Rail / 缺口底下都不会出现色带。Rail 收起（progress = 0）时宽度只保留缺口让位。
 *
 * 偏移用绝对坐标 `place` 而不是 `placeRelative`：Miuix 的 Rail 用绝对偏移把面板
 * 固定在物理左边（RTL 下也不换边），因此内容要让出的同样是物理左边。
 */
private fun Modifier.reserveRailSpace(
    railState: GlassNavigationRailState?,
    cutoutInsets: WindowInsets,
): Modifier {
    // 缺口让位：`windowInsetsPadding` 只影响左右（Horizontal 侧），竖屏时恒为 0
    val withCutoutSpace = this.windowInsetsPadding(cutoutInsets)
    if (railState == null) return withCutoutSpace
    return withCutoutSpace.layout { measurable, constraints ->
        val insetPx = (
            (GlassNavigationRailDefaults.Margin + GlassNavigationRailDefaults.ExpandedWidth) *
                railState.progress.coerceIn(0f, 1f)
            ).roundToPx().coerceIn(0, constraints.maxWidth)
        val placeable = measurable.measure(
            constraints.copy(
                minWidth = 0,
                maxWidth = (constraints.maxWidth - insetPx).coerceAtLeast(0),
            ),
        )
        layout(constraints.maxWidth, placeable.height) {
            placeable.place(insetPx, 0)
        }
    }
}

/**
 * 一级页外壳：4 个 Tab + 悬浮玻璃底栏。
 *
 * ## 宽度自适应（600dp 断点）
 *
 * - **窄屏**：保留悬浮玻璃底栏，样式由设置里的 `BottomBarStyle` 决定
 *   （[BottomBarStyle.DEFAULT] HyperOS 玻璃 / [BottomBarStyle.IOS] 液态玻璃）。
 * - **宽屏**：改用 [GlassNavigationRail] 侧边栏，**没有 iOS 风格分支** ——
 *   Rail 只有 Glass 一种形态。底栏不再组合。
 *
 * 宽屏下内容按 [GlassNavigationRailState.progress] 收窄并右移（见 [reserveRailSpace]），
 * 因此 Rail 展开/收起时页面不会被遮挡，也不会因为逐帧读 progress 而重组。
 *
 * ## 背景采样
 *
 * `backdrop` 记录 pager 内容，玻璃底栏在外层采样它。
 * 采样层必须**同时画背景色**（`Scaffold` 的 containerColor 透明，
 * 由 pager 所在的 Box 提供 surface 底色），否则玻璃采样到透明，
 * 模糊会变成黑色涂抹块。
 *
 * ## 底栏不加背景、不裁剪
 *
 * 外层 `Box` 只负责对齐与宽度，**不画矩形背景、不做 clip** ——
 * 否则悬浮底栏两侧会出现一整条色带，破坏「内容从底栏下方流过」的观感。
 *
 * ## 两种底栏的横向留白不同（关键）
 *
 * - HyperOS 版（`GlassNavigationBar`）自身贴满宽度，靠**外层** `padding(horizontal = 24.dp)`
 *   收窄出悬浮感。
 * - iOS 版（[IosLiquidGlassNavigationBar]）**内部**已按
 *   `preferredHorizontalPadding`（有标签 44dp / 无标签 60dp）自适应留白，
 *   外层再加 24dp 会双重收窄、胶囊过窄。所以两者各自传自己的 modifier。
 */
@Composable
fun MainShell(
    blurEnabled: Boolean,
    onOpenTheme: () -> Unit,
    onOpenAbout: () -> Unit,
    onOpenDefaultContent: () -> Unit,
    onOpenConvertSettings: () -> Unit,
    onOpenBackgroundSettings: () -> Unit,
) {
    // ------------------------------------------------------------------ TopLayer 宿主
    //
    // 为什么需要：Miuix `Scaffold` 的放置顺序是
    // content → topBar → snackbar → **bottomBar** → floatingToolbar → fab → popupHost，
    // 即 **bottomBar 在 content 之后绘制**（悬浮底栏「内容从它下方流过」正是靠这个）。
    // 而 `GlassDropdownPopup` 是 **BoxScope 浮层**，不走 `Scaffold` 的 `MiuixPopupHost`，
    // 只能画在页面自己的 content 里 —— 于是「设置页点『强调色』，菜单下半部分被底栏盖住」。
    //
    // 解法（Mishka 同款）：页面不自己渲染浮层，而是通过 `TopLayer { ... }` 提交给这里，
    // 由本函数在最外层（Scaffold 之后）host 出来，层级天然在底栏之上。
    //
    // 宿主位置的两个约束：
    // 1. 必须在 `Scaffold`（含 bottomBar）**之后** —— 这就是本函数存在的唯一理由；
    // 2. 必须是**全屏、贴窗口原点、不裁剪**的 Box —— `GlassDropdownPopup` 的
    //    `anchorBounds` 是窗口坐标（`boundsInWindow()`），`GlassPopupSurface`
    //    还会减去宿主自身的 `positionInWindow()`，宿主一旦偏移就整体错位。
    //    `TopLayerHost` 内部即是一个 `fillMaxSize()` 的裸 Box（不画背景、不 clip）。
    //
    // 外壳本身也不画背景、不裁剪：背景与玻璃采样源仍由 `Scaffold` content 里那个
    // `layerBackdrop(backdrop)` 的 Box 负责，外层多一层透明 Box 不影响采样。
    //
    // 宿主放在 MainShell（一级页外层）而不是 `MainActivity` 的 `NavDisplay` 外层：
    // 二级页（主题设置等）由 NavDisplay 整页压栈覆盖，各自带一份宿主 → 页面切走时
    // 浮层随组合一起销毁，不会留下「根上还浮着一个菜单」。代价是二级页的浮层只覆盖
    // 自身页面范围 —— 但二级页**没有底栏**（底栏只在下面这个 Scaffold 的 bottomBar 槽），
    // 所以两种场景的层级诉求都满足。
    //
    // 宿主由 `TopLayerHostScope(forceOwnHost = true)` 提供：它会排在本函数传入的
    // 整个外壳（Scaffold + 底栏 + Rail）**之后**，并且自建一份全屏、不裁剪的宿主。
    // 二级页（主题设置等）是 NavDisplay 的兄弟节点、看不到这里的 CompositionLocal，
    // 所以它们由 `SettingsPage` 里的 `TopLayerHostScope()`（forceOwnHost = false）
    // 自行兜底，详见 `TopLayerHostScope` 的注释。
    TopLayerHostScope(forceOwnHost = true) {
        MainShellContent(
            blurEnabled = blurEnabled,
            onOpenTheme = onOpenTheme,
            onOpenAbout = onOpenAbout,
            onOpenDefaultContent = onOpenDefaultContent,
            onOpenConvertSettings = onOpenConvertSettings,
            onOpenBackgroundSettings = onOpenBackgroundSettings,
        )
    }
}

/**
 * [MainShell] 的实际外壳：`Scaffold` + pager + 底栏 / Rail。
 *
 * 抽成独立函数只是为了让上面的 [TopLayerHostScope] 能排在**整个外壳之后**，
 * 逻辑与布局顺序和之前完全一致。
 */
@Composable
private fun MainShellContent(
    blurEnabled: Boolean,
    onOpenTheme: () -> Unit,
    onOpenAbout: () -> Unit,
    onOpenDefaultContent: () -> Unit,
    onOpenConvertSettings: () -> Unit,
    onOpenBackgroundSettings: () -> Unit,
) {
    val destinations = remember { Destination.entries.toList() }
    val pagerState = rememberPagerState(pageCount = { destinations.size })
    val scope = rememberCoroutineScope()
    val tabState = remember(pagerState, scope) { TabPagerState(pagerState, scope) }

    val bottomBarStyle by hiltViewModel<BottomBarStyleViewModel>()
        .bottomBarStyle.collectAsStateWithLifecycle()

    // 宽屏判定：用 `LocalConfiguration.screenWidthDp` 而不是「约束宽度按 LocalDensity 换算」——
    // 设置里的「界面缩放」会改 LocalDensity，换算出的 dp 会让 600dp 断点随缩放漂移；
    // screenWidthDp 是系统窗口宽度，缩放、旋转、分屏下都是稳定值。
    val isWideScreen = LocalConfiguration.current.screenWidthDp >= WideScreenMinWidthDp

    // 宽屏侧边栏状态；窄屏不创建（null），避免窄屏白持有一份 morph 动画状态。
    // `rememberGlassNavigationRailState` 内部是 rememberSaveable：转屏 / 进程恢复后保持展开态。
    val railState = if (isWideScreen) {
        rememberGlassNavigationRailState(initialExpanded = true)
    } else {
        null
    }

    // 深浅判断只看当前主题的 surface 亮度，**不依赖 Monet 是否开启** ——
    // Monet 关掉后 isDynamicColor 恒 false，用它判断会永远走浅色分支。
    val isDark = MiuixTheme.colorScheme.surface.luminance() < 0.5f

    val backdrop = rememberLayerBackdrop()

    // 横屏缺口 / 侧边导航栏：pager 外层统一避让一次（见 reserveRailSpace）。
    // 在这里取而不是在 modifier 里取，是因为 `WindowInsets.displayCutout` 是 @Composable 取值。
    val cutoutInsets = rememberHorizontalCutoutInsets()

    // 手势滑动后同步选中项
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }.collect { tabState.syncPage() }
    }

    // 底栏图标：28.dp + Demibold（参考 Mishka `AppSymbols`）。
    // Miuix 的 Symbol 变量字体只有 4 个 Fill 变体（CloudFill/FavoritesFill/FolderFill/NotesFill），
    // 都不适合这 4 个 Tab，所以「实色观感」只能靠加粗字重 + 放大尺寸实现：
    // - `defaultSize = 28.dp`：Miuix 默认 24dp、`GlassNavigationBarDefaults.IconSize` 25dp，
    //   28dp 在 54dp 胶囊里视觉更饱满、更像实心块；
    // - `SymbolWeights.Demibold`（500）：Regular 是 330，Demibold 笔画明显更粗、接近实色。
    // 图标必须用 `remember` 缓存：`toImageVector` 会展开轮廓路径，每次重组都算一遍很贵，
    // 且 `GlassNavigationItem` 是 @Stable data class，稳定实例能避免底栏无谓重组。
    val navItems = remember {
        listOf(
            GlassNavigationItem(
                icon = MiuixIcons.Symbol.HomeScreen.toImageVector(
                    weight = SymbolWeights.Demibold,
                    defaultSize = 28.dp,
                ),
                label = Destination.HOME.label,
                contentDescription = Destination.HOME.label,
            ),
            GlassNavigationItem(
                icon = MiuixIcons.Symbol.Download.toImageVector(
                    weight = SymbolWeights.Demibold,
                    defaultSize = 28.dp,
                ),
                label = Destination.DOWNLOADS.label,
                contentDescription = Destination.DOWNLOADS.label,
            ),
            GlassNavigationItem(
                icon = MiuixIcons.Symbol.ConvertFile.toImageVector(
                    weight = SymbolWeights.Demibold,
                    defaultSize = 28.dp,
                ),
                label = Destination.CONVERT.label,
                contentDescription = Destination.CONVERT.label,
            ),
            GlassNavigationItem(
                icon = MiuixIcons.Symbol.Settings.toImageVector(
                    weight = SymbolWeights.Demibold,
                    defaultSize = 28.dp,
                ),
                label = Destination.SETTINGS.label,
                contentDescription = Destination.SETTINGS.label,
            ),
        )
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        // 透明容器：背景由 pager 所在的 Box 绘制（同时作为玻璃采样源）
        containerColor = Color.Transparent,
        bottomBar = {
            // 宽屏不给底栏：导航改由覆盖在内容之上的 GlassNavigationRail 承担。
            // 宽屏下 BottomBarStyle 的 iOS 分支完全不参与 —— Rail 只有 Glass 一种形态。
            if (!isWideScreen) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    when (bottomBarStyle) {
                        BottomBarStyle.DEFAULT -> GlassNavigationBar(
                            items = navItems,
                            selectedIndex = tabState.selectedPage,
                            onSelect = { index -> tabState.animateToPage(index) },
                            backdrop = if (blurEnabled) backdrop else null,
                            modifier = Modifier
                                .fillMaxWidth()
                                // 左右各留 24dp：收窄容器让底栏更短、两侧留白更多。
                                // 只收窄外层容器，不缩小单个导航项的触摸目标。
                                .padding(horizontal = 24.dp),
                        )

                        BottomBarStyle.IOS -> IosLiquidGlassNavigationBar(
                            items = navItems,
                            selectedIndex = tabState.selectedPage,
                            onSelect = { index -> tabState.animateToPage(index) },
                            backdrop = backdrop,
                            isBlurActive = blurEnabled,
                            isDark = isDark,
                            showLabels = true,
                            // 不要再加 horizontal padding：iOS 版内部已按
                            // preferredHorizontalPadding 自适应留白，外层再加会双重收窄。
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        },
    ) { scaffoldPadding ->
        // 背景层同时作为玻璃采样源：必须先 fillMaxSize 再 layerBackdrop
        Box(
            modifier = Modifier
                .fillMaxSize()
                .layerBackdrop(backdrop)
                .background(MiuixTheme.colorScheme.surface),
        ) {
            HorizontalPager(
                state = pagerState,
                // 横屏缺口 + 宽屏 Rail：内容整体右移并收窄，两个让位都在 reserveRailSpace 里。
                // 进度在 layout 阶段读取（见 reserveRailSpace），morph 期间页面不重组；
                // 窄屏时 railState 为 null，只保留缺口让位（竖屏时该值为 0，等于空操作）。
                // 缺口让位在**这一层统一做一次并消费掉**，四个一级页内部不要再调
                // `Modifier.horizontalCutoutPadding()`，否则会叠加第二遍。
                // **必须排在 fillMaxSize 之前**：fillMaxSize 会把约束固定成
                // minX=maxX=maxWidth，那样这里的约束收窄就不生效了。
                modifier = Modifier
                    .reserveRailSpace(railState, cutoutInsets)
                    .fillMaxSize(),
                verticalAlignment = Alignment.Top,
                // 固定对等页边界：关闭 pager 自身的横向 overscroll 位移，
                // 子列表的纵向 overscroll / 下拉刷新不受影响
                overscrollEffect = null,
            ) { page ->
                // 底栏高度通过 contentPadding 传给页面（滚动内边距），
                // 不能当成 modifier padding —— 否则内容永远滚不到底栏下方
                val bottomPadding = PaddingValues(bottom = scaffoldPadding.calculateBottomPadding())

                when (destinations[page]) {
                    Destination.HOME -> HomeScreen(
                        contentPadding = bottomPadding,
                        blurEnabled = blurEnabled,
                        onNavigateToDownloads = { tabState.animateToPage(Destination.DOWNLOADS.ordinal) },
                    )

                    Destination.DOWNLOADS -> DownloadScreen(
                        contentPadding = bottomPadding,
                        blurEnabled = blurEnabled,
                    )

                    Destination.CONVERT -> ConvertScreen(
                        contentPadding = bottomPadding,
                        blurEnabled = blurEnabled,
                        onOpenSettings = onOpenConvertSettings,
                    )

                    Destination.SETTINGS -> SettingsScreen(
                        contentPadding = bottomPadding,
                        blurEnabled = blurEnabled,
                        onOpenTheme = onOpenTheme,
                        onOpenAbout = onOpenAbout,
                        onOpenDefaultContent = onOpenDefaultContent,
                        onOpenConvertSettings = onOpenConvertSettings,
                        onOpenBackgroundSettings = onOpenBackgroundSettings,
                    )
                }
            }
        }

        // ---- 宽屏侧边导航（覆盖层）----
        //
        // 位置刻意放在背景 Box **之后**（同一个 content 槽里的第二个子节点）：
        // 1. 绘制顺序在 pager 之上，Rail 不会被内容盖住，也不会挡住底栏（宽屏无底栏）；
        // 2. 在 `layerBackdrop(backdrop)` 的录制层**之外** —— Rail 采样这份 backdrop，
        //    若它自己也被录进采样源就形成「玻璃采样玻璃」的脏边
        //    （官方文档：Rail 是 overlay，必须放在被录制的背景之外）。
        //
        // Rail 内部 `fillMaxSize` 并把面板偏移到起始边，触摸只命中面板本身，
        // 空白区域不拦截 pager 的横向滑动。
        //
        // 选中态：MainShell 只承载一级页（Route.Main），二级页由外层 NavDisplay 压栈并
        // 整页覆盖，Rail 随之离开组合，因此不存在「二级页里 Rail 还亮着某个 Tab」的问题；
        // 返回一级页时选中态自然恢复为 pager 当前 Tab。
        if (railState != null) {
            // 横屏缺口：**不要**在这里再加 `windowInsetsPadding`。
            // `GlassNavigationRail` 的 `defaultWindowInsetsPadding`（默认 true）内部已经做了
            // `systemBars ∪ captionBar ∪ displayCutout` 的全向 padding（GlassNavigationRail.kt），
            // 所以面板本身已站到缺口右边；缺的一直是「内容侧的让位」，见 reserveRailSpace。
            GlassNavigationRail(
                items = navItems,
                // 直接跟 TabPagerState 走：点击立即选中，弹簧动画期间不回跳
                selectedIndex = tabState.selectedPage,
                onSelect = { index -> tabState.animateToPage(index) },
                // 与底栏一致：关闭模糊时传 null，Rail 回退为 surfaceContainer 填充，
                // 而不是去采样一个没有内容的空层（那样模糊会变成黑色涂抹块）
                backdrop = if (blurEnabled) backdrop else null,
                state = railState,
            )
        }
    }
}

package com.ashcrest.omni.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.ashcrest.omni.core.datastore.SettingsRepository
import com.ashcrest.omni.core.ui.component.BottomBarStyle
import com.ashcrest.omni.core.ui.component.TopLayerHostScope
import com.ashcrest.omni.core.ui.component.liquid.IosLiquidGlassNavigationBar
import com.ashcrest.omni.core.ui.component.LocalSidebarStartInset
import com.ashcrest.omni.core.ui.component.LocalTopAppBarCenterObstructionStart
import com.ashcrest.omni.core.ui.component.LocalTopAppBarTitleAlpha
import com.ashcrest.omni.core.ui.component.LocalTopBarStartInset
import com.ashcrest.omni.core.ui.component.rememberHorizontalCutoutInsets
import com.ashcrest.omni.core.ui.component.rememberTabPagerState
import com.ashcrest.omni.feature.convert.ConvertScreen
import com.ashcrest.omni.feature.download.DownloadScreen
import com.ashcrest.omni.feature.home.HomeScreen
import com.ashcrest.omni.feature.settings.SettingsScreen
import com.ashcrest.omni.feature.transfer.TransferScreen
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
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
import top.yukonga.miuix.kmp.icon.symbol.AppSettings
import top.yukonga.miuix.kmp.icon.symbol.FileDownloads
import top.yukonga.miuix.kmp.icon.symbol.HtmlViewer
import top.yukonga.miuix.kmp.icon.symbol.Address
import top.yukonga.miuix.kmp.icon.symbol.ShortVideo
import top.yukonga.miuix.kmp.symbol.SymbolWeights
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme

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
 * 悬浮底栏的左右留白。
 *
 * 底栏容器本身 `fillMaxWidth()`，靠这层 padding 收窄出悬浮感。
 * 4 个 Tab 时需要容纳四等分的内容，取 24dp 让底栏足够长。
 * 只影响外层容器宽度，不缩小单个导航项的触摸目标。
 */
private val BottomBarHorizontalInset = 24.dp

/**
 * 宽屏（横屏 / 平板）时 iOS 悬浮底栏的**水平内缩量**。
 *
 * ## 为什么是 padding 而不是限制宽度
 *
 * 底栏容器必须**保持全宽**，因为它的内部有
 * `windowInsetsPadding(displayCutout ∪ navigationBars, only(Horizontal))`
 * 来做挖孔让位 —— 那个计算的基准是**容器自己的左缘**。
 * 一旦用 `widthIn` 把容器收窄并居中，容器左缘就离开了屏幕左缘，
 * 内部 inset 让位失效，挖孔区域仍被玻璃采样区覆盖
 * （iOS 风格横屏左侧有一块 UI 的成因）。
 *
 * 用 `padding(horizontal = …)` 则不同：容器的坐标原点语义不变，
 * 内部 inset 让位仍以屏幕左缘为基准，只是内容左右各缩进一段。
 *
 * ## 取值
 *
 * 72dp 在典型横屏（约 900dp 宽）下让胶囊占屏宽约 84%，
 * 横向留白够、悬浮感明显，同时每个 Tab 仍有充足的触摸宽度。
 */
private val WideIosBottomBarHorizontalInset = 72.dp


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
 * 宽屏下 Rail 面板按 [GlassNavigationRailState.progress] 展开/收起，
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
    onOpenConvertRecords: () -> Unit,
    onOpenBackgroundSettings: () -> Unit,
    /** 打开下载任务中心（`Route.Downloads` 二级页）。 */
    onOpenDownloads: () -> Unit,
) {
    // ------------------------------------------------------------------ TopLayer 宿主
    //
    // 为什么需要：Miuix `Scaffold` 的放置顺序是
    // content → topBar → snackbar → **bottomBar** → floatingToolbar → fab → popupHost，
    // 即 **bottomBar 在 content 之后绘制**（悬浮底栏「内容从它下方流过」正是靠这个）。
    // 而 `GlassDropdownPopup` 是 **BoxScope 浮层**，不走 `Scaffold` 的 `MiuixPopupHost`，
    // 只能画在页面自己的 content 里 —— 于是「设置页点『强调色』，菜单下半部分被底栏盖住」。
    //
    // 解法：页面不自己渲染浮层，而是通过 `TopLayer { ... }` 提交给这里，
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
            onOpenConvertRecords = onOpenConvertRecords,
            onOpenBackgroundSettings = onOpenBackgroundSettings,
            onOpenDownloads = onOpenDownloads,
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
    onOpenConvertRecords: () -> Unit,
    onOpenBackgroundSettings: () -> Unit,
    onOpenDownloads: () -> Unit,
) {
    val destinations = remember { Destination.entries.toList() }
    val pagerState = rememberPagerState(pageCount = { destinations.size })
    // 选中协调器与下载页的 `GlassSegmentedTabRow` 共用同一份实现（core/ui 的 TabPagerState），
    // 保证「立即选中 + 动画期锁定 + 手势跟随」三处手感完全一致。
    val tabState = rememberTabPagerState(pagerState)

    val bottomBarStyle by hiltViewModel<BottomBarStyleViewModel>()
        .bottomBarStyle.collectAsStateWithLifecycle()

    // 宽屏判定：用 `LocalConfiguration.screenWidthDp` 而不是「约束宽度按 LocalDensity 换算」——
    // 设置里的「界面缩放」会改 LocalDensity，换算出的 dp 会让 600dp 断点随缩放漂移；
    // screenWidthDp 是系统窗口宽度，缩放、旋转、分屏下都是稳定值。
    val isWideScreen = LocalConfiguration.current.screenWidthDp >= WideScreenMinWidthDp

    // 是否启用侧边栏。
    //
    // **只有 HyperOS 风格在宽屏时用侧边栏**；iOS 风格一律用悬浮底栏（含横屏）。
    //
    // 原因：iOS 视觉体系里没有侧边栏这种导航形态 —— 它的核心是底部那颗悬浮胶囊。
    // 之前在宽屏给 iOS 风格也做了侧边栏，但无论如何调参都拿不到与竖屏底栏一致的
    // 液态玻璃观感（`GlassStyle` 管线在本机不产出折射，自绘又过重），
    // 最终决定：iOS 风格就用它自己的形态，横屏同样是底部胶囊，只是收得更窄。
    val useNavigationRail = isWideScreen && bottomBarStyle != BottomBarStyle.IOS

    // 侧边栏状态；不用侧边栏时不创建（null），避免白持有一份 morph 动画状态。
    // `rememberGlassNavigationRailState` 内部是 rememberSaveable：转屏 / 进程恢复后保持展开态。
    val railState = if (useNavigationRail) {
        rememberGlassNavigationRailState(initialExpanded = true)
    } else {
        null
    }

    // 深浅判断只看当前主题的 surface 亮度，**不依赖 Monet 是否开启** ——
    // Monet 关掉后 isDynamicColor 恒 false，用它判断会永远走浅色分支。
    val isDark = MiuixTheme.colorScheme.surface.luminance() < 0.5f

    val backdrop = rememberLayerBackdrop()

    // 手势滑动后同步选中项已由 `rememberTabPagerState` 内部订阅，无需在这里重复 LaunchedEffect。
    //
    // 底栏图标：28.dp + **Regular（wght = 330）**。
    //
    // ## 字重为什么是 Regular 而不是 Demibold（别再改回去）
    //
    // 上一轮（glass-polish）曾为了「更粗更像实色块」把这里从 Regular 改成
    // `SymbolWeights.Demibold`（500）。用户看到实机效果后明确要求 **wght = 330**，
    // 所以现在改回 `SymbolWeights.Regular`。
    // rc06 的 `SymbolWeights` 实测常量：Min=150 / Light=250 / Normal=305 /
    // **Regular=330** / Medium=430 / Demibold=500 / Max=700 —— Regular 精确等于 330，
    // 不需要传任意浮点值，也不要再改回 Demibold。
    //
    // 尺寸仍保持 28.dp：Miuix 默认 24dp、`GlassNavigationBarDefaults.IconSize` 25dp，
    // 28dp 在胶囊里视觉更饱满。
    //
    // 图标必须用 `remember` 缓存：`toImageVector` 会展开轮廓路径，每次重组都算一遍很贵，
    // 且 `GlassNavigationItem` 是 @Stable data class，稳定实例能避免底栏无谓重组。
    val navItems = remember {
        listOf(
            // 首页 → 媒体：图标换成 ShortVideo（视频内容聚合的语义）
            GlassNavigationItem(
                icon = MiuixIcons.Symbol.ShortVideo.toImageVector(
                    weight = SymbolWeights.Regular,
                    defaultSize = 28.dp,
                ),
                label = Destination.HOME.label,
                contentDescription = Destination.HOME.label,
            ),
            // 下载**不再是一级页**：媒体页右上角已有下载入口，底栏再放一个属于重复。
            // 它现在是 `Route.Downloads` 二级页，从媒体页图标或主页图标按钮进入。
            GlassNavigationItem(
                icon = MiuixIcons.Symbol.HtmlViewer.toImageVector(
                    weight = SymbolWeights.Regular,
                    defaultSize = 28.dp,
                ),
                label = Destination.CONVERT.label,
                contentDescription = Destination.CONVERT.label,
            ),
            GlassNavigationItem(
                icon = MiuixIcons.Symbol.Address.toImageVector(
                    weight = SymbolWeights.Regular,
                    defaultSize = 28.dp,
                ),
                label = Destination.TRANSFER.label,
                contentDescription = Destination.TRANSFER.label,
            ),
            GlassNavigationItem(
                icon = MiuixIcons.Symbol.AppSettings.toImageVector(
                    weight = SymbolWeights.Regular,
                    defaultSize = 28.dp,
                ),
                label = Destination.SETTINGS.label,
                contentDescription = Destination.SETTINGS.label,
            ),
        )
    }

    // 宽屏 Rail 的让位宽度，下发给各页面（页面内部用 `Modifier.sidebarStartInset()` 消费）。
    //
    // 关键：这里传的是 **lambda** 而不是当次读到的 Dp ——
    // `railState.progress` 每帧都在变，若在这里直接读值，morph 期间
    // MainShellContent 会逐帧重组（连带 4 个 Tab 页）。包成 lambda 后，
    // 真正的读取发生在页面内部的 layout 阶段，只重新测量滚动容器。
    val sidebarStartInset: () -> Dp = remember(railState) {
        if (railState != null) {
            {
                (GlassNavigationRailDefaults.Margin + GlassNavigationRailDefaults.ExpandedWidth) *
                    railState.progress.coerceIn(0f, 1f)
            }
        } else {
            { 0.dp }
        }
    }

    // 顶栏标题透明度：**等于 Rail 的 morph 进度**。
    //
    // - Rail 展开（progress = 1）→ 标题透明。面板自己已高亮当前项，
    //   顶栏再显示一遍标题属于重复。
    // - Rail 收起（progress = 0）→ 标题不透明。收起后胶囊上没有文字，
    //   此时顶栏标题是唯一的位置指示。
    //
    // 同样传 lambda：读取推迟到 draw 阶段，morph 期间顶栏不重组。
    // 顶栏内容区的起始让位：Rail 展开时把整个顶栏（标题 + 按钮）推到面板右侧。
    //
    // 与 `sidebarStartInset` 同一个数值、同样传 lambda（morph 期间不重组）。
    // 区别：这个是给 `contentModifier.topBarStartInset()` 用的，
    // 让**顶栏自己的内容**也避开面板，而不是让页面内容让位。
    val topBarStartInset: () -> Dp = sidebarStartInset

    // Rail **收起**时，标题要避开居中的胶囊。
    //
    // `GlassNavigationRail` 收起后不是贴左边，而是一颗居中悬浮的胶囊。
    // 顶栏标题若按默认居中排版，会正好压在胶囊上 —— 所以把胶囊的起始位置
    // 告诉顶栏，让它把标题中心往右让。展开态不传（`Dp.Unspecified`），
    // 因为此时标题已经整体右移到面板右侧了。
    //
    // 用 `LocalTopAppBarCenterObstructionStart` 告诉顶栏居中胶囊的起始位置，
    // 让标题避让而不是用透明度隐藏。
    val centerObstructionStart: Dp = if (
        railState != null && !railState.expanded && railState.collapsedWidth > 0.dp
    ) {
        railState.collapsedStart
    } else {
        Dp.Unspecified
    }

    // 标题透明度：**等于 Rail 的 morph 进度**。
    //
    // Rail 展开时标题可见（已右移到面板右侧，作为页名提示）；
    // Rail 收起后标题淡出 —— 此时整条内容横贯屏幕，左上角再挂一个标题
    // 既多余又与居中胶囊、右上角按钮挤在一起。
    //
    // 传 lambda：读取推迟到 draw 阶段，morph 期间顶栏不重组。
    val topAppBarTitleAlpha: () -> Float = remember(railState) {
        if (railState != null) {
            { railState.progress.coerceIn(0f, 1f) }
        } else {
            { 1f }
        }
    }

    CompositionLocalProvider(
        LocalSidebarStartInset provides sidebarStartInset,
        LocalTopBarStartInset provides topBarStartInset,
        LocalTopAppBarCenterObstructionStart provides centerObstructionStart,
        LocalTopAppBarTitleAlpha provides topAppBarTitleAlpha,
    ) {
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        // 透明容器：背景由 pager 所在的 Box 绘制（同时作为玻璃采样源）
        containerColor = Color.Transparent,
        // ## 横向缺口交给页面自己的 `Scaffold` 处理
        //
        // pager 是纯 `Modifier.fillMaxSize()`，缺口让位完全在各页面内部：
        // 页面 `Scaffold.contentWindowInsets` 默认含 `displayCutout`，
        // 页面再用 `innerPadding.calculateStartPadding` 消费它。
        //
        // 所以**这一层（MainShellContent 的 Scaffold）不能再让位** ——
        // 它只负责纵向（顶栏 / 底栏高度），横向交给页面。
        //
        // 注意：`bottomBar` 里 iOS 底栏会用 `padding` 按值让位横向缺口
        // （不消费 inset，见 `horizontalCutoutPaddingByValue`），
        // 所以不会污染这里的计算。
        contentWindowInsets = WindowInsets.systemBars
            .union(WindowInsets.displayCutout)
            .only(WindowInsetsSides.Vertical),
        bottomBar = {
            // 用侧边栏时不给底栏：导航改由覆盖在内容之上的 GlassNavigationRail 承担。
            // 反之（含横屏选 iOS 底栏）走底栏分支，样式跟随设置。
            if (!useNavigationRail) {
                // 内容居中对齐：宽屏时 iOS 胶囊会被 `widthIn` 收窄，
                // 若用默认的 TopStart 对齐会贴在左边 —— 居中才是 iOS 的悬浮观感。
                // 对 HyperOS 版没影响：它外层用 padding 收窄、自身 fillMaxWidth 撑满。
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    when (bottomBarStyle) {
                        BottomBarStyle.DEFAULT -> GlassNavigationBar(
                            items = navItems,
                            selectedIndex = tabState.selectedPage,
                            onSelect = { index -> tabState.animateToPage(index) },
                            backdrop = if (blurEnabled) backdrop else null,
                            modifier = Modifier
                                .fillMaxWidth()
                                // 左右留白：把底栏收窄，两侧露出更多背景。
                                // 24dp 时底栏几乎贴满，观感偏「实心长条」；加宽到 48dp 后
                                // 悬浮感明显，也符合 HyperOS 胶囊底栏的留白比例。
                                // 只收窄外层容器，不缩小单个导航项的触摸目标
                                // （`GlassNavigationBar` 内部按可用宽度均分，项仍够大）。
                                .padding(horizontal = BottomBarHorizontalInset),
                        )

                        BottomBarStyle.IOS -> IosLiquidGlassNavigationBar(
                            items = navItems,
                            selectedIndex = tabState.selectedPage,
                            onSelect = { index -> tabState.animateToPage(index) },
                            backdrop = backdrop,
                            isBlurActive = blurEnabled,
                            isDark = isDark,
                            showLabels = true,
                            // ## 宽屏宽度
                            //
                            // iOS 的悬浮导航在宽屏上拉满整条会变成「一条栏」，
                            // 失去悬浮感 → 用 `widthIn(max = 440.dp)` 封顶。
                            // ## 宽度与缺口让位
                            //
                            // iOS 底栏**不传 modifier**，组件内部
                            // `Column(modifier.fillMaxWidth())` 自己占满全宽，
                            // 然后靠内部 `windowInsetsPadding(displayCutout ∪ navigationBars,
                            // only(Horizontal))` 让出两侧缺口。
                            //
                            // 之前这里用了 `widthIn(max = 440.dp)` 限宽 —— 这是个错误：
                            // 容器一旦变窄且居中，内部那个 `windowInsetsPadding` 的
                            // 起始边让位就**基于窄容器的左缘**计算，而窄容器本身已经
                            // 离开屏幕左缘（居中留白），两段留白叠加后
                            // 挖孔区域仍被底栏的玻璃采样区覆盖 —— 这就是
                            // 「iOS 风格横屏左侧有一块 UI」的成因。
                            //
                            // 正确做法：
                            // 1. **底栏容器始终全宽**（`fillMaxWidth`），让内部 inset 让位
                            //    以屏幕左缘为基准；
                            // 2. 宽屏收窄改用**外层水平 padding**，而不是限制容器宽度 ——
                            //    padding 不改容器的坐标原点语义，inset 让位仍然正确。
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    horizontal = if (isWideScreen) {
                                        WideIosBottomBarHorizontalInset
                                    } else {
                                        0.dp
                                    },
                                ),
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
                // `clipToBounds` 让 pager 的相邻页不溢出到父容器边界外：
                // pager 的相邻页会溢出到父容器边界外（`HorizontalPager` 不裁剪），
                // 裁掉越界绘制可避免屏幕边缘出现邻页残影。
                .clipToBounds()
                .layerBackdrop(backdrop)
                .background(MiuixTheme.colorScheme.surface),
        ) {
            HorizontalPager(
                state = pagerState,
                // ## pager **不做任何横向让位**
                //
                // `pagerContent` 两处调用都是纯 `Modifier.fillMaxSize()`，
                // 缺口让位**完全在各页面内部**完成（页面 `Scaffold` 的
                // `contentWindowInsets` 默认含 `displayCutout`，页面再用
                // `innerPadding.calculateStartPadding` 消费它）。
                //
                // 我们之前在这里用 `reserveRailSpace` 做了第二次让位，导致：
                // 1. pager 的可用宽度小于父 Box；
                // 2. `HorizontalPager` **不裁剪越界内容**，相邻页溢出到父容器左侧；
                // 3. 屏幕上出现一条盖在挖孔区域的残影/UI。
                //
                // `clipToBounds` 只能把溢出"裁掉"，但 pager 的**内容本身仍然偏窄**
                // （宽度少了缺口那一截），所以挖孔区域始终是错的。
                //
                // pager 全宽、不让位，让位交给页面内部。
                modifier = Modifier.fillMaxSize(),
                verticalAlignment = Alignment.Top,
                // 固定对等页边界：关闭 pager 自身的横向 overscroll 位移，
                // 子列表的纵向 overscroll / 下拉刷新不受影响
                overscrollEffect = null,
            ) { page ->
                // 页面内容的内边距：只避让悬浮底栏。
                //
                // **不要再在这里加 `start = 侧栏宽度`**：让位已经由 pager 外层的
                // `reserveRailSpace` 统一完成（整体右移，不收窄）。若这里再加一次，
                // 内容会被推两次 —— 左侧留白变成两倍宽，右侧内容被挤出可视区并裁切，
                // 这正是「摄像头区域被裁掉」的成因（双重让位）。
                val bottomPadding = PaddingValues(
                    bottom = scaffoldPadding.calculateBottomPadding(),
                )

                when (destinations[page]) {
                    Destination.HOME -> HomeScreen(
                        contentPadding = bottomPadding,
                        blurEnabled = blurEnabled,
                        // 下载页已降级为二级页（`Route.Downloads`），由 NavDisplay 压栈打开
                        onNavigateToDownloads = onOpenDownloads,
                    )

                    Destination.CONVERT -> ConvertScreen(
                        contentPadding = bottomPadding,
                        blurEnabled = blurEnabled,
                        onOpenRecords = onOpenConvertRecords,
                    )

                    Destination.TRANSFER -> TransferScreen(
                        contentPadding = bottomPadding,
                    )

                    Destination.SETTINGS -> SettingsScreen(
                        contentPadding = bottomPadding,
                        blurEnabled = blurEnabled,
                        onOpenTheme = onOpenTheme,
                        onOpenAbout = onOpenAbout,
                        onOpenDefaultContent = onOpenDefaultContent,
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
}

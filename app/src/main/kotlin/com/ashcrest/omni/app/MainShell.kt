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
 * 这个值直接决定底栏「看起来有多短」：底栏容器本身是 `fillMaxWidth()`，
 * 靠外层 padding 收窄。
 *
 * 迭代过程：24dp（几乎贴满，像实心长条）→ 48dp（有悬浮感但仍偏长）→ 72dp（当前）。
 * 72dp 在 360dp 宽的典型手机上让胶囊约占屏宽 60%，接近 HyperOS 胶囊底栏的观感；
 * 平板 / 横屏下两侧留白更大，视觉上更轻。
 *
 * 只影响外层容器宽度，**不缩小单个导航项的触摸目标** ——
 * `GlassNavigationBar` 内部按可用宽度均分，每项仍有 60dp+ 的可点区域。
 */
private val BottomBarHorizontalInset = 72.dp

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
 * pager 外层的缺口让位（只处理横屏缺口，**不处理 Rail**）。
 *
 * ## 为什么 Rail 让位不放在这里
 *
 * `GlassNavigationRail` 是**悬浮覆盖层**（Mishka 同款）：内容保持全宽垫在它下面，
 * 让位由各页面内部的 `Modifier.sidebarStartInset()` 完成。
 *
 * 放在 pager 外层有两个问题：
 * 1. morph 动画每帧都改 `progress`，pager 层重新测量会牵动**整个页面树**
 *    （4 个 Tab + 各自的列表），代价远大于「页面内部只挪一次滚动容器」；
 * 2. 页面内部拿不到正确的可视宽度，Rail 底下的区域会被误判为可用空间。
 *
 * ## 宽屏时只让末端
 *
 * Rail 展开后占据起始边 262dp（`Margin` 12 + `ExpandedWidth` 250），
 * 起始边已由 Rail 自己的 `defaultWindowInsetsPadding` 处理
 * （`GlassNavigationRail` 内部会 `systemBars ∪ captionBar ∪ displayCutout` 全向 padding）。
 * 若这里再按 `Horizontal`（两侧都让）让一次，起始边会被叠加推两次 ——
 * 内容被挤窄后溢出裁切，正是「摄像头区域被裁掉」的成因。
 *
 * 顺带的作用是**消费**掉这些 inset：页面内部再调 `horizontalCutoutPadding()`
 * 的缺口部分会拿到 0，不会叠加第二遍。
 */
private fun Modifier.reserveRailSpace(
    railState: GlassNavigationRailState?,
    cutoutInsets: WindowInsets,
): Modifier {
    // 宽屏时 cutoutInsets 已在调用处用 `.only(WindowInsetsSides.End)` 收窄过
    return this.windowInsetsPadding(cutoutInsets)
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
    onOpenConvertSettings: () -> Unit,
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

    // 横屏缺口 / 侧边导航栏：pager 外层统一避让一次（见 reserveRailSpace）。
    // 在这里取而不是在 modifier 里取，是因为 `WindowInsets.displayCutout` 是 @Composable 取值。
    //
    // ## 为什么三种情况都要分清楚（踩过的坑）
    //
    // **有 Rail 时只让末端**：Rail 展开后本身就站在起始边并占据 262dp，
    // Rail 内部 `defaultWindowInsetsPadding` 已经把起始边的缺口让掉了。
    // 若这里再按 `Horizontal`（两侧都让）让一次，起始边会被「Rail 宽度 + 缺口」
    // 叠加推两次 —— 内容被挤到很窄后溢出裁切（用户反馈的「摄像头区域被裁掉」）。
    //
    // **无 Rail 时（窄屏 / iOS 风格底栏）让两侧**：这两个分支没有 Rail 去处理起始边，
    // 缺口必须由 pager 自己让。此前 iOS 风格在宽屏没走这个分支，
    // 导致横屏时左侧摄像头区域的内容被裁掉。
    val cutoutInsets = if (railState != null) {
        rememberHorizontalCutoutInsets().only(WindowInsetsSides.End)
    } else {
        rememberHorizontalCutoutInsets()
    }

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
    //   顶栏再显示一遍标题属于重复（用户截图里「侧栏展开时标题还在」）。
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
    // 这是 Mishka 的做法（`LocalTopAppBarCenterObstructionStart`），
    // 也是用户明确要求的「不要用透明度隐藏标题」的正确替代方案。
    val centerObstructionStart: Dp = if (
        railState != null && !railState.expanded && railState.collapsedWidth > 0.dp
    ) {
        railState.collapsedStart
    } else {
        Dp.Unspecified
    }

    // 标题透明度：**等于 Rail 的 morph 进度**（Mishka `LocalTopAppBarTitleAlpha` 同款）。
    //
    // Rail 展开时标题可见（已右移到面板右侧，作为页名提示）；
    // Rail 收起后标题淡出 —— 此时整条内容横贯屏幕，左上角再挂一个标题
    // 既多余又与居中胶囊、右上角按钮挤在一起（用户截图的「折叠后左上角还有标题」）。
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
        // ## 横向缺口统一由 `reserveRailSpace` 处理，Scaffold 只负责上下
        //
        // `Scaffold` 默认会把 `bottomBar` 已消费的 inset 从内容 inset 里扣掉。
        // iOS 底栏内部有 `windowInsetsPadding(displayCutout ∪ navigationBars)`
        // 把自己挪到挖孔右边 —— 这会污染 Scaffold 对内容侧 inset 的计算。
        //
        // 之前试过两种做法，都错：
        // 1. 不指定 → iOS 风格下内容侧 `innerPadding.start = 0`，pager 不让位，压到挖孔；
        // 2. 指定成 `systemBars ∪ displayCutout` → `reserveRailSpace` 又让一次，
        //    **双重让位**导致内容整体左移、左侧露出相邻 pager 页（用户截图的景象）。
        //
        // 正确做法：Scaffold 的 contentWindowInsets **只保留纵向**，
        // 横向缺口完全交给 pager 外层的 `reserveRailSpace` 统一处理一次。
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
                            // ## 宽度与缺口让位（参照 Mishka 重构）
                            //
                            // Mishka 的 iOS 底栏**不传 modifier**，组件内部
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
                            // 正确做法（与 Mishka 一致）：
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
                // ## `clipToBounds` 是必需的（修复「iOS 风格下左侧有遮挡」）
                //
                // `reserveRailSpace` 用 `windowInsetsPadding` 让出缺口后，pager 的
                // 可用宽度比父 Box 小；而 `HorizontalPager` **不裁剪越界内容** ——
                // 相邻页会按自己的宽度排布并溢出到父容器左侧，
                // 于是屏幕上出现一条盖在挖孔区域的「前一页」残影
                // （用户截图里橙框圈出的那块）。
                //
                // 默认风格（有 Rail）时 `cutoutInsets` 只让 End 边、pager 起点仍在
                // 屏幕左缘，溢出量很小所以不明显；iOS 风格让了两侧，溢出就肉眼可见。
                //
                // 加 `clipToBounds` 后，所有越界绘制被裁掉 —— 与 Mishka 在
                // 宽屏外层 `Box` 上加 `clipToBounds()` 的做法一致。
                .clipToBounds()
                .layerBackdrop(backdrop)
                .background(MiuixTheme.colorScheme.surface),
        ) {
            HorizontalPager(
                state = pagerState,
                // 缺口让位在**这一层统一做一次并消费掉**，四个一级页内部不要再调
                // `horizontalCutoutPadding()` 的缺口部分，否则会叠加第二遍。
                //
                // **Rail 让位不在这里做**：`GlassNavigationRail` 是悬浮覆盖层
                // （Mishka 同款），内容保持全宽垫在它下面，让位由各页面内部的
                // `sidebarStartInset()` 完成 —— 那里能读到 morph 动画的实时 progress，
                // 而放在这里会让 pager 在 morph 期间逐帧重新布局整个页面树。
                //
                // 顺序：`reserveRailSpace` 必须在 `fillMaxSize` 之前 ——
                // Modifier 链是 `A(B(content))`，左边的先拿到父级约束。
                modifier = Modifier
                    .reserveRailSpace(railState, cutoutInsets)
                    .fillMaxSize(),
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
}

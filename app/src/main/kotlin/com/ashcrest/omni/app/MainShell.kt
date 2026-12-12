package com.ashcrest.omni.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.ashcrest.omni.core.datastore.SettingsRepository
import com.ashcrest.omni.core.ui.component.BottomBarStyle
import com.ashcrest.omni.core.ui.component.FloatingBarSpace
import com.ashcrest.omni.core.ui.component.liquid.IosLiquidGlassNavigationBar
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

/**
 * 一级页外壳：4 个 Tab + 悬浮玻璃底栏。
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
    onOpenLicenses: () -> Unit,
) {
    val destinations = remember { Destination.entries.toList() }
    val pagerState = rememberPagerState(pageCount = { destinations.size })
    val scope = rememberCoroutineScope()
    val tabState = remember(pagerState, scope) { TabPagerState(pagerState, scope) }

    val bottomBarStyle by hiltViewModel<BottomBarStyleViewModel>()
        .bottomBarStyle.collectAsStateWithLifecycle()

    // 深浅判断只看当前主题的 surface 亮度，**不依赖 Monet 是否开启** ——
    // Monet 关掉后 isDynamicColor 恒 false，用它判断会永远走浅色分支。
    val isDark = MiuixTheme.colorScheme.surface.luminance() < 0.5f

    val backdrop = rememberLayerBackdrop()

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
                modifier = Modifier.fillMaxSize(),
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
                        onOpenLicenses = onOpenLicenses,
                    )
                }
            }
        }
    }
}

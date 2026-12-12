package com.ashcrest.omni.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.ashcrest.omni.BuildConfig
import com.ashcrest.omni.core.datastore.SettingsRepository
import com.ashcrest.omni.core.datastore.ThemeMode
import com.ashcrest.omni.core.ui.theme.OmniTheme
import com.ashcrest.omni.core.ui.theme.OmniThemeMode
import com.ashcrest.omni.feature.settings.AboutScreen
import com.ashcrest.omni.feature.settings.BackgroundSettingsScreen
import com.ashcrest.omni.feature.settings.ConvertSettingsScreen
import com.ashcrest.omni.feature.settings.DefaultContentScreen
import com.ashcrest.omni.feature.settings.LicensesScreen
import com.ashcrest.omni.feature.settings.ThemeSettingsScreen
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import timber.log.Timber
import top.yukonga.miuix.kmp.nav.core.NavDisplay
import top.yukonga.miuix.kmp.nav.core.NavDisplayEffects
import top.yukonga.miuix.kmp.nav.core.rememberNavBackStack
import top.yukonga.miuix.kmp.nav.core.rememberNavSystemCornerRadius
import top.yukonga.miuix.kmp.nav.transition.NavSwipeDirection
import top.yukonga.miuix.kmp.nav.transition.NavTransitions
import javax.inject.Inject

/**
 * 应用外壳 ViewModel：只负责主题与外观相关设置。
 *
 * 主题参数必须在 Activity 层解析（`MiuixTheme` 只能有一个根调用点），
 * 所以这里只暴露主题所需的字段，不掺杂业务状态。
 */
@HiltViewModel
class ShellViewModel @Inject constructor(
    settingsRepository: SettingsRepository,
) : ViewModel() {

    private val settings = settingsRepository.settings

    val themeMode: StateFlow<OmniThemeMode> = settings
        .map {
            when (it.themeMode) {
                ThemeMode.LIGHT -> OmniThemeMode.LIGHT
                ThemeMode.DARK -> OmniThemeMode.DARK
                ThemeMode.SYSTEM -> OmniThemeMode.SYSTEM
            }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, OmniThemeMode.SYSTEM)

    val useMonet: StateFlow<Boolean> = settings
        .map { it.useMonet }
        // 首帧兜底也必须是 false：与 OmniSettings 默认值一致，
        // 否则冷启动会先闪一帧动态配色再切回静态配色
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val accentIndex: StateFlow<Int> = settings
        .map { it.monetAccent }
        .stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    val paletteStyle: StateFlow<String> = settings
        .map { it.monetPaletteStyle }
        .stateIn(viewModelScope, SharingStarted.Eagerly, "TonalSpot")

    val colorSpec: StateFlow<String> = settings
        .map { it.monetColorSpec }
        .stateIn(viewModelScope, SharingStarted.Eagerly, "Spec2025")

    val pureBlack: StateFlow<Boolean> = settings
        .map { it.pureBlack }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val blurEnabled: StateFlow<Boolean> = settings
        .map { it.blurEnabled }
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    val uiScale: StateFlow<Float> = settings
        .map { it.uiScale }
        .stateIn(viewModelScope, SharingStarted.Eagerly, 1f)

    val edgeBackGesture: StateFlow<Boolean> = settings
        .map { it.edgeBackGesture }
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    /**
     * 预测性返回手势。
     *
     * 与 [edgeBackGesture] 是**两套独立机制**：
     * - 本项控制系统返回时是否播放目标页预览动画（Android 13+ predictive back）
     * - [edgeBackGesture] 控制能否从屏幕任意位置横滑拖动返回
     */
    val predictiveBack: StateFlow<Boolean> = settings
        .map { it.predictiveBack }
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)
}

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            val shell: ShellViewModel = hiltViewModel()
            val themeMode by shell.themeMode.collectAsStateWithLifecycle()
            val useMonet by shell.useMonet.collectAsStateWithLifecycle()
            val accentIndex by shell.accentIndex.collectAsStateWithLifecycle()
            val paletteStyle by shell.paletteStyle.collectAsStateWithLifecycle()
            val colorSpec by shell.colorSpec.collectAsStateWithLifecycle()
            val pureBlack by shell.pureBlack.collectAsStateWithLifecycle()
            val blurEnabled by shell.blurEnabled.collectAsStateWithLifecycle()
            val uiScale by shell.uiScale.collectAsStateWithLifecycle()
            val edgeBack by shell.edgeBackGesture.collectAsStateWithLifecycle()
            val predictiveBack by shell.predictiveBack.collectAsStateWithLifecycle()

            // 预测性返回是**系统级开关**，改它必须重建 Activity 才会生效。
            //
            // 记录「上次实际应用的值」，只有用户真的改动时才触发重建，
            // 否则每次进入页面都会因为初始值回流而误重建。
            var appliedPredictiveBack by rememberSaveable { mutableStateOf<Boolean?>(null) }
            LaunchedEffect(predictiveBack) {
                val previous = appliedPredictiveBack
                if (previous == null) {
                    // 首次进入：只记录，不重建
                    appliedPredictiveBack = predictiveBack
                    return@LaunchedEffect
                }
                if (previous != predictiveBack) {
                    appliedPredictiveBack = predictiveBack
                    val written = PredictiveBackSwitch.apply(applicationInfo, predictiveBack)
                    // 即使反射失败也重建：让 manifest 静态值重新生效，
                    // 用户至少能看到「重载了」的反馈，而不是开关毫无动静
                    if (!written) {
                        Timber.w("预测性返回开关未能动态改写，仅重载 Activity")
                    }
                    recreateWithoutTransition()
                }
            }

            OmniTheme(
                mode = themeMode,
                dynamicColor = useMonet,
                accentIndex = accentIndex,
                paletteStyle = paletteStyle,
                colorSpec = colorSpec,
                pureBlack = pureBlack,
            ) {
                // 界面缩放：注入缩放后的 Density，滑块变化立刻反映到全局显示比例
                val baseDensity = LocalDensity.current
                val scaledDensity = remember(baseDensity, uiScale) {
                    Density(
                        density = baseDensity.density * uiScale,
                        fontScale = baseDensity.fontScale * uiScale,
                    )
                }
                CompositionLocalProvider(LocalDensity provides scaledDensity) {
                    OmniRoot(
                        blurEnabled = blurEnabled,
                        edgeBackGesture = edgeBack,
                        predictiveBack = predictiveBack,
                    )
                }
            }
        }
    }

    /**
     * 重建 Activity 且不播放转场动画。
     *
     * 预测性返回开关改写的是 `ApplicationInfo`，只有重建后系统才会重新读取。
     * 不加 `overridePendingTransition(0, 0)` 的话，用户会看到一次
     * 明显的页面切换动画 —— 对一个「设置项」来说过重。
     */
    private fun recreateWithoutTransition() {
        recreate()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}

/**
 * 应用根：`NavDisplay` 负责二级页转场，[MainShell] 内部 pager 负责 Tab 切换。
 *
 * ## 两套返回机制（务必区分）
 *
 * 1. **预测性返回手势**（[predictiveBack]）
 *    这是**系统级开关**，改的是 `ApplicationInfo.isOnBackInvokedCallbackEnabled()`。
 *    系统在进程绑定阶段读一次，之后固定 —— 所以切换它必须走
 *    [PredictiveBackSwitch] + `recreate()`，见 `MainActivity.onCreate` 里的
 *    `LaunchedEffect`。**在 Compose 里改任何 state 都不影响系统派发决策。**
 *
 *    这里注册 `NavigationBackHandler` 只是把系统派发过来的进度交给
 *    `NavDisplay` 渲染目标页预览。注意：**它始终注册**（只要 `canGoBack`），
 *    因为系统是否真的派发 predictive back 由 `ApplicationInfo` 决定，
 *    不注册反而会导致返回事件无人处理而退出应用。
 *
 * 2. **横移返回手势**（[edgeBackGesture]）
 *    Miuix 的 `NavSwipeDirection`，纯 Compose 手势，与系统无关，
 *    由 `swipeDismiss` 参数控制。
 *
 * `swipeDismiss` 只在**二级页**启用 —— 一级页内部是横向 pager，
 * 若在 Main 上也开 `LeftToRight`，手势会和 pager 抢同一个方向。
 */
@Composable
private fun OmniRoot(
    blurEnabled: Boolean,
    edgeBackGesture: Boolean,
    @Suppress("UNUSED_PARAMETER") predictiveBack: Boolean,
) {
    val backStack = rememberNavBackStack<Route>(Route.Main)
    val systemCornerRadius = rememberNavSystemCornerRadius()
    val canGoBack = backStack.size > 1
    val onBack: () -> Unit = { if (backStack.size > 1) backStack.removeLastOrNull() }

    // ---- 返回事件处理 ----
    //
    // NavigationBackHandler 始终注册：系统若派发 predictive back 事件，
    // 它会收到进度并交给 NavDisplay 渲染预览；系统未派发时它静默不工作。
    // 不能因为 predictiveBack == false 就不注册 —— 那样返回事件会落到
    // Activity 默认处理（退出应用）。
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = canGoBack,
        onBackCompleted = onBack,
    )

    val secondarySwipe = if (edgeBackGesture) {
        NavSwipeDirection.LeftToRight
    } else {
        NavSwipeDirection.None
    }

    NavDisplay(
        backStack = backStack,
        onBack = onBack,
        transition = NavTransitions.MiuixDefault,
        effects = NavDisplayEffects(
            enableCornerClip = true,
            cornerClipRadius = systemCornerRadius,
        ),
    ) {
        // 一级页不设 swipeDismiss：横向手势属于 pager
        entry<Route.Main> {
            MainShell(
                blurEnabled = blurEnabled,
                onOpenTheme = { backStack.add(Route.ThemeSettings) },
                onOpenAbout = { backStack.add(Route.About) },
                onOpenDefaultContent = { backStack.add(Route.DefaultContent) },
                onOpenConvertSettings = { backStack.add(Route.ConvertSettings) },
                onOpenBackgroundSettings = { backStack.add(Route.BackgroundSettings) },
                onOpenLicenses = { backStack.add(Route.Licenses) },
            )
        }

        entry<Route.ThemeSettings>(swipeDismiss = secondarySwipe) {
            ThemeSettingsScreen(onBack = { backStack.removeLastOrNull() })
        }

        entry<Route.About>(swipeDismiss = secondarySwipe) {
            AboutScreen(
                versionName = BuildConfig.VERSION_NAME,
                versionCode = BuildConfig.VERSION_CODE.toLong(),
                onBack = { backStack.removeLastOrNull() },
            )
        }

        entry<Route.DefaultContent>(swipeDismiss = secondarySwipe) {
            DefaultContentScreen(onBack = { backStack.removeLastOrNull() })
        }

        entry<Route.ConvertSettings>(swipeDismiss = secondarySwipe) {
            ConvertSettingsScreen(onBack = { backStack.removeLastOrNull() })
        }

        entry<Route.BackgroundSettings>(swipeDismiss = secondarySwipe) {
            BackgroundSettingsScreen(onBack = { backStack.removeLastOrNull() })
        }

        entry<Route.Licenses>(swipeDismiss = secondarySwipe) {
            LicensesScreen(onBack = { backStack.removeLastOrNull() })
        }
    }
}

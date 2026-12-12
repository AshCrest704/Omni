package com.ashcrest.omni.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
import com.ashcrest.omni.feature.settings.DownloadSettingsScreen
import com.ashcrest.omni.feature.settings.LicensesScreen
import com.ashcrest.omni.feature.settings.ThemeSettingsScreen
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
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
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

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
                    )
                }
            }
        }
    }
}

/**
 * 应用根：`NavDisplay` 负责二级页转场，[MainShell] 内部 pager 负责 Tab 切换。
 *
 * ## 预测性返回
 *
 * 按规范：**不在任何地方拦截 onBackPressed / KEYCODE_BACK**，
 * 返回完全交给 `NavDisplay` + 系统的 predictive back 体系。
 *
 * `swipeDismiss` 只在**二级页**启用 —— 一级页内部是横向 pager，
 * 若在 Main 上也开 `LeftToRight`，手势会和 pager 抢同一个方向。
 */
@Composable
private fun OmniRoot(
    blurEnabled: Boolean,
    edgeBackGesture: Boolean,
) {
    val backStack = rememberNavBackStack<Route>(Route.Main)
    val systemCornerRadius = rememberNavSystemCornerRadius()

    val secondarySwipe = if (edgeBackGesture) {
        NavSwipeDirection.LeftToRight
    } else {
        NavSwipeDirection.None
    }

    NavDisplay(
        backStack = backStack,
        onBack = { if (backStack.size > 1) backStack.removeLastOrNull() },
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
                onOpenDownloadSettings = { backStack.add(Route.DownloadSettings) },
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

        entry<Route.DownloadSettings>(swipeDismiss = secondarySwipe) {
            DownloadSettingsScreen(onBack = { backStack.removeLastOrNull() })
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

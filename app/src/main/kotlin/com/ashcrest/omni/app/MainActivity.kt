package com.ashcrest.omni.app

import android.Manifest
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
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
import com.ashcrest.omni.core.system.NotificationPermission
import com.ashcrest.omni.core.ui.component.LocalBackInterceptor
import com.ashcrest.omni.core.ui.component.LocalModalOverlay
import com.ashcrest.omni.core.ui.component.ModalOverlayState
import com.ashcrest.omni.core.ui.component.rememberBackInterceptorState
import com.ashcrest.omni.core.ui.theme.OmniTheme
import com.ashcrest.omni.core.ui.theme.OmniThemeMode
import com.ashcrest.omni.feature.convert.ConvertRecordsScreen
import com.ashcrest.omni.feature.download.DownloadScreen
import com.ashcrest.omni.feature.settings.AboutScreen
import com.ashcrest.omni.feature.settings.BackgroundSettingsScreen
import com.ashcrest.omni.feature.settings.DownloadSettingsScreen
import com.ashcrest.omni.feature.settings.ThemeSettingsScreen
import com.ashcrest.omni.feature.settings.TransferSettingsScreen
import com.ashcrest.omni.feature.transfer.TransferAboutScreen
import com.ashcrest.omni.feature.transfer.TransferAppPickerScreen
import com.ashcrest.omni.feature.transfer.TransferHistoryScreen
import com.ashcrest.omni.feature.transfer.TransferQrScreen
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import timber.log.Timber
import top.yukonga.miuix.kmp.nav.core.NavDisplay
import top.yukonga.miuix.kmp.nav.core.NavDisplayEffects
import top.yukonga.miuix.kmp.nav.core.rememberNavBackStack
import top.yukonga.miuix.kmp.nav.core.rememberNavSystemCornerRadius
import top.yukonga.miuix.kmp.nav.transition.NavSwipeDirection
import top.yukonga.miuix.kmp.nav.transition.NavTransitions

/**
 * 应用外壳 ViewModel：只负责主题与外观相关设置。
 *
 * 主题参数必须在 Activity 层解析（`MiuixTheme` 只能有一个根调用点），
 * 所以这里只暴露主题所需的字段，不掺杂业务状态。
 */
@HiltViewModel
class ShellViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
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
     *
     * ## 为什么初值是 `null` 而不是 `true`
     *
     * 这是**系统级开关**：`null` = 还没读到 DataStore 的持久化值。
     * 若像主题那样给个 `true` 兜底，冷启动首帧会先拿到假值 `true`，
     * 用户设的是 `false` 时就会触发一次「误判为改动」的 `recreate()` ——
     * 极端情况下（重载后首帧又是假值）会来回重载。
     * 用 `null` 表达「未知」，UI 侧自行兜底显示，写入逻辑则等到真值再动。
     */
    val predictiveBack: StateFlow<Boolean?> = settings
        .map { it.predictiveBack }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /**
     * 「是否已经主动申请过通知权限」。
     *
     * 初值给 `null` 而不是 `false`，语义与 [predictiveBack] 一致：
     * `null` = 还没读到 DataStore 真值。若兜底成 `false`，冷启动首帧就会
     * 误判为「没申请过」并弹出系统对话框 —— 用户明明拒绝过了，每次启动都要被打扰。
     * 等读到真值再决定，代价只是首帧多等一次磁盘读。
     */
    val notificationAsked: StateFlow<Boolean?> = settings
        .map { it.notificationAsked }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** 记下「已经弹过系统对话框」，避免下次冷启动重复申请 */
    fun markNotificationAsked() {
        viewModelScope.launch { settingsRepository.setNotificationAsked(true) }
    }
}

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // 本 Activity 的窗口创建前，系统所见的预测性返回标志位快照。
        // 必须在 setContent 之前读取：DataStore 的校准协程可能随后改写
        // ApplicationInfo，届时再读到的只是「最新写入值」，无法反映窗口创建时的真实状态。
        val windowPredictiveBack = PredictiveBackSwitch.lastAppliedValue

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
            val notificationAsked by shell.notificationAsked.collectAsStateWithLifecycle()

            // ---- 首次启动申请通知权限 ----
            //
            // 时机与判据：
            // 1. `notificationAsked == null` → DataStore 还没读到真值，**什么都不做**。
            //    兜底成 false 会在每次冷启动首帧误判「没申请过」而反复弹窗。
            // 2. `notificationAsked == true` → 已经主动申请过，不再打扰；
            //    用户后续想改，走「设置 → 通知 → 通知权限」或系统设置。
            // 3. 13 以下没有该运行时权限，直接置位跳过（不弹空对话框）。
            // 4. 已授予则只置位、不弹窗（重装/清数据后重新走一遍首启流程的情况）。
            //
            // 置位**在拉起对话框之前**：`RequestPermission` 的结果回调在
            // 拒绝/关闭时也会触发，但用户中途杀进程就永远收不到回调；
            // 先落盘才能保证「弹过一次」这件事不丢。
            val notificationPermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission(),
            ) { granted ->
                Timber.i("通知权限申请结果：granted=%s", granted)
            }

            LaunchedEffect(notificationAsked) {
                val asked = notificationAsked ?: return@LaunchedEffect
                if (asked) return@LaunchedEffect

                // 无论是否弹窗，这次判断都算「已经处理过」——
                // 已授予 / 系统版本不支持时再弹一次既无意义也无对话框可弹。
                shell.markNotificationAsked()
                if (NotificationPermission.shouldRequestRuntimePermission(this@MainActivity)) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }

            // 预测性返回是**系统级开关**：改的是 ApplicationInfo 上的标志位，
            // 系统在**创建窗口时**读它，所以改完必须 recreate() 才会生效。
            //
            // 记录「上次实际应用的值」，只有用户真的改动时才触发重建，
            // 否则每次进入页面都会因为初始值回流而误重建。
            var appliedPredictiveBack by rememberSaveable { mutableStateOf<Boolean?>(null) }

            // 启动阶段（Application.onCreate）的写入结果：失败必须明确告知用户。
            // consume 语义保证只提示一次 —— recreate() 会重跑 onCreate，
            // 若不清空就会每次重载都弹一遍。
            LaunchedEffect(Unit) {
                val startup = PredictiveBackSwitch.consumeStartupOutcome()
                if (startup is PredictiveBackSwitch.Outcome.Failed) {
                    showPredictiveBackFailure("启动时写入失败：${startup.reason}")
                }
            }

            LaunchedEffect(predictiveBack) {
                // null = DataStore 还没读到真值，此时任何比较都没有意义
                val current = predictiveBack ?: return@LaunchedEffect

                val previous = appliedPredictiveBack
                if (previous == null) {
                    appliedPredictiveBack = current
                    // 对账：本窗口创建时的标志位若与持久化真值不一致，
                    // 补写一次并重建，避免「设置显示关闭、系统仍在按开启派发」。
                    if (windowPredictiveBack != null && windowPredictiveBack != current) {
                        reportOutcome(PredictiveBackSwitch.apply(applicationInfo, current))
                        recreateWithoutTransition()
                    }
                    return@LaunchedEffect
                }

                if (previous != current) {
                    appliedPredictiveBack = current
                    reportOutcome(PredictiveBackSwitch.apply(applicationInfo, current))
                    // 即使写入失败也重建：让 UI 回到干净状态，避免半应用状态。
                    // 失败原因已通过 Toast 明确告知，不是静默失败。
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
                        // 窗口创建时系统实际看到的派发模式（null=未知，按 targetSdk 默认=预测性返回）
                        predictiveBackDispatch = windowPredictiveBack ?: true,
                    )
                }
            }
        }
    }

    /**
     * 把写入结果落到用户可见的反馈上。
     *
     * 成功路径只记日志；失败路径一律 Toast —— 这是本任务的核心要求：
     * 反射失败**不能静默**，否则用户又会回到「开关是摆设」的困惑里。
     */
    private fun reportOutcome(outcome: PredictiveBackSwitch.Outcome) {
        when (outcome) {
            PredictiveBackSwitch.Outcome.Applied -> Unit
            PredictiveBackSwitch.Outcome.AppliedUnverified ->
                Timber.w("预测性返回：已写入但无法回读校验")

            PredictiveBackSwitch.Outcome.Unsupported ->
                showPredictiveBackFailure("当前系统版本不支持动态切换")

            is PredictiveBackSwitch.Outcome.Failed ->
                showPredictiveBackFailure(outcome.reason)
        }
    }

    /** 失败提示：Toast 不依赖 Compose 树，`recreate()` 前后都能显示 */
    private fun showPredictiveBackFailure(reason: String) {
        Timber.w("预测性返回开关未生效：%s", reason)
        Toast.makeText(
            this,
            "预测性返回开关未能生效：$reason\n系统可能封死了隐藏 API，此时该开关无效",
            Toast.LENGTH_LONG,
        ).show()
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
 * 1. **预测性返回手势**
 *    这是**系统级开关**，改的是 `ApplicationInfo.isOnBackInvokedCallbackEnabled()`。
 *    系统在**创建窗口时**读一次 —— 所以切换它必须走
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
    predictiveBackDispatch: Boolean,
) {
    val backStack = rememberNavBackStack<Route>(Route.Main)

    // ---- 受保护入栈（修「Duplicate contentKey on the back stack」闪退）----
    //
    // miuix-nav 的 NavDisplay 要求整条返回栈的 contentKey 唯一；同一个 data object
    // 路由连续 add 两次就会抛 IllegalArgumentException：
    //   Duplicate contentKey on the back stack: TransferAppPicker
    // 触发路径：快速连点入口（或手指抖动双击）会在同一帧内 add 两次。
    //
    // 统一走 push()：栈顶已是同一路由就忽略（连点 = 一次），否则才入栈。
    // 不用防抖延时，避免「点了没反应」。
    val push: (Route) -> Unit = { route ->
        if (backStack.lastOrNull() != route) {
            backStack.add(route)
        }
    }
    val systemCornerRadius = rememberNavSystemCornerRadius()

    // ---- 页面优先处理返回 ----
    //
    // 二级页有两条返回路径：系统返回键（页面可注册 NavigationBackHandler）
    // 和边缘横滑（`NavDisplay` 的 navSwipeDismiss 直接调 onBack，绕过所有 handler）。
    //
    // 后者让「多选态横滑取消选择」无法在页面内实现 —— 所以这里提供一份
    // 登记处，页面上报「我想拦截」，外壳的 onBack 先问一句再决定是否出栈。
    val backInterceptor = rememberBackInterceptorState()
    // ## 去重守卫：两条返回路径可能在同一帧都调到这里
    //
    // 预测性返回**开启**时走 `OnBackInvokedCallback`（`NavDisplay` 内部处理器），
    // **关闭**时走 `OnBackPressedDispatcher`（下面的 `BackHandler`）。
    // 正常情况下二者互斥，但系统在开关切换的瞬间、或 ROM 同时派发时，
    // 可能出现「同一帧内两条路径都触发」—— 那会连退两级页面。
    //
    // 用一个很短的时间窗去重：200ms 内的重复返回只认第一次。
    // 人手不可能在 200ms 内连按两次返回，所以不会误吞真实操作。
    val lastBackAt = remember { java.util.concurrent.atomic.AtomicLong(0L) }
    val onBack: () -> Unit = {
        val now = android.os.SystemClock.elapsedRealtime()
        val previous = lastBackAt.get()
        if (now - previous > 200L) {
            lastBackAt.set(now)
            if (!backInterceptor.consume() && backStack.size > 1) backStack.removeLastOrNull()
        }
    }

    // ---- 旧式返回路径兜底 ----
    //
    // 系统有两条派发路径，取决于 `ApplicationInfo.isOnBackInvokedCallbackEnabled`：
    //
    // | 开关 | 派发机制 | 谁来处理 |
    // |---|---|---|
    // | 开 | `OnBackInvokedCallback` | `NavDisplay` 内部的 `PredictiveBackHandlerWithSessions` |
    // | 关 | `OnBackPressedDispatcher` | **本 `BackHandler`** |
    //
    // ## 为什么不再按 `predictiveBackEnabled` 条件注册
    //
    // 该值来自 DataStore 的**异步**首读，且 `MainActivity` 首帧还会因
    // 对账触发 `recreate()`。条件注册意味着「读到的值」与「系统实际
    // 派发方式」之间存在一段窗口：只要两者不一致，就没有任何 handler
    // 接得住返回事件 —— 这正是「偶尔完全失灵」的来源。
    //
    // ## 2023 修正：按「窗口实际派发模式」二选一，不再两个 handler 并存
    //
    // activity-compose 1.13 起 `BackHandler`（OnBackPressedDispatcher）与
    // miuix-nav 的 `PredictiveBackHandlerWithSessions`（NavigationEventDispatcher）
    // 都会挂到同一套系统返回事件上：**最后注册的那个生效**。
    // 之前「预测性返回开着也保留旧版 BackHandler」的做法（注释里说它不会抢事件）
    // 在新版本里不再成立 —— 两者争抢的结果随重组顺序变化，表现就是
    // 「偶尔系统返回手势完全没反应」。这也是「重新冷启动就好」的根因：
    // 每次冷启动的注册顺序/时机不同，有时就落到空的那条链上。
    //
    // 现在只保留一条：
    // - 窗口按预测性返回创建（默认，targetSdk 36）→ 交给 NavDisplay 自己的
    //   `PredictiveBackHandlerWithSessions`，这里**不注册** BackHandler；
    // - 窗口是旧式派发（用户关掉了预测性返回：ApplicationInfo 的标志位为 false）
    //   → NavDisplay 的 predictive handler 收不到事件，此时才注册旧版 BackHandler。
    // 两者互斥，没有竞争。`predictiveBackDispatch` 是窗口创建时读到的实际值。
    if (!predictiveBackDispatch) {
        BackHandler(enabled = backStack.size > 1) {
            onBack()
        }
    }
    // ---- 返回事件处理 ----
    //
    // ## **不在外层注册** `NavigationBackHandler`
    //
    // `NavDisplay` **内部已经注册了** `PredictiveBackHandlerWithSessions`
    // （`miuix-nav/.../NavDisplay.kt`，`enabled = backStack.size > 1`），
    // 它在手势过程中驱动 `animatedTop`、完成时调 `onBack`。
    //
    // 早期本文件在外面又注册了一个 `NavigationBackHandler`，于是
    // **两个 handler 争抢同一个 `OnBackInvokedCallback`** ——
    // 谁最后注册谁生效，而 Compose 的重组顺序不保证稳定，
    // 表现就是「系统返回手势偶尔完全没反应」。
    //
    // 写法只有：
    // ```kotlin
    // NavDisplay(backStack = backStack, onBack = { navigator.pop() })
    // ```
    // 返回完全交给 `NavDisplay`，外层不再插手。这里对齐同一种结构。
    //
    // ## 预测性返回被关闭时的兜底
    //
    // 用户关掉「预测性返回手势」后，framework 不再派发 `OnBackInvokedCallback`，
    // `NavDisplay` 内部的 handler 收不到事件 —— 这时才需要一个走
    // `OnBackPressedDispatcher` 的旧式 `BackHandler`。两者互斥，不会竞争。

    // 模态浮层标志：页面内部打开 More 菜单 / 删除确认弹窗时，横滑返回应当禁用。
    //
    // `NavDisplay` 的 `swipeDismiss` 在 `entry<>()` 注册时一次性给定，
    // 页面内部拿不到也改不了 —— 所以用 `ModalOverlayState` 把状态**上报**到这里，
    // 由外壳决定这一帧的值。`modalOpen` 是 Compose 状态，
    // 变化会驱动 NavDisplay 重组、重算 `swipeDismiss`。
    val modalOverlay = remember { ModalOverlayState() }
    val modalOpen = modalOverlay.count

    val secondarySwipe = if (edgeBackGesture && modalOpen == 0) {
        NavSwipeDirection.LeftToRight
    } else {
        NavSwipeDirection.None
    }

    CompositionLocalProvider(
        LocalModalOverlay provides modalOverlay,
        LocalBackInterceptor provides backInterceptor,
    ) {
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
                onOpenTheme = { push(Route.ThemeSettings) },
                onOpenAbout = { push(Route.About) },
                onOpenDownloadSettings = { push(Route.DownloadSettings) },
                onOpenTransferSettings = { push(Route.TransferSettings) },
                onOpenTransferQr = { push(Route.TransferQr) },
                onOpenTransferAbout = { push(Route.TransferAbout) },
                onOpenTransferHistory = { push(Route.TransferHistory) },
                onOpenTransferAppPicker = { push(Route.TransferAppPicker) },
                onOpenBackgroundSettings = { push(Route.BackgroundSettings) },
                onOpenDownloads = { push(Route.Downloads) },
                onOpenConvertRecords = { push(Route.ConvertRecords) },
            )
        }

        entry<Route.Downloads>(swipeDismiss = secondarySwipe) {
            DownloadScreen(
                onBack = { backStack.removeLastOrNull() },
                blurEnabled = blurEnabled,
                onOpenDownloadSettings = { push(Route.DownloadSettings) },
            )
        }

        // 转换记录（二级页）：与下载页相同布局，但没有 TabRow。
        entry<Route.ConvertRecords>(swipeDismiss = secondarySwipe) {
            ConvertRecordsScreen(
                onBack = { backStack.removeLastOrNull() },
                blurEnabled = blurEnabled,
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

        entry<Route.TransferSettings>(swipeDismiss = secondarySwipe) {
            TransferSettingsScreen(onBack = { backStack.removeLastOrNull() })
        }

        entry<Route.TransferQr>(swipeDismiss = secondarySwipe) {
            TransferQrScreen(onBack = { backStack.removeLastOrNull() })
        }

        entry<Route.TransferAbout>(swipeDismiss = secondarySwipe) {
            TransferAboutScreen(onBack = { backStack.removeLastOrNull() })
        }

        entry<Route.TransferHistory>(swipeDismiss = secondarySwipe) {
            TransferHistoryScreen(onBack = { backStack.removeLastOrNull() })
        }

        entry<Route.TransferAppPicker>(swipeDismiss = secondarySwipe) {
            TransferAppPickerScreen(onBack = { backStack.removeLastOrNull() })
        }


        entry<Route.BackgroundSettings>(swipeDismiss = secondarySwipe) {
            BackgroundSettingsScreen(onBack = { backStack.removeLastOrNull() })
        }
    }
    }
}

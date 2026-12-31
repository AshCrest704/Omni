package com.ashcrest.omni.feature.home

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ashcrest.omni.core.common.media.MediaType
import com.ashcrest.omni.core.common.platform.Platform
import com.ashcrest.omni.core.common.text.Formats
import com.ashcrest.omni.core.ui.component.CompactTag
import com.ashcrest.omni.core.ui.component.TopBarIconButton
import com.ashcrest.omni.core.ui.component.GroupGutter
import com.ashcrest.omni.core.ui.component.LocalTopAppBarCenterObstructionStart
import com.ashcrest.omni.core.ui.component.LocalTopAppBarTitleAlpha
import com.ashcrest.omni.core.ui.component.MediaThumbnail
import com.ashcrest.omni.core.ui.component.ModalOverlayHost
import com.ashcrest.omni.core.ui.component.PageBottomSpacer
import com.ashcrest.omni.core.ui.component.TopLayer
import com.ashcrest.omni.core.ui.component.overScrollVertical
import com.ashcrest.omni.core.ui.component.rememberAllowProgressiveBlur
import com.ashcrest.omni.core.ui.component.rememberIsContentScrolled
import com.ashcrest.omni.core.ui.component.rememberSidebarStartInset
import com.ashcrest.omni.core.ui.component.rememberTopAppBarExpandable
import com.ashcrest.omni.core.ui.component.topBarStartInset
import com.ashcrest.omni.core.ui.component.pageTopPadding
import com.ashcrest.omni.parser.core.TrackVariant
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.DropdownArrowEndAction
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassDropdownPopup
import top.yukonga.miuix.kmp.glass.GlassPopupAnchor
import top.yukonga.miuix.kmp.glass.GlassPopupItem
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.glass.glassPopupAnchorRow
import top.yukonga.miuix.kmp.glass.glassPopupAnchorValue
import top.yukonga.miuix.kmp.glass.rememberGlassPopupAnchor
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Download
import top.yukonga.miuix.kmp.preference.CheckboxPreference
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

/**
 * 首页：粘贴链接 → 解析 → 内联展示结果 → 下载。
 *
 * ## 为什么解析结果内联展示
 *
 * 跳二级页会让用户失去「刚粘贴的那条链接」的上下文，
 * 且返回时输入框已清空。内联展示在同一屏完成全部操作，
 * 少一次导航、少一次心智切换。
 *
 * ## 玻璃采样链（Miuix 规范）
 *
 * 1. `backdrop = rememberLayerBackdrop(backgroundColor = surface)`
 * 2. 内容列表用 `Modifier.layerBackdrop(backdrop)` 记录
 * 3. `GlassTopAppBar` 在 `Scaffold.topBar` 里，天然位于记录层之外
 *
 * 采样层必须自带不透明底色，否则玻璃采样到透明，模糊会变成黑色涂抹块。
 *
 * ## 布局要点
 *
 * - 卡片水平 `12.dp`、组间底部 `12.dp`（`GroupGutter`）
 * - 分区标题用 `SmallTitle`，**紧邻** `Card` 之前，中间不加 `Spacer`
 * - 清晰度用玻璃下拉（[QualityDropdownPopup]），内容勾选用 `CheckboxPreference`
 *
 * ## 清晰度为什么是下拉而不是单选列表
 *
 * 一个作品动辄十几个档位（1080P / 720P / 仅音频 …），
 * `RadioButtonPreference` 平铺会把这屏撑出好几屏高度，
 * 用户想找「下载」按钮要先划过一长串清晰度。
 * 下拉把 N 行压成 1 行，展开时才占空间。
 */
@Composable
fun HomeScreen(
    contentPadding: PaddingValues,
    blurEnabled: Boolean,
    onNavigateToDownloads: () -> Unit,
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val clipboard = LocalClipboard.current
    val clipboardScope = rememberCoroutineScope()
    // 系统 Toast 需要 Context（下载入队 / 完成提示）
    val context = LocalContext.current
    // `PaddingValues` 的 start/end 要按布局方向解算（RTL 下互换）
    val layoutDirection = LocalLayoutDirection.current
    // 宽屏侧边栏让位宽度。窄屏 / 非 MainShell 场景下 LocalSidebarStartInset
    // 的默认值是 `{ 0.dp }`，这里恒为 0，等于空操作。
    val sidebarStartInset = rememberSidebarStartInset()

    val backdrop = rememberLayerBackdrop(backgroundColor = MiuixTheme.colorScheme.surface)
    val scrollBehavior = MiuixScrollBehavior()
    val listState = rememberLazyListState()

    // 「滚动后才浮起」：阈值（`contentOffset < -1f` / `overscrollOffset < -1f`）
    // + **粘滞**语义 —— 向上过滚触发后记住状态，松手回弹不归零。
    // 首页初始只有一个输入卡（内容不足一屏），上一版靠 `overscrollOffset != 0f` 只能在过滚瞬间
    // 闪一下，这就是「首页直接上滑不会触发悬浮控件」的根因；现在稳定保持。
    // 判定状态由 snapshotFlow 驱动，滚动时不会逐帧重组整页。
    val isContentScrolled = rememberIsContentScrolled(scrollBehavior, listState)

    // 关闭模糊时传 null：玻璃组件会回落到不透明填充，而不是采样一个空层变黑块
    val samplingBackdrop: Backdrop? = if (blurEnabled) backdrop else null

    // 小窗 / 分屏**不再关闭**渐进式模糊：上一轮的多窗口门控是误判，
    // 只剩「窗口高度 < 200dp 的极端小窗」一档兜底降级（见 rememberAllowProgressiveBlur）。
    val allowProgressiveBlur = rememberAllowProgressiveBlur()

    // 全屏只可能有一个清晰度下拉展开，状态提到屏幕级，
    // 面板才能放在「录制层之外」的同一个 Box 里
    val qualityDropdown = remember { QualityDropdownState() }

    // 自动读取剪贴板：仅在用户主动进入首页且应用处于前台时读一次。
    // 默认关闭，符合「安全访问控件」的最小权限原则。
    LaunchedEffect(Unit) {
        viewModel.autoFillFromClipboard()
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MiuixTheme.colorScheme.surface,
        topBar = {
            GlassTopAppBar(
                // 标题从「Omni」改为「媒体下载」—— 与底栏 Tab 名称一致，
                // 让用户一眼知道当前页是做什么的（「Omni」是应用名，不是页面功能）。
                title = "媒体下载",
                // 渐进式模糊：顶栏自上而下从「模糊 32dp」渐变到「清晰」，
                // 内容滚到顶栏下方时才有明显的渐进带。
                // 前提是 backdrop 非空且运行时支持 shader，否则自动回退渐变 band。
                // 小窗/分屏保持开启，只有极端小窗口才降级（见 allowProgressiveBlur 注释）。
                progressiveBlur = blurEnabled && allowProgressiveBlur,
                // 宽屏有侧栏时关闭大标题：侧栏已指示当前页，大标题只会把内容压低
                expandable = rememberTopAppBarExpandable(),
                // Rail 展开时整个顶栏内容右移，避开面板；收起时标题避开居中胶囊
                contentModifier = Modifier.topBarStartInset(),
                centerObstructionStart = LocalTopAppBarCenterObstructionStart.current,
                // 收起侧栏后标题淡出：此时整条内容横贯屏幕，标题多余
                titleAlpha = LocalTopAppBarTitleAlpha.current,
                backdrop = samplingBackdrop,
                scrollBehavior = scrollBehavior,
                // 玻璃按钮「滚动后浮起」：该参数只决定按钮材质进度 / floating，
                // 不参与 backdrop 采样门控。判定来自 `rememberIsContentScrolled`
                // （阈值 + 粘滞），不要退回 `listState.canScrollBackward` ——
                // 它在内容不足一屏时恒为 false，会让首屏永远没有玻璃底。
                // 渐进模糊带仍由 scrollBehavior.collapsedFraction 驱动，不受此值影响。
                isContentScrolled = isContentScrolled,
                actions = {
                    // 右上角：悬浮圆形玻璃按钮 → 下载任务中心（不再显示文字）
                    TopBarIconButton(
                    icon = remember {
                                MiuixIcons.Symbol.Download.toImageVector(defaultSize = 28.dp)
                            },
                    contentDescription = "查看下载任务",
                    onClick = onNavigateToDownloads,
                )
                },
            )
        },
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    // 记录内容层供玻璃顶栏采样；必须排在内容绘制之前
                    .layerBackdrop(backdrop)
                    .scrollEndHaptic()
                    .overScrollVertical(scrollBehavior)
                    .nestedScroll(scrollBehavior.nestedScrollConnection),
                // 与 overScrollVertical 配套：关掉 Compose 默认过滚，避免两套效果叠加
                overscrollEffect = null,
                contentPadding = PaddingValues(
                    // 顶栏与首个卡片之间留 12.dp —— Miuix 分组卡片的外部间距标准。
                    //
                    // 之前直接贴着 `innerPadding.calculateTopPadding()`，
                    // 卡片上沿正好压在顶栏的渐进模糊带下缘，轻微上滑就会糊到卡片。
                    // 上一版试过 16.dp，视觉上偏远；按设计系统规范改回 **12.dp**：
                    // 既让模糊带先落在空白区，又保持紧凑。
                    top = pageTopPadding(innerPadding),
                    bottom = contentPadding.calculateBottomPadding(),
                    // 横屏缺口 / 侧边导航栏：Miuix `Scaffold` 的 `contentWindowInsets`
                    // 默认就是 `systemBars ∪ displayCutout`，且已 exclude 掉祖先消费过的 inset，
                    // 所以 innerPadding 的 start/end 正是本页还需避让的横向安全区。
                    // 之前只取 top/bottom、把 start/end 丢掉，就是横屏内容压到挖孔下的原因。
                    // 用 contentPadding 而非 modifier padding：底色仍铺满全宽，缺口下方不留白条。
                    // 一级页在 MainShell 内，缺口已被 reserveRailSpace 消费，这里恒为 0。
                    start = innerPadding.calculateStartPadding(layoutDirection) + sidebarStartInset,
                    end = innerPadding.calculateEndPadding(layoutDirection),
                ),
            ) {
                // ---- 输入区 ----
                item(key = "input") {
                    InputCard(
                        state = state,
                        onInputChange = viewModel::onInputChange,
                        onClear = viewModel::clear,
                        onPaste = {
                            clipboardScope.launch {
                                val entry = clipboard.getClipEntry()
                                val text = entry?.clipData
                                    ?.takeIf { it.itemCount > 0 }
                                    ?.getItemAt(0)?.text?.toString().orEmpty()
                                if (text.isBlank()) {
                                    viewModel.onInputChange("")
                                } else {
                                    viewModel.paste(text)
                                }
                            }
                        },
                        onParse = viewModel::parse,
                    )
                }

                // ---- 错误 ----
                state.error?.let { error ->
                    item(key = "error") {
                        ErrorCard(error)
                    }
                }

                // ---- 结果 ----
                if (state.hasResults) {
                    item(key = "result_title") {
                        SmallTitle(text = "解析结果（${state.results.size}）")
                    }

                    items(state.results, key = { it.media.workId }) { item ->
                        AnimatedResultItem(item) {
                            ResultSection(
                                item = item,
                                qualityDropdown = qualityDropdown,
                                onSelectVariant = { variantId ->
                                    viewModel.selectVariant(item.media.workId, variantId)
                                },
                                onToggleContent = { kind ->
                                    viewModel.toggleContent(item.media.workId, kind)
                                },
                                onDownload = { viewModel.downloadOne(item.media.workId) },
                            )
                        }
                    }
                    // 底部「全部下载」已删除：每个解析结果卡片里都有自己的下载按钮，
                    // 再放一个「全部下载」属于重复入口。
                    // VM 的 downloadAll() 仍保留（将来可能用于「订阅一键下载」等场景）。
                }

                item(key = "bottom") { PageBottomSpacer() }
            }

            // 清晰度下拉浮层：留在录制层之外，且必须保持 composed（内部用 show 控制显隐）
            QualityDropdownPopup(
                state = qualityDropdown,
                backdrop = samplingBackdrop,
                onSelect = viewModel::selectVariant,
            )
        }
    }

    // 一次性提示：用**系统 Toast** 呈现，而不是静默丢弃。
    //
    // 之前这里只有 `viewModel.consumeToast()` —— 消息写进 state 后被直接清掉，
    // 用户永远看不到「已加入 N 个下载任务」这类反馈。
    LaunchedEffect(state.toast) {
        val message = state.toast ?: return@LaunchedEffect
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        viewModel.consumeToast()
    }
}

// ---------------------------------------------------------------- 清晰度下拉

/**
 * 首页清晰度下拉的显隐 / 锚点状态。
 *
 * 与设置页 `DropdownState` 同一套写法，只是多了 [workId]：
 * 首页一屏可能有多个作品，面板内容要按「最后打开的那个作品」渲染。
 *
 * **[workId] 在收起时不清空** —— 离场动画期间面板还要继续画内容，
 * 一收起就清空会让面板瞬间缩成空壳。
 *
 * ## 为什么把 variants 存成快照
 *
 * 面板由 `TopLayer` 提交到 `MainShell` 最外层渲染，**跨了组合子树**。
 * 早期实现是面板里用 `state.workId` 去当前 `results` 列表里查 item —— 但 `results`
 * 是个会变的参数（文件大小探测完成时会 map 出新列表），两者更新时序不一致时
 * 面板会查到 null，表现就是「第一次展开是空的，第二次才正常」。
 *
 * 现在在 [open] 时直接把 variants 与选中项**拍快照**，面板只读快照：
 * 与外部列表的刷新完全解耦，点开必有内容。
 */
@Stable
private class QualityDropdownState {
    /** 是否展开（驱动 `GlassDropdownPopup` 的进出场动画） */
    var show by mutableStateOf(false)

    /** 最后打开的作品 id；收起后保留，供离场动画继续渲染 */
    var workId by mutableStateOf<String?>(null)

    /** 打开时的可选项快照（收起后保留，供离场动画继续渲染） */
    var variantsSnapshot by mutableStateOf<List<TrackVariant>>(emptyList())

    /** 打开时的选中项快照 */
    var selectedVariantIdSnapshot by mutableStateOf<String?>(null)

    /** 当前展开行的锚点 */
    var anchor by mutableStateOf<GlassPopupAnchor?>(null)

    /** 锚点行在窗口坐标系中的范围 */
    var anchorBounds by mutableStateOf(Rect.Zero)

    fun open(
        workId: String,
        variants: List<TrackVariant>,
        selectedVariantId: String?,
        anchor: GlassPopupAnchor,
        bounds: Rect,
    ) {
        this.workId = workId
        this.variantsSnapshot = variants
        this.selectedVariantIdSnapshot = selectedVariantId
        this.anchor = anchor
        this.anchorBounds = bounds
        this.show = true
    }
}

/**
 * 玻璃清晰度下拉面板。
 *
 * 必须放在首页 `Scaffold` 内容区那个**与锚点同级的 Box** 里：
 * 它采样的是录制层之外的 backdrop，放进 `LazyColumn`（录制层内部）
 * 会自己采样自己，浮层边缘出现拖影。
 *
 * ## 为什么要包 [TopLayer]
 *
 * 与设置页 `DropdownPopup` 同一个原因：`GlassDropdownPopup` 是 **`BoxScope` 浮层**，
 * 不归 `Scaffold` 的 `MiuixPopupHost` 管；而 `Scaffold` 先画 content、后画 bottomBar，
 * 所以画在页面 content 里的面板会被悬浮底栏盖住。提交到 [TopLayer] 后由
 * `MainShell` 最外层的 `TopLayerHost` 渲染，天然在底栏之上。
 *
 * `backdrop` 仍是**显式参数**（浮层要采样的是首页自己的录制层），
 * `anchorBounds` 仍是窗口坐标，宿主贴窗口原点所以对位不变。
 *
 * 触感照 Miuix `GlassDropdownPreference` 的做法：
 * 打开时 `ContextClick`（在行里发），选中时 `Confirm`（在这里发）。
 */
@Composable
private fun BoxScope.QualityDropdownPopup(
    state: QualityDropdownState,
    backdrop: Backdrop?,
    onSelect: (workId: String, variantId: String) -> Unit,
) {
    val hapticFeedback = LocalHapticFeedback.current
    // 展开期间禁用横滑返回：`GlassDropdownPopup` 是自绘浮层，
    // `NavDisplay` 不知道它开着，用户横滑会把整页拖走（同设置页下拉）。
    ModalOverlayHost(active = state.show)
    // 直接从 `results` 里按 workId 查，而不是在 state 里缓存整条 item。
    //
    // 曾经的坑：面板用 `state.workId` 去 `results` 里查 item，而 `results` 是
    // 一个**会变的参数**（异步探测文件大小会 map 出新列表）。首次展开时若
    // `state.workId` 已写入但 `results` 的引用还没传到面板，就会查到 null → 面板空白。
    //
    // 现在改成：**打开时把 variants 快照存进 state**（见 [QualityDropdownState.open]），
    // 面板只读这份快照。它不会因为 results 刷新而失效，也不会受组合顺序影响。
    TopLayer {
        GlassDropdownPopup(
            show = state.show,
            onDismissRequest = { state.show = false },
            anchorBounds = state.anchorBounds,
            backdrop = backdrop,
            anchor = state.anchor,
        ) {
            // 用打开时拍下的快照，保证「点开就能看到内容」，不依赖外部列表刷新时机
            state.variantsSnapshot.forEach { variant ->
                GlassPopupItem(
                    text = variant.label,
                    // detail 里是编码/码率这类补充信息，作为第二行
                    summary = variant.detail.takeIf { it.isNotBlank() },
                    selected = variant.id == state.selectedVariantIdSnapshot,
                    onClick = {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.Confirm)
                        onSelect(state.workId.orEmpty(), variant.id)
                        state.show = false
                    },
                )
            }
        }
    }
}

/** 输入卡片 */
@Composable
private fun InputCard(
    state: HomeViewModel.UiState,
    onInputChange: (String) -> Unit,
    onClear: () -> Unit,
    onPaste: () -> Unit,
    onParse: () -> Unit,
) {
    val textState = rememberTextFieldState(state.input)

    // 外部粘贴 / 自动填充 / 清空时同步到 TextFieldState；用户输入由 snapshotFlow 回写。
    LaunchedEffect(state.input) {
        if (state.input != textState.text.toString()) {
            textState.setTextAndPlaceCursorAtEnd(state.input)
        }
    }

    // TextField 没有 onValueChange 参数：用 snapshotFlow 观察文本变化，
    // 再回调给 ViewModel。这是 Miuix 的 TextFieldState 契约。
    LaunchedEffect(textState) {
        snapshotFlow { textState.text.toString() }
            .collect { onInputChange(it) }
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(tween(220))
            .padding(horizontal = GroupGutter)
            // pageTopPadding 只给到顶栏高度；首张卡片的 12.dp 顶部间距由自己负责
            // （对齐 Miuix groupedCardItems 的 outerTopPadding = 12.dp）。
            .padding(top = GroupGutter)
            .padding(bottom = GroupGutter),
        cornerRadius = CardDefaults.CornerRadius,
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "粘贴作品链接",
                style = MiuixTheme.textStyles.headline2,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "支持视频、音频、图集与实况内容",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Spacer(Modifier.height(12.dp))

            GlassTextField(
                state = textState,
                modifier = Modifier
                    .fillMaxWidth()
                    .animateContentSize(tween(220)),
                label = "链接",
                useLabelAsPlaceholder = true,
                lineLimits = TextFieldLineLimits.MultiLine(
                    minHeightInLines = 1,
                    maxHeightInLines = 10,
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            )

            // 平台识别徽标
            AnimatedVisibility(
                visible = state.detectedPlatform != Platform.UNKNOWN,
                enter = fadeIn(tween(180)) + slideInVertically(tween(180)) { -it / 2 },
                exit = fadeOut(tween(150)) + slideOutVertically(tween(150)) { -it / 2 },
            ) {
                Column {
                    Spacer(Modifier.height(8.dp))
                    CompactTag(
                    text = "识别到 ${state.detectedPlatform.label}",
                    containerColor = MiuixTheme.colorScheme.tertiaryContainer,
                    contentColor = MiuixTheme.colorScheme.onTertiaryContainer,
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            // 三按钮
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(
                    text = "清空",
                    onClick = {
                        textState.setTextAndPlaceCursorAtEnd("")
                        onClear()
                    },
                    enabled = state.input.isNotEmpty(),
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    text = "粘贴",
                    onClick = onPaste,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = onParse,
                    enabled = state.canParse,
                    colors = ButtonDefaults.buttonColorsPrimary(),
                    modifier = Modifier.weight(1.4f),
                ) {
                Text(
                    text = if (state.isParsing) "解析中…" else "解析",
                        style = MiuixTheme.textStyles.button,
                    )
                }
            }
        }
    }
}

/** 错误卡片 */
@Composable
private fun ErrorCard(message: String) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = GroupGutter)
            .padding(bottom = GroupGutter),
        cornerRadius = CardDefaults.CornerRadius,
        colors = CardDefaults.defaultColors(
            color = MiuixTheme.colorScheme.errorContainer,
        ),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "解析失败",
                style = MiuixTheme.textStyles.subtitle,
                color = MiuixTheme.colorScheme.onErrorContainer,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = message,
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onErrorContainer,
            )
        }
    }
}

@Composable
private fun AnimatedResultItem(item: HomeViewModel.ResultItem, content: @Composable () -> Unit) {
    val presented = remember(item.media.workId) {
        androidx.compose.animation.core.MutableTransitionState(false)
    }
    LaunchedEffect(Unit) { presented.targetState = true }
    AnimatedVisibility(
        visibleState = presented,
        enter = fadeIn(tween(220)) + slideInVertically(tween(220)) { it / 8 },
        exit = fadeOut(tween(150)) + slideOutVertically(tween(150)) { -it / 8 },
    ) {
        androidx.compose.foundation.layout.Box(modifier = Modifier.animateContentSize(tween(180))) {
            content()
        }
    }
}

/**
 * 单个作品的完整结果区。
 *
 * 拆成「信息卡 / 清晰度卡 / 内容卡」三张卡 + 各自的分区标题：
 * 一张卡里塞三种交互（选择、勾选、提交）会让点击热区互相打架，
 * 也让「本次下载内容」的勾选项失去独立的分组语义。
 *
 * @param qualityDropdown 屏幕级的清晰度下拉状态（面板本体在 [HomeScreen] 的 Box 里）
 */
@Composable
private fun ResultSection(
    item: HomeViewModel.ResultItem,
    qualityDropdown: QualityDropdownState,
    onSelectVariant: (String) -> Unit,
    onToggleContent: (MediaType) -> Unit,
    onDownload: () -> Unit,
) {
    val media = item.media

    Column(modifier = Modifier.fillMaxWidth()) {
        // ---- 信息卡 ----
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = GroupGutter)
                .padding(bottom = GroupGutter),
            cornerRadius = CardDefaults.CornerRadius,
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row {
                    MediaThumbnail(
                        model = media.cover,
                        size = 64.dp,
                        cornerRadius = 10.dp,
                        contentDescription = media.title,
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = media.title.ifBlank { "无标题" },
                            style = MiuixTheme.textStyles.headline2,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (media.author.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = media.author,
                                style = MiuixTheme.textStyles.footnote1,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                // 平台、类型、项目数与大小统一放在缩略图下方一行；空间不足时横向滚动。
                val meta = buildList {
                    if (media.platform != Platform.UNKNOWN) add(media.platform.label)
                    if (media.type != MediaType.UNKNOWN) add(media.type.label)
                    if (media.durationMs > 0) add("时长 ${Formats.duration(media.durationMs)}")
                    if (media.images.isNotEmpty()) add("图片 ${media.images.size} 张")
                    item.sizeBytes.takeIf { it > 0 }?.let { add(Formats.bytes(it)) }
                }
                if (meta.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        meta.forEach { CompactTag(text = it) }
                    }
                }

                if (media.note.isNotBlank()) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = media.note,
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }

                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = onDownload,
                    enabled = item.downloadCount > 0,
                    colors = ButtonDefaults.buttonColorsPrimary(),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = if (item.downloadCount > 0) {
                            "下载（${item.downloadCount} 个文件）"
                        } else {
                            "请勾选下载内容"
                        },
                        style = MiuixTheme.textStyles.button,
                    )
                }
            }
        }

        // ---- 清晰度（玻璃下拉：N 个档位压成一行）----
        if (media.variants.size > 1) {
            SmallTitle(text = "选择清晰度")
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = GroupGutter)
                    .padding(bottom = GroupGutter),
                cornerRadius = CardDefaults.CornerRadius,
            ) {
                QualityDropdownRow(
                    item = item,
                    state = qualityDropdown,
                )
            }
        }

        // ---- 本次下载内容（CheckboxPreference 自带勾选控件）----
        if (item.availableKinds.isNotEmpty()) {
            SmallTitle(text = "本次下载内容")
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = GroupGutter)
                    .padding(bottom = GroupGutter),
                cornerRadius = CardDefaults.CornerRadius,
            ) {
                if (MediaType.VIDEO in item.availableKinds) {
                    CheckboxPreference(
                        title = "视频",
                        summary = item.selectedVariant?.label.orEmpty().takeIf { it.isNotBlank() },
                        checked = item.wantsVideo,
                        onCheckedChange = { onToggleContent(MediaType.VIDEO) },
                    )
                }
                if (MediaType.IMAGE in item.availableKinds) {
                    CheckboxPreference(
                        title = "图片",
                        summary = "${media.images.size} 张",
                        checked = item.wantsImage,
                        onCheckedChange = { onToggleContent(MediaType.IMAGE) },
                    )
                }
                if (MediaType.LIVE in item.availableKinds) {
                    CheckboxPreference(
                        title = "实况动图",
                        summary = "${media.liveVideos.count { it.isNotBlank() }} 个",
                        checked = item.wantsLive,
                        onCheckedChange = { onToggleContent(MediaType.LIVE) },
                    )
                }
                if (MediaType.AUDIO in item.availableKinds) {
                    CheckboxPreference(
                        title = "音频",
                        summary = "背景音乐 / 独立音轨",
                        checked = item.wantsAudio,
                        onCheckedChange = { onToggleContent(MediaType.AUDIO) },
                    )
                }
            }
        }
    }
}

/**
 * 清晰度下拉的锚点行：「清晰度」+ 当前档位 + 下拉箭头。
 *
 * 每个作品各持有一个 `GlassPopupAnchor`，这样同一屏里的多个下拉行
 * 不会共用一份锚点坐标，面板永远从被点的那一行弹出。
 *
 * `glassPopupAnchorRow` 记录整行范围用于面板定位，
 * `glassPopupAnchorValue` 让面板与右侧的值对齐、并在展开时淡出该值
 * 。
 */
@Composable
private fun QualityDropdownRow(
    item: HomeViewModel.ResultItem,
    state: QualityDropdownState,
) {
    val anchor = rememberGlassPopupAnchor()
    val hapticFeedback = LocalHapticFeedback.current
    val actionColor = MiuixTheme.colorScheme.onSurfaceVariantActions
    val currentLabel = item.selectedVariant?.label.orEmpty().ifBlank { "默认" }

    // 本行的窗口范围。
    //
    // ## 为什么保留 `LayoutCoordinates` 而不只存 `Rect`
    //
    // `onGloballyPositioned` 在**首次布局完成后**才回调。用户若在列表项刚进入组合、
    // 箭头刚出现的那一帧就点开（解析结果刚返回时很常见），`rowBounds` 还是 `Rect.Zero`，
    // `GlassDropdownPopup` 会把面板定位到窗口左上角、尺寸算成 0 ——
    // 表现就是「第一次点开是空的，第二次才正常」。
    //
    // 所以除了缓存 `Rect`，还保留一份 `LayoutCoordinates`：点击时若缓存失效，
    // 直接用它**当场**算 `boundsInWindow()`，不依赖回调时机。
    var rowBounds by remember { mutableStateOf(Rect.Zero) }
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }

    BasicComponent(
        title = "清晰度",
        modifier = Modifier
            .glassPopupAnchorRow(anchor)
            .onGloballyPositioned {
                coordinates = it
                rowBounds = it.boundsInWindow()
            },
        onClick = {
            // 兜底：缓存是 Zero 时用实时坐标重算
            val bounds = rowBounds.takeIf { it != Rect.Zero }
                ?: coordinates?.boundsInWindow()
                ?: Rect.Zero
            state.open(
                workId = item.media.workId,
                // 打开时拍快照：面板跨组合子树渲染，不能依赖外部 results 的刷新时机
                variants = item.media.variants,
                selectedVariantId = item.selectedVariantId,
                anchor = anchor,
                bounds = bounds,
            )
            hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
        },
        onClickLabel = "选择清晰度",
        role = Role.DropdownList,
        // 展开期间保持按下态反馈
        holdDownState = state.show && state.workId == item.media.workId,
        endActions = {
            Row(
                modifier = Modifier.glassPopupAnchorValue(anchor),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = currentLabel,
                    modifier = Modifier.padding(end = 8.dp),
                    fontSize = MiuixTheme.textStyles.body2.fontSize,
                    color = actionColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                DropdownArrowEndAction(actionColor = actionColor)
            }
        },
    )
}

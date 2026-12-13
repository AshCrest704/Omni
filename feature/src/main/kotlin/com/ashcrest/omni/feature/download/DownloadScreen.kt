package com.ashcrest.omni.feature.download

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ashcrest.omni.core.common.media.MediaType
import com.ashcrest.omni.core.common.text.Formats
import com.ashcrest.omni.core.database.DownloadStatus
import com.ashcrest.omni.core.ui.component.GroupGutter
import com.ashcrest.omni.core.ui.component.MediaThumbnail
import com.ashcrest.omni.core.ui.component.PageBottomSpacer
import com.ashcrest.omni.core.ui.component.overScrollVertical
import com.ashcrest.omni.core.ui.component.rememberAllowProgressiveBlur
import com.ashcrest.omni.core.ui.component.rememberIsContentScrolled
import com.ashcrest.omni.core.ui.component.LocalTopAppBarCenterObstructionStart
import com.ashcrest.omni.core.ui.component.LocalTopAppBarTitleAlpha
import com.ashcrest.omni.core.ui.component.topBarStartInset
import com.ashcrest.omni.core.ui.component.rememberTopAppBarExpandable
import com.ashcrest.omni.core.ui.component.rememberSidebarStartInset
import com.ashcrest.omni.core.ui.component.rememberTabPagerState
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassSegmentedTabRow
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Delete
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

/**
 * 下载任务中心。
 *
 * ## 布局
 *
 * - 玻璃顶栏 + 右上角玻璃按钮（清理已完成）
 * - 顶栏 `bottomContent` 里放 `GlassSegmentedTabRow`（全部 / 进行中 / 已完成）
 * - 任务卡片：封面、标题、状态、进度条、速度、操作按钮
 *
 * ## 空状态必须可滚动（重点）
 *
 * 旧实现用 `Column(verticalArrangement = Center)` 直接 return，
 * 空列表时**没有任何滚动容器**，`overScrollVertical()` 与 `scrollEndHaptic()`
 * 都失效 —— 用户下拉没有任何回弹与触感，观感像「页面卡死」。
 *
 * 现在**始终**渲染 `LazyColumn`，空状态作为普通 item，
 * 用 `fillParentMaxHeight(0.6f)` 撑出高度让视觉居中，
 * 同时列表本身仍可滚动 → 越界回弹与滚动结束触感都正常生效。
 *
 * ## 底栏留白
 *
 * 通过 `contentPadding.bottom` 传递，不占 modifier padding ——
 * 否则列表滚不到底栏下方，玻璃底栏就没有内容可以透出来。
 *
 * ## Tab 切换动画（与底栏完全同款）
 *
 * 筛选内容区用 `HorizontalPager`，切页走 Miuix 的 `springAnimateToPage`
 * ——和点击底栏切换一级页是**同一套**（`TabPagerState`，共用 `core/ui` 那一份实现），
 * 连弹簧参数都是同一个 `PagerNavigationSpringSpec`，所以手感逐帧一致。
 *
 * 上一轮用 `AnimatedContent` 做交叉淡化（后被改成 pager + 裸 `LaunchedEffect`），
 * 问题是缺了底栏那三件套：
 *
 * 1. **立即置选中态**：点击的下一帧指示器就在新位置，不等 pager 动画；
 * 2. **动画期锁定**（`isNavigating`）：弹簧过程中 `currentPage` 会在两页间反复翻转，
 *    不锁的话指示器会被中途页拽回去，出现「先回弹再前进」的假动作；
 * 3. **意图锁**（`navJob == myJob`）：快速连点时取消旧动画，旧协程的 `finally`
 *    不会误清新任务的锁。
 *
 * 现在这三条都由共用的 `TabPagerState` 提供，两处不可能再漂移。
 *
 * ## 为什么 pager 的每一页要各自持有一份 `LazyListState`
 *
 * 弹簧动画期间新旧两页会同时存在于组合树中（`HorizontalPager` 会同时放相邻页）。
 * 共用同一个 `LazyListState` 会让两页互相拽滚动位置，切换后列表跳到奇怪的地方。
 */
@Composable
fun DownloadScreen(
    onBack: () -> Unit,
    blurEnabled: Boolean,
    viewModel: DownloadViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // `PaddingValues` 的 start/end 要按布局方向解算（RTL 下互换）
    val layoutDirection = LocalLayoutDirection.current
    // 宽屏侧边栏让位宽度。窄屏 / 非 MainShell 场景下 LocalSidebarStartInset
    // 的默认值是 `{ 0.dp }`，这里恒为 0，等于空操作。
    val sidebarStartInset = rememberSidebarStartInset()

    val backdrop = rememberLayerBackdrop(backgroundColor = MiuixTheme.colorScheme.surface)
    val scrollBehavior = MiuixScrollBehavior()

    // 「滚动后才浮起」：判定来自 `rememberIsContentScrolled`（直接反映当前滚动位置，
    // 短页面上滑浮起、下滑回原位落下；含迟滞避免抖动反复切换）。
    val isContentScrolled = rememberIsContentScrolled(scrollBehavior)

    val filters = remember { DownloadViewModel.Filter.entries.toList() }
    // 筛选内容区的 pager：与底栏切换一级页共用 TabPagerState / springAnimateToPage。
    val filterPagerState = rememberPagerState(pageCount = { filters.size })
    val filterTabState = rememberTabPagerState(filterPagerState)

    // 外部（ViewModel）筛选状态 → pager：只在真的换了目标时起一次动画。
    // 用一个本地记住的「已应用下标」做去重，避免 StateFlow 的重复发射把动画重启。
    val selectedIndex = filters.indexOf(state.filter).coerceAtLeast(0)
    val appliedFilter = remember(filterPagerState) { mutableIntStateOf(filterTabState.selectedPage) }
    LaunchedEffect(selectedIndex, filterPagerState) {
        if (selectedIndex != appliedFilter.intValue) {
            appliedFilter.intValue = selectedIndex
            filterTabState.animateToPage(selectedIndex)
        }
    }
    // 手势横向滑页 / 动画落位后把结果回写 ViewModel，保证两边不漂移
    LaunchedEffect(filterTabState) {
        snapshotFlow { filterTabState.selectedPage }
            .collect { page ->
                appliedFilter.intValue = page
                val filter = filters.getOrNull(page) ?: return@collect
                if (filter != state.filter) viewModel.setFilter(filter)
            }
    }

    // 小窗 / 分屏**不再关闭**渐进式模糊：上一轮的多窗口门控是误判，
    // 只剩「窗口高度 < 200dp 的极端小窗」一档兜底降级（见 rememberAllowProgressiveBlur）。
    val allowProgressiveBlur = rememberAllowProgressiveBlur()

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MiuixTheme.colorScheme.surface,
        topBar = {
            GlassTopAppBar(
                title = "下载",
                // 渐进式模糊：顶栏顶部最强（32dp）、向下渐变到清晰。
                // 需要非空 backdrop + 运行时 shader 支持，否则自动回退渐变 band。
                // 小窗/分屏保持开启，只有极端小窗口才降级（见 allowProgressiveBlur 注释）。
                progressiveBlur = blurEnabled && allowProgressiveBlur,
                // 宽屏有侧栏时关闭大标题：侧栏已指示当前页，大标题只会把内容压低
                expandable = rememberTopAppBarExpandable(),
                // Rail 展开时整个顶栏内容右移，避开面板；收起时标题避开居中胶囊
                contentModifier = Modifier.topBarStartInset(),
                centerObstructionStart = LocalTopAppBarCenterObstructionStart.current,
                // 收起侧栏后标题淡出（Mishka 同款）：此时整条内容横贯屏幕，标题多余
                titleAlpha = LocalTopAppBarTitleAlpha.current,
                backdrop = if (blurEnabled) backdrop else null,
                scrollBehavior = scrollBehavior,
                // 玻璃按钮「滚动后浮起」：此参数只驱动按钮材质进度，**不门控** backdrop 采样。
                // 判定来自 rememberIsContentScrolled。
                isContentScrolled = isContentScrolled,
                navigationIcon = {
                    // 二级页返回：下载页原本是一级 Tab（不需要返回键），
                    // 改为从媒体页进入的二级页后必须有返回入口。
                    GlassIconButton(onClick = onBack) {
                        Icon(
                            imageVector = remember {
                                MiuixIcons.Symbol.ChevronBackward.toImageVector(defaultSize = 28.dp)
                            },
                            contentDescription = "返回",
                            tint = MiuixTheme.colorScheme.onSurface,
                        )
                    }
                },
                actions = {
                    // 右上角：悬浮圆形玻璃按钮 → 清理已结束任务（不再显示文字）
                    GlassIconButton(onClick = viewModel::clearFinished) {
                        Icon(
                            imageVector = remember {
                                MiuixIcons.Symbol.Delete.toImageVector(defaultSize = 28.dp)
                            },
                            contentDescription = "清理已结束任务",
                            tint = MiuixTheme.colorScheme.onSurface,
                        )
                    }
                },
                bottomContent = {
                    // GlassSegmentedTabRow 的 backdrop 参数是**非空** Backdrop（不是 Backdrop?），
                    // 因此这里始终传同一个 LayerBackdrop；关闭模糊时不传 null，
                    // 而是用 surfaceAlpha = 0f 关掉材质管线（选中态/静止轨道/点击都保留）。
                    //
                    // 选中态用 `filterTabState.selectedPage`（立即更新）而不是
                    // `state.filter`（经 ViewModel 绕一圈，慢一帧）——这正是与底栏对齐的关键。
                    GlassSegmentedTabRow(
                        tabs = filters.map { it.label },
                        selectedIndex = filterTabState.selectedPage,
                        onSelect = { index -> filterTabState.animateToPage(index) },
                        backdrop = backdrop,
                        surfaceAlpha = if (blurEnabled) 1f else 0f,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = GroupGutter)
                            .padding(bottom = 8.dp),
                    )
                },
            )
        },
    ) { innerPadding ->
        // 录制层提到最外层：pager 的邻页也会同时绘制，
        // 若把 layerBackdrop 挂在每个 LazyColumn 上，玻璃顶栏会采到「邻页」而闪一下。
        Box(
            modifier = Modifier
                .fillMaxSize()
                .layerBackdrop(backdrop),
        ) {
            HorizontalPager(
                state = filterPagerState,
                modifier = Modifier.fillMaxSize(),
                verticalAlignment = Alignment.Top,
                // 关闭 pager 自身的横向 overscroll 位移，子列表的纵向 overscroll 不受影响
                overscrollEffect = null,
                // 与底栏一样：用户横滑时立即解锁指示器，让 Tab 跟手
                key = { filters[it].name },
            ) { page ->
                val filter = filters[page]
                // 每页各持一份列表状态：动画期间相邻页同时在场，共用会被互相拽动
                val filterListState = rememberLazyListState()
                val tasks = state.tasksFor(filter)

                // 始终用 LazyColumn：空状态也是 item，保证滚动/回弹/触感始终生效
                LazyColumn(
                    state = filterListState,
                    modifier = Modifier
                        .fillMaxSize()
                        .scrollEndHaptic()
                        .overScrollVertical(scrollBehavior)
                        .nestedScroll(scrollBehavior.nestedScrollConnection),
                    contentPadding = PaddingValues(
                        top = innerPadding.calculateTopPadding(),
                        // 二级页没有悬浮底栏，底部直接用 Scaffold 给的 inset
                        // （一级页时代这里接的是 MainShell 传进来的 contentPadding）。
                        bottom = innerPadding.calculateBottomPadding(),
                        // 横屏缺口 / 侧边导航栏：Scaffold 的 contentWindowInsets 已包含
                        // displayCutout 并 exclude 掉祖先消费过的部分，start/end 直接用即可。
                        // 之前只取 top/bottom，横屏时内容会压到挖孔下。
                        start = innerPadding.calculateStartPadding(layoutDirection) + sidebarStartInset,
                        end = innerPadding.calculateEndPadding(layoutDirection),
                    ),
                ) {
                    if (tasks.isEmpty()) {
                        item(key = "empty") {
                            EmptyState(
                                filter = filter,
                                modifier = Modifier.fillParentMaxHeight(0.6f),
                            )
                        }
                    } else {
                        // 汇总条
                        if (state.activeCount > 0) {
                            item(key = "summary") {
                                SummaryRow(
                                    activeCount = state.activeCount,
                                    totalSpeed = state.totalSpeed,
                                )
                            }
                        }

                        items(tasks, key = { it.entity.taskKey }) { task ->
                            TaskCard(
                                task = task,
                                onPause = { viewModel.pause(task.entity.taskKey) },
                                onResume = { viewModel.resume(task.entity.taskKey) },
                                onRetry = { viewModel.retry(task.entity.taskKey) },
                            )
                        }

                        item(key = "clear") {
                            TextButton(
                                text = "清理已结束任务",
                                onClick = viewModel::clearFinished,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = GroupGutter)
                                    .padding(top = GroupGutter),
                            )
                        }
                    }

                    item(key = "bottom") { PageBottomSpacer() }
                }
            }
        }
    }
}

/** 汇总行 */
@Composable
private fun SummaryRow(activeCount: Int, totalSpeed: Long) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = GroupGutter + 16.dp)
            .padding(bottom = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = "$activeCount 个任务进行中",
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        Text(
            text = Formats.speed(totalSpeed),
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.primary,
        )
    }
}

/**
 * 空状态。
 *
 * 高度由调用方用 `fillParentMaxHeight` 撑开，内部居中；
 * 因为它是 `LazyColumn` 的 item，列表仍可上下拖动产生越界回弹。
 */
@Composable
private fun EmptyState(
    filter: DownloadViewModel.Filter,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = when (filter) {
                    DownloadViewModel.Filter.ALL -> "还没有下载任务"
                    DownloadViewModel.Filter.ACTIVE -> "没有进行中的任务"
                    DownloadViewModel.Filter.DONE -> "还没有已完成的任务"
                },
                style = MiuixTheme.textStyles.headline2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "在首页粘贴作品链接即可开始下载",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/**
 * 单条任务卡片。
 *
 * ## 为什么用 `BasicComponent` 而不是自己拼 Row
 *
 * Miuix 的 `BasicComponent` 就是为「一行信息项」设计的，槽位与设计稿一一对应：
 *
 * | 设计稿位置 | `BasicComponent` 槽位 |
 * |---|---|
 * | 左侧封面 | `startAction` |
 * | 文件名 | `title` |
 * | 已下载/总大小 + 速度 | `summary` |
 * | 下方细进度条 | `bottomAction` |
 * | 右侧暂停按钮 | `endActions` |
 *
 * 自己用 Row/Column 拼会丢掉 Miuix 的行高、内边距、按压涟漪与无障碍语义，
 * 而且不同 Miuix 版本的行间距会漂移 —— 用组件则自动跟随设计系统。
 *
 * ## 排版细节
 *
 * - 「已下载/总大小」与「速度」放进同一个 `summary` 字符串，
 *   用 ` · ` 分隔（Miuix 的 summary 是单行 String，不是 Composable）。
 * - 进度条放 `bottomAction`，它会渲染在 summary 下方、与文字左对齐。
 * - 右侧只放**一个**主操作（暂停 / 继续 / 重试三选一），
 *   与设计稿的「单颗胶囊按钮」一致。
 * - 取消是低频破坏性操作，单独放在卡片外的一行，避免挤压主操作。
 */
@Composable
private fun TaskCard(
    task: DownloadViewModel.TaskUi,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRetry: () -> Unit,
) {
    val entity = task.entity

    // 右侧主操作：暂停 / 继续 / 重试 三选一
    val primaryAction: Pair<String, () -> Unit>? = when {
        task.canPause -> "暂停" to onPause
        task.canResume -> "继续" to onResume
        task.canRetry -> "重试" to onRetry
        else -> null
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = GroupGutter)
            .padding(bottom = GroupGutter),
        cornerRadius = CardDefaults.CornerRadius,
    ) {
        // 用 **content 槽**版本而不是 title/summary 参数版本。
        //
        // 原因：`BasicComponent` 内部对 `title` 只是普通 `Text`，**没有 maxLines** ——
        // 长文件名（抖音标题动辄几十字）会换行成 5 行，卡片被撑得很高。
        // 用 content 槽自己放 Text 才能限制单行 + 省略号。
        BasicComponent(
            // 左：封面
            startAction = {
                MediaThumbnail(
                    url = entity.cover,
                    size = 52.dp,
                    cornerRadius = 12.dp,
                    contentDescription = entity.title,
                )
            },
            // 右：单颗胶囊按钮（暂停 / 继续 / 重试 三选一）
            //
            // 尺寸按设计稿收紧：默认 `TextButton` 的最小宽高是给「整行按钮」设计的，
            // 放在卡片右侧会显得又高又胖（用户反馈「继续按钮太大了」）。
            // 这里显式给 `minWidth` / `minHeight` + 更小的圆角，得到设计稿那种
            // 紧凑的胶囊。
            endActions = if (primaryAction != null) {
                {
                    TextButton(
                        text = primaryAction.first,
                        onClick = primaryAction.second,
                        minWidth = ActionButtonWidth,
                        minHeight = ActionButtonHeight,
                        cornerRadius = ActionButtonHeight / 2,
                        colors = if (task.canPause) {
                            ButtonDefaults.textButtonColors()
                        } else {
                            ButtonDefaults.textButtonColorsPrimary()
                        },
                    )
                }
            } else {
                null
            },
            insideMargin = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        ) {
            // 文件名：**单行 + 中间省略**（`你好……更好.mp3` 那种）。
            //
            // 不能用 `TextOverflow.Ellipsis`（尾部省略）：文件名末尾是扩展名
            // （.mp4 / .jpg / .mp3），尾部省略会把它切掉，用户就看不出文件类型了。
            // `MiddleEllipsis` 同时保留开头（可辨识）和结尾（扩展名），
            // 正好符合设计稿的 `9.3.95.4405...2279af.apk`。
            Text(
                text = entity.fileName,
                fontSize = MiuixTheme.textStyles.body1.fontSize,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
            Spacer(Modifier.height(3.dp))
            // 大小与速度：**同一行两端对齐**（设计稿排版）。
            //
            // 左「190.7 MB/314.6 MB」、右「18.9 MB/s」，中间用 weight 撑开。
            // 速度只在真正下载中显示 —— 暂停/排队时右侧留空，
            // 不用 ` · ` 拼成一整行（那样两者会挤在一起，失去「左右分栏」的观感）。
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = buildString {
                        append(Formats.bytes(task.downloaded))
                        append('/')
                        append(if (task.total > 0) Formats.bytes(task.total) else "--")
                    },
                    fontSize = MiuixTheme.textStyles.footnote2.fontSize,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.weight(1f))
                if (task.speed > 0 && task.status == DownloadStatus.RUNNING) {
                    Text(
                        text = Formats.speed(task.speed),
                        fontSize = MiuixTheme.textStyles.footnote2.fontSize,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = 1,
                    )
                }
            }

            // 进度条：放在**内容列**里（不是 `bottomAction`）。
            //
            // `bottomAction` 横跨整行、位于封面下方，进度条会从卡片最左边延伸到最右边；
            // 设计稿要求它只占「封面右侧、操作按钮左侧」这一段的宽度。
            // 放进 content 列后天然与文件名左对齐、右端止于按钮。
            if (task.isActive) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { task.fraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(ProgressBarHeight),
                )
            }
        }

        // 失败原因
        if (entity.errorMessage.isNotBlank() && task.status == DownloadStatus.FAILED) {
            Text(
                text = entity.errorMessage,
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.error,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
            )
        }
    }
}

/**
 * 任务卡片里进度条的高度。
 *
 * 设计稿是很细的一条（约 6dp），不是 Miuix 默认的进度条厚度 ——
 * 卡片本身只有两行文字，粗进度条会把视觉重心抢走。
 */
private val ProgressBarHeight = 6.dp

/**
 * 任务卡片右侧操作按钮的尺寸。
 *
 * 默认 `TextButton` 的最小宽高是给「整行按钮」用的，放在卡片右侧会又高又胖
 * （用户反馈「继续按钮太大了」）。设计稿里这颗胶囊约 72 × 36。
 */
private val ActionButtonWidth = 72.dp
private val ActionButtonHeight = 36.dp
package com.ashcrest.omni.feature.download

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ashcrest.omni.core.common.media.MediaType
import com.ashcrest.omni.core.common.text.Formats
import com.ashcrest.omni.core.database.DownloadStatus
import com.ashcrest.omni.core.ui.component.CompactTag
import com.ashcrest.omni.core.ui.component.GroupGutter
import com.ashcrest.omni.core.ui.component.MediaThumbnail
import com.ashcrest.omni.core.ui.component.PageBottomSpacer
import com.ashcrest.omni.core.ui.component.overScrollVertical
import com.ashcrest.omni.core.ui.component.rememberAllowProgressiveBlur
import com.ashcrest.omni.core.ui.component.rememberIsContentScrolled
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.HorizontalDivider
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
 * ## Tab 切换动画
 *
 * `GlassSegmentedTabRow` 只负责**指示器**的滑动（它内置了可拖拽的
 * 弹簧 indicator），内容区原本是瞬间替换的。现在内容区包一层
 * `AnimatedContent` 做交叉淡化，与指示器的弹簧滑动同步。
 *
 * 只做透明度、不做位移/缩放：内容区是整页列表，
 * 位移会让人误以为页面本身在跳转，而指示器已经承担了「位置在变」的表达。
 */
@Composable
fun DownloadScreen(
    contentPadding: PaddingValues,
    blurEnabled: Boolean,
    viewModel: DownloadViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // `PaddingValues` 的 start/end 要按布局方向解算（RTL 下互换）
    val layoutDirection = LocalLayoutDirection.current

    val backdrop = rememberLayerBackdrop(backgroundColor = MiuixTheme.colorScheme.surface)
    val scrollBehavior = MiuixScrollBehavior()

    // 「滚动后才浮起」：Mishka 同款阈值（`contentOffset < -1f` / `overscrollOffset < -1f`）
    // + **粘滞**语义 —— 向上过滚触发后记住状态，松手回弹不归零。
    // 空列表 / 任务很少时内容不足一屏，上一版靠 `overscrollOffset != 0f` 只能在过滚瞬间
    // 闪一下，现在上滑一次就稳定保持。判定由 snapshotFlow 驱动，滚动不逐帧重组整页。
    val isContentScrolled = rememberIsContentScrolled(scrollBehavior)

    val filters = DownloadViewModel.Filter.entries.toList()
    val selectedIndex = filters.indexOf(state.filter).coerceAtLeast(0)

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
                backdrop = if (blurEnabled) backdrop else null,
                scrollBehavior = scrollBehavior,
                // 玻璃按钮「滚动后浮起」：此参数只驱动按钮材质进度，**不门控** backdrop 采样。
                // 判定来自 rememberIsContentScrolled（Mishka 阈值 + 粘滞），
                // 避免内容不足一屏（canScrollBackward 恒 false）时按钮没有玻璃底。
                isContentScrolled = isContentScrolled,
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
                    GlassSegmentedTabRow(
                        tabs = filters.map { it.label },
                        selectedIndex = selectedIndex,
                        onSelect = { viewModel.setFilter(filters[it]) },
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
        // 录制层提到最外层：AnimatedContent 过渡期间会有两份内容同时绘制，
        // 若把 layerBackdrop 挂在每个 LazyColumn 上，玻璃顶栏会在过渡中
        // 采到「正在淡出的那一份」而闪一下。
        Box(
            modifier = Modifier
                .fillMaxSize()
                .layerBackdrop(backdrop),
        ) {
            AnimatedContent(
                targetState = state.filter,
                modifier = Modifier.fillMaxSize(),
                // 只做透明度交叉淡化：内容区是整页列表，位移/缩放会让人误以为页面在跳
                transitionSpec = {
                    fadeIn(animationSpec = tween(ContentFadeInMillis)) togetherWith
                        fadeOut(animationSpec = tween(ContentFadeOutMillis))
                },
                label = "downloadFilterContent",
            ) { filter ->
                // 每个筛选各持一份列表状态：过渡期间新旧两份内容同时存在，
                // 共用同一个 LazyListState 会让正在淡出的那份被新列表的滚动位置拽动。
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
                        bottom = contentPadding.calculateBottomPadding(),
                        // 横屏缺口 / 侧边导航栏：Scaffold 的 contentWindowInsets 已包含
                        // displayCutout 并 exclude 掉祖先消费过的部分，start/end 直接用即可。
                        // 之前只取 top/bottom，横屏时内容会压到挖孔下。
                        start = innerPadding.calculateStartPadding(layoutDirection),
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
                                onCancel = { viewModel.cancel(task.entity.taskKey) },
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

/**
 * 内容区交叉淡化的时长。
 *
 * 入场比出场略长：新内容先铺开，旧内容再收尾，
 * 两者重叠时页面不会出现「先空一帧再出现」的闪烁。
 */
private const val ContentFadeInMillis = 180
private const val ContentFadeOutMillis = 120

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

/** 单条任务卡片 */
@Composable
private fun TaskCard(
    task: DownloadViewModel.TaskUi,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
) {
    val entity = task.entity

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
                    url = entity.cover,
                    size = 56.dp,
                    cornerRadius = 8.dp,
                    contentDescription = entity.title,
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = entity.fileName,
                        style = MiuixTheme.textStyles.body1,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        CompactTag(text = statusLabel(task.status))
                        CompactTag(
                            text = MediaType.entries
                                .firstOrNull { it.name == entity.mediaType }?.label
                                ?: "文件",
                        )
                    }
                }
            }

            // 进度
            if (task.isActive) {
                Spacer(Modifier.height(12.dp))
                LinearProgressIndicator(
                    progress = { task.fraction },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = buildString {
                            append(Formats.bytes(task.downloaded))
                            if (task.total > 0) {
                                append(" / ")
                                append(Formats.bytes(task.total))
                            }
                            append(" · ")
                            append(Formats.percent(task.fraction))
                        },
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    if (task.speed > 0) {
                        Text(
                            text = Formats.speed(task.speed),
                            style = MiuixTheme.textStyles.footnote2,
                            color = MiuixTheme.colorScheme.primary,
                        )
                    }
                }
            }

            // 错误信息
            if (entity.errorMessage.isNotBlank() && task.status == DownloadStatus.FAILED) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = entity.errorMessage,
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.error,
                )
            }

            // 操作
            if (task.canPause || task.canResume || task.canCancel || task.canRetry) {
                Spacer(Modifier.height(8.dp))
                HorizontalDivider()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (task.canPause) {
                        TextButton(
                            text = "暂停",
                            onClick = onPause,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (task.canResume) {
                        TextButton(
                            text = "继续",
                            onClick = onResume,
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (task.canRetry) {
                        TextButton(
                            text = "重试",
                            onClick = onRetry,
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (task.canCancel) {
                        TextButton(
                            text = "取消",
                            onClick = onCancel,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

private fun statusLabel(status: DownloadStatus): String = when (status) {
    DownloadStatus.QUEUED -> "排队中"
    DownloadStatus.RUNNING -> "下载中"
    DownloadStatus.PAUSED -> "已暂停"
    DownloadStatus.COMPLETED -> "已完成"
    DownloadStatus.FAILED -> "失败"
    DownloadStatus.CANCELLED -> "已取消"
}

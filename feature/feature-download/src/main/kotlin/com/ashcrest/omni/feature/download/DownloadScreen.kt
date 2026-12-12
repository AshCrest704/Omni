package com.ashcrest.omni.feature.download

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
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
import top.yukonga.miuix.kmp.utils.overScrollVertical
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
 */
@Composable
fun DownloadScreen(
    contentPadding: PaddingValues,
    blurEnabled: Boolean,
    viewModel: DownloadViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    val backdrop = rememberLayerBackdrop(backgroundColor = MiuixTheme.colorScheme.surface)
    val scrollBehavior = MiuixScrollBehavior()
    val listState: LazyListState = rememberLazyListState()

    val filters = DownloadViewModel.Filter.entries.toList()
    val selectedIndex = filters.indexOf(state.filter).coerceAtLeast(0)

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MiuixTheme.colorScheme.surface,
        topBar = {
            GlassTopAppBar(
                title = "下载",
                backdrop = if (blurEnabled) backdrop else null,
                scrollBehavior = scrollBehavior,
                actions = {
                    // 右上角：悬浮圆形玻璃按钮 → 清理已结束任务（不再显示文字）
                    GlassIconButton(onClick = viewModel::clearFinished) {
                        Icon(
                            imageVector = remember { MiuixIcons.Symbol.Delete.toImageVector() },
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
        val tasks = state.filtered

        // 始终用 LazyColumn：空状态也是 item，保证滚动/回弹/触感始终生效
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .layerBackdrop(backdrop)
                .scrollEndHaptic()
                .overScrollVertical()
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = PaddingValues(
                top = innerPadding.calculateTopPadding(),
                bottom = contentPadding.calculateBottomPadding(),
            ),
        ) {
            if (tasks.isEmpty()) {
                item(key = "empty") {
                    EmptyState(
                        filter = state.filter,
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

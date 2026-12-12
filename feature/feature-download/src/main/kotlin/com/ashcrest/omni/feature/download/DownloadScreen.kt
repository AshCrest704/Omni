package com.ashcrest.omni.feature.download

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.TabRow
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import androidx.compose.ui.input.nestedscroll.nestedScroll

/**
 * 下载任务中心。
 *
 * ## 布局
 *
 * - 顶栏带折叠大标题
 * - 三个筛选 Tab（全部 / 进行中 / 已完成）
 * - 任务卡片：封面、标题、状态、进度条、速度、操作按钮
 *
 * 底栏留白通过 `contentPadding.bottom` 传递，不占 modifier padding ——
 * 否则列表滚不到底栏下方，玻璃底栏就没有内容可以透出来。
 */
@Composable
fun DownloadScreen(
    contentPadding: PaddingValues,
    blurEnabled: Boolean,
    viewModel: DownloadViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val scrollBehavior = MiuixScrollBehavior()

    val filters = DownloadViewModel.Filter.entries.toList()
    val selectedIndex = filters.indexOf(state.filter)

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MiuixTheme.colorScheme.surface,
        topBar = {
            Column {
                TopAppBar(
                    title = "下载",
                    scrollBehavior = scrollBehavior,
                )
                TabRow(
                    tabs = filters.map { it.label },
                    selectedTabIndex = selectedIndex,
                    onTabSelected = { viewModel.setFilter(filters[it]) },
                    modifier = Modifier.padding(horizontal = GroupGutter),
                )
            }
        },
    ) { innerPadding ->
        val tasks = state.filtered

        if (tasks.isEmpty()) {
            EmptyState(
                filter = state.filter,
                contentPadding = PaddingValues(
                    top = innerPadding.calculateTopPadding(),
                    bottom = contentPadding.calculateBottomPadding(),
                ),
            )
            return@Scaffold
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .scrollEndHaptic()
                .overScrollVertical()
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = PaddingValues(
                top = innerPadding.calculateTopPadding(),
                bottom = contentPadding.calculateBottomPadding(),
            ),
        ) {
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

/** 空状态 */
@Composable
private fun EmptyState(filter: DownloadViewModel.Filter, contentPadding: PaddingValues) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding)
            .padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = when (filter) {
                DownloadViewModel.Filter.ALL -> "还没有下载任务"
                DownloadViewModel.Filter.ACTIVE -> "没有进行中的任务"
                DownloadViewModel.Filter.DONE -> "还没有已完成的任务"
            },
            style = MiuixTheme.textStyles.headline2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "在首页粘贴作品链接即可开始下载",
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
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
                            colors = top.yukonga.miuix.kmp.basic.ButtonDefaults
                                .textButtonColorsPrimary(),
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (task.canRetry) {
                        TextButton(
                            text = "重试",
                            onClick = onRetry,
                            colors = top.yukonga.miuix.kmp.basic.ButtonDefaults
                                .textButtonColorsPrimary(),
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

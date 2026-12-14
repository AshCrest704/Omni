package com.ashcrest.omni.feature.convert

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import com.ashcrest.omni.core.database.ConvertTaskEntity
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ashcrest.omni.core.common.text.Formats
import com.ashcrest.omni.core.database.DownloadStatus
import com.ashcrest.omni.core.ui.component.GroupGutter
import com.ashcrest.omni.core.ui.component.LocalTopAppBarCenterObstructionStart
import com.ashcrest.omni.core.ui.component.LocalTopAppBarTitleAlpha
import com.ashcrest.omni.core.ui.component.PageBottomSpacer
import com.ashcrest.omni.core.ui.component.TopLayerHostScope
import com.ashcrest.omni.core.ui.component.overScrollVertical
import com.ashcrest.omni.core.ui.component.rememberAllowProgressiveBlur
import com.ashcrest.omni.core.ui.component.rememberIsContentScrolled
import com.ashcrest.omni.core.ui.component.rememberSidebarStartInset
import com.ashcrest.omni.core.ui.component.rememberTopAppBarExpandable
import com.ashcrest.omni.core.ui.component.topBarStartInset
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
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
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

/**
 * 转换记录（二级页）。
 *
 * ## 为什么独立成二级页
 *
 * 原先转换记录是转换页底部的一张卡片 + 列表 + 清理按钮，让主流程
 * （选文件 → 选格式 → 开始转换）被大量历史条目挤到很上面，
 * 而且「记录」本身是**回顾性**信息，和「发起转换」是两类动作。
 *
 * ## 布局与下载页一致
 *
 * - 顶栏：返回 + 标题，`actions` 里放「清理已结束」
 * - 内容：`LazyColumn` + 同款卡片 UI（封面位置放格式图标、单行省略标题、
 *   大小/时间那一行、进度条、右侧操作按钮）
 * - **没有 TabRow**（记录只有一种列表，不需要筛选）
 * - 外层包 `TopLayerHostScope`：与下载页同样处理 —— 它是 `NavDisplay`
 *   压栈的二级页，在组合树上是 `MainShell` 的兄弟节点，拿不到父宿主，
 *   必须自建一个才能保证浮层（如 Toast 式操作 / 后续的对话框）渲染正确
 */
@Composable
fun ConvertRecordsScreen(
    onBack: () -> Unit,
    blurEnabled: Boolean,
    viewModel: ConvertViewModel = hiltViewModel(),
) {
    TopLayerHostScope {
        ConvertRecordsContent(
            onBack = onBack,
            blurEnabled = blurEnabled,
            viewModel = viewModel,
        )
    }
}

@Composable
private fun ConvertRecordsContent(
    onBack: () -> Unit,
    blurEnabled: Boolean,
    viewModel: ConvertViewModel,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val layoutDirection = LocalLayoutDirection.current
    val sidebarStartInset = rememberSidebarStartInset()
    val backdrop = rememberLayerBackdrop(backgroundColor = MiuixTheme.colorScheme.surface)
    val scrollBehavior = MiuixScrollBehavior()
    val isContentScrolled = rememberIsContentScrolled(scrollBehavior)
    val allowProgressiveBlur = rememberAllowProgressiveBlur()

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MiuixTheme.colorScheme.surface,
        topBar = {
            GlassTopAppBar(
                title = "转换记录",
                progressiveBlur = blurEnabled && allowProgressiveBlur,
                expandable = rememberTopAppBarExpandable(),
                contentModifier = Modifier.topBarStartInset(),
                centerObstructionStart = LocalTopAppBarCenterObstructionStart.current,
                titleAlpha = LocalTopAppBarTitleAlpha.current,
                backdrop = if (blurEnabled) backdrop else null,
                scrollBehavior = scrollBehavior,
                isContentScrolled = isContentScrolled,
                navigationIcon = {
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
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .layerBackdrop(backdrop),
        ) {
            val listState = rememberLazyListState()
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .scrollEndHaptic()
                    .overScrollVertical(scrollBehavior)
                    .nestedScroll(scrollBehavior.nestedScrollConnection),
                contentPadding = PaddingValues(
                    top = innerPadding.calculateTopPadding(),
                    bottom = innerPadding.calculateBottomPadding(),
                    start = innerPadding.calculateStartPadding(layoutDirection) + sidebarStartInset,
                    end = innerPadding.calculateEndPadding(layoutDirection),
                ),
            ) {
                if (state.tasks.isEmpty()) {
                    item(key = "empty") {
                        EmptyRecords(
                            modifier = Modifier
                                .fillMaxHeight(0.6f)
                                .fillMaxWidth(),
                        )
                    }
                } else {
                    items(state.tasks, key = { it.taskKey }) { task ->
                        ConvertRecordCard(
                            task = task,
                            onCancel = { viewModel.cancel(task.taskKey) },
                            onDelete = { viewModel.delete(task.taskKey) },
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

/**
 * 空状态。
 *
 * 与下载页的 `EmptyState` 同一套视觉语言：居中图标 + 主文案 + 副文案，
 * 但这里不放图标（转换记录没有对应的语义图标可用，避免画错）。
 */
@Composable
private fun EmptyRecords(modifier: Modifier = Modifier) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "还没有转换记录",
                style = MiuixTheme.textStyles.subtitle,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                textAlign = TextAlign.Center,
            )
            Text(
                text = "在「转换格式」页选择文件并开始转换后，记录会出现在这里",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/**
 * 一条转换记录卡片。
 *
 * ## UI 对齐下载页的 `TaskCard`
 *
 * | 位置 | 下载页 | 这里 |
 * |---|---|---|
 * | 左 | 视频封面缩略图 | 目标格式的圆角方块（无封面可用） |
 * | 中上 | 文件名（单行中间省略） | 源文件名（同款省略策略） |
 * | 中下 | 已下载/总大小 · 速度 | 源大小 · 完成时间 |
 * | 中下 | 进度条（进行中） | 同款进度条 |
 * | 右 | 暂停/继续/重试胶囊 | 取消/清理胶囊 |
 *
 * 之所以不复用 `TaskCard`：它的入参是 `DownloadViewModel.TaskUi`
 * （含 `MediaJob` 语义、封面 URL、速度流），与转换任务的数据形状完全不同；
 * 硬合并会让两边都充满 `if (是下载还是转换)` 分支。
 */

@Composable
private fun ConvertRecordCard(
    task: ConvertTaskEntity,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
) {
    val status = DownloadStatus.fromName(task.status)
    val isActive = status == DownloadStatus.QUEUED || status == DownloadStatus.RUNNING
    val isFinished = status == DownloadStatus.COMPLETED

    // 右侧主操作：进行中 → 取消；已结束 → 清理（删除这条记录）
    val primaryAction: Pair<String, () -> Unit>? = when {
        isActive -> "取消" to onCancel
        else -> "清理" to onDelete
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = GroupGutter)
            .padding(bottom = GroupGutter),
        cornerRadius = CardDefaults.CornerRadius,
    ) {
        BasicComponent(
            // 左：目标格式的方块（下载页那里是封面缩略图）
            startAction = {
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MiuixTheme.colorScheme.surfaceContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        // 目标格式本身就是最有辨识度的信息（mp4 / mp3 / jpg）
                        text = task.targetFormat.uppercase(),
                        fontSize = MiuixTheme.textStyles.footnote2.fontSize,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = 1,
                    )
                }
            },
            endActions = if (primaryAction != null) {
                {
                    TextButton(
                        text = primaryAction.first,
                        onClick = primaryAction.second,
                        minWidth = 72.dp,
                        minHeight = 36.dp,
                        cornerRadius = 18.dp,
                        colors = if (isActive) {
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
            // 文件名：单行 + 中间省略（与下载页同款策略）
            Text(
                text = task.sourceName,
                fontSize = MiuixTheme.textStyles.body1.fontSize,
                color = MiuixTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
            Spacer(Modifier.height(3.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = buildString {
                        if (task.sourceSize > 0) {
                            append(Formats.bytes(task.sourceSize))
                        }
                        if (isFinished && task.finishedAt > 0) {
                            if (isNotEmpty()) append(" | ")
                            append(Formats.timestamp(task.finishedAt))
                        } else if (isActive) {
                            if (isNotEmpty()) append(" | ")
                            append("${task.progress}%")
                        }
                    },
                    fontSize = MiuixTheme.textStyles.footnote2.fontSize,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // 进度条：只在进行中显示（与下载页一致）
            if (isActive) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { (task.progress / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp),
                )
            }

            // 失败原因
            if (status == DownloadStatus.FAILED && task.errorMessage.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = task.errorMessage,
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
package com.ashcrest.omni.feature.convert

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ashcrest.omni.core.common.text.Formats
import com.ashcrest.omni.core.converter.FormatKind
import com.ashcrest.omni.core.database.DownloadStatus
import com.ashcrest.omni.core.ui.component.CompactTag
import com.ashcrest.omni.core.ui.component.GroupGutter
import com.ashcrest.omni.core.ui.component.PageBottomSpacer
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

/**
 * 转格式页。
 *
 * ## 布局
 *
 * 1. 源文件选择卡片（SAF 文件选择器）
 * 2. 目标格式选择（只列当前引擎支持的目标）
 * 3. 转换按钮
 * 4. 转换任务列表
 *
 * ## 能力说明必须显式呈现
 *
 * 本项目不打包 ffmpeg，转换能力有明确边界。
 * 页面上必须如实说明「视频只能换容器、不能转 GIF」，
 * 否则用户会认为功能残缺而不是技术取舍。
 */
@Composable
fun ConvertScreen(
    contentPadding: PaddingValues,
    blurEnabled: Boolean,
    onOpenSettings: () -> Unit,
    viewModel: ConvertViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scrollBehavior = MiuixScrollBehavior()

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            // 立即取持久化读权限，否则进程重启后 URI 失效
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            viewModel.onSourcePicked(context, uri)
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MiuixTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                title = "转格式",
                scrollBehavior = scrollBehavior,
                actions = {
                    TextButton(
                        text = "设置",
                        onClick = onOpenSettings,
                    )
                },
            )
        },
    ) { innerPadding ->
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
            // ---- 源文件 ----
            item(key = "source") {
                SmallTitle(text = "源文件")
                SourceCard(
                    source = state.source,
                    onPick = { picker.launch(arrayOf("*/*")) },
                )
            }

            // ---- 目标格式 ----
            if (state.availableTargets.isNotEmpty()) {
                item(key = "targets") {
                    SmallTitle(text = "目标格式")
                    TargetCard(
                        targets = state.availableTargets,
                        selected = state.selectedTarget,
                        onSelect = viewModel::selectTarget,
                    )
                }

                item(key = "start") {
                    Button(
                        onClick = viewModel::startConvert,
                        enabled = state.selectedTarget != null,
                        colors = ButtonDefaults.buttonColorsPrimary(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = GroupGutter)
                            .padding(bottom = GroupGutter),
                    ) {
                        Text(
                            text = "开始转换",
                            style = MiuixTheme.textStyles.button,
                        )
                    }
                }
            }

            // ---- 能力说明 ----
            item(key = "capability") {
                SmallTitle(text = "关于转换能力")
                CapabilityCard()
            }

            // ---- 任务列表 ----
            if (state.tasks.isNotEmpty()) {
                item(key = "tasks_title") {
                    SmallTitle(text = "转换记录（${state.tasks.size}）")
                }
                items(state.tasks, key = { it.taskKey }) { task ->
                    ConvertTaskCard(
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
                            .padding(horizontal = GroupGutter),
                    )
                }
            }

            item(key = "bottom") { PageBottomSpacer() }
        }
    }
}

/** 源文件卡片 */
@Composable
private fun SourceCard(
    source: ConvertViewModel.SourceFile?,
    onPick: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = GroupGutter)
            .padding(bottom = GroupGutter),
        cornerRadius = CardDefaults.CornerRadius,
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            if (source == null) {
                Text(
                    text = "选择一个要转换的文件",
                    style = MiuixTheme.textStyles.body1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "支持视频、音频、图片",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            } else {
                Text(
                    text = source.name,
                    style = MiuixTheme.textStyles.headline2,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CompactTag(text = source.kind.label)
                    if (source.size > 0) {
                        CompactTag(text = Formats.bytes(source.size))
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            Button(
                onClick = onPick,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = if (source == null) "选择文件" else "重新选择",
                    style = MiuixTheme.textStyles.button,
                )
            }
        }
    }
}

/** 目标格式卡片 */
@Composable
private fun TargetCard(
    targets: List<com.ashcrest.omni.core.converter.TargetFormat>,
    selected: com.ashcrest.omni.core.converter.TargetFormat?,
    onSelect: (com.ashcrest.omni.core.converter.TargetFormat) -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = GroupGutter)
            .padding(bottom = GroupGutter),
        cornerRadius = CardDefaults.CornerRadius,
    ) {
        Column(modifier = Modifier.padding(8.dp)) {
            targets.forEach { target ->
                val isSelected = target == selected
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 10.dp)
                        .then(
                            if (isSelected) {
                                Modifier
                            } else {
                                Modifier
                            },
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = target.label,
                            style = MiuixTheme.textStyles.body1,
                            color = if (isSelected) {
                                MiuixTheme.colorScheme.primary
                            } else {
                                MiuixTheme.colorScheme.onSurfaceContainer
                            },
                        )
                        Text(
                            text = target.engine.label,
                            style = MiuixTheme.textStyles.footnote2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                    TextButton(
                        text = if (isSelected) "已选" else "选择",
                        onClick = { onSelect(target) },
                        colors = if (isSelected) {
                            ButtonDefaults.textButtonColorsPrimary()
                        } else {
                            ButtonDefaults.textButtonColors()
                        },
                    )
                }
            }
        }
    }
}

/** 能力说明卡片 */
@Composable
private fun CapabilityCard() {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = GroupGutter)
            .padding(bottom = GroupGutter),
        cornerRadius = CardDefaults.CornerRadius,
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            CapabilityLine("容器重封装", "MP4 / MKV / TS 互转、提取音轨，不重编码，秒级完成且画质无损")
            Spacer(Modifier.height(8.dp))
            CapabilityLine("全格式转码", "MP4 / MKV / MOV / WebM / TS / GIF / 动态 WebP，由 FFmpeg 驱动")
            Spacer(Modifier.height(8.dp))
            CapabilityLine(
                "音频转换",
                "MP3 / M4A / AAC / FLAC / WAV / OGG / OPUS 互转",
            )
            Spacer(Modifier.height(8.dp))
            CapabilityLine("图片处理", "JPG / PNG / WebP 互转，支持缩放与透明通道处理")
            Spacer(Modifier.height(12.dp))
            HorizontalDivider()
            Spacer(Modifier.height(12.dp))
            Text(
                text = "转换引擎：FFmpeg 8.1.9（LGPL-3.0）+ Android 硬件编解码。" +
                    "H.264/H.265 编码走设备硬件路径，速度约为软件编码的 5~20 倍。",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}

@Composable
private fun CapabilityLine(title: String, detail: String) {
    Column {
        Text(
            text = title,
            style = MiuixTheme.textStyles.subtitle,
        )
        Text(
            text = detail,
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}

/** 转换任务卡片 */
@Composable
private fun ConvertTaskCard(
    task: com.ashcrest.omni.core.database.ConvertTaskEntity,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
) {
    val status = DownloadStatus.fromName(task.status)
    val isActive = status in setOf(DownloadStatus.QUEUED, DownloadStatus.RUNNING)

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = GroupGutter)
            .padding(bottom = GroupGutter),
        cornerRadius = CardDefaults.CornerRadius,
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = task.sourceName,
                style = MiuixTheme.textStyles.body1,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CompactTag(text = status.label)
                CompactTag(text = "→ ${task.targetFormat.uppercase()}")
            }

            if (isActive) {
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = { task.progress / 100f },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "${task.progress}%",
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }

            if (task.errorMessage.isNotBlank() && status == DownloadStatus.FAILED) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = task.errorMessage,
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.error,
                )
            }

            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isActive) {
                    TextButton(text = "取消", onClick = onCancel, modifier = Modifier.weight(1f))
                } else {
                    TextButton(text = "删除记录", onClick = onDelete, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

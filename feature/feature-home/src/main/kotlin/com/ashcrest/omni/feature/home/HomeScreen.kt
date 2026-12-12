package com.ashcrest.omni.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.ashcrest.omni.core.common.media.MediaType
import com.ashcrest.omni.core.common.platform.Platform
import com.ashcrest.omni.core.common.text.Formats
import com.ashcrest.omni.core.ui.component.CompactTag
import com.ashcrest.omni.core.ui.component.GroupGutter
import com.ashcrest.omni.core.ui.component.MediaThumbnail
import com.ashcrest.omni.core.ui.component.PageBottomSpacer
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.ui.state.ToggleableState

/**
 * 首页：粘贴链接 → 解析 → 内联展示结果 → 下载。
 *
 * ## 为什么解析结果内联展示
 *
 * 跳二级页会让用户失去「刚粘贴的那条链接」的上下文，
 * 且返回时输入框已清空。内联展示在同一屏完成全部操作，
 * 少一次导航、少一次心智切换。
 *
 * ## 布局要点
 *
 * - 输入区是一张 `Card`，三个按钮（清空 / 粘贴 / 解析）在卡片底部
 * - 结果列表用 `LazyColumn`，`contentPadding` 承载底栏留白
 * - 卡片水平 `12.dp`、组间底部 `12.dp`（Miuix 规范）
 */
@Composable
fun HomeScreen(
    contentPadding: PaddingValues,
    blurEnabled: Boolean,
    onNavigateToDownloads: () -> Unit,
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current

    val scrollBehavior = top.yukonga.miuix.kmp.basic.MiuixScrollBehavior()

    // 自动读取剪贴板：仅在用户主动进入首页且应用处于前台时读一次。
    // 默认关闭（需用户在设置里显式开启），符合「安全访问控件」的最小权限原则。
    LaunchedEffect(Unit) {
        viewModel.autoFillFromClipboard()
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MiuixTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                title = "Omni",
                scrollBehavior = scrollBehavior,
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .scrollEndHaptic()
                .overScrollVertical()
                .nestedScrollTopBar(scrollBehavior),
            contentPadding = PaddingValues(
                top = innerPadding.calculateTopPadding(),
                bottom = contentPadding.calculateBottomPadding(),
            ),
        ) {
            // ---- 输入区 ----
            item(key = "input") {
                InputCard(
                    state = state,
                    onInputChange = viewModel::onInputChange,
                    onClear = viewModel::clear,
                    onPaste = {
                        val text = clipboard.getText()?.text.orEmpty()
                        if (text.isBlank()) {
                            viewModel.onInputChange("")
                        } else {
                            viewModel.paste(text)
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

            // ---- 解析中 ----
            if (state.isParsing) {
                item(key = "loading") {
                    LoadingCard()
                }
            }

            // ---- 结果 ----
            if (state.hasResults) {
                item(key = "result_title") {
                    SmallTitle(text = "解析结果（${state.results.size}）")
                }

                items(state.results, key = { it.media.workId }) { item ->
                    ResultCard(
                        item = item,
                        onSelectVariant = { variantId ->
                            viewModel.selectVariant(item.media.workId, variantId)
                        },
                        onToggleContent = { kind ->
                            viewModel.toggleContent(item.media.workId, kind)
                        },
                        onDownload = { viewModel.downloadOne(item.media.workId) },
                    )
                }

                item(key = "download_all") {
                    DownloadAllButton(
                        count = state.results.sumOf { it.downloadCount },
                        onDownload = viewModel::downloadAll,
                        onOpenDownloads = onNavigateToDownloads,
                    )
                }
            }

            item(key = "bottom") { PageBottomSpacer() }
        }
    }

    // 一次性提示
    LaunchedEffect(state.toast) {
        if (state.toast != null) viewModel.consumeToast()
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
    val textState = rememberTextFieldState()

    // 外部清空时同步到 TextFieldState
    LaunchedEffect(state.input) {
        if (state.input.isEmpty() && textState.text.isNotEmpty()) {
            textState.setTextAndPlaceCursorAtEnd("")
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
            .padding(horizontal = GroupGutter)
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

            TextField(
                state = textState,
                modifier = Modifier.fillMaxWidth(),
                label = "链接",
                useLabelAsPlaceholder = true,
                lineLimits = androidx.compose.foundation.text.input.TextFieldLineLimits.MultiLine(
                    minHeightInLines = 2,
                    maxHeightInLines = 4,
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            )

            // 平台识别徽标
            if (state.detectedPlatform != Platform.UNKNOWN) {
                Spacer(Modifier.height(8.dp))
                CompactTag(
                    text = "识别到 ${state.detectedPlatform.label}",
                    containerColor = MiuixTheme.colorScheme.tertiaryContainer,
                    contentColor = MiuixTheme.colorScheme.onTertiaryContainer,
                )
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

/** 加载中 */
@Composable
private fun LoadingCard() {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = GroupGutter)
            .padding(bottom = GroupGutter),
        cornerRadius = CardDefaults.CornerRadius,
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(12.dp))
            Text(
                text = "正在解析，请稍候…",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}

/** 单个作品的解析结果卡片 */
@Composable
private fun ResultCard(
    item: HomeViewModel.ResultItem,
    onSelectVariant: (String) -> Unit,
    onToggleContent: (MediaType) -> Unit,
    onDownload: () -> Unit,
) {
    val media = item.media

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = GroupGutter)
            .padding(bottom = GroupGutter),
        cornerRadius = CardDefaults.CornerRadius,
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            // 封面 + 标题
            Row {
                MediaThumbnail(
                    url = media.cover,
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
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        CompactTag(text = media.platform.label)
                        if (media.type != MediaType.UNKNOWN) {
                            CompactTag(text = media.type.label)
                        }
                    }
                    if (media.author.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = media.author,
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // 元信息
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                if (media.durationMs > 0) {
                    MetaText("时长", Formats.duration(media.durationMs))
                }
                if (media.images.isNotEmpty()) {
                    MetaText("图片", "${media.images.size} 张")
                }
                if (media.quality.isNotBlank()) {
                    MetaText("画质", media.quality)
                }
            }

            // 清晰度选择
            if (media.variants.size > 1) {
                Spacer(Modifier.height(12.dp))
                HorizontalDivider()
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "选择清晰度",
                    style = MiuixTheme.textStyles.subtitle,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
                Spacer(Modifier.height(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    media.variants.forEach { variant ->
                        VariantRow(
                            label = variant.label,
                            detail = variant.detail,
                            selected = variant.id == item.selectedVariantId,
                            onClick = { onSelectVariant(variant.id) },
                        )
                    }
                }
            }

            // 内容勾选
            if (item.availableKinds.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                HorizontalDivider()
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "本次下载内容",
                    style = MiuixTheme.textStyles.subtitle,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
                Spacer(Modifier.height(8.dp))

                ContentToggle(
                    label = "视频",
                    hint = item.selectedVariant?.label.orEmpty(),
                    checked = item.wantsVideo,
                    enabled = MediaType.VIDEO in item.availableKinds,
                    onClick = { onToggleContent(MediaType.VIDEO) },
                )
                if (MediaType.IMAGE in item.availableKinds) {
                    ContentToggle(
                        label = "图片",
                        hint = "${media.images.size} 张",
                        checked = item.wantsImage,
                        enabled = true,
                        onClick = { onToggleContent(MediaType.IMAGE) },
                    )
                }
                if (MediaType.LIVE in item.availableKinds) {
                    ContentToggle(
                        label = "实况动图",
                        hint = "${media.liveVideos.count { it.isNotBlank() }} 个",
                        checked = item.wantsLive,
                        enabled = true,
                        onClick = { onToggleContent(MediaType.LIVE) },
                    )
                }
                if (MediaType.AUDIO in item.availableKinds) {
                    ContentToggle(
                        label = "音频",
                        hint = "背景音乐 / 独立音轨",
                        checked = item.wantsAudio,
                        enabled = true,
                        onClick = { onToggleContent(MediaType.AUDIO) },
                    )
                }
            }

            // 提示
            if (media.note.isNotBlank()) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = media.note,
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }

            // 下载按钮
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
}

/** 清晰度行 */
@Composable
private fun VariantRow(
    label: String,
    detail: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(
                if (selected) {
                    MiuixTheme.colorScheme.tertiaryContainer
                } else {
                    MiuixTheme.colorScheme.surfaceContainer
                },
            )
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .clickableNoRipple(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MiuixTheme.textStyles.body1,
                color = if (selected) {
                    MiuixTheme.colorScheme.onTertiaryContainer
                } else {
                    MiuixTheme.colorScheme.onSurfaceContainer
                },
            )
            if (detail.isNotBlank()) {
                Text(
                    text = detail,
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
        if (selected) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(MiuixTheme.colorScheme.primary),
            )
        }
    }
}

/** 内容勾选行 */
@Composable
private fun ContentToggle(
    label: String,
    hint: String,
    checked: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clickableNoRipple(enabled = enabled, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            state = ToggleableState(checked),
            onClick = if (enabled) onClick else null,
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MiuixTheme.textStyles.body1,
                color = if (enabled) {
                    MiuixTheme.colorScheme.onSurfaceContainer
                } else {
                    MiuixTheme.colorScheme.disabledOnSurface
                },
            )
            if (hint.isNotBlank()) {
                Text(
                    text = hint,
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
    }
}

/** 元信息小项 */
@Composable
private fun MetaText(label: String, value: String) {
    Column {
        Text(
            text = label,
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        Text(
            text = value,
            style = MiuixTheme.textStyles.body2,
        )
    }
}

/** 底部「全部下载」 */
@Composable
private fun DownloadAllButton(
    count: Int,
    onDownload: () -> Unit,
    onOpenDownloads: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = GroupGutter)
            .padding(bottom = GroupGutter),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Button(
            onClick = onDownload,
            enabled = count > 0,
            colors = ButtonDefaults.buttonColorsPrimary(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = if (count > 0) "全部下载（$count 个文件）" else "请先勾选内容",
                style = MiuixTheme.textStyles.button,
            )
        }
        TextButton(
            text = "查看下载任务",
            onClick = onOpenDownloads,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

// ---------------------------------------------------------------- 小工具

/** 无涟漪点击（Miuix 的按压反馈由组件自己管，这里用最小实现避免双重反馈） */
private fun Modifier.clickableNoRipple(
    enabled: Boolean = true,
    onClick: () -> Unit,
): Modifier = this.then(
    Modifier.clickable(
        enabled = enabled,
        indication = null,
        interactionSource = null,
        onClick = onClick,
    ),
)

/** 顶栏 nested scroll 连接（滚动时折叠大标题） */
private fun Modifier.nestedScrollTopBar(
    scrollBehavior: top.yukonga.miuix.kmp.basic.ScrollBehavior,
): Modifier = this.then(
    Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
)

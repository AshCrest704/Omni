package com.ashcrest.omni.feature.home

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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Download
import top.yukonga.miuix.kmp.preference.CheckboxPreference
import top.yukonga.miuix.kmp.preference.RadioButtonPreference
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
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
 * - 清晰度/内容勾选全部用 Miuix 的 `RadioButtonPreference` / `CheckboxPreference`，
 *   不再自绘行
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

    val backdrop = rememberLayerBackdrop(backgroundColor = MiuixTheme.colorScheme.surface)
    val scrollBehavior = MiuixScrollBehavior()

    // 自动读取剪贴板：仅在用户主动进入首页且应用处于前台时读一次。
    // 默认关闭（需用户在设置里显式开启），符合「安全访问控件」的最小权限原则。
    LaunchedEffect(Unit) {
        viewModel.autoFillFromClipboard()
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MiuixTheme.colorScheme.surface,
        topBar = {
            GlassTopAppBar(
                title = "Omni",
                backdrop = if (blurEnabled) backdrop else null,
                scrollBehavior = scrollBehavior,
                actions = {
                    // 右上角：悬浮圆形玻璃按钮 → 下载任务中心（不再显示文字）
                    GlassIconButton(onClick = onNavigateToDownloads) {
                        Icon(
                            imageVector = remember { MiuixIcons.Symbol.Download.toImageVector() },
                            contentDescription = "查看下载任务",
                            tint = MiuixTheme.colorScheme.onSurface,
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                // 记录内容层供玻璃顶栏采样；必须排在内容绘制之前
                .layerBackdrop(backdrop)
                .scrollEndHaptic()
                .overScrollVertical()
                .nestedScroll(scrollBehavior.nestedScrollConnection),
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
                    ResultSection(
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
                lineLimits = TextFieldLineLimits.MultiLine(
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

/**
 * 单个作品的完整结果区。
 *
 * 拆成「信息卡 / 清晰度卡 / 内容卡」三张卡 + 各自的分区标题：
 * 一张卡里塞三种交互（选择、勾选、提交）会让点击热区互相打架，
 * 也让「本次下载内容」的勾选项失去独立的分组语义。
 */
@Composable
private fun ResultSection(
    item: HomeViewModel.ResultItem,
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
                            overflow = TextOverflow.Ellipsis,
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
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                // 元信息用徽标承载，避免自绘的「标签 + 数值」两行文本块
                val meta = buildList {
                    if (media.durationMs > 0) add("时长 ${Formats.duration(media.durationMs)}")
                    if (media.images.isNotEmpty()) add("图片 ${media.images.size} 张")
                    if (media.quality.isNotBlank()) add("画质 ${media.quality}")
                }
                if (meta.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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

        // ---- 清晰度（RadioButtonPreference 自带选中态与右侧圆点）----
        if (media.variants.size > 1) {
            SmallTitle(text = "选择清晰度")
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = GroupGutter)
                    .padding(bottom = GroupGutter),
                cornerRadius = CardDefaults.CornerRadius,
            ) {
                media.variants.forEach { variant ->
                    RadioButtonPreference(
                        title = variant.label,
                        summary = variant.detail.takeIf { it.isNotBlank() },
                        selected = variant.id == item.selectedVariantId,
                        onClick = { onSelectVariant(variant.id) },
                    )
                }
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

/** 底部「全部下载」 */
@Composable
private fun DownloadAllButton(
    count: Int,
    onDownload: () -> Unit,
) {
    Button(
        onClick = onDownload,
        enabled = count > 0,
        colors = ButtonDefaults.buttonColorsPrimary(),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = GroupGutter)
            .padding(bottom = GroupGutter),
    ) {
        Text(
            text = if (count > 0) "全部下载（$count 个文件）" else "请先勾选内容",
            style = MiuixTheme.textStyles.button,
        )
    }
}

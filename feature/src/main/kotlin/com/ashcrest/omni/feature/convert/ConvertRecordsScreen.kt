package com.ashcrest.omni.feature.convert

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import com.ashcrest.omni.core.database.ConvertTaskEntity
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import top.yukonga.miuix.kmp.icon.symbol.Audio
import top.yukonga.miuix.kmp.icon.symbol.Video
import top.yukonga.miuix.kmp.icon.symbol.Image
import top.yukonga.miuix.kmp.icon.symbol.File
import top.yukonga.miuix.kmp.symbol.SymbolWeights
import top.yukonga.miuix.kmp.icon.MiuixIcons
import com.ashcrest.omni.core.converter.TargetFormat
import com.ashcrest.omni.core.converter.FormatKind
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import coil3.compose.AsyncImage
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.shape.CircleShape
import top.yukonga.miuix.kmp.icon.symbol.Start
import androidx.compose.ui.res.painterResource
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ashcrest.omni.core.ui.icon.FileFormatIcons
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
 * - 顶栏：返回 + 标题（无额外操作：清理动作已在每张卡片右侧）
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
                    // ## 空状态：刚好撑满一屏，**不额外追加底部留白**
                    //
                    // `fillParentMaxHeight()` 已经把 item 撑到滚动容器的可视高度。
                    // 若再追加 `PageBottomSpacer`（24dp + 底部 inset），
                    // 总高度就会比容器多出一截 —— 列表因此变成「可滚动」，
                    // 用户上滑后 `contentOffset` 变负、顶栏浮起，
                    // 而空内容滑不回去，返回按钮就一直停在浮起态（用户截图里的现象）。
                    //
                    // 所以空状态下**提前 return**，只放这一个 item。
                    item(key = "empty") {
                        EmptyRecords(
                            modifier = Modifier
                                .fillParentMaxHeight()
                                .fillMaxWidth(),
                        )
                    }
                } else {
                    // ## 多行连成一张卡（复刻下载页的任务组）
                    //
                    // 下载页的写法：`LazyColumn` 的 item 无法被外层容器包住，
                    // 所以用「首行圆上角、尾行圆下角、中间直角、行间无间距」拼出整组 ——
                    // 视觉上等价于一张大卡，同时保留 LazyColumn 的虚拟化。
                    // 这里用同一套方案。
                    itemsIndexed(state.tasks, key = { _, t -> t.taskKey }) { index, task ->
                        ConvertRecordCard(
                            task = task,
                            isFirst = index == 0,
                            isLast = index == state.tasks.lastIndex,
                            onCancel = { viewModel.cancel(task.taskKey) },
                            onDelete = { viewModel.delete(task.taskKey) },
                        )
                    }
                    // 「清理已结束任务」按钮已删除（用户要求）：
                    // 单条记录右侧已有「清理」，再放一个批量按钮属于重复入口。

                    // 底部留白只在有内容时补（避免把空状态撑出可滚动区）
                    item(key = "bottom") { PageBottomSpacer() }
                }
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
 * ## 严格复刻下载页的 `TaskCard`（用户要求）
 *
 * 布局逐项对齐：
 * | 位置 | 下载页 | 这里 |
 * |---|---|---|
 * | 左 | 视频封面 52dp 圆角 | 目标格式方块 52dp 圆角（同尺寸/同圆角） |
 * | 中上 | 文件名单行中间省略 | 源文件名（同款 `body1` + `MiddleEllipsis`） |
 * | 中下 | 已下载/总大小 · 时间 | 源大小 · 完成时刻（`Formats.timestamp`） |
 * | 中下 | 进度条 6dp | 同款 6dp 进度条（仅进行中） |
 * | 右 | 暂停/继续/恢复 胶囊 | 取消/清理 胶囊（同尺寸同配色） |
 *
 * ## 为什么抄而不是共用
 *
 * `TaskCard` 的入参是 `DownloadViewModel.TaskUi`（含 `entity` + 实时速度），
 * 这里只有 `ConvertTaskEntity`。硬合并会让两边都充满 `if (是下载还是转换)`，
 * 且下载页那一行还带多选交互（`AnimatedContent` / `holdDownState` / 首尾圆角拼接），
 * 转换记录页不需要。**保持两份独立的 UI，让各自的复杂度都最低。**
 */
@Composable
private fun ConvertRecordCard(
    task: ConvertTaskEntity,
    isFirst: Boolean,
    isLast: Boolean,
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
            // 整组只有首行上留白、尾行下留白 —— 多行拼起来像一张大卡
            .padding(top = if (isFirst) GroupGutter else 0.dp)
            .padding(bottom = if (isLast) GroupGutter else 0.dp)
            // 首行圆上角、尾行圆下角、中间直角（与下载页同一套拼接方案）
            .clip(
                RoundedCornerShape(
                    topStart = if (isFirst) RecordCornerRadius else 0.dp,
                    topEnd = if (isFirst) RecordCornerRadius else 0.dp,
                    bottomStart = if (isLast) RecordCornerRadius else 0.dp,
                    bottomEnd = if (isLast) RecordCornerRadius else 0.dp,
                ),
            ),
        cornerRadius = 0.dp,
    ) {
        BasicComponent(
            // 左：源文件缩略图（图片/视频）或类型彩色图标（其它）
            //
            // ## 为什么优先显示源文件预览
            //
            // 用户看记录时最先想确认的是「这是我转的那个文件」——
            // 图片/视频的封面比一个抽象的「PNG」字样有用得多。
            // 只有拿不到画面（音频 / 未知 / 解码失败）时才退化成类型图标。
            //
            // `AsyncImage` 直接吃 `content://` uri：
            // - 图片 → 原图（`ContentScale.Crop` 填满 52dp 方块）
            // - 视频 → 由 `coil-video` 的 `VideoFrameDecoder` 抽一帧
            //
            // 视频再叠一个播放角标（`Start`，wght 250），
            // 与转换页源文件缩略图保持同一套视觉语言。
            startAction = {
                val targetKind = TargetFormat.fromKey(task.targetFormat)?.kind ?: FormatKind.UNKNOWN
                val sourceKind = remember(task.sourceUri, task.sourceMime) {
                    sourceKindOf(task.sourceMime, task.sourceName)
                }
                val hasPreview = sourceKind == FormatKind.IMAGE || sourceKind == FormatKind.VIDEO
                val sourceExt = remember(task.sourceName) {
                    task.sourceName.substringAfterLast('.', "").lowercase()
                }
                // 缩略图加载失败时回落到的格式图标：
                // 图片 → Picture、视频 → Video、其它 → 按扩展名查表
                val fallbackIcon = remember(sourceExt, sourceKind, targetKind) {
                    when {
                        sourceKind == FormatKind.IMAGE -> FileFormatIcons.picture
                        sourceKind == FormatKind.VIDEO -> FileFormatIcons.video
                        else -> FileFormatIcons.forExtension(
                            sourceExt.ifBlank { task.targetFormat },
                        )
                    }
                }

                var previewFailed by remember(task.taskKey) { mutableStateOf(false) }

                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            when (targetKind) {
                                FormatKind.VIDEO -> RecordVideoColor
                                FormatKind.AUDIO -> RecordAudioColor
                                FormatKind.IMAGE -> RecordImageColor
                                else -> RecordDocColor
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (hasPreview && !previewFailed) {
                        // 图片/视频：优先显示源文件缩略图。
                        // `onError` 把 `previewFailed` 置真 → 下一帧回落到格式图标，
                        // 不会停在空白方块上。
                        AsyncImage(
                            model = task.sourceUri,
                            contentDescription = task.sourceName,
                            contentScale = ContentScale.Crop,
                            onError = { previewFailed = true },
                            modifier = Modifier.fillMaxSize(),
                        )
                        if (sourceKind == FormatKind.VIDEO) {
                            Box(
                                modifier = Modifier
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.55f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = remember {
                                        MiuixIcons.Symbol.Start.toImageVector(
                                            weight = SymbolWeights.Light,
                                            defaultSize = 12.dp,
                                        )
                                    },
                                    contentDescription = "播放",
                                    tint = Color.White,
                                    modifier = Modifier.size(12.dp),
                                )
                            }
                        }
                    } else {
                        // 无缩略图 / 加载失败 / 非媒体文件：显示按格式区分的图标。
                        //
                        // 用 `painterResource` 而非 `ImageVector`：这些是从素材库
                        // 还原的 vector drawable，直接交给 Compose 绘制即可，
                        // 不需要转成 ImageVector（省一次解析）。
                        Icon(
                            painter = painterResource(fallbackIcon),
                            contentDescription = task.sourceName,
                            tint = Color.White,
                            modifier = Modifier.size(26.dp),
                        )
                    }
                }
            },
            // 右：与下载页同款的胶囊按钮
            endActions = if (primaryAction != null) {
                {
                    TextButton(
                        text = primaryAction.first,
                        onClick = primaryAction.second,
                        // 与下载页完全一致：取 `ButtonDefaults` 的标准值，
                        // 统一用次要色（浅底 + 同色系文字）
                        minWidth = ButtonDefaults.MinWidth,
                        minHeight = ButtonDefaults.MinHeight,
                        cornerRadius = ButtonDefaults.CornerRadius,
                        colors = ButtonDefaults.textButtonColors(),
                    )
                }
            } else {
                null
            },
            insideMargin = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        ) {
            // 文件名：单行 + 中间省略（与下载页完全一致）
            Text(
                text = task.sourceName,
                fontSize = MiuixTheme.textStyles.body1.fontSize,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
            Spacer(Modifier.height(3.dp))

            // 大小 · 时间 / 进度（与下载页同款 `buildString` + ` | ` 分隔）
            Text(
                text = buildString {
                    if (task.sourceSize > 0) append(Formats.bytes(task.sourceSize))
                    when {
                        isFinished && task.finishedAt > 0 -> {
                            if (isNotEmpty()) append(" | ")
                            append(Formats.timestamp(task.finishedAt))
                        }
                        isActive -> {
                            if (isNotEmpty()) append(" | ")
                            append("${task.progress}%")
                        }
                        status == DownloadStatus.FAILED -> {
                            if (isNotEmpty()) append(" | ")
                            append("失败")
                        }
                    }
                },
                fontSize = MiuixTheme.textStyles.footnote2.fontSize,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            // 进度条：只在进行中显示（6dp，与下载页 `ProgressBarHeight` 一致）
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


// ---------------------------------------------------------------- 类型色

/**
 * 转换记录左侧方块的类型色。
 *
 * 用固定色而非主题色：它们是**内容类型**的语义标识，不该随主题/Monet 变化
 * （否则同一份记录在切换主题后换了颜色，识别价值就没了）。
 */
private val RecordVideoColor = Color(0xFF7C6BF0)
private val RecordAudioColor = Color(0xFFE84A4A)
private val RecordImageColor = Color(0xFF2FA8A0)
private val RecordDocColor = Color(0xFF6B7280)

/** 记录组首/尾行的圆角（与 `CardDefaults.CornerRadius` 一致）。 */
private val RecordCornerRadius = 16.dp

/**
 * 从 MIME + 扩展名推断源文件的媒体大类。
 *
 * 记录卡片只有 `sourceMime` / `sourceName` 两个字段（`ConvertTaskEntity` 没存 kind），
 * 所以这里现场推断一次。规则与 `FormatKind.fromMime` / `fromExtension` 一致：
 * **MIME 优先，扩展名兜底** —— SAF 常返回 `application/octet-stream`，
 * 只靠 MIME 会把视频判成未知、导致缩略图不显示。
 */
private fun sourceKindOf(mime: String?, name: String): FormatKind {
    val byMime = FormatKind.fromMime(mime)
    if (byMime != FormatKind.UNKNOWN) return byMime
    return FormatKind.fromExtension(name.substringAfterLast('.', ""))
}

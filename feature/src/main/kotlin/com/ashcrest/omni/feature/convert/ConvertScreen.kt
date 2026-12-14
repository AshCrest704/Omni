package com.ashcrest.omni.feature.convert

import androidx.activity.result.PickVisualMediaRequest
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import top.yukonga.miuix.kmp.icon.symbol.Image
import top.yukonga.miuix.kmp.icon.symbol.Video
import top.yukonga.miuix.kmp.icon.symbol.File
import com.ashcrest.omni.core.system.picker.VendorGalleryPickContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import android.net.Uri
import android.widget.VideoView
import coil3.compose.AsyncImage
import top.yukonga.miuix.kmp.icon.symbol.Pause
import top.yukonga.miuix.kmp.icon.symbol.Play
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ashcrest.omni.core.common.text.Formats
import com.ashcrest.omni.core.converter.FormatKind
import com.ashcrest.omni.core.converter.TargetFormat
import com.ashcrest.omni.core.database.ConvertTaskEntity
import com.ashcrest.omni.core.database.DownloadStatus
import com.ashcrest.omni.core.ui.component.CompactTag
import com.ashcrest.omni.core.ui.component.GroupGutter
import com.ashcrest.omni.core.ui.component.PageBottomSpacer
import com.ashcrest.omni.core.ui.component.overScrollVertical
import com.ashcrest.omni.core.ui.component.rememberAllowProgressiveBlur
import com.ashcrest.omni.core.ui.component.rememberIsContentScrolled
import com.ashcrest.omni.core.ui.component.LocalTopAppBarCenterObstructionStart
import com.ashcrest.omni.core.ui.component.LocalTopAppBarTitleAlpha
import com.ashcrest.omni.core.ui.component.topBarStartInset
import com.ashcrest.omni.core.ui.component.rememberTopAppBarExpandable
import com.ashcrest.omni.core.ui.component.rememberSidebarStartInset
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ListView
import top.yukonga.miuix.kmp.icon.symbol.Settings
import top.yukonga.miuix.kmp.preference.RadioButtonPreference
import top.yukonga.miuix.kmp.symbol.SymbolWeights
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

/**
 * 转格式页。
 *
 * ## 布局
 *
 * 1. 源文件选择卡片（SAF 文件选择器）
 * 2. 目标格式选择（**只列当前源文件真正能转到的目标**）
 * 3. 转换按钮
 * 4. 转换任务列表
 *
 * ## 格式识别（核心行为）
 *
 * 过滤逻辑全部收敛到 [ConvertViewModel.targetsFor]：
 * 大类必须匹配 + 视频源额外允许提取音轨 + 排除自我转换。
 * 因此上传 mp4 **绝不会**看到 PDF，上传 jpg 只会看到 JPG/PNG/WebP/PDF。
 *
 * ## 能力说明必须显式呈现
 *
 * 本项目不打包 GPL 版 FFmpeg，转换能力有明确边界。
 * 页面上必须如实说明「视频只能换容器 / 走硬件编码」，
 * 否则用户会认为功能残缺而不是技术取舍。
 */
@Composable
fun ConvertScreen(
    contentPadding: PaddingValues,
    blurEnabled: Boolean,
    onOpenRecords: () -> Unit,
    viewModel: ConvertViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // `PaddingValues` 的 start/end 要按布局方向解算（RTL 下互换）
    val layoutDirection = LocalLayoutDirection.current
    // 宽屏侧边栏让位宽度。窄屏 / 非 MainShell 场景下 LocalSidebarStartInset
    // 的默认值是 `{ 0.dp }`，这里恒为 0，等于空操作。
    val sidebarStartInset = rememberSidebarStartInset()

    val backdrop = rememberLayerBackdrop(backgroundColor = MiuixTheme.colorScheme.surface)
    val scrollBehavior = MiuixScrollBehavior()

    // 「滚动后才浮起」：Mishka 同款阈值（`contentOffset < -1f` / `overscrollOffset < -1f`）
    // + **粘滞**语义 —— 向上过滚触发后记住状态，松手回弹不归零。
    // 未选文件时内容不足一屏，上一版靠 `overscrollOffset != 0f` 只能在过滚瞬间闪一下，
    // 现在上滑一次就稳定保持。判定由 snapshotFlow 驱动，滚动不逐帧重组整页。
    val isContentScrolled = rememberIsContentScrolled(scrollBehavior)

    // 小窗 / 分屏**不再关闭**渐进式模糊：上一轮的多窗口门控是误判，
    // 只剩「窗口高度 < 200dp 的极端小窗」一档兜底降级（见 rememberAllowProgressiveBlur）。
    val allowProgressiveBlur = rememberAllowProgressiveBlur()

    // ---- 三个独立的选择入口 ----
    //
    // **图片 / 视频走厂商原生图库选择器**（[VendorGalleryPickContract]），
    // 不是官方的 `PickVisualMedia`：
    //
    // 官方 Photo Picker（`MediaStore.ACTION_PICK_IMAGES`）在小米等机型上会调到
    // `com.android.photopicker.hyper.HyperMainActivity` —— 那是系统 Photo Picker 的壳，
    // 只有「照片 / 相册」两个扁平分类，**不显示厂商图库的自建相册**
    // （相机胶卷、截图、微信保存、用户自建相册等）。
    //
    // 所以优先调 `com.miui.gallery.picker.PickGalleryActivity` 这类原生图库 Activity，
    // 找不到再按 OPPO / vivo / 荣耀 / 华为的顺序试，全部失败才退回官方 Photo Picker。
    // 权限语义一致：`ACTION_PICK` 同样是「按项授权」，不是整个相册目录。
    //
    // **文件走 `OpenDocument`**：任意文档类型（含 .mkv / .flac 等相册不索引的格式）
    // 只能通过 SAF 文挡选择器拿，图库选择器不支持。
    val imagePicker = rememberLauncherForActivityResult(
        contract = VendorGalleryPickContract("image/*"),
    ) { uri ->
        if (uri != null) {
            // Photo Picker 返回的 URI 自带读权限，但**不保证**跨进程重启有效；
            // 能持久化就持久化，失败也不影响本次会话使用。
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            viewModel.onSourcePicked(context, uri)
        }
    }

    val videoPicker = rememberLauncherForActivityResult(
        contract = VendorGalleryPickContract("video/*"),
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            viewModel.onSourcePicked(context, uri)
        }
    }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            viewModel.onSourcePicked(context, uri)
        }
    }

    // 统一的「选一个」入口：三类各自启动对应的系统选择器
    val launchPicker: (SourceKind) -> Unit = { kind ->
        when (kind) {
            SourceKind.IMAGE -> imagePicker.launch(Unit)
            SourceKind.VIDEO -> videoPicker.launch(Unit)
            SourceKind.FILE -> filePicker.launch(arrayOf("*/*"))
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MiuixTheme.colorScheme.surface,
        topBar = {
            GlassTopAppBar(
                // 标题从「转格式」改成「转换格式」（用户要求，与页面语义更完整）
                title = "转换格式",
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
                // 判定来自 rememberIsContentScrolled（Mishka 阈值 + 粘滞），
                // 避免内容不足一屏（canScrollBackward 恒 false）时按钮没有玻璃底。
                isContentScrolled = isContentScrolled,
                actions = {
                    // 右上角：进入「转换记录」二级页。
                    //
                    // 原来这里是「转换设置」入口（那个二级页已删除，输出位置移到了
                    // 设置主页）。记录本来是页面底部的一张卡片，现在独立成二级页 ——
                    // 逻辑与布局对齐下载页（同样的卡片 UI、同样的 TopLayer 宿主）。
                    GlassIconButton(onClick = onOpenRecords) {
                        Icon(
                            imageVector = remember {
                                MiuixIcons.Symbol.ListView.toImageVector(defaultSize = 28.dp)
                            },
                            contentDescription = "转换记录",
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
                .layerBackdrop(backdrop)
                .scrollEndHaptic()
                .overScrollVertical(scrollBehavior)
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = PaddingValues(
                top = innerPadding.calculateTopPadding(),
                bottom = contentPadding.calculateBottomPadding(),
                // 横屏缺口 / 侧边导航栏：Scaffold 的 contentWindowInsets 已包含
                // displayCutout 并 exclude 掉祖先消费过的部分，start/end 直接用即可。
                // 之前只取 top/bottom，横屏时内容会压到挖孔下。
                start = innerPadding.calculateStartPadding(layoutDirection) + sidebarStartInset,
                end = innerPadding.calculateEndPadding(layoutDirection),
            ),
        ) {
            // ---- 源文件 ----
            item(key = "source") {
                SmallTitle(text = "源文件")
                SourceCard(
                    source = state.source,
                    onPick = launchPicker,
                )
            }

            // ---- 目标格式 ----
            if (state.availableTargets.isNotEmpty()) {
                item(key = "targets_title") {
                    SmallTitle(text = "目标格式（${state.availableTargets.size}）")
                }

                item(key = "targets") {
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
            } else if (state.source != null) {
                // 选了文件但一个目标都没有：如实告知，不给空列表
                item(key = "no_target") {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = GroupGutter)
                            .padding(bottom = GroupGutter),
                        cornerRadius = CardDefaults.CornerRadius,
                    ) {
                        BasicComponent(
                            title = "暂无可转换的目标格式",
                            summary = "该文件类型（${state.source?.kind?.safeLabel}）" +
                                "当前没有可用的输出格式",
                        )
                    }
                }
            }

            // ---- 能力说明 ----
            item(key = "capability") {
                SmallTitle(text = "关于转换能力")
                CapabilityCard()
            }

            // ---- 转换记录已移到独立二级页（`ConvertRecordsScreen`）----
            //
            // 原来这里有一张「转换记录（N）」卡片 + 列表 + 清理按钮，
            // 把转换页撑得很长，而且和「选文件 → 转格式」这个主流程混在一起。
            //
            // 现在独立成二级页，逻辑与布局对齐下载页（同样的卡片 UI、
            // 同样通过右上角按钮进入）。转移入口在顶栏 `actions`。

            item(key = "bottom") { PageBottomSpacer() }
        }
    }
}

/**
 * 源文件卡片。
 *
 * ## 三个独立入口
 *
 * 图片 / 视频 / 文件分成三个按钮，因为它们的**系统选择器不同**：
 * - 图片、视频走 `PickVisualMedia` → 小米 / OPPO / vivo / 荣耀的**相册安全访问控件**
 *   （用户只授予选中媒体的读权限，不是整个相册目录）
 * - 文件走 `OpenDocument` → SAF 文档选择器（相册不索引 .mkv / .flac 等格式）
 *
 * 合并成一个「选择文件」按钮的话，用户既拿不到相册的受控授权体验，
 * 也无法直接选到相册里的照片。
 */
@Composable
private fun SourceCard(
    source: ConvertViewModel.SourceFile?,
    onPick: (SourceKind) -> Unit,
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
                Spacer(Modifier.height(12.dp))
                // 三个入口并排：图标 + 文字，等宽
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SourceKind.entries.forEach { kind ->
                        Button(
                            onClick = { onPick(kind) },
                            colors = ButtonDefaults.buttonColors(),
                            modifier = Modifier.weight(1f),
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(
                                    // 粗细统一：与底栏、顶栏图标一致用 `SymbolWeights.Regular`（330）。
                                    // 不指定时各符号走自带的 `defaultWeight`，图片/视频/文件并排
                                    // 看就会有粗有细（用户反馈的「粗细不一致」）。
                                    imageVector = remember(kind) {
                                        kind.icon.toImageVector(
                                            weight = SymbolWeights.Regular,
                                            defaultSize = 24.dp,
                                        )
                                    },
                                    contentDescription = null,
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = kind.label,
                                    style = MiuixTheme.textStyles.footnote2,
                                )
                            }
                        }
                    }
                }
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

                // ---- 媒体预览 ----
                //
                // 用户要求：选了图片要看到图片内容、选了视频要能播放。
                //
                // 按 `FormatKind` 分流：
                // - `IMAGE` → Coil 加载原图（`AsyncImage`），固定 16:9 裁切
                // - `VIDEO` → `VideoView`（Android 原生）+ Miuix 风格的外框，
                //   带播放/暂停控件
                // - `AUDIO` / `UNKNOWN` → 不显示预览（音频没有画面，硬塞封面
                //   反而误导；未知类型更不该猜）
                //
                // 「文件」入口选到图片/视频时，`SourceFile.kind` 会按 MIME + 扩展名
                // 正确判定，所以走的是同一套预览逻辑 —— 不需要额外的分支。
                if (source.kind == FormatKind.IMAGE || source.kind == FormatKind.VIDEO) {
                    Spacer(Modifier.height(12.dp))
                    MediaPreview(
                        source = source,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(200.dp),
                    )
                }

                Spacer(Modifier.height(12.dp))
                // 已选文件后，三个入口变成「重新选择」的一排
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SourceKind.entries.forEach { kind ->
                        Button(
                            onClick = { onPick(kind) },
                            colors = ButtonDefaults.buttonColors(),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                text = kind.label,
                                style = MiuixTheme.textStyles.button,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 源文件的三种类型。
 *
 * 决定用哪个系统选择器（见 [SourceCard] 注释），也是按钮的显示文案。
 */
private enum class SourceKind(
    val label: String,
    val icon: VariableSymbol,
) {
    IMAGE("图片", MiuixIcons.Symbol.Image),
    VIDEO("视频", MiuixIcons.Symbol.Video),
    FILE("文件", MiuixIcons.Symbol.File),
}

/**
 * 目标格式卡片。
 *
 * 每行用 `RadioButtonPreference`：选中态、右侧圆点、点击反馈全部由 Miuix 提供，
 * 不再自绘「文字 + 已选/选择按钮」的行。
 */
@Composable
private fun TargetCard(
    targets: List<TargetFormat>,
    selected: TargetFormat?,
    onSelect: (TargetFormat) -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = GroupGutter)
            .padding(bottom = GroupGutter),
        cornerRadius = CardDefaults.CornerRadius,
    ) {
        targets.forEach { target ->
            RadioButtonPreference(
                title = target.label,
                summary = target.engine.label,
                selected = target == selected,
                onClick = { onSelect(target) },
            )
        }
    }
}

/**
 * 能力说明卡片。
 *
 * 用 `BasicComponent` 承载每条「能力 → 说明」，
 * 不再自绘 `CapabilityLine`（标题 + 说明的两段文本块）。
 */
@Composable
private fun CapabilityCard() {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = GroupGutter)
            .padding(bottom = GroupGutter),
        cornerRadius = CardDefaults.CornerRadius,
    ) {
        BasicComponent(
            title = "容器重封装",
            summary = "MP4 / MKV / TS 互转、提取音轨，不重编码，秒级完成且画质无损",
        )
        BasicComponent(
            title = "全格式转码",
            summary = "MP4 / MKV / MOV / WebM / TS / GIF / 动态 WebP，由 FFmpeg 驱动",
        )
        BasicComponent(
            title = "音频转换",
            summary = "MP3 / M4A / AAC / FLAC / WAV / OGG / OPUS 互转",
        )
        BasicComponent(
            title = "图片处理",
            summary = "JPG / PNG / WebP 互转，支持缩放与透明通道处理",
        )
        BasicComponent(
            title = "引擎",
            summary = "FFmpeg（LGPL-3.0）+ Android 硬件编解码。" +
                "H.264/H.265 编码走设备硬件路径，速度约为软件编码的 5~20 倍。",
        )
    }
}

/** 转换任务卡片 */
@Composable
private fun ConvertTaskCard(
    task: ConvertTaskEntity,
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

/** 源类型标签兜底：UNKNOWN 时也要能显示 */
private val FormatKind.safeLabel: String
    get() = if (this == FormatKind.UNKNOWN) "未知类型" else label

/**
 * 源文件媒体预览。
 *
 * ## 为什么图片和视频用两套实现
 *
 * - **图片**：Coil 的 `AsyncImage` 直接解码成 `ImageBitmap`，是 Compose 原生绘制，
 *   不需要平台视图，缩放/圆角/裁剪全部走 `Modifier`。
 * - **视频**：Compose 没有内置播放器，必须用平台视图。这里用
 *   `AndroidView` 包 `VideoView` —— 它是 framework 自带实现，零额外依赖，
 *   支持 `setVideoURI` + `start/pause` + `seekTo`，足够做「选中后预览」。
 *
 * 两者都裁成 16:9 圆角块，视觉上连续。
 *
 * ## 为什么不用 ExoPlayer / Media3
 *
 * 转换页只需要「确认选对了文件」这一个用途，不需要精确帧控、字幕、码率切换。
 * 为一个预览引入 Media3（约 1.5MB）不划算，`VideoView` 已经够用。
 */
@Composable
private fun MediaPreview(
    source: ConvertViewModel.SourceFile,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(MiuixTheme.colorScheme.surfaceContainer),
        contentAlignment = Alignment.Center,
    ) {
        when (source.kind) {
            FormatKind.IMAGE -> {
                AsyncImage(
                    model = source.uri,
                    contentDescription = source.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            FormatKind.VIDEO -> {
                VideoPreview(uri = source.uri, modifier = Modifier.fillMaxSize())
            }

            else -> Unit
        }
    }
}

/**
 * 视频预览：`VideoView` + 播放/暂停覆盖按钮。
 *
 * ## 播放器状态为什么要自己维护
 *
 * `VideoView` 是平台视图，它的 `isPlaying` 变化不会通知 Compose。
 * 这里用 `remember { mutableStateOf(false) }` 手动镜像播放状态，
 * 并在 `setOnPreparedListener` / `setOnCompletionListener` 里同步 ——
 * 否则按钮图标会与实际状态脱节（点了暂停图标还显示「暂停」）。
 *
 * ## 为什么不自动播放
 *
 * 自动播放会在用户滚动列表 / 切 Tab 时突然出声，体验很差。
 * 首次进入只显示首帧 + 播放按钮，由用户主动点。
 */
@Composable
private fun VideoPreview(
    uri: String,
    modifier: Modifier = Modifier,
) {
    // 持有 VideoView 引用：播放控制需要它，但 `AndroidView` 的 factory
    // 只在首次组合时调用一次，不能从里面读出来用。
    var videoView by remember(uri) { mutableStateOf<VideoView?>(null) }
    var isPlaying by remember(uri) { mutableStateOf(false) }

    Box(modifier = modifier) {
        AndroidView(
            factory = { ctx ->
                VideoView(ctx).apply {
                    setVideoURI(Uri.parse(uri))
                    // 首帧就绪后暂停在起始位置：给出「这是视频」的视觉线索
                    setOnPreparedListener { mp ->
                        mp.isLooping = false
                        seekTo(1)
                    }
                    setOnCompletionListener { isPlaying = false }
                    videoView = this
                }
            },
            modifier = Modifier.fillMaxSize(),
            onRelease = { view ->
                view.stopPlayback()
                videoView = null
            },
        )

        // 播放/暂停覆盖按钮：半透明底 + Miuix 图标，保证在任意画面上可读
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.45f))
                .clickable {
                    val player = videoView ?: return@clickable
                    if (isPlaying) {
                        player.pause()
                        isPlaying = false
                    } else {
                        player.start()
                        isPlaying = true
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = remember(isPlaying) {
                    (if (isPlaying) MiuixIcons.Symbol.Pause else MiuixIcons.Symbol.Play)
                        .toImageVector(defaultSize = 28.dp)
                },
                contentDescription = if (isPlaying) "暂停" else "播放",
                tint = Color.White,
                modifier = Modifier.size(28.dp),
            )
        }
    }
}

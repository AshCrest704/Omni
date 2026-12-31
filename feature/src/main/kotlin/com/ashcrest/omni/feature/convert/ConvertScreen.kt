package com.ashcrest.omni.feature.convert

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import top.yukonga.miuix.kmp.preference.CheckboxPreference
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.expandVertically
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.togetherWith
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ashcrest.omni.core.common.result.ignoreFailure
import com.ashcrest.omni.core.common.text.Formats
import com.ashcrest.omni.core.converter.FormatKind
import com.ashcrest.omni.core.system.picker.VendorGalleryMultiPickContract
import com.ashcrest.omni.core.ui.component.CompactTag
import com.ashcrest.omni.core.ui.component.TopBarIconButton
import com.ashcrest.omni.core.ui.component.GroupGutter
import com.ashcrest.omni.core.ui.component.LocalTopAppBarCenterObstructionStart
import com.ashcrest.omni.core.ui.component.LocalTopAppBarTitleAlpha
import com.ashcrest.omni.core.ui.component.PageBottomSpacer
import com.ashcrest.omni.core.ui.component.MediaThumbnail
import com.ashcrest.omni.core.ui.component.overScrollVertical
import com.ashcrest.omni.core.ui.component.rememberAllowProgressiveBlur
import com.ashcrest.omni.core.ui.component.rememberIsContentScrolled
import com.ashcrest.omni.core.ui.component.rememberSidebarStartInset
import com.ashcrest.omni.core.ui.component.rememberTopAppBarExpandable
import com.ashcrest.omni.core.ui.component.topBarStartInset
import com.ashcrest.omni.core.ui.component.pageTopPadding
import com.ashcrest.omni.core.ui.icon.FileFormatIcons
import com.ashcrest.omni.core.ui.util.openWithSystem
import com.ashcrest.omni.feature.settings.DropdownPopup
import com.ashcrest.omni.feature.settings.DropdownSettingRow
import com.ashcrest.omni.feature.settings.rememberDropdownState
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.File
import top.yukonga.miuix.kmp.icon.symbol.Image
import top.yukonga.miuix.kmp.icon.symbol.Video
import top.yukonga.miuix.kmp.icon.symbol.ViewWatchOnWrist
import top.yukonga.miuix.kmp.symbol.SymbolWeights
import top.yukonga.miuix.kmp.symbol.VariableSymbol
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
 * 大类必须匹配 + 视频源额外允许提取音轨 + 文档源按扩展名给出子集 + 排除自我转换。
 * 因此上传 mp4 **绝不会**看到 PDF；上传 jpg 只会看到同族图片目标与 PDF；
 * 数据 / 字幕 / 压缩包 / 字体只在大类内部互转。
 *
 * ## 能力说明必须显式呈现
 *
 * 本项目不打包 GPL 版 FFmpeg，H.264/H.265 只能走硬件编码。
 * 「关于转换能力」卡片必须按引擎实际支持如实列出各类可转换格式，
 * 避免用户把技术取舍误认为功能残缺。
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
    val listState = rememberLazyListState()

    // 目标格式下拉的锚点状态（复用设置页那套 DropdownState）
    val targetDropdown = rememberDropdownState()

    // 「滚动后才浮起」：阈值（`contentOffset < -1f` / `overscrollOffset < -1f`）
    // + **粘滞**语义 —— 向上过滚触发后记住状态，松手回弹不归零。
    // 未选文件时内容不足一屏，上一版靠 `overscrollOffset != 0f` 只能在过滚瞬间闪一下，
    // 现在上滑一次就稳定保持。判定由 snapshotFlow 驱动，滚动不逐帧重组整页。
    val isContentScrolled = rememberIsContentScrolled(scrollBehavior, listState)

    // 小窗 / 分屏**不再关闭**渐进式模糊：上一轮的多窗口门控是误判，
    // 只剩「窗口高度 < 200dp 的极端小窗」一档兜底降级（见 rememberAllowProgressiveBlur）。
    val allowProgressiveBlur = rememberAllowProgressiveBlur()

    // 文件选择提示（例如「已忽略 N 个不同类型的文件」）
    LaunchedEffect(state.noticeToken, state.notice) {
        val notice = state.notice
        if (notice != null) {
            Toast.makeText(context, notice, Toast.LENGTH_SHORT).show()
            viewModel.clearNotice()
        }
    }

    // ---- 转换完成提示（系统 Toast）----
    //
    // ## 为什么不能比较「完成数量」
    //
    // `state.tasks` 首次组合时是空列表（DAO Flow 异步加载），
    // 随后加载出历史记录 —— 数量从 0 变 N，会被误判成「有任务完成」，
    // 首次切到本页就弹「转换完成」。
    //
    // 改为**按任务 key 追踪状态**：
    // - 首次看到某 key → 只记录它的状态，不提示；
    // - 已见过的 key 从「非完成」变成「完成」→ 说明它是在本页停留期间完成的 → 提示。
    val seenStatus = remember { mutableStateMapOf<String, String>() }
    LaunchedEffect(state.tasks) {
        var newlyCompleted = 0
        for (task in state.tasks) {
            val prev = seenStatus[task.taskKey]
            if (prev != null && prev != "COMPLETED" && task.status == "COMPLETED") {
                newlyCompleted++
            }
            seenStatus[task.taskKey] = task.status
        }
        if (newlyCompleted > 0) {
            Toast.makeText(context, "转换完成", Toast.LENGTH_SHORT).show()
        }
    }

    // ---- 三个独立的选择入口 ----
    //
    // **图片 / 视频走厂商原生图库选择器**（[VendorGalleryPickContract]），
    // 不是官方的 `PickVisualMedia`：
    //
    // 官方 Photo Picker（`MediaStore.ACTION_PICK_IMAGES`）在小米等机型上会调到
    // `com.android.photopicker.hyper.HyperMainActivity` —— 那是系统 Photo Picker 的壳，
    // 只有「照片 / 相册」两个扁平分类，**不显示厂商图库的自建相册**
    // 。
    //
    // 所以优先调 `com.miui.gallery.picker.PickGalleryActivity` 这类原生图库 Activity，
    // 找不到再按 OPPO / vivo / 荣耀 / 华为的顺序试，全部失败才退回官方 Photo Picker。
    // 权限语义一致：`ACTION_PICK` 同样是「按项授权」，不是整个相册目录。
    //
    // **文件走 `OpenDocument`**：任意文档类型（含 .mkv / .flac 等相册不索引的格式）
    // 只能通过 SAF 文挡选择器拿，图库选择器不支持。
    val imagePicker = rememberLauncherForActivityResult(
        contract = VendorGalleryMultiPickContract("image/*"),
    ) { uris ->
        if (uris.isNotEmpty()) {
            uris.forEach { uri ->
                // Photo Picker 返回的 URI 自带读权限，但不保证跨进程重启有效；
                // 能持久化就持久化，失败也不影响本次会话使用。
                ignoreFailure {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                }
            }
            if (viewModel.state.value.sources.isEmpty()) {
                viewModel.onSourcesPicked(context, uris)
            } else {
                viewModel.onSourcesAppended(context, uris)
            }
        }
    }

    val videoPicker = rememberLauncherForActivityResult(
        contract = VendorGalleryMultiPickContract("video/*"),
    ) { uris ->
        if (uris.isNotEmpty()) {
            uris.forEach { uri ->
                ignoreFailure {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                }
            }
            if (viewModel.state.value.sources.isEmpty()) {
                viewModel.onSourcesPicked(context, uris)
            } else {
                viewModel.onSourcesAppended(context, uris)
            }
        }
    }

    // 文件：SAF 多选（OpenMultipleDocuments 返回 List<Uri>）
    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            uris.forEach { uri ->
                ignoreFailure {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                }
            }
            if (viewModel.state.value.sources.isEmpty()) {
                viewModel.onSourcesPicked(context, uris)
            } else {
                viewModel.onSourcesAppended(context, uris)
            }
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
                // 标题从「转格式」改成「转换格式」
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
                // 收起侧栏后标题淡出：此时整条内容横贯屏幕，标题多余
                titleAlpha = LocalTopAppBarTitleAlpha.current,
                backdrop = if (blurEnabled) backdrop else null,
                scrollBehavior = scrollBehavior,
                // 玻璃按钮「滚动后浮起」：此参数只驱动按钮材质进度，**不门控** backdrop 采样。
                // 判定来自 rememberIsContentScrolled（阈值 + 粘滞），
                // 避免内容不足一屏（canScrollBackward 恒 false）时按钮没有玻璃底。
                isContentScrolled = isContentScrolled,
                actions = {
                    // 右上角：进入「转换记录」二级页。
                    //
                    // 原来这里是「转换设置」入口（那个二级页已删除，输出位置移到了
                    // 设置主页）。记录本来是页面底部的一张卡片，现在独立成二级页 ——
                    // 逻辑与布局对齐下载页（同样的卡片 UI、同样的 TopLayer 宿主）。
                    TopBarIconButton(
                    icon = remember {
                                MiuixIcons.Symbol.ViewWatchOnWrist.toImageVector(defaultSize = 28.dp)
                            },
                    contentDescription = "转换记录",
                    onClick = onOpenRecords,
                )
                },
            )
        },
    ) { innerPadding ->
        // Box 只为承载下拉浮层（DropdownPopup 是 BoxScope）：
        // 它内部会自己提交到 TopLayer，所以这里只是个 BoxScope 宿主。
        Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .layerBackdrop(backdrop)
                .scrollEndHaptic()
                .overScrollVertical(scrollBehavior)
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            // 与 overScrollVertical 配套：关掉 Compose 默认过滚，避免两套效果叠加
            overscrollEffect = null,
            contentPadding = PaddingValues(
                // 首张卡片与顶栏之间留 12.dp（Miuix 卡片外部间距规范）
                top = pageTopPadding(innerPadding),
                bottom = contentPadding.calculateBottomPadding(),
                // 横屏缺口 / 侧边导航栏：Scaffold 的 contentWindowInsets 已包含
                // displayCutout 并 exclude 掉祖先消费过的部分，start/end 直接用即可。
                // 之前只取 top/bottom，横屏时内容会压到挖孔下。
                start = innerPadding.calculateStartPadding(layoutDirection) + sidebarStartInset,
                end = innerPadding.calculateEndPadding(layoutDirection),
            ),
        ) {
            // ---- 源文件 ----
            // 卡片头上的「源文件」小标题已按要求去掉
            item(key = "source") {
                SourceCard(
                    sources = state.sources,
                    onPick = launchPicker,
                    onAppend = {
                        state.sources.firstOrNull()?.kind?.let { kind ->
                            launchPicker(kind.toSourceKind())
                        }
                    },
                )
            }

            // ---- 目标格式：下拉选择----
            //
            // 收成一行「目标格式 → 当前值」，点开才展开选项（多格式时不占半屏）——
            // 与设置页的「下载位置」「转换格式后保存到」同一套交互
            // （`DropdownSettingRow` + `DropdownPopup`）。
            if (state.availableTargets.isNotEmpty()) {
                item(key = "targets") {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = GroupGutter)
                            .padding(bottom = GroupGutter),
                        cornerRadius = CardDefaults.CornerRadius,
                    ) {
                        DropdownSettingRow(
                            title = "目标格式",
                            value = state.selectedTarget?.label ?: "未选择",
                            summary = "共 ${state.availableTargets.size} 种可选",
                            state = targetDropdown,
                        )
                    }
                }

                // 可合并的目标（如多张图片 → 同一个 PDF）：目标格式下面多一张勾选卡片，
                // 展开/收起带动画（AnimatedVisibility 的竖向 expand/shrink + 淡入淡出）。
                item(key = "merge") {
                    AnimatedVisibility(
                        visible = state.supportsMerge,
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically(),
                    ) {
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = GroupGutter)
                                .padding(bottom = GroupGutter),
                            cornerRadius = CardDefaults.CornerRadius,
                        ) {
                            CheckboxPreference(
                                title = "合并为一个文件",
                                summary = "将 ${state.sources.size} 张图片合并成一个 PDF 文档",
                                checked = state.mergeEnabled,
                                onCheckedChange = { viewModel.setMergeEnabled(it) },
                            )
                        }
                    }
                }

                // 无损优先：不牺牲画质/音质的前提下避免二次有损编码。
                item(key = "lossless") {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = GroupGutter)
                            .padding(bottom = GroupGutter),
                        cornerRadius = CardDefaults.CornerRadius,
                    ) {
                        CheckboxPreference(
                            title = "无损优先",
                            summary = "优先 remux / 无损编码，避免不必要的二次压缩",
                            checked = state.losslessEnabled,
                            onCheckedChange = viewModel::setLosslessEnabled,
                        )
                    }
                }

                // 「开始转换」主按钮。
                //
                // 注意：这一段曾因重构被误删（只留了选择、没有动作），
                // 页面因此变成「选了格式但无法提交」。保持原有语义：
                // 未选目标时禁用（`enabled` 由 `selectedTarget != null` 决定）。
                item(key = "start") {
                    Button(
                        onClick = {
                            viewModel.startConvert()
                            // 提交反馈：用系统 Toast。
                            // 转换是后台任务，页面不会立刻出现结果，没有这句提示
                            // 用户会以为「点了没反应」。
                            val count = state.sources.size
                            Toast.makeText(
                                context,
                                if (count > 1) "已开始转换 $count 个文件" else "已开始转换",
                                Toast.LENGTH_SHORT,
                            ).show()
                        },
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
            } else if (state.sources.isNotEmpty()) {
                // 选了文件但一个目标都没有：如实告知，并针对文档类型给出具体原因
                //
                // 文档页已接入 Engine.DOC，这条分支只会命中尚未支持转换的文档
                // （旧版 doc / xls / ppt 等二进制 Office 格式），不是「识别失败」。
                item(key = "no_target") {
                    val kind = state.sources.firstOrNull()?.kind
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = GroupGutter)
                            .padding(bottom = GroupGutter),
                        cornerRadius = CardDefaults.CornerRadius,
                    ) {
                        BasicComponent(
                            title = if (kind == FormatKind.DOCUMENT) {
                                "该文档类型暂不支持转换"
                            } else {
                                "暂无可转换的目标格式"
                            },
                            summary = if (kind == FormatKind.DOCUMENT) {
                                "目前支持 PDF、TXT / Markdown / HTML 与 .docx / .xlsx / .pptx" +
                                    "（Office 仅提取文字），旧版 doc / xls / ppt 等格式暂不支持。"
                            } else {
                                "该文件类型（${kind?.safeLabel}）当前没有可用的输出格式"
                            },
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

            // 目标格式下拉（复用设置页的 DropdownPopup：内建 TopLayer + 触感）
            DropdownPopup(
                state = targetDropdown,
                backdrop = if (blurEnabled) backdrop else null,
                items = state.availableTargets.map { it.label },
                selectedIndex = state.availableTargets
                    .indexOfFirst { it == state.selectedTarget },
                onSelect = { index ->
                    state.availableTargets.getOrNull(index)?.let(viewModel::selectTarget)
                },
            )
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
 *
 * - 文件走 `OpenDocument` → SAF 文档选择器（相册不索引 .mkv / .flac 等格式）
 *
 * 合并成一个「选择文件」按钮的话，用户既拿不到相册的受控授权体验，
 * 也无法直接选到相册里的照片。
 */
@Composable
private fun SourceCard(
    sources: List<ConvertViewModel.SourceFile>,
    onPick: (SourceKind) -> Unit,
    onAppend: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(tween(220))
            .padding(horizontal = GroupGutter)
            // pageTopPadding 只给到顶栏高度；首张卡片的 12.dp 顶部间距由自己负责
            // （对齐 Miuix groupedCardItems 的 outerTopPadding = 12.dp）。
            .padding(top = GroupGutter)
            .padding(bottom = GroupGutter),
        cornerRadius = CardDefaults.CornerRadius,
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            if (sources.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "已选择 ${sources.size} 个文件",
                        style = MiuixTheme.textStyles.body1,
                        color = MiuixTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = onAppend,
                        colors = ButtonDefaults.buttonColors(),
                        cornerRadius = 999.dp,
                    ) {
                        Text(
                            text = "继续添加",
                            style = MiuixTheme.textStyles.button,
                        )
                    }
                }
            }
            AnimatedContent(
                targetState = sources.size,
                transitionSpec = {
                    (fadeIn(tween(220)) togetherWith fadeOut(tween(150)))
                        .using(SizeTransform(clip = false))
                },
                label = "sourceCardContent",
            ) { count ->
            Column(modifier = Modifier.fillMaxWidth()) {
            if (count == 0) {
                Text(
                    text = "选择一个或多个要转换的文件",
                    style = MiuixTheme.textStyles.body1,
                    // 用 onSurface 而不是 onSurfaceVariantSummary：
                    // 后者是「说明文字」级别的低对比度灰，作为主提示太暗淡。
                    color = MiuixTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "支持视频、音频、图片、文档、数据、字幕、压缩包与字体（同类型可多选）",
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
                                    // 看就会有粗有细。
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
                if (count == 1) {
                    // ---- 单选：缩略图 + 信息（与之前一致）----
                    val source = sources.first()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SourceThumbnail(
                            source = source,
                            modifier = Modifier.size(52.dp),
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = source.name,
                                fontSize = MiuixTheme.textStyles.body1.fontSize,
                                color = MiuixTheme.colorScheme.onBackground,
                                maxLines = 1,
                                overflow = TextOverflow.MiddleEllipsis,
                            )
                            Spacer(Modifier.height(3.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                CompactTag(text = source.kind.label)
                                if (source.size > 0) {
                                    CompactTag(text = Formats.bytes(source.size))
                                }
                            }
                        }
                    }
                } else {
                    // ---- 多选：汇总 + 逐文件行（同一种数据类型，一起转换）----
                    val totalSize = sources.sumOf { it.size }
                    Text(
                        text = buildString {
                            append(sources.first().kind.safeLabel)
                            if (totalSize > 0) append(" · 共 ${Formats.bytes(totalSize)}")
                        },
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    Spacer(Modifier.height(10.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        sources.forEach { source ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                SourceThumbnail(
                                    source = source,
                                    modifier = Modifier.size(44.dp),
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = source.name,
                                        fontSize = MiuixTheme.textStyles.body2.fontSize,
                                        color = MiuixTheme.colorScheme.onBackground,
                                        maxLines = 1,
                                        overflow = TextOverflow.MiddleEllipsis,
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        CompactTag(text = source.kind.label)
                                        if (source.size > 0) {
                                            CompactTag(text = Formats.bytes(source.size))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            }
            }

            if (sources.isNotEmpty()) {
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

private fun FormatKind.toSourceKind(): SourceKind = when (this) {
    FormatKind.IMAGE -> SourceKind.IMAGE
    FormatKind.VIDEO -> SourceKind.VIDEO
    else -> SourceKind.FILE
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
            title = "视频转换",
            summary = "MP4 / MKV / MOV / WebM / TS / MTS / AVI / FLV / WMV / M4V / 3GP / MPG / VOB / OGV / F4V / ASF / GIF / 动态 WebP 互转，可提取音轨",
        )
        BasicComponent(
            title = "音频转换",
            summary = "MP3 / M4A / M4B / AAC / FLAC / WAV / OGG / OPUS / AIFF / WMA / AMR / AC3 / MKA / AU / CAF / WavPack 互转",
        )
        BasicComponent(
            title = "图片转换",
            summary = "JPG / PNG / WebP / BMP / TIFF / HEIF / HEIC / AVIF / ICO / TGA / PPM / DDS 互转，支持转 PDF",
        )
        BasicComponent(
            title = "文档转换",
            summary = "PDF 转 PNG / JPG / TXT；TXT / Markdown / HTML 互转并导出 PDF；" +
                ".docx / .xlsx / .pptx 可提取文字并导出 TXT / PDF",
        )
        BasicComponent(
            title = "数据转换",
            summary = "JSON / JSON Lines / YAML / TOML / XML / CSV / TSV 互转",
        )
        BasicComponent(
            title = "字幕转换",
            summary = "SRT / WebVTT / ASS / LRC 互转，可导出纯文字稿",
        )
        BasicComponent(
            title = "压缩包转换",
            summary = "ZIP / TAR / TAR.GZ 互转（解压后重新打包），GZ 可解压转存；7z / RAR 等格式暂不支持",
        )
        BasicComponent(
            title = "字体转换",
            summary = "WOFF 与 TTF / OTF 无损互转；TTF ↔ OTF 需重建轮廓，暂不支持",
        )
    }
}

/** 源类型标签兜底：UNKNOWN 时也要能显示 */
private val FormatKind.safeLabel: String
    get() = if (this == FormatKind.UNKNOWN) "未知类型" else label

/**
 * 源文件缩略图（52dp 圆角方块）。
 *
 * ## 显示优先级
 *
 * 1. **图片** → Coil 加载原图
 * 2. **视频** → Coil 抽一帧（依赖 `coil-video` 的 `VideoFrameDecoder`）
 *    + 播放角标（`Start`，wght 250）
 * 3. **加载失败 / 无画面** → 按格式从素材库图标表取图
 *    （图片失败用 `Picture`、视频失败用 `Video`、其它按扩展名）
 *
 * ## 为什么要 `previewFailed` 状态
 *
 * `AsyncImage` 解码失败时不会自动消失 —— 它保持空白，用户看到的是
 * 一个没有任何内容的色块。这里在 `onError` 里翻转状态，
 * 下一帧换成格式图标，保证「永远有东西可看」。
 */
@Composable
private fun SourceThumbnail(
    source: ConvertViewModel.SourceFile,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val isMedia = source.kind == FormatKind.IMAGE || source.kind == FormatKind.VIDEO

    // 回退图标：**源扩展名专属图标优先**（`.pdf` → 素材库 `PDF.xml`），
    // 没有专属图标才按大类退 picture / video / music / unknown。
    //
    // 素材库图标是完整彩色设计（自带方块底 + 格式字样），
    // 显示时不能加 tint，否则字样被染成纯白轮廓、标识全丢。
    val fallbackIcon = remember(source.uri, source.kind, source.extension) {
        when {
            FileFormatIcons.has(source.extension) -> FileFormatIcons.forExtension(source.extension)
            source.kind == FormatKind.IMAGE -> FileFormatIcons.picture
            source.kind == FormatKind.VIDEO -> FileFormatIcons.video
            source.kind == FormatKind.AUDIO -> FileFormatIcons.music
            else -> FileFormatIcons.unknown
        }
    }

    MediaThumbnail(
        model = if (isMedia) source.uri else null,
        modifier = modifier,
        cornerRadius = 12.dp,
        contentDescription = source.name,
        placeholderColor = MiuixTheme.colorScheme.surfaceContainer,
        fallbackIcon = fallbackIcon,
        videoBadge = source.kind == FormatKind.VIDEO,
        // 所有格式的源文件都可以点击，用系统应用打开预览
        onClick = { openWithSystem(context, source.uri) },
    )
}

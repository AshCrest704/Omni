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
import com.ashcrest.omni.core.ui.util.openWithSystem
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import top.yukonga.miuix.kmp.icon.symbol.Start
import androidx.compose.ui.res.painterResource
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ashcrest.omni.core.ui.icon.FileFormatIcons
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import com.ashcrest.omni.core.ui.component.rememberAnimatedTopBarTitle
import top.yukonga.miuix.kmp.icon.symbol.Close1
import com.ashcrest.omni.core.ui.component.BackInterceptorHost
import com.ashcrest.omni.core.ui.component.TopBarStateContent
import com.ashcrest.omni.core.ui.component.GlassSelectionToolbar
import com.ashcrest.omni.core.ui.component.GlassToolbarRow
import com.ashcrest.omni.core.ui.component.ModalOverlayHost
import com.ashcrest.omni.core.ui.component.TopLayerHostScope
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextAlign
import top.yukonga.miuix.kmp.basic.Checkbox as MiuixCheckbox
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.glass.GlassFloatingToolbar
import top.yukonga.miuix.kmp.glass.GlassMotion
import top.yukonga.miuix.kmp.glass.GlassTopAppBarDefaults
import top.yukonga.miuix.kmp.icon.symbol.Delete
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.utils.PressFeedbackType

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import android.content.Intent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.togetherWith
import top.yukonga.miuix.kmp.icon.symbol.Share
import top.yukonga.miuix.kmp.icon.symbol.SelectAll
import top.yukonga.miuix.kmp.icon.symbol.Edit
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import com.ashcrest.omni.core.ui.component.RenameDialog
import coil3.compose.AsyncImage
import androidx.compose.ui.layout.ContentScale
import top.yukonga.miuix.kmp.anim.folmeSpring
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import kotlinx.coroutines.launch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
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
 * - 内容：`LazyColumn` + 与下载页相同的卡片 UI（封面位置放格式图标、单行省略标题、
 *   大小/时间那一行、进度条、右侧操作按钮）
 * - **没有 TabRow**（记录只有一种列表，不需要筛选）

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
    val listState = rememberLazyListState()
    val isContentScrolled = rememberIsContentScrolled(scrollBehavior, listState)
    val allowProgressiveBlur = rememberAllowProgressiveBlur()

    // ---- 多选（长按进入，与下载页同一套交互）----
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var selectionMode by remember { mutableStateOf(false) }
    val selectedKeys = remember { mutableStateMapOf<String, Boolean>() }
    var deleteDialogOpen by remember { mutableStateOf(false) }
    var deleteWithLocalFiles by remember { mutableStateOf(false) }
    // 重命名弹窗：目标 taskKey + 输入框状态
    var renameDialogOpen by remember { mutableStateOf(false) }
    var renameTaskKey by remember { mutableStateOf<String?>(null) }
    val renameTextState = rememberTextFieldState()

    fun outputNameOf(task: ConvertTaskEntity): String {
        if (task.outputName.isNotBlank()) return task.outputName
        val ext = TargetFormat.fromKey(task.targetFormat)?.extension
            ?: task.sourceName.substringAfterLast('.', "")
        return task.sourceName.substringBeforeLast('.', task.sourceName) + "." + ext
    }

    fun openRenameDialog() {
        val key = selectedKeys.keys.firstOrNull() ?: return
        val task = state.tasks.firstOrNull { it.taskKey == key } ?: return
        renameTaskKey = key
        renameTextState.setTextAndPlaceCursorAtEnd(outputNameOf(task))
        renameDialogOpen = true
    }

    fun exitSelection() {
        selectionMode = false
        selectedKeys.clear()
    }

    // 顶栏标题三态 + 淡出→换字→淡入过渡（与下载页同一套 helper）：
    // 多选态有选中项「已选择 X 项」，一项没选「请选择项目」，普通态「转换记录」。
    val titleTarget = when {
        !selectionMode -> "转换记录"
        selectedKeys.isEmpty() -> "请选择项目"
        else -> "已选择 ${selectedKeys.size} 项"
    }
    // 只有「进入/退出多选」时播标题过渡；多选态内数量变化直接替换文本，
// 否则每勾选一项标题都会淡出淡入地闪一下。
    val (animatedTitle, animatedTitleAlpha) =
        rememberAnimatedTopBarTitle(titleTarget, animateOn = selectionMode)

    // ---- 系统分享选中的**结果文件**----
    //
    // `outputUri` 是 MediaStore 的 `content://` uri，加
    // `FLAG_GRANT_READ_URI_PERMISSION` 后系统相册 / 文件管理器 /
    // 微信等接收方都能直接读取，无需 FileProvider。
    //
    // 单选走 `ACTION_SEND`（接收方按单文件处理），
    // 多选走 `ACTION_SEND_MULTIPLE`（如相册批量导入）。
    // MIME 取第一条记录目标格式的 mime；多条时用 `*/*` 由接收方自行判断。
    fun shareSelected() {
        val tasks = state.tasks
        val selected = selectedKeys.keys
            .mapNotNull { key -> tasks.firstOrNull { it.taskKey == key } }
            .filter { it.outputUri.isNotBlank() }
        if (selected.isEmpty()) return

        val uris = selected.map { android.net.Uri.parse(it.outputUri) }
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = TargetFormat.fromKey(selected[0].targetFormat)?.mimeType ?: "*/*"
                putExtra(Intent.EXTRA_STREAM, uris[0])
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "*/*"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            }
        }
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching {
            context.startActivity(Intent.createChooser(intent, "分享转换结果"))
        }.onFailure {
            Toast.makeText(context, "没有可用的分享应用", Toast.LENGTH_SHORT).show()
        }
    }

    // ## 浮层 / 多选态都禁用横滑返回
    //
    // 看起来「多选态允许横滑、由 BackInterceptorHost 取消选择」更自然，
    // 但实测不可行：`NavDisplay` 的 `navSwipeDismiss` 在手势过程中就把
    // `animatedTop` 推到中途了，等 `onCommit` 调 `onBack` 时才被拦截，
    // 页面会**卡在半滑出的位置**（既没返回也没回弹）。
    //
    // 所以多选态必须从一开始就禁用横滑（`swipeDismiss = None`），
    // 让返回走系统返回键 —— 那条路径由 `BackInterceptorHost` 拦截，
    // 在事件派发**之前**就能决定，不会有半个动画。
    ModalOverlayHost(active = selectionMode || deleteDialogOpen || renameDialogOpen)

    // 返回手势：优先退出多选，而不是直接返回上一级
    // ## 返回：弹窗 → 多选 → 上一级
    //
    // 用 `BackInterceptorHost` 而不是 `NavigationBackHandler`：后者只接
    // 系统返回键，**接不到边缘横滑**（横滑由 NavDisplay 的 navSwipeDismiss
    // 直接调 onBack，绕过所有 handler）。登记到外壳后两条路径统一处理。
    //
    // 顺序按心理模型：弹窗是最上层临时浮层先关它；再退多选；最后返回上一级。
    BackInterceptorHost {
        when {
            renameDialogOpen -> { renameDialogOpen = false; true }
            deleteDialogOpen -> { deleteDialogOpen = false; true }
            selectionMode -> { exitSelection(); true }
            else -> false
        }
    }
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MiuixTheme.colorScheme.surface,
        topBar = {
            val baseTitleAlpha = LocalTopAppBarTitleAlpha.current
            GlassTopAppBar(
                // 标题三态：普通态「转换记录」；多选态
                // 有选中项「已选择 X 项」、一项没选「请选择项目」。
                // 切换走 titleAlpha 淡出→换字→淡入的过渡
                // （Miuix GlassTopAppBar 的 title 只接受 String）。
                title = animatedTitle,
                progressiveBlur = blurEnabled && allowProgressiveBlur,
                expandable = rememberTopAppBarExpandable(),
                contentModifier = Modifier.topBarStartInset(),
                centerObstructionStart = LocalTopAppBarCenterObstructionStart.current,
                titleAlpha = { baseTitleAlpha() * animatedTitleAlpha() },
                backdrop = if (blurEnabled) backdrop else null,
                scrollBehavior = scrollBehavior,
                isContentScrolled = isContentScrolled,
                navigationIcon = {
                    // 普通态返回上一级；多选态退出多选（Close1）。
                    // 动画走 `TopBarStateContent`（进出场 None + 手动 graphicsLayer
                    // + 阴影 outsets），避免玻璃阴影被裁成方块。
                    TopBarStateContent(
                        state = selectionMode,
                        contentAlignment = Alignment.CenterStart,
                        label = "recordTopBarNav",
                    ) { raw ->
                        val inSelection = raw == true
                        GlassIconButton(
                            onClick = { if (inSelection) exitSelection() else onBack() },
                        ) {
                            Icon(
                                imageVector = remember(inSelection) {
                                    (if (inSelection) {
                                        MiuixIcons.Symbol.Close1
                                    } else {
                                        MiuixIcons.Symbol.ChevronBackward
                                    }).toImageVector(defaultSize = 28.dp)
                                },
                                contentDescription = if (inSelection) "取消选择" else "返回",
                                tint = MiuixTheme.colorScheme.onSurface,
                            )
                        }
                    }
                },
                // 右上角：多选态且有可选项时显示「全选」，否则不显示任何按钮
                // 与下载页一致：当前页没有可见项时不给空按钮。
                actions = {
                    val hasSelectable = state.tasks.isNotEmpty()
                    val allSelected = hasSelectable &&
                        state.tasks.all { selectedKeys[it.taskKey] == true }

                    TopBarStateContent(
                        state = selectionMode && hasSelectable,
                        contentAlignment = Alignment.CenterEnd,
                        label = "recordTopBarActions",
                    ) { raw ->
                        val showSelectAll = raw == true
                        if (showSelectAll) {
                            GlassIconButton(
                                onClick = {
                                    if (allSelected) {
                                        selectedKeys.clear()
                                    } else {
                                        state.tasks.forEach { selectedKeys[it.taskKey] = true }
                                    }
                                },
                            ) {
                                Icon(
                                    imageVector = remember {
                                        MiuixIcons.Symbol.SelectAll.toImageVector(defaultSize = 28.dp)
                                    },
                                    contentDescription = if (allSelected) "取消全选" else "全选",
                                    tint = if (allSelected) {
                                        MiuixTheme.colorScheme.primary
                                    } else {
                                        MiuixTheme.colorScheme.onSurface
                                    },
                                )
                            }
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier.fillMaxSize(),
        ) {
            // 内容层：layerBackdrop 只挂在**内容**上。
            // 工具栏与弹窗在外层 —— 若它们也在录制树里，玻璃采样会把
            // 自身录进去、拿不到背后的列表内容，材质就失效了。
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .layerBackdrop(backdrop),
            ) {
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
                    // 而空内容滑不回去，返回按钮就一直停在浮起态。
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
                    // ## 多行连成一张卡（与下载页的任务组相同）
                    //
                    // 下载页的写法：`LazyColumn` 的 item 无法被外层容器包住，
                    // 所以用「首行圆上角、尾行圆下角、中间直角、行间无间距」拼出整组 ——
                    // 视觉上等价于一张大卡，同时保留 LazyColumn 的虚拟化。
                    // 这里用同一套方案。
                    itemsIndexed(state.tasks, key = { _, t -> t.taskKey }) { index, task ->
                        val key = task.taskKey
                        val checked = selectedKeys[key] == true
                        ConvertRecordCard(
                            // 删除/新增时淡入淡出 + 位移（key 已在 itemsIndexed 指定）
                            modifier = Modifier.animateItem(),
                            task = task,
                            isFirst = index == 0,
                            isLast = index == state.tasks.lastIndex,
                            selectionMode = selectionMode,
                            checked = checked,
                            onLongPress = {
                                if (!selectionMode) selectionMode = true
                                selectedKeys[key] = true
                            },
                            onToggleChecked = {
                                // 多选态保持：取消勾选最后一项**不自动退出多选**
                                // 。
                                if (checked) selectedKeys.remove(key) else selectedKeys[key] = true
                            },
                        )
                    }
                    // 单条记录右侧已有「清理」，再放一个批量按钮属于重复入口。

                    // 底部留白只在有内容时补（避免把空状态撑出可滚动区）
                    item(key = "bottom") { PageBottomSpacer() }
                }
            }
            }
            // ---- 多选浮动工具栏：左「分享」、右「删除」----
            //
            // - 分享：系统分享（`ACTION_SEND` / `ACTION_SEND_MULTIPLE`），
            //   分享的是**结果文件**（`outputUri`，MediaStore 的 content uri，
            //   系统相册 / 文件管理器 / 微信等都能直接读取）。
            // - 删除：弹出确认弹窗。
            // - 不再有「取消」—— 退出多选靠返回手势 / 再点已选项清空。
            //
            // ## 弹出动画
            //
            // Miuix 的 `GlassFloatingToolbar` 自身不带进出场动画，外层包
            // `AnimatedVisibility`：底部滑入 + 淡入（folme spring 0.85/0.32），
            // 滑出 + 淡出（folme spring 1/0.26）。
            //


            // 根本来不及播 —— 只能让内层 `AnimatedVisibility` 独自负责进出。
            // ---- 多选浮动工具栏 ----
            //
            // 与下载页共享 `GlassSelectionToolbar`：进出场动画、底部间距（24dp）、
            // 内边距全部来自同一份实现 —— 此前两边各写 24/32dp 导致对不齐。
            GlassSelectionToolbar(
                visible = selectionMode && selectedKeys.isNotEmpty(),
            ) {
                GlassFloatingToolbar(
                    backdrop = if (blurEnabled) backdrop else null,
                    cornerRadius = 20.dp,
                ) {
                    GlassToolbarRow {
                            ToolbarIcon(
                                icon = MiuixIcons.Symbol.Edit,
                                label = "重命名",
                                enabled = selectedKeys.size == 1,
                                onClick = { openRenameDialog() },
                            )
                            ToolbarIcon(
                                icon = MiuixIcons.Symbol.Share,
                                label = "分享",
                                onClick = { shareSelected() },
                            )
                            ToolbarIcon(
                                icon = MiuixIcons.Symbol.Delete,
                                label = "删除",
                                onClick = {
                                    // 每次打开都重置「同时删除本地文件」为未选中
                                    deleteWithLocalFiles = false
                                    deleteDialogOpen = true
                                },
                            )
                        }
                    }
                }

            // ---- 批量删除确认弹窗----
            GlassDialog(
                show = deleteDialogOpen,
                onDismissRequest = { deleteDialogOpen = false },
                backdrop = if (blurEnabled) backdrop else null,
                title = "删除",
                content = {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            // 文案随选中数量变化（与下载页弹窗统一）：
                            // 单个 → 「确定要删除该文件吗？」
                            // 多个 → 「确定要删除所选的 N 个文件吗？」
                            text = if (selectedKeys.size > 1) {
                                "确定要删除所选的${selectedKeys.size}个文件吗？"
                            } else {
                                "确定要删除该文件吗？"
                            },
                            style = MiuixTheme.textStyles.body1,
                            color = MiuixTheme.colorScheme.onSurface,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(16.dp))

                        // 「同时删除本地文件」：整行可点，但**不需要压暗效果**
                        // ——
                        // `clickable` 的 indication 传 null；
                        // 勾选框自身 onClick 置 null，点击交给行统一处理。
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(
                                    interactionSource = null,
                                    indication = null,
                                    onClick = { deleteWithLocalFiles = !deleteWithLocalFiles },
                                )
                                .padding(vertical = 8.dp),
                        ) {
                            MiuixCheckbox(
                                state = if (deleteWithLocalFiles) {
                                    ToggleableState.On
                                } else {
                                    ToggleableState.Off
                                },
                                onClick = null,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "同时删除本地文件",
                                style = MiuixTheme.textStyles.body1,
                            )
                        }

                        Spacer(Modifier.height(20.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            GlassDialogButton(
                                onClick = { deleteDialogOpen = false },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(text = "取消", style = MiuixTheme.textStyles.button)
                            }
                            GlassDialogButton(
                                onClick = {
                                    val keys = selectedKeys.keys.toList()
                                    deleteDialogOpen = false
                                    exitSelection()
                                    viewModel.deleteTasks(keys, deleteWithLocalFiles) { count ->
                                        scope.launch {
                                            Toast.makeText(
                                                context,
                                                if (count > 0) "已删除 $count 个任务" else "删除失败",
                                                Toast.LENGTH_SHORT,
                                            ).show()
                                        }
                                    }
                                },
                                role = GlassDialogButtonRole.Destructive,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(text = "删除", style = MiuixTheme.textStyles.button)
                            }
                        }
                    }
                },
            )

            // ---- 重命名弹窗 ----
            RenameDialog(
                show = renameDialogOpen,
                backdrop = if (blurEnabled) backdrop else null,
                textState = renameTextState,
                onDismiss = { renameDialogOpen = false },
                onConfirm = {
                    val key = renameTaskKey
                    val newName = renameTextState.text.toString()
                    renameDialogOpen = false
                    if (key != null) {
                        viewModel.rename(key, newName) { ok ->
                            Toast.makeText(
                                context,
                                if (ok) "已重命名" else "重命名失败",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                },
            )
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
 * ## 与下载页 `TaskCard` 相同的布局
 *
 * 布局逐项对齐：
 * | 位置 | 下载页 | 这里 |
 * |---|---|---|
 * | 左 | 视频封面 52dp 圆角 | 目标格式方块 52dp 圆角（同尺寸/同圆角） |
 * | 中上 | 文件名单行中间省略 | 源文件名（`body1` + `MiddleEllipsis`） |
 * | 中下 | 已下载/总大小 · 时间 | 源大小 · 完成时刻（`Formats.timestamp`） |
 * | 中下 | 进度条 6dp | 相同的 6dp 进度条（仅进行中） |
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
    selectionMode: Boolean,
    checked: Boolean,
    onLongPress: () -> Unit,
    onToggleChecked: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val status = DownloadStatus.fromName(task.status)
    // 缩略图点击预览需要 context（`ACTION_VIEW` 交给系统应用）
    val context = LocalContext.current

    // ---- 产物信息：记录代表的是**转换结果**，不是源文件----
    //
    // | 项 | 取值 | 例：`云岭翼巡.png` → `doc_pdf` |
    // |---|---|---|
    // | 结果文件名 | 源名去扩展名 + 目标扩展名 | `云岭翼巡.pdf` |
    // | 左侧图标 | 目标格式专属图标 | `PDF.xml`（红色 P 字样） |
    //
    // 图标退级：目标扩展名查不到专属图标时按目标大类退
    // （png / jpg 都没有专属 → IMAGE → Picture），最后 unknown。
    val target = remember(task.targetFormat) { TargetFormat.fromKey(task.targetFormat) }
    val targetExt = remember(target) {
        target?.extension?.lowercase() ?: task.targetFormat.lowercase()
    }
    val resultName = remember(task.sourceName, targetExt, task.outputName) {
        task.outputName.ifBlank {
            val base = task.sourceName.substringBeforeLast('.').ifBlank { task.sourceName }
            "$base.$targetExt"
        }
    }
    val resultIcon = remember(targetExt, target) {
        when {
            FileFormatIcons.has(targetExt) -> FileFormatIcons.forExtension(targetExt)
            // 文档目标是「文档大类」，但产物可能是图片（pdf → png/jpg）——
            // 素材库没有 png/jpg 专属图标，按扩展名退到 Picture 图标。
            target?.kind == FormatKind.DOCUMENT &&
                targetExt in ImageExtensionSet -> FileFormatIcons.picture
            target != null -> FileFormatIcons.forKind(target.kind.name)
            else -> FileFormatIcons.unknown
        }
    }

    Card(
        modifier = modifier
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
        pressFeedbackType = PressFeedbackType.None,
        showIndication = true,
        holdDownState = selectionMode && checked,
        onClick = {
            if (selectionMode) {
                onToggleChecked()
            } else if (status == DownloadStatus.COMPLETED && task.outputUri.isNotBlank()) {
                openWithSystem(context, task.outputUri)
            }
        },
        onLongPress = onLongPress,
    ) {
        BasicComponent(
            startAction = {
                // 左槽显示策略：**产物视角**——
                // 记录代表转换结果，缩略图加载的是 `outputUri`（产物文件），
                // 而不是源文件。
                //
                // | 产物类型 | 显示 | 加载失败回落 |
                // |---|---|---|
                // | 图片 | 产物缩略图 | `Picture.xml` |
                // | 视频 | 产物抽帧 + 播放角标 | `Video.xml` |
                // | PDF 等文档 | 目标格式专属图标 | —— |
                //
                // `onError` 翻转 `previewFailed`：AsyncImage 加载失败时不会
                // 自动消失，停留的是空白方块 —— 必须手动切换到回落图标。
                val targetKind = target?.kind ?: FormatKind.UNKNOWN
                val isImage = targetKind == FormatKind.IMAGE
                val isVideo = targetKind == FormatKind.VIDEO
                val isMedia = isImage || isVideo
                // 产物 uri：转换成功才有值，失败 / 取消的记录直接走图标
                val hasOutput = task.outputUri.isNotBlank() &&
                    status == DownloadStatus.COMPLETED
                var previewFailed by remember(task.taskKey) { mutableStateOf(false) }

                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(12.dp))
                        // ## 点击缩略图 → 系统应用打开
                        //
                        // 图片 → 相册全屏，视频/音频 → 播放器，文档 → 阅读器。
                        // **多选态不触发**：那时点缩略图应当是勾选，由卡片统一处理。
                        // 失败时 `openWithSystem` 会用 Toast 说明，不静默。
                        .clickable(
                            enabled = !selectionMode &&
                                status == DownloadStatus.COMPLETED &&
                                task.outputUri.isNotBlank(),
                        ) {
                            openWithSystem(context, task.outputUri)
                        },
                ) {
                    if (isMedia && hasOutput && !previewFailed) {
                        AsyncImage(
                            model = task.outputUri,
                            contentDescription = resultName,
                            contentScale = ContentScale.Crop,
                            onError = { previewFailed = true },
                            modifier = Modifier.fillMaxSize(),
                        )
                        if (isVideo) {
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
                        // 非媒体产物（PDF / MP3 / HTML 等）→ 目标格式专属图标；
                        // 图片产物加载失败 → Picture；视频产物失败 → Video。
                        //
                        // `tint = Unspecified`：素材库图标是完整彩色设计
                        // （彩色方块底 + 格式字样），染色会丢掉全部标识；
                        // `Icon` 默认 tint 是 `LocalContentColor`，必须显式指定。
                        val fallback = when {
                            isImage -> FileFormatIcons.picture
                            isVideo -> FileFormatIcons.video
                            else -> resultIcon
                        }
                        Icon(
                            painter = painterResource(fallback),
                            contentDescription = resultName,
                            tint = Color.Unspecified,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            },
            // 右：多选态显示勾选框，进场/退场动画与下载页同一套规格
            // （`GlassMotion` 的 fadeIn/fadeOut + 0.85 spring）。
            // Checkbox 的 `onClick = null`：点击由卡片统一处理。
            // 右：多选态显示勾选框，出现动画与下载页同一套规格。
            //
            // ## 为什么不能用 `AnimatedVisibility`
            //
            // `endActions = if (selectionMode) {...} else null` 的写法里，
            // `selectionMode` 翻 true 时整个 slot 从 null 直接挂载，
            // `AnimatedVisibility` **首次组合时 `visible` 已是 true** ——
            // 进场动画根本不会播，勾选框是「直接出现」的。
            //
            // 下载页的做法：`AnimatedContent` **始终组合**，
            // 按目标状态渲染内容，切换走 `SizeTransform(clip = false)` +
            // folme spring —— 宽度从 0 弹开，勾选框才有「出现」的动画。
            endActions = {
                AnimatedContent(
                    targetState = selectionMode,
                    transitionSpec = {
                        (fadeIn(animationSpec = GlassMotion.fadeIn()) togetherWith
                            fadeOut(animationSpec = GlassMotion.fadeOut()))
                            .using(
                                SizeTransform(clip = false) { _, _ ->
                                    GlassMotion.springOf(0.85f, 0.3f)
                                },
                            )
                    },
                    contentAlignment = Alignment.CenterEnd,
                    label = "recordEndAction",
                ) { inSelection ->
                    if (inSelection) {
                        MiuixCheckbox(
                            state = if (checked) ToggleableState.On else ToggleableState.Off,
                            onClick = null,
                        )
                    }
                }
            },
            insideMargin = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        ) {
            // 标题：**结果文件名**。
            //
            // 记录代表产物：`云岭翼巡.png` → PDF 的记录显示 `云岭翼巡.pdf`，
            // 既保留文件名可读性，又一眼看出转换结果是什么格式。
            // 单行 + 中间省略，与下载页标题行为一致。
            Text(
                text = resultName,
                fontSize = MiuixTheme.textStyles.body1.fontSize,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
            Spacer(Modifier.height(3.dp))

            // 副标题：**只显示「结果文件大小 | 完成时间」**
            //
            // 不显示进度百分比、不显示进度条：
            // - 转换是秒级任务，进度条来不及看清就消失了，纯属视觉噪音；
            // - 记录页的用途是「回顾已完成的产物」，不是「监控进行中」。
            //
            // 大小取**结果文件**的字节数（`outputSize`）；老记录没有这个字段时
            // 回落到源大小，保证不出现「--」这种残缺显示。
            Text(
                text = buildString {
                    val size = if (task.outputSize > 0) task.outputSize else task.sourceSize
                    if (size > 0) {
                        if (isNotEmpty()) append(" | ")
                        append(Formats.bytes(size))
                    }
                    if (task.finishedAt > 0) {
                        if (isNotEmpty()) append(" | ")
                        append(Formats.timestamp(task.finishedAt))
                    }
                },
                fontSize = MiuixTheme.textStyles.footnote2.fontSize,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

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

/** 记录组首/尾行的圆角。 */
private val RecordCornerRadius = 16.dp

/** 文档转换产物里「本质是图片」的扩展名（素材库无专属图标时退 Picture）。 */
private val ImageExtensionSet = setOf(
    "png", "jpg", "jpeg", "bmp", "tif", "tiff", "webp", "heic", "heif",
)

/**
 * 浮动工具栏里的一个图标按钮。
 *
 * 40×40dp 触摸区 + 24dp 图标 —— 取 Miuix `IconButtonDefaults` 的精确值。
 */
@Composable
private fun ToolbarIcon(
    icon: top.yukonga.miuix.kmp.symbol.VariableSymbol,
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = remember(icon) {
                icon.toImageVector(defaultSize = 24.dp)
            },
            contentDescription = label,
            tint = if (enabled) {
                MiuixTheme.colorScheme.onSurface
            } else {
                MiuixTheme.colorScheme.onSurface.copy(alpha = 0.3f)
            },
            modifier = Modifier.size(24.dp),
        )
    }
}

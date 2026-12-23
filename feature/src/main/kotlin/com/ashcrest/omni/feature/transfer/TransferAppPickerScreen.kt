package com.ashcrest.omni.feature.transfer

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ashcrest.omni.core.common.text.Formats
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.Mutex
import com.ashcrest.omni.core.ui.component.animatedListItem
import com.ashcrest.omni.core.ui.component.TopBarIconButton
import com.ashcrest.omni.core.ui.component.TopBarActionRow
import com.ashcrest.omni.core.ui.component.rememberSelectionTopBar
import com.ashcrest.omni.core.ui.component.SelectionCheckboxTransition
import com.ashcrest.omni.core.ui.component.GroupGutter
import com.ashcrest.omni.core.ui.component.SelectionFloatingToolbar
import com.ashcrest.omni.core.ui.component.SelectionSystemHost
import android.content.pm.PackageInfo
import android.content.Intent
import androidx.compose.runtime.LaunchedEffect
import com.ashcrest.omni.core.ui.component.BackInterceptorHost
import com.ashcrest.omni.core.ui.component.GlassSelectionToolbar
import com.ashcrest.omni.core.ui.component.GlassToolbarAction
import com.ashcrest.omni.core.ui.component.GlassToolbarRow
import com.ashcrest.omni.core.ui.component.GlassTopBarNavIcon
import com.ashcrest.omni.core.ui.component.ModalOverlayHost
import com.ashcrest.omni.core.ui.component.TopLayer
import com.ashcrest.omni.core.ui.component.rememberSelectionTopBarTitle
import com.ashcrest.omni.core.ui.component.rememberSelectionUiState
import com.ashcrest.omni.core.ui.component.rememberTopBarScrollSync
import com.ashcrest.omni.feature.settings.SettingsPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Checkbox as MiuixCheckbox
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassFloatingToolbar
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassIconDropdownMenu
import top.yukonga.miuix.kmp.glass.GlassSearchOverlay
import top.yukonga.miuix.kmp.glass.GlassSearchOverlayDefaults
import top.yukonga.miuix.kmp.glass.glassPopupAnchor
import top.yukonga.miuix.kmp.glass.glassPopupAnchorContent
import top.yukonga.miuix.kmp.glass.glassSearchBarTransition
import top.yukonga.miuix.kmp.glass.rememberGlassPopupAnchor
import top.yukonga.miuix.kmp.glass.rememberGlassSearchBarAlpha
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Close1
import top.yukonga.miuix.kmp.icon.symbol.More
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.icon.symbol.Send
import top.yukonga.miuix.kmp.icon.symbol.Sort1
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType

/** 应用列表的排序方式。 */
internal enum class AppSort(val label: String) {
    NAME("应用名"),
    PACKAGE("包名"),
    INSTALL_TIME("安装时间"),
    UPDATE_TIME("更新时间"),
}

/**
 * 「选择应用」二级页。
 *
 * ## 两套选择方式
 *
 * - **默认点击 = 单选**：点一行就把该应用的 APK 交给传输页并返回（与之前一致）。
 * - **长按 = 多选**：复用下载页 / 转换记录页的那套（[SelectionUiState] + 顶部多选栏 +
 *   底部 [GlassSelectionToolbar] + 返回键逐级处理）。多选态里点行切换勾选；
 *   底部「发送」一次把选中的应用都加入待发送列表。
 *
 * ## 顶栏（从左到右）
 *
 * `Search`（GlassSearchOverlay）/ `Sort1`（排序 + 倒序）/ `More`（三类过滤）。
 * 两个下拉菜单互斥，渲染在 `TopLayer` 里（保证层级在顶栏按钮之上）。
 *
 * ## 列表（图 6 样式）
 *
 * 一张连续大卡：首行圆上角、末行圆下角、中间直角。每行：左图标 + 名称、
 * `软件大小 | 软件版本`、包名；多选态右侧出现勾选框。
 */
@Composable
fun TransferAppPickerScreen(
    onBack: () -> Unit,
    blurEnabled: Boolean = true,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var showSystemApps by remember { mutableStateOf(false) }
    var showFrameworkApps by remember { mutableStateOf(false) }
    var showOverlayApps by remember { mutableStateOf(false) }
    var sort by remember { mutableStateOf(AppSort.NAME) }
    var descending by remember { mutableStateOf(false) }

    var searchExpanded by remember { mutableStateOf(false) }
    val searchBarAlpha = rememberGlassSearchBarAlpha(searchExpanded)

    val sortAnchor = rememberGlassPopupAnchor()
    var sortMenuOpen by remember { mutableStateOf(false) }
    val moreAnchor = rememberGlassPopupAnchor()
    var moreMenuOpen by remember { mutableStateOf(false) }

    // 多选：与下载页 / 转换记录页共用同一份 SelectionUiState。
    // 应用页没有删除 / 重命名，两个回调给空实现（对话框也不会被打开）。
    val selection = rememberSelectionUiState(
        onDelete = { _, _ -> },
        onRename = { _, _ -> },
    )
    val selectionMode = selection.selectionMode
    val selectedKeys = selection.selectedKeys

    // 返回键 + 模态遮罩：与下载页 / 转换记录页共用 SelectionSystemHost。
    // 搜索浮层打开时先关搜索（beforeBack），再交给多选状态（退出多选 → 关弹窗）。
    SelectionSystemHost(
        selection = selection,
        extraModalActive = sortMenuOpen || moreMenuOpen || searchExpanded,
        beforeBack = {
            if (searchExpanded) {
                searchExpanded = false
                true
            } else {
                false
            }
        },
    )

    // 全量元数据：进程内缓存。首次进入在 IO 线程扫描一次；之后进入直接命中，
    // 不再重复扫描（之前每次进页面都重扫一遍，慢且卡）。
    val loadedApps by produceState<List<AppListEntry>?>(initialValue = AppListCache.peek()) {
        if (value == null) value = AppListCache.load(context)
    }

    // 排序 / 过滤切换时保持当前数字滚动位置（index + 像素 offset），不按应用 key 跟随。
    // 用 applied* 在同一轮提交新顺序与 requestScrollToItem，让下一次布局直接使用原位置；
    // scrollToItem 会立即重测旧数据，后续新顺序仍可能重新按 key 锚定。
    val listState = rememberLazyListState()
    val scrollBehavior = MiuixScrollBehavior()
    var appliedSort by remember { mutableStateOf(AppSort.NAME) }
    var appliedDescending by remember { mutableStateOf(false) }
    var appliedShowSystem by remember { mutableStateOf(false) }
    var appliedShowFramework by remember { mutableStateOf(false) }
    var appliedShowOverlay by remember { mutableStateOf(false) }

    val filterSignature = listOf(
        sort.name, descending.toString(),
        showSystemApps.toString(), showFrameworkApps.toString(), showOverlayApps.toString(),
    )
    LaunchedEffect(filterSignature) {
        val index = listState.firstVisibleItemIndex
        val offset = listState.firstVisibleItemScrollOffset
        listState.requestScrollToItem(index, offset)
        appliedSort = sort
        appliedDescending = descending
        appliedShowSystem = showSystemApps
        appliedShowFramework = showFrameworkApps
        appliedShowOverlay = showOverlayApps
    }

    // 排序不改变滚动位置，也不强制改变顶栏当前的折叠程度。
    rememberTopBarScrollSync(
        scrollBehavior = scrollBehavior,
        listState = listState,
        trigger = listOf(appliedShowSystem, appliedShowFramework, appliedShowOverlay),
    )

    val apps = remember(
        loadedApps, appliedShowSystem, appliedShowFramework, appliedShowOverlay,
        appliedSort, appliedDescending,
    ) {
        filterAndSortApps(
            all = loadedApps.orEmpty(),
            showSystem = appliedShowSystem,
            showFramework = appliedShowFramework,
            showOverlay = appliedShowOverlay,
            sort = appliedSort,
            descending = appliedDescending,
        )
    }

    val topBar = rememberSelectionTopBar(
        selection = selection,
        baseTitle = "选择应用",
        selectableKeys = apps.map { it.packageName },
        label = "appPickerTopBar",
    )

    // 统一入口：把一组应用复制 APK 到缓存并交给传输页
    val submitApps: (List<AppListEntry>) -> Unit = { targets ->
        if (targets.isNotEmpty()) {
            scope.launch {
                val picked = withContext(Dispatchers.IO) {
                    targets.mapNotNull { app ->
                        val dest = copyApkToCache(context, app.sourceDir, app.label)
                            ?: return@mapNotNull null
                        TransferAppPickRelay.PickedApp(
                            label = app.label,
                            packageName = app.packageName,
                            apkPath = dest.absolutePath,
                            size = dest.length(),
                        )
                    }
                }
                if (picked.isNotEmpty()) {
                    // 单个也走 submitAll：与多选同一条通道
                    if (picked.size == 1) TransferAppPickRelay.submit(picked[0])
                    else TransferAppPickRelay.submitAll(picked)
                    selection.exitSelection()
                    onBack()
                } else {
                    Toast.makeText(context, "读取应用安装包失败", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        SettingsPage(
            title = topBar.title,
            onBack = onBack,
            blurEnabled = blurEnabled,
            // 多选时标题跟着「已选择 N 项」做淡入淡出
            titleAlpha = { topBar.titleAlpha() },
            // 返回 / 取消选择两态图标 + 全选：共享的 SelectionTopBar
            navigationIcon = { topBar.NavigationIcon(onBack) },
            // 列表状态提到页面里持有（页面内不再程序化回顶，只用于普通滚动）
            listState = listState,
            // 顶栏滚动状态由页面持有；排序不触发强制展开 / 收起
            scrollBehavior = scrollBehavior,
            actions = {
                // 搜索 / 排序 / 更多始终直接写在 GlassTopAppBar.actions 槽里：
                // 不能包进 topBar.Actions 的 AnimatedContent（否则长按切换多选时，
                // 没变化的按钮也会重播一遍进出场动画，且新旧 More/Sort 实例会共用
                // 同一个 GlassPopupAnchor，旧实例销毁会清空 anchor.surface / 坐标，
                // 导致菜单「收回」动画没有悬浮控件）。
                // 全选已移到右侧 More 菜单（仅多选态显示「全部选择 / 全部反选」）。
                TopBarActionRow {
                        TopBarIconButton(
                            icon = remember {
                                MiuixIcons.Symbol.Search.toImageVector(defaultSize = 28.dp)
                            },
                            contentDescription = "搜索",
                            onClick = {
                                sortMenuOpen = false
                                moreMenuOpen = false
                                searchExpanded = true
                            },
                            modifier = Modifier.glassSearchBarTransition(searchExpanded) {
                                searchBarAlpha.value
                            },
                        )
                        TopBarIconButton(
                            icon = remember {
                                MiuixIcons.Symbol.Sort1.toImageVector(defaultSize = 28.dp)
                            },
                            contentDescription = "排序",
                            onClick = {
                                moreMenuOpen = false
                                sortMenuOpen = true
                            },
                            modifier = Modifier.glassPopupAnchor(sortAnchor, cornerRadius = 24.dp),
                            iconModifier = Modifier.glassPopupAnchorContent(sortAnchor),
                        )
                        TopBarIconButton(
                            icon = remember {
                                MiuixIcons.Symbol.More.toImageVector(defaultSize = 28.dp)
                            },
                            contentDescription = "更多",
                            onClick = {
                                sortMenuOpen = false
                                moreMenuOpen = true
                            },
                            modifier = Modifier.glassPopupAnchor(moreAnchor, cornerRadius = 24.dp),
                            iconModifier = Modifier.glassPopupAnchorContent(moreAnchor),
                        )
                }
            },
            popups = { samplingBackdrop ->
                // ## 菜单必须提交到 TopLayer
                //
                // Scaffold 的内容盒在 topBar 下面，GlassIconDropdownMenu 画在内容盒里
                // 就会被顶栏裁掉、且顶栏按钮压到菜单上面（与设置页 DropdownPopup 同修法）。
                TopLayer {
                    // 排序：四项字段 → 分隔线 → 倒序
                    GlassIconDropdownMenu(
                        show = sortMenuOpen,
                        onDismissRequest = { sortMenuOpen = false },
                        anchor = sortAnchor,
                        anchorContent = {
                            Icon(
                                imageVector = remember {
                                    MiuixIcons.Symbol.Sort1.toImageVector(defaultSize = 28.dp)
                                },
                                contentDescription = null,
                            )
                        },
                        entries = listOf(
                            DropdownEntry(
                                items = AppSort.entries.map { option ->
                                    DropdownItem(
                                        text = option.label,
                                        selected = sort == option,
                                        onClick = {
                                            sort = option
                                            sortMenuOpen = false
                                        },
                                    )
                                },
                            ),
                            DropdownEntry(
                                items = listOf(
                                    DropdownItem(
                                        text = "倒序",
                                        selected = descending,
                                        onClick = {
                                            descending = !descending
                                            sortMenuOpen = false
                                        },
                                    ),
                                ),
                            ),
                        ),
                        backdrop = samplingBackdrop,
                        collapseOnSelection = false,
                    )

                    // 更多：三类过滤开关；仅多选态在分隔线下追加「全部选择 / 全部反选」
                    // （全选按钮已从顶栏移除，功能合并到这里）。
                    GlassIconDropdownMenu(
                        show = moreMenuOpen,
                        onDismissRequest = { moreMenuOpen = false },
                        anchor = moreAnchor,
                        anchorContent = {
                            Icon(
                                imageVector = remember {
                                    MiuixIcons.Symbol.More.toImageVector(defaultSize = 28.dp)
                                },
                                contentDescription = null,
                            )
                        },
                        entries = buildList {
                            add(
                                DropdownEntry(
                                    items = listOf(
                                        DropdownItem(
                                            text = "显示系统应用",
                                            selected = showSystemApps,
                                            onClick = {
                                                showSystemApps = !showSystemApps
                                                moreMenuOpen = false
                                            },
                                        ),
                                        DropdownItem(
                                            text = "显示系统框架应用",
                                            selected = showFrameworkApps,
                                            onClick = {
                                                showFrameworkApps = !showFrameworkApps
                                                moreMenuOpen = false
                                            },
                                        ),
                                        DropdownItem(
                                            text = "显示 Overlay 应用",
                                            selected = showOverlayApps,
                                            onClick = {
                                                showOverlayApps = !showOverlayApps
                                                moreMenuOpen = false
                                            },
                                        ),
                                    ),
                                ),
                            )
                            if (selection.selectionMode) {
                                // 第二个 DropdownEntry 在菜单里单独成组，组间由
                                // GlassIconDropdownMenu 画 GlassMenuDivider 分割线。
                                add(
                                    DropdownEntry(
                                        items = listOf(
                                            DropdownItem(
                                                text = "全部选择",
                                                onClick = {
                                                    // 全选当前筛选/排序后的可见应用；
                                                    // 与旧顶栏「全选」语义一致（只增不减隐藏项）。
                                                    apps.forEach { selectedKeys[it.packageName] = true }
                                                    moreMenuOpen = false
                                                },
                                            ),
                                            DropdownItem(
                                                text = "全部反选",
                                                onClick = {
                                                    // 反选：当前可见的应用里，已选的取消、未选的选上；
                                                    // 被过滤隐藏的已选项保持不变。
                                                    apps.forEach { app ->
                                                        val key = app.packageName
                                                        if (selectedKeys[key] == true) {
                                                            selectedKeys.remove(key)
                                                        } else {
                                                            selectedKeys[key] = true
                                                        }
                                                    }
                                                    moreMenuOpen = false
                                                },
                                            ),
                                        ),
                                    ),
                                )
                            }
                        },
                        backdrop = samplingBackdrop,
                        collapseOnSelection = false,
                    )
                }

                // 多选浮动工具栏：容器走共享的 SelectionFloatingToolbar
                SelectionFloatingToolbar(
                    visible = selectionMode && selectedKeys.isNotEmpty(),
                    backdrop = samplingBackdrop,
                ) {
                    GlassToolbarAction(
                        icon = MiuixIcons.Symbol.Send,
                        label = "发送",
                        enabled = selectedKeys.isNotEmpty(),
                        onClick = {
                            val targets = loadedApps.orEmpty()
                                .filter { selectedKeys[it.packageName] == true }
                            submitApps(targets)
                        },
                    )
                }
            },
        ) {
            // 直接在 SettingsPage 的 LazyListScope 上注册 items：
            // 若再包一层 LazyColumn，会在外层 LazyColumn 的 item 里测量到无限高度而崩溃。
            val loaded = loadedApps
            if (loaded == null || apps.isEmpty()) {
                item(key = "apps-placeholder") {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            // 无 SmallTitle 的首个卡片组：outerTopPadding = 12.dp
                            // （与 Miuix example SettingsPage 的 groupedCardItems 一致）。
                            .padding(top = GroupGutter)
                            .padding(bottom = 12.dp),
                    ) {
                        Text(
                            text = if (loaded == null) "正在读取应用列表…" else "没有符合条件的应用",
                            style = MiuixTheme.textStyles.body1,
                            color = MiuixTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
            } else {
                items(
                    count = apps.size,
                    key = { index -> apps[index].packageName },
                ) { index ->
                    val app = apps[index]
                    val key = app.packageName
                    val checked = selectedKeys[key] == true
                    AppRowCard(
                        // 行换位保留共享过渡；列表滚动位置由 requestScrollToItem 固定。
                        modifier = animatedListItem(),
                        app = app,
                        isFirst = index == 0,
                        isLast = index == apps.lastIndex,
                        selectionMode = selectionMode,
                        checked = checked,
                        onClick = {
                            if (selectionMode) {
                                if (checked) selectedKeys.remove(key) else selectedKeys[key] = true
                            } else {
                                submitApps(listOf(app))
                            }
                        },
                        onLongClick = {
                            // 长按进入多选（并把长按的这一项勾上），与下载页 / 转换记录页一致
                            if (!selectionMode) {
                                searchExpanded = false
                                selection.selectionMode = true
                            }
                            selectedKeys[key] = true
                        },
                    )
                }
            }
        }

        AppSearchOverlay(
            expanded = searchExpanded,
            onDismiss = { searchExpanded = false },
            allApps = loadedApps.orEmpty(),
            selectionMode = selectionMode,
            isChecked = { app -> selectedKeys[app.packageName] == true },
            onPick = { app ->
                if (selectionMode) {
                    // 多选态保留搜索：点搜索结果只切换勾选，不提交、不关搜索，
                    // 方便连续搜索多个应用后一起发送。
                    val key = app.packageName
                    if (selectedKeys[key] == true) selectedKeys.remove(key) else selectedKeys[key] = true
                } else {
                    searchExpanded = false
                    submitApps(listOf(app))
                }
            },
        )
    }
}

/** 单行应用（连续卡的一行）。 */
@Composable
private fun AppRowCard(
    app: AppListEntry,
    isFirst: Boolean,
    isLast: Boolean,
    selectionMode: Boolean = false,
    checked: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    // 图标命中 LruCache 时直接复用（首帧就有图，不再白块 → 闪烁）
    val icon by produceState<ImageBitmap?>(
        initialValue = AppIconCache.get(app.packageName),
        key1 = app.packageName,
    ) {
        if (value == null) value = withContext(Dispatchers.IO) { loadAppIcon(context, app.packageName) }
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            // 对齐 Miuix example：首行上留白 / 尾行下留白，组间 0，拼成一张大卡。
            .padding(top = if (isFirst) GroupGutter else 0.dp)
            .padding(bottom = if (isLast) GroupGutter else 0.dp)
            .clip(
                RoundedCornerShape(
                    topStart = if (isFirst) 16.dp else 0.dp,
                    topEnd = if (isFirst) 16.dp else 0.dp,
                    bottomStart = if (isLast) 16.dp else 0.dp,
                    bottomEnd = if (isLast) 16.dp else 0.dp,
                ),
            ),
        cornerRadius = 0.dp,
        pressFeedbackType = PressFeedbackType.None,
        showIndication = true,
        holdDownState = selectionMode && checked,
        onClick = onClick,
        onLongPress = onLongClick,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.size(44.dp)) {
                icon?.let { bmp ->
                    Image(
                        bitmap = bmp,
                        contentDescription = app.label,
                        modifier = Modifier.size(44.dp),
                    )
                }
            }
            Spacer(Modifier.size(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = app.label,
                    style = MiuixTheme.textStyles.body1,
                    color = MiuixTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${Formats.bytes(app.apkSize)} | ${app.versionName.ifBlank { "未知版本" }}",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = app.packageName,
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            // 行尾「普通态空 ↔ 多选态勾选框」带出现/消失动画 ——
            // 与下载页 / 转换记录页共用 SelectionCheckboxTransition
            SelectionCheckboxTransition(
                selectionMode = selectionMode,
                checked = checked,
                label = "appPickerEndAction",
                checkboxStartGap = 12.dp,
            )
        }
    }
}

/** 搜索浮层：应用名 / 包名 / 拼音首字母模糊匹配。 */
@Composable
private fun AppSearchOverlay(
    expanded: Boolean,
    onDismiss: () -> Unit,
    allApps: List<AppListEntry>,
    selectionMode: Boolean = false,
    isChecked: (AppListEntry) -> Boolean = { false },
    onPick: (AppListEntry) -> Unit,
) {
    val searchListState = rememberLazyListState()
    val searchBarPadding = GlassSearchOverlayDefaults.VerticalPadding
    val searchResultTopPadding = 12.dp
    val topInsets = WindowInsets.statusBars
    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    GlassSearchOverlay(
        expanded = expanded,
        onDismissRequest = onDismiss,
        scrollMaterialThreshold = searchBarPadding + searchResultTopPadding,
        label = "搜索应用名或包名",
        topInsets = topInsets,
        searchIcon = MiuixIcons.Symbol.Search.toImageVector(),
        closeIcon = MiuixIcons.Symbol.Close1.toImageVector(),
        scrollOffset = {
            when {
                searchListState.layoutInfo.totalItemsCount == 0 -> 0f
                searchListState.firstVisibleItemIndex > 0 -> Float.MAX_VALUE
                else -> searchListState.firstVisibleItemScrollOffset.toFloat()
            }
        },
    ) { query ->
        // ## 收起时立刻停止组合结果列表
        //
        // 退场动画期间如果还继续组合/布局整份结果列表，主线程被拖住，收起动画会直接卡掉
        // （用户反馈过「点 X 关闭没有退出动画」）。这里在收起态只让输入胶囊完成收起动画。
        if (!expanded) return@GlassSearchOverlay

        // 空查询不铺全量列表：既省一次大列表布局，也让「打开搜索」这一步立刻跟手
        val matched = remember(query, allApps) {
            if (query.isBlank()) emptyList() else searchApps(allApps, query)
        }
        val searchContentTop =
            topInset + GlassSearchOverlayDefaults.BarHeight +
                searchBarPadding * 2 + searchResultTopPadding
        LazyColumn(
            state = searchListState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 0.dp,
                top = searchContentTop,
                end = 0.dp,
                bottom = 16.dp,
            ),
        ) {
            items(
                count = matched.size,
                key = { index -> matched[index].packageName },
            ) { index ->
                val app = matched[index]
                AppRowCard(
                    modifier = animatedListItem(),
                    app = app,
                    isFirst = index == 0,
                    isLast = index == matched.lastIndex,
                    selectionMode = selectionMode,
                    checked = isChecked(app),
                    onClick = { onPick(app) },
                )
            }
        }
    }
}

/**
 * 应用搜索：应用名 / 包名 / **拼音首字母** 模糊匹配。
 *
 * 例：`wx` 命中「微信」，`txsp` 命中「腾讯视频」，`omni` 命中包名含 omni 的应用。
 */
internal fun searchApps(all: List<AppListEntry>, query: String): List<AppListEntry> {
    val q = query.trim().lowercase()
    if (q.isEmpty()) return all
    return all.filter { app ->
        // 快路径：预拼好的小写索引一次 contains（不用逐项 lowercase / 拼串）
        if (app.searchIndex.isNotEmpty()) {
            app.searchIndex.contains(q)
        } else {
            // 兜底（单测里手工构造的 entry 没有预拼索引）
            PinyinIndex.matches(
                label = app.label,
                packageName = app.packageName,
                initials = app.pinyinInitials,
                query = query,
            )
        }
    }
}

/** 列表项所需的元数据（**不含图标**，图标按需解码）。 */
internal data class AppListEntry(
    val label: String,
    val packageName: String,
    val versionName: String,
    val sourceDir: String,
    val apkSize: Long,
    /** 安装时间（毫秒）。 */
    val firstInstallTime: Long,
    /** 最后更新时间（毫秒）。 */
    val lastUpdateTime: Long,
    /** 系统应用（`FLAG_SYSTEM`）。 */
    val isSystem: Boolean,
    /** 系统框架应用：`FLAG_SYSTEM` 且没有启动入口。 */
    val isFramework: Boolean,
    /** Overlay 应用（RRO，`ApplicationInfo.isResourceOverlay()`）。 */
    val isOverlay: Boolean,
    /** 预先算好的拼音首字母串（扫描时算一次，搜索时直接比较）。 */
    val pinyinInitials: String = "",
    /**
     * 预先拼好的小写搜索索引：`应用名\u0000包名\u0000拼音首字母`。
     * 搜索时一次 `contains`，不再对每个应用逐次 lowercase / 拼串（输入时明显更跟手）。
     */
    val searchIndex: String = "",
)

/**
 * 扫描已安装应用的**元数据**（不碰图标）。
 *
 * ## 两个来源取并集（这是「195 能列出应用、196/197 列不出」的修复）
 *
 * - `queryIntentActivities(MAIN/LAUNCHER)`：manifest 的 `<queries>` 已声明这个 intent，
 *   **不需要** `QUERY_ALL_PACKAGES` 就能拿到所有可启动应用 —— 195 版本走的就是这条路。
 * - `getInstalledApplications`：受包可见性限制，必须配合 `QUERY_ALL_PACKAGES`（已声明）
 *   才能拿到全部；它额外补上系统应用 / 系统框架 / Overlay。
 *
 * 两个来源按包名合并：即使某个 ROM 忽略了 `QUERY_ALL_PACKAGES`，可启动应用也绝不会消失。
 */
internal fun loadAppMetadata(context: Context): List<AppListEntry> = runCatching {
    val pm = context.packageManager

    val launcherInfos: List<ApplicationInfo> = runCatching {
        pm.queryIntentActivities(
            android.content.Intent(android.content.Intent.ACTION_MAIN)
                .addCategory(android.content.Intent.CATEGORY_LAUNCHER),
            0,
        ).mapNotNull { it.activityInfo?.applicationInfo }
    }.getOrDefault(emptyList())
    val launcherPackages = launcherInfos.map { it.packageName }.toSet()

    // ① 一次 IPC 拿全部 PackageInfo（applicationInfo / versionName / 安装时间 / 更新时间）。
    //    之前对每个应用各调一次 getPackageInfo —— N 个应用 N 次 IPC，是首次加载慢的主因。
    val packages: List<PackageInfo> = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.getInstalledPackages(0)
        }
    }.getOrDefault(emptyList())

    // ② 两个来源取并集：
    //    getInstalledPackages（需 QUERY_ALL_PACKAGES）拿全部；
    //    queryIntentActivities(MAIN/LAUNCHER)（<queries> 声明即可，195 的老路）兜底可启动应用，
    //    即使某个 ROM 忽略 QUERY_ALL_PACKAGES 也不会整张列表变空。
    val byPackage = LinkedHashMap<String, Pair<ApplicationInfo, PackageInfo?>>()
    packages.forEach { pkg ->
        val ai = pkg.applicationInfo ?: return@forEach
        byPackage[pkg.packageName] = ai to pkg
    }
    launcherInfos.forEach { ai ->
        if (ai.packageName !in byPackage) byPackage[ai.packageName] = ai to null
    }

    byPackage.values.mapNotNull { (ai, pkgInfo) ->
        // 单个应用解析失败不能拖垮整张列表
        runCatching {
            val isSystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            // ApplicationInfo 没有 FLAG_OVERLAY 常量；1 shl 7 是 FLAG_UPDATED_SYSTEM_APP（错的）。
            // 真正的 RRO overlay 用 isResourceOverlay() 判断。
            val isOverlay = ai.isResourceOverlay()
            val hasLauncher = ai.packageName in launcherPackages
            val isFramework = isSystem && !hasLauncher

            // 兜底来源（launcher 查询）没有 PackageInfo → 只对这部分补一次 getPackageInfo
            val info = pkgInfo
                ?: runCatching { pm.getPackageInfo(ai.packageName, 0) }.getOrNull()
            val label = runCatching { pm.getApplicationLabel(ai).toString() }
                .getOrDefault(ai.packageName)
            val pinyinInitials = PinyinIndex.initials(label)
            AppListEntry(
                label = label,
                packageName = ai.packageName,
                versionName = info?.versionName.orEmpty(),
                sourceDir = ai.sourceDir ?: "",
                apkSize = runCatching { java.io.File(ai.sourceDir ?: "").length() }
                    .getOrDefault(0L),
                firstInstallTime = info?.firstInstallTime ?: 0L,
                lastUpdateTime = info?.lastUpdateTime ?: 0L,
                isSystem = isSystem,
                isFramework = isFramework,
                isOverlay = isOverlay,
                pinyinInitials = pinyinInitials,
                searchIndex = buildString {
                    append(label.lowercase())
                    append('\u0000')
                    append(ai.packageName.lowercase())
                    append('\u0000')
                    append(pinyinInitials)
                },
            )
        }.getOrNull()
    }.distinctBy { it.packageName }
}.getOrDefault(emptyList())

/**
 * 进程内应用列表缓存：首次扫描后常驻。
 *
 * 之前每次进入「选择应用」页面都重新扫一遍（getInstalledApplications + 逐包 getPackageInfo
 * + 逐包读文件 + 拼音），所以每次都要等一会儿。现在第二次进入直接命中内存。
 */
internal object AppListCache {
    @Volatile
    private var cached: List<AppListEntry>? = null
    private val mutex = Mutex()

    fun peek(): List<AppListEntry>? = cached

    suspend fun load(context: Context): List<AppListEntry> {
        cached?.let { return it }
        return mutex.withLock {
            cached ?: withContext(Dispatchers.IO) { loadAppMetadata(context) }
                .also { cached = it }
        }
    }
}

/** 按开关过滤 + 按选择排序。纯函数，便于单测。 */
internal fun filterAndSortApps(
    all: List<AppListEntry>,
    showSystem: Boolean,
    showFramework: Boolean,
    showOverlay: Boolean,
    sort: AppSort,
    descending: Boolean,
): List<AppListEntry> {
    val filtered = all.filter { app ->
        when {
            app.isOverlay -> showOverlay
            app.isFramework -> showFramework
            app.isSystem -> showSystem
            else -> true
        }
    }
    val comparator: Comparator<AppListEntry> = when (sort) {
        AppSort.NAME -> compareBy { it.label.lowercase() }
        AppSort.PACKAGE -> compareBy { it.packageName.lowercase() }
        AppSort.INSTALL_TIME -> compareBy { it.firstInstallTime }
        AppSort.UPDATE_TIME -> compareBy { it.lastUpdateTime }
    }
    return if (descending) filtered.sortedWith(comparator.reversed()) else filtered.sortedWith(comparator)
}

/**
 * 应用图标内存缓存。
 * 之前每次滚动 / 搜索都重新 decode 一张 96px 位图（同一应用反复解码）——
 * 滑出屏幕再回来要重解一遍，搜索切换结果列表时更明显。现在同一包名只解一次。
 */
private object AppIconCache {
    private val cache = android.util.LruCache<String, ImageBitmap>(160)

    fun get(packageName: String): ImageBitmap? = cache.get(packageName)

    fun put(packageName: String, value: ImageBitmap) {
        cache.put(packageName, value)
    }
}

/** 按需解码单个应用图标（IO 线程调用；命中缓存直接返回）。 */
private fun loadAppIcon(context: Context, packageName: String): ImageBitmap? {
    AppIconCache.get(packageName)?.let { return it }
    return runCatching {
        val pm = context.packageManager
        val drawable = pm.getApplicationIcon(packageName)
        val px = 96
        val bmp = android.graphics.Bitmap.createBitmap(px, px, android.graphics.Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, px, px)
        drawable.draw(android.graphics.Canvas(bmp))
        bmp.asImageBitmap().also { AppIconCache.put(packageName, it) }
    }.getOrNull()
}

private fun copyApkToCache(context: Context, sourceDir: String, label: String): java.io.File? = runCatching {
    val src = java.io.File(sourceDir)
    if (!src.exists()) return null
    val dir = java.io.File(context.cacheDir, "transfer/outbox").apply { mkdirs() }
    val safe = label.replace('/', '_').replace('\\', '_')
    val out = java.io.File(dir, "$safe.apk")
    src.inputStream().use { input ->
        out.outputStream().use { output -> input.copyTo(output, 256 * 1024) }
    }
    out
}.getOrNull()

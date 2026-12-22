package com.ashcrest.omni.feature.transfer

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ashcrest.omni.core.common.text.Formats
import com.ashcrest.omni.core.transfer.collectFolderFiles
import com.ashcrest.omni.core.ui.component.GroupGutter
import com.ashcrest.omni.core.ui.component.LocalTopAppBarCenterObstructionStart
import com.ashcrest.omni.core.ui.component.LocalTopAppBarTitleAlpha
import com.ashcrest.omni.core.ui.component.ModalOverlayHost
import com.ashcrest.omni.core.ui.component.PageBottomSpacer
import com.ashcrest.omni.core.ui.component.SettingsGroup
import com.ashcrest.omni.core.ui.component.TextInputDialog
import com.ashcrest.omni.core.ui.component.TopLayer
import com.ashcrest.omni.core.ui.component.overScrollVertical
import com.ashcrest.omni.core.ui.component.rememberAllowProgressiveBlur
import com.ashcrest.omni.core.ui.component.rememberIsContentScrolled
import com.ashcrest.omni.core.ui.component.rememberTopAppBarExpandable
import com.ashcrest.omni.core.ui.component.topBarStartInset
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.launch
import kotlin.math.abs
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Checkbox as MiuixCheckbox
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassPopupItem
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.glass.GlassTransformPopup
import top.yukonga.miuix.kmp.glass.glassPopupAnchor
import top.yukonga.miuix.kmp.glass.glassPopupAnchorContent
import top.yukonga.miuix.kmp.glass.rememberGlassPopupAnchor
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Dialer
import top.yukonga.miuix.kmp.icon.symbol.Document
import top.yukonga.miuix.kmp.icon.symbol.File
import top.yukonga.miuix.kmp.icon.symbol.Folder
import top.yukonga.miuix.kmp.icon.symbol.Image
import top.yukonga.miuix.kmp.icon.symbol.More
import top.yukonga.miuix.kmp.icon.symbol.Phone
import top.yukonga.miuix.kmp.icon.symbol.FlipPhone
import top.yukonga.miuix.kmp.icon.symbol.Iphone
import top.yukonga.miuix.kmp.icon.symbol.Computer
import top.yukonga.miuix.kmp.icon.symbol.PadMyDevice
import com.ashcrest.omni.feature.transfer.icons.QrCode
import top.yukonga.miuix.kmp.icon.symbol.Send
import top.yukonga.miuix.kmp.icon.symbol.Scan
import top.yukonga.miuix.kmp.icon.symbol.ScreenCapture
import top.yukonga.miuix.kmp.symbol.SymbolWeights
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import com.ashcrest.omni.core.ui.component.rememberTabPagerState
import com.ashcrest.omni.core.ui.component.pageTopPadding
import com.ashcrest.omni.core.ui.component.TopBarIconButton
import com.ashcrest.omni.core.ui.component.TopBarActionRow
import androidx.compose.runtime.key
import kotlinx.coroutines.flow.first
import top.yukonga.miuix.kmp.glass.GlassSegmentedTabRow

/**
 * 文件传输页（一级 Tab「传输」）。
 *
 * ## 页面结构
 *
 * 顶栏下方是 `GlassSegmentedTabRow` 分段 Tab：**接收文件** / **发送文件**，
 * 内容用 `HorizontalPager` 承载（与下载页同一套 TabPagerState 协调器）。
 *
 * - 接收文件：本机地址 / 二维码配对入口 → 监听端口与开始/停止 → 最近接收
 * - 发送文件：顶部选择卡片（媒体 / 文件 / 应用 / 剪贴板 / 文本 / 文件夹）
 *   → 附近设备 → 对端地址 / 端口 / 指纹 → 发送 → 进度 → 目录同步
 *
 * 顶栏：
 * - 左侧 QrCode → 二维码配对二级页（本机配对码 / 扫码 / 粘贴）
 * - 右侧 Send → 传输历史；Scan → 相机扫码；More → 传输设置 / 关于
 */
@Composable
fun TransferScreen(
    contentPadding: PaddingValues,
    blurEnabled: Boolean = true,
    onOpenTransferSettings: () -> Unit = {},
    onOpenTransferAbout: () -> Unit = {},
    onOpenQrPage: () -> Unit = {},
    onOpenTransferHistory: () -> Unit = {},
    onOpenAppPicker: () -> Unit = {},
    viewModel: TransferViewModel = sharedTransferViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val backdrop = rememberLayerBackdrop(backgroundColor = MiuixTheme.colorScheme.surface)
    val allowProgressiveBlur = rememberAllowProgressiveBlur()

    // 顶部分段 Tab：接收文件 / 发送文件（与下载页同一套 TabPagerState + HorizontalPager）
    val tabs = remember { listOf("接收文件", "发送文件") }
    val pagerState = rememberPagerState(pageCount = { tabs.size })
    val tabState = rememberTabPagerState(pagerState)

    // ## 两个 Tab 共用一份滚动状态（顶栏的展开/收起跟随同一个 behavior）
    //
    // 之前「每页一份 behavior」会出现：一页滚上去顶栏收成小标题、另一页还在顶部是大标题，
    // 切换 Tab 后顶栏状态不一致（图 2 / 图 3）；按 Tab 重建顶栏又会让切换动画丢失。
    // 现在两页共用一个 `MiuixScrollBehavior`：任意一页滚动都会把顶栏收起，
    // 切到另一页时保持同一状态（保持小标题）。
    // 列表自身的滚动位置仍各自独立（receiveListState / sendListState），互不影响。
    val scrollBehavior = MiuixScrollBehavior()
    val receiveListState = rememberLazyListState()
    val sendListState = rememberLazyListState()

    // 顶栏跟随「选中的 Tab」而不是 pager 的 currentPage：
    // 切页动画期间 currentPage 会在两页之间来回翻转，顶栏的模糊带会跟着抖；
    // tabState.selectedPage 是点击即刻生效的目标页，切换时一步到位。
    val topBarPage = tabState.selectedPage.coerceIn(0, tabs.lastIndex)
    // 「按钮浮起」也跟随共享的滚动状态（与顶栏标题同一份状态，切 Tab 不会突变）
    val isContentScrolled by remember(scrollBehavior) {
        derivedStateOf {
            scrollBehavior.state.contentOffset < -1f || scrollBehavior.state.overscrollOffset < -1f
        }
    }

    // ## 列表内容变化 / 从二级页返回时对齐顶栏
    //
    // 顶栏的 heightOffset 只由 nestedScroll 驱动（用户滚动时）。而列表位置还会因为非滚动原因变化：
    // - 从应用选择 / 二维码等二级页返回时，rememberLazyListState 恢复了滚动位置，
    //   而 MiuixScrollBehavior 是新建的（展开态 0）；
    // - 选了文件 / 附近设备刷新后列表头部插入了新卡片，LazyColumn 的 key 锚定会把
    //   旧首个可见项推到第二个位置（index=1）。
    // 这两种情况都会让「顶栏大标题还画着、内容却已经滚在下面」。这里在布局完成后
    // 把顶栏状态对齐到列表的 canScrollBackward；tab 切换不触发（两页共用一份滚动状态是预期行为）。
    val pickedCount = state.pickedFiles.size
    LaunchedEffect(pickedCount) {
        val sb = scrollBehavior.state
        if (!(sb.heightOffsetLimit.isFinite() && sb.heightOffsetLimit > -1_000_000f)) {
            snapshotFlow { sb.heightOffsetLimit }.first { it.isFinite() && it > -1_000_000f }
        }
        withFrameNanos { }
        withFrameNanos { }
        val list = if (topBarPage == 0) receiveListState else sendListState
        val target = if (list.canScrollBackward) sb.heightOffsetLimit else 0f
        if (abs(sb.heightOffset - target) > 1f) {
            sb.heightOffset = target
            sb.contentOffset = target
            sb.overscrollOffset = 0f
        }
    }

    // More 菜单：GlassTransformPopup 的锚点与开关状态
    val moreAnchor = rememberGlassPopupAnchor()
    var moreMenuOpen by remember { mutableStateOf(false) }

    // 附近设备自动发现：只在**已经拿到**局域网权限时静默启动，
    // 缺权限时不弹系统对话框（用户没点任何东西），而是在卡片里给一个「开启」按钮。
    var hasLocalNetworkPermission by remember {
        mutableStateOf(
            android.os.Build.VERSION.SDK_INT < 37 || ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_LOCAL_NETWORK,
            ) == PackageManager.PERMISSION_GRANTED,
        )
    }
    LaunchedEffect(state.nearbyEnabled, hasLocalNetworkPermission) {
        if (state.nearbyEnabled && hasLocalNetworkPermission) {
            viewModel.startDiscovery()
        }
    }

    // ---- 局域网运行时权限（Android 17+）----
    var pendingLocalNetworkAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val localNetworkLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val action = pendingLocalNetworkAction
        pendingLocalNetworkAction = null
        if (granted) {
            hasLocalNetworkPermission = true
            action?.invoke()
        } else {
            Toast.makeText(context, "需要「本地网络」权限才能收发文件，请在系统设置中允许", Toast.LENGTH_LONG).show()
        }
    }

    /**
     * 确保局域网权限后执行 [action]。
     *
     * 只在 Android 17+（API 37）申请：低版本没有这个权限，checkSelfPermission 永远 DENIED。
     * 低版本按系统约定局域网访问隐式放行（与 localsend 一致）。
     */
    fun withLocalNetwork(action: () -> Unit) {
        if (android.os.Build.VERSION.SDK_INT < 37) {
            action()
            return
        }
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_LOCAL_NETWORK,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            action()
        } else {
            pendingLocalNetworkAction = action
            localNetworkLauncher.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
        }
    }

    // 一次性事件 → Toast
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is TransferEvent.Message ->
                    Toast.makeText(context, event.text, Toast.LENGTH_SHORT).show()
            }
        }
    }

    // ---- 各类选择器 ----

    // 文件：SAF 多选
    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        uris.forEach { uri ->
            val name = queryDisplayName(context, uri) ?: uri.lastPathSegment ?: "未知文件"
            scope.launch {
                val copied = copyToCache(context, uri, name)
                if (copied != null) {
                    viewModel.onFilePicked(
                        copied.name, copied.absolutePath, copied.length(),
                        kind = TransferViewModel.PickKind.FILE,
                    )
                }
            }
        }
    }

    // 媒体：图片 / 视频分开选（「媒体」按钮先弹类型选择，再启动对应单类型的厂商图库多选）。
    //
    // 之前用 `VendorGalleryMultiPickContract()`（type = "*/*" + EXTRA_MIME_TYPES [image/*, video/*]）
    // 想一次选两种媒体，但部分 ROM 的厂商图库在混合类型下只展示图片、选不到视频。
    // 拆成 image/* 与 video/* 两个单类型多选后，图片和视频都能多选，也都保留厂商图库的相册分类。
    fun onMediaUris(uris: List<android.net.Uri>) {
        uris.forEach { uri ->
            val name = queryDisplayName(context, uri) ?: uri.lastPathSegment ?: "媒体文件"
            scope.launch {
                val copied = copyToCache(context, uri, name)
                if (copied != null) {
                    viewModel.onFilePicked(
                        copied.name, copied.absolutePath, copied.length(),
                        kind = TransferViewModel.PickKind.MEDIA,
                    )
                }
            }
        }
    }

    val imagePicker = rememberLauncherForActivityResult(
        contract = com.ashcrest.omni.core.system.picker.VendorGalleryMultiPickContract("image/*"),
    ) { uris -> if (uris.isNotEmpty()) onMediaUris(uris) }

    val videoPicker = rememberLauncherForActivityResult(
        contract = com.ashcrest.omni.core.system.picker.VendorGalleryMultiPickContract("video/*"),
    ) { uris -> if (uris.isNotEmpty()) onMediaUris(uris) }

    // 文件夹：递归收集目录内文件
    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { treeUri ->
        if (treeUri != null) {
            val taken = runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }.isSuccess
            scope.launch {
                val files = collectFolderFiles(context, treeUri)
                if (files.isEmpty()) {
                    Toast.makeText(context, "该目录下没有可发送的文件", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "已加入 ${files.size} 个文件", Toast.LENGTH_SHORT).show()
                }
                files.forEach { (name, uri) ->
                    val copied = copyToCache(context, uri, name)
                    if (copied != null) {
                        viewModel.onFilePicked(
                            copied.name, copied.absolutePath, copied.length(),
                            kind = TransferViewModel.PickKind.FOLDER,
                        )
                    }
                }
                if (!taken) {
                    // 授权未能持久化不阻塞本次发送：本次会话内仍可读
                }
            }
        }
    }

    // 扫码：配对成功后若已选好文件，直接发送
    val scanLauncher = rememberLauncherForActivityResult(
        contract = ScanContract(),
    ) { result ->
        val text = result?.contents
        if (!text.isNullOrBlank()) {
            viewModel.applyPairingCode(text, autoSend = true)
        }
    }
    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            scanLauncher.launch(
                ScanOptions()
                    .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                    .setPrompt("对准对方的 Omni 配对码")
                    .setBeepEnabled(false)
                    .setOrientationLocked(false),
            )
        } else {
            Toast.makeText(context, "需要相机权限才能扫码", Toast.LENGTH_SHORT).show()
        }
    }
    val startScan: () -> Unit = {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            scanLauncher.launch(
                ScanOptions()
                    .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                    .setPrompt("对准对方的 Omni 配对码")
                    .setBeepEnabled(false)
                    .setOrientationLocked(false),
            )
        } else {
            cameraLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    // 剪贴板：把剪贴板文本落成 .txt 文件加入发送列表
    val pickClipboard: () -> Unit = {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        val clip = cm.primaryClip
        val text = if (clip != null && clip.itemCount > 0) {
            clip.getItemAt(0).coerceToText(context)?.toString()
        } else null
        if (text.isNullOrBlank()) {
            Toast.makeText(context, "剪贴板里没有文本", Toast.LENGTH_SHORT).show()
        } else {
            val file = writeTextToCache(context, "剪贴板_${System.currentTimeMillis()}.txt", text)
            if (file != null) {
                viewModel.onFilePicked(
                    file.name, file.absolutePath, file.length(),
                    kind = TransferViewModel.PickKind.CLIPBOARD,
                )
                Toast.makeText(context, "已加入剪贴板文本", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // 文本输入弹窗
    var showTextDialog by remember { mutableStateOf(false) }
    val textInputState = rememberTextFieldState()

    // 已选卡片：编辑模式（点击缩略图移除）与「添加」BottomSheet
    var editMode by remember { mutableStateOf(false) }
    var showAddSheet by remember { mutableStateOf(false) }
    // 「媒体」类型选择（图片 / 视频）BottomSheet
    var showMediaChooser by remember { mutableStateOf(false) }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MiuixTheme.colorScheme.surface,
        topBar = {
            GlassTopAppBar(
                title = "文件传输",
                progressiveBlur = blurEnabled && allowProgressiveBlur,
                expandable = rememberTopAppBarExpandable(),
                contentModifier = Modifier.topBarStartInset(),
                centerObstructionStart = LocalTopAppBarCenterObstructionStart.current,
                titleAlpha = LocalTopAppBarTitleAlpha.current,
                backdrop = if (blurEnabled) backdrop else null,
                scrollBehavior = scrollBehavior,
                isContentScrolled = isContentScrolled,
                navigationIcon = {
                    // 左上角与右上角共用同一个 TopBarIconButton
                    TopBarIconButton(
                        icon = remember {
                            MiuixIcons.Symbol.QrCode.toImageVector(defaultSize = 28.dp)
                        },
                        contentDescription = "二维码配对",
                        onClick = onOpenQrPage,
                    )
                },
                actions = {
                    // 多个动作按钮的统一间距走 TopBarActionRow（8.dp，与其它页面共享）
                    TopBarActionRow {
                        TopBarIconButton(
                            icon = remember {
                                MiuixIcons.Symbol.Send.toImageVector(defaultSize = 28.dp)
                            },
                            contentDescription = "传输历史",
                            onClick = onOpenTransferHistory,
                        )
                        TopBarIconButton(
                            icon = remember {
                                MiuixIcons.Symbol.Scan.toImageVector(defaultSize = 28.dp)
                            },
                            contentDescription = "扫码配对",
                            onClick = { startScan() },
                        )
                        TopBarIconButton(
                            icon = remember {
                                MiuixIcons.Symbol.More.toImageVector(defaultSize = 28.dp)
                            },
                            contentDescription = "更多",
                            onClick = { moreMenuOpen = true },
                            modifier = Modifier.glassPopupAnchor(moreAnchor, cornerRadius = 24.dp),
                            iconModifier = Modifier.glassPopupAnchorContent(moreAnchor),
                        )
                    }
                },
                bottomContent = {
                    // 顶部分段：接收文件 / 发送文件
                    // backdrop 必须是非空 Backdrop（与顶栏同一个 LayerBackdrop）；
                    // surfaceAlpha 在关闭模糊时置 0，避免玻璃层发灰。
                    GlassSegmentedTabRow(
                        tabs = tabs,
                        selectedIndex = tabState.selectedPage,
                        onSelect = { index -> tabState.animateToPage(index) },
                        backdrop = backdrop,
                        surfaceAlpha = if (blurEnabled) 1f else 0f,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = GroupGutter)
                            .padding(bottom = 8.dp),
                    )
                },
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .layerBackdrop(backdrop),
        ) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
                verticalAlignment = Alignment.Top,
                overscrollEffect = null,
                userScrollEnabled = !moreMenuOpen && !showAddSheet && !showTextDialog && !showMediaChooser,
            ) { page ->
                val pageListState = if (page == 0) receiveListState else sendListState
                LazyColumn(
                    state = pageListState,
                    modifier = Modifier
                        .fillMaxSize()
                        .scrollEndHaptic()
                        // 两个 Tab 共用同一份 scrollBehavior（顶栏状态共享）
                        .overScrollVertical(scrollBehavior)
                        .nestedScroll(scrollBehavior.nestedScrollConnection),
                    contentPadding = PaddingValues(
                        // 首张卡片与顶栏（含分段 Tab）之间留 12.dp：
                        // Miuix 规范里分组卡片与标题/顶栏的外部间距是 12.dp
                        // （HomeScreen 同样写法；之前直接贴 innerPadding 会压在标题下沿）
                        top = pageTopPadding(innerPadding),
                        bottom = contentPadding.calculateBottomPadding(),
                    ),
                ) {
                    when (page) {
                        // ---------------- 接收文件 ----------------
                        0 -> {
                item(key = "localInfo") {
                    SettingsGroup(title = "本机") {
                        BasicComponent(
                            title = "本机地址",
                            summary = if (state.localAddress.isBlank()) {
                                "未获取到局域网地址"
                            } else {
                                "${state.localAddress}:${state.port}"
                            },
                        )
                        BasicComponent(
                            title = "二维码配对",
                            summary = "让对方扫码，或把本机配对码发给对方",
                            onClick = onOpenQrPage,
                        )
                    }
                }

                item(key = "receive") {
                    SettingsGroup(title = "接收") {
                        PortRow(
                            title = "监听端口",
                            value = state.port,
                            onValueChange = viewModel::setPort,
                        )
                        BasicComponent(
                            title = if (state.receiving) "正在监听…" else "等待接收",
                            summary = if (state.receiving) {
                                "对端扫描本机二维码或输入地址、端口后即可发送"
                            } else {
                                "点击右侧按钮开始监听一次接收会话"
                            },
                            endActions = {
                                TextButton(
                                    text = if (state.receiving) "停止" else "开始",
                                    onClick = {
                                        if (state.receiving) viewModel.stopReceive() else
                                            withLocalNetwork { viewModel.startReceive() }
                                    },
                                )
                            },
                        )
                        state.lastReceived?.let { got ->
                            BasicComponent(
                                title = "最近接收：${got.fileName}",
                                summary = buildString {
                                    append("${Formats.bytes(got.size)} · 校验通过")
                                    if (got.uri != null) append(" · 已保存到 Download/Omni/OmniTransfer")
                                },
                            )
                        }
                    }
                }

                        }

                        // ---------------- 发送文件 ----------------
                        else -> {
                item(key = "sourceCard") {
                    if (state.pickedFiles.isEmpty()) {
                        TransferSourceCard(
                            onPickMedia = { showMediaChooser = true },
                            onPickFile = { filePicker.launch(arrayOf("*/*")) },
                            onPickApp = { onOpenAppPicker() },
                            onPickClipboard = pickClipboard,
                            onPickText = {
                                textInputState.setTextAndPlaceCursorAtEnd("")
                                showTextDialog = true
                            },
                            onPickFolder = { folderPicker.launch(null) },
                        )
                    } else {
                        PickedSourceCard(
                            files = state.pickedFiles,
                            editMode = editMode,
                            onToggleEdit = { editMode = !editMode },
                            onRemove = { viewModel.removePickedFile(it.path) },
                            onAdd = { showAddSheet = true },
                        )
                    }
                }

                // 附近设备：只列手机 / 平板 / 电脑（未知设备不显示）
                if (state.nearbyEnabled) {
                    item(key = "nearby") {
                        SettingsGroup(title = "附近设备") {
                            if (state.peers.isEmpty()) {
                                BasicComponent(
                                    title = when {
                                        !hasLocalNetworkPermission -> "需要「本地网络」权限"
                                        state.discovering -> "正在搜索…"
                                        else -> "未发现设备"
                                    },
                                    summary = if (!hasLocalNetworkPermission) {
                                        "Android 17 起，局域网发现需要该权限"
                                    } else {
                                        "请确保双方的「附近设备」都已打开，并在同一 Wi-Fi"
                                    },
                                    endActions = {
                                        if (!hasLocalNetworkPermission) {
                                            TextButton(
                                                text = "开启",
                                                onClick = { withLocalNetwork { } },
                                            )
                                        }
                                    },
                                )
                            }
                            state.peers.forEach { peer ->
                                val kind = com.ashcrest.omni.core.transfer.classifyPeerDevice(
                                    peer.deviceName, peer.declaredKind,
                                )
                                val selected = peer.instance in state.selectedPeers
                                BasicComponent(
                                    title = peer.deviceName.ifBlank { peer.address },
                                    summary = "${kind.label} · ${peer.address}:${peer.port}" +
                                        if (selected) " · 已勾选群发" else "",
                                    startAction = {
                                        Icon(
                                            imageVector = remember(kind) {
                                                deviceIcon(kind).toImageVector(defaultSize = 24.dp)
                                            },
                                            contentDescription = kind.label,
                                        )
                                    },
                                    onClick = { viewModel.applyPeer(peer) },
                                    endActions = {
                                        MiuixCheckbox(
                                            state = androidx.compose.ui.state.ToggleableState(selected),
                                            onClick = { viewModel.togglePeerSelection(peer.instance) },
                                        )
                                    },
                                )
                            }
                            if (state.selectedPeers.isNotEmpty()) {
                                BasicComponent(
                                    title = "群发到 ${state.selectedPeers.size} 台设备",
                                    summary = if (state.groupSending) "正在并发发送…" else "勾选即视为对该设备的授权",
                                    endActions = {
                                        TextButton(
                                            text = if (state.groupSending) "发送中" else "群发",
                                            onClick = { withLocalNetwork { viewModel.startGroupSend() } },
                                            enabled = !state.groupSending && state.pickedFiles.isNotEmpty(),
                                        )
                                    },
                                )
                            }
                        }
                    }
                }

                item(key = "send") {
                    SettingsGroup(title = "发送") {
                        PortRow(
                            title = "对端地址",
                            value = state.peerHost,
                            placeholder = "例如 192.168.1.20",
                            numeric = false,
                            onValueChange = viewModel::setPeerHost,
                        )
                        PortRow(
                            title = "对端端口",
                            value = state.peerPort,
                            onValueChange = viewModel::setPeerPort,
                        )
                        if (state.verifyFingerprint) {
                            PortRow(
                                title = "对端指纹",
                                value = state.peerFingerprint,
                                placeholder = "64 位十六进制指纹（扫码/发现会自动填入）",
                                numeric = false,
                                onValueChange = viewModel::setPeerFingerprint,
                            )
                        }
                        state.pickedFiles.forEach { f ->
                            BasicComponent(
                                title = f.name,
                                summary = Formats.bytes(f.size),
                                endActions = {
                                    TextButton(text = "移除", onClick = { viewModel.removePickedFile(f.path) })
                                },
                            )
                        }
                    }
                }

                if (state.sending) {
                    item(key = "progress") {
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = GroupGutter)
                                .padding(bottom = GroupGutter),
                            cornerRadius = CardDefaults.CornerRadius,
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Text(
                                    text = state.progressLabel.ifBlank { "传输中…" },
                                    style = MiuixTheme.textStyles.main,
                                )
                                Spacer(Modifier.height(8.dp))
                                LinearProgressIndicator(
                                    progress = { state.progress },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Spacer(Modifier.height(10.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    TextButton(
                                        text = if (state.paused) "继续" else "暂停",
                                        onClick = {
                                            if (state.paused) viewModel.resumeTransfer()
                                            else viewModel.pauseTransfer()
                                        },
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(
                                        text = "取消传输",
                                        onClick = viewModel::cancelTransfer,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }
                }

                item(key = "sendButton") {
                    Button(
                        onClick = { withLocalNetwork { viewModel.sendPickedFile() } },
                        enabled = !state.sending && state.pickedFiles.isNotEmpty(),
                        colors = ButtonDefaults.buttonColorsPrimary(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = GroupGutter)
                            .padding(bottom = GroupGutter),
                    ) {
                        Text(
                            text = if (state.sending) "发送中…" else "发送文件",
                            style = MiuixTheme.textStyles.button,
                        )
                    }
                }

                if (state.groupProgress.isNotEmpty()) {
                    item(key = "groupProgress") {
                        SettingsGroup(title = "群发进度") {
                            state.groupProgress.forEach { g ->
                                BasicComponent(
                                    title = g.taskId,
                                    summary = buildString {
                                        append(
                                            when (g.status) {
                                                "done" -> "完成"
                                                "failed" -> "失败"
                                                else -> "${(g.fraction * 100).toInt()}%"
                                            },
                                        )
                                        if (g.error.isNotBlank()) append(" · ${g.error}")
                                    },
                                )
                            }
                        }
                    }
                }

                item(key = "sync") {
                    SettingsGroup(title = "目录同步") {
                        BasicComponent(
                            title = "本地同步目录",
                            summary = state.syncRoot.ifBlank { "初始化中…" },
                        )
                        BasicComponent(
                            title = if (state.syncPreviewing) "预览中…" else "预览差异",
                            summary = "只读：拉对端清单后比较，不会写入任何文件",
                            endActions = {
                                TextButton(
                                    text = if (state.syncPreviewing) "请稍候" else "预览",
                                    onClick = { withLocalNetwork { viewModel.previewSync() } },
                                    enabled = !state.syncPreviewing && !state.syncApplying,
                                )
                            },
                        )
                        state.syncChanges.take(10).forEach { c ->
                            BasicComponent(
                                title = "${changeLabel(c.kind)} · ${c.path}",
                                summary = if (c.kind == "deleted") {
                                    "对端多出的文件；默认不删除"
                                } else {
                                    Formats.bytes(c.size)
                                },
                            )
                        }
                        if (state.syncChanges.isNotEmpty()) {
                            BasicComponent(
                                title = "应用同步",
                                summary = "只上传新增/修改的文件，不删除对端文件",
                                endActions = {
                                    TextButton(
                                        text = if (state.syncApplying) "同步中" else "执行",
                                        onClick = { withLocalNetwork { viewModel.applySync() } },
                                        enabled = !state.syncApplying,
                                    )
                                },
                            )
                        }
                    }
                }

                        }
                    }
                    item(key = "bottom") { PageBottomSpacer() }
                }
            }

            ModalOverlayHost(active = moreMenuOpen)

            // More 菜单：GlassTransformPopup（从 More 图标处形变展开）
            TopLayer {
                GlassTransformPopup(
                    show = moreMenuOpen,
                    onDismissRequest = { moreMenuOpen = false },
                    anchor = moreAnchor,
                    backdrop = if (blurEnabled) backdrop else null,
                    anchorContent = {
                        Icon(
                            imageVector = remember { MiuixIcons.Symbol.More.toImageVector(defaultSize = 28.dp) },
                            contentDescription = null,
                        )
                    },
                    simplified = true,
                    horizontalAlignment = Alignment.End,
                    gap = 8.dp,
                ) {
                    GlassPopupItem(
                        text = "传输设置",
                        onClick = {
                            moreMenuOpen = false
                            onOpenTransferSettings()
                        },
                    )
                    GlassPopupItem(
                        text = "关于",
                        onClick = {
                            moreMenuOpen = false
                            onOpenTransferAbout()
                        },
                    )
                }
            }

            // 文本发送弹窗
            TextInputDialog(
                show = showTextDialog,
                backdrop = if (blurEnabled) backdrop else null,
                title = "发送文本",
                summary = "文本将保存为 .txt 文件发送给对端",
                textState = textInputState,
                onDismiss = { showTextDialog = false },
                onConfirm = {
                    val text = textInputState.text.toString()
                    if (text.isBlank()) {
                        Toast.makeText(context, "请输入文本内容", Toast.LENGTH_SHORT).show()
                    } else {
                        val file = writeTextToCache(context, "文本_${System.currentTimeMillis()}.txt", text)
                        if (file != null) {
                            viewModel.onFilePicked(
                                file.name, file.absolutePath, file.length(),
                                kind = TransferViewModel.PickKind.TEXT,
                            )
                        }
                        showTextDialog = false
                    }
                },
                lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 1, maxHeightInLines = 6),
            )

            // 添加菜单（GlassBottomSheet）
            TransferAddSheet(
                show = showAddSheet,
                onDismiss = { showAddSheet = false },
                backdrop = if (blurEnabled) backdrop else null,
                onPickMedia = {
                    showAddSheet = false
                    showMediaChooser = true
                },
                onPickFile = {
                    showAddSheet = false
                    filePicker.launch(arrayOf("*/*"))
                },
                onPickApp = {
                    showAddSheet = false
                    onOpenAppPicker()
                },
                onPickClipboard = {
                    showAddSheet = false
                    pickClipboard()
                },
                onPickText = {
                    showAddSheet = false
                    textInputState.setTextAndPlaceCursorAtEnd("")
                    showTextDialog = true
                },
                onPickFolder = {
                    showAddSheet = false
                    folderPicker.launch(null)
                },
            )

            // 「媒体」先选类型（图片 / 视频），再按各自的单类型 MIME 打开厂商图库多选
            TransferMediaTypeSheet(
                show = showMediaChooser,
                onDismiss = { showMediaChooser = false },
                backdrop = if (blurEnabled) backdrop else null,
                onPickImages = {
                    showMediaChooser = false
                    imagePicker.launch(Unit)
                },
                onPickVideos = {
                    showMediaChooser = false
                    videoPicker.launch(Unit)
                },
            )
        }
    }
}

// ---------------------------------------------------------------- 顶部选择卡片

/**
 * 顶部选择卡片（未选文件时）。
 *
 * 六入口分两行：媒体 / 文件 / 应用，然后 剪贴板 / 文本 / 文件夹。
 * 样式对齐转换格式页的 SourceCard（Card + 标题 + 副标题 + 等宽图标按钮）。
 */
@Composable
private fun TransferSourceCard(
    onPickMedia: () -> Unit,
    onPickFile: () -> Unit,
    onPickApp: () -> Unit,
    onPickClipboard: () -> Unit,
    onPickText: () -> Unit,
    onPickFolder: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = GroupGutter)
            .padding(bottom = GroupGutter),
        cornerRadius = CardDefaults.CornerRadius,
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "选择一个要发送的文件",
                style = MiuixTheme.textStyles.body1,
                color = MiuixTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "支持媒体、文件、应用、剪贴板、文本与文件夹",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PickOptionButton(
                    label = "媒体",
                    icon = MiuixIcons.Symbol.Image,
                    onClick = onPickMedia,
                    modifier = Modifier.weight(1f),
                )
                PickOptionButton(
                    label = "文件",
                    icon = MiuixIcons.Symbol.File,
                    onClick = onPickFile,
                    modifier = Modifier.weight(1f),
                )
                PickOptionButton(
                    label = "应用",
                    icon = MiuixIcons.Symbol.Dialer,
                    onClick = onPickApp,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PickOptionButton(
                    label = "剪贴板",
                    icon = MiuixIcons.Symbol.ScreenCapture,
                    onClick = onPickClipboard,
                    modifier = Modifier.weight(1f),
                )
                PickOptionButton(
                    label = "文本",
                    icon = MiuixIcons.Symbol.Document,
                    onClick = onPickText,
                    modifier = Modifier.weight(1f),
                )
                PickOptionButton(
                    label = "文件夹",
                    icon = MiuixIcons.Symbol.Folder,
                    onClick = onPickFolder,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun PickOptionButton(
    label: String,
    icon: VariableSymbol,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(),
        modifier = modifier,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = remember(icon) {
                    icon.toImageVector(
                        weight = SymbolWeights.Regular,
                        defaultSize = 24.dp,
                    )
                },
                contentDescription = null,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = label,
                style = MiuixTheme.textStyles.footnote2,
            )
        }
    }
}

// ---------------------------------------------------------------- 输入行与工具

/** 输入行（端口 / 地址 / 指纹）。 */
@Composable
private fun PortRow(
    title: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String = "",
    numeric: Boolean = true,
) {
    val textState = rememberTextFieldState()
    LaunchedEffect(value) {
        if (textState.text.toString() != value) textState.setTextAndPlaceCursorAtEnd(value)
    }
    LaunchedEffect(textState) {
        snapshotFlow { textState.text.toString() }.collect(onValueChange)
    }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 8.dp),
        cornerRadius = CardDefaults.CornerRadius,
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(text = title, style = MiuixTheme.textStyles.main)
            Spacer(Modifier.height(6.dp))
            TextField(
                state = textState,
                modifier = Modifier.fillMaxWidth(),
                label = placeholder.ifBlank { title },
                useLabelAsPlaceholder = true,
                lineLimits = TextFieldLineLimits.SingleLine,
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (numeric) KeyboardType.Number else KeyboardType.Text,
                    imeAction = ImeAction.Done,
                ),
            )
        }
    }
}

// ---------------------------------------------------------------- 本地工具

private fun queryDisplayName(context: Context, uri: android.net.Uri): String? =
    runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
        }
    }.getOrNull()

/**
 * 把 SAF 文档复制到应用缓存，返回缓存文件。
 *
 * 原生层按**文件路径**流式读取（不做一次性读入内存），SAF 的 `content://`
 * 路径无法直接交给 Rust，所以这里先落一份缓存；发送完成后由系统缓存策略清理。
 */
private fun copyToCache(
    context: Context,
    uri: android.net.Uri,
    name: String,
): java.io.File? = runCatching {
    val dir = java.io.File(context.cacheDir, "transfer/outbox").apply { mkdirs() }
    val safeName = name.replace('/', '_').replace('\\', '_')
    val out = java.io.File(dir, safeName)
    context.contentResolver.openInputStream(uri)?.use { input ->
        out.outputStream().use { output -> input.copyTo(output, 256 * 1024) }
    } ?: return null
    out
}.getOrNull()

/** 把文本写成缓存文件，加入发送列表。 */
private fun writeTextToCache(context: Context, name: String, text: String): java.io.File? = runCatching {
    val dir = java.io.File(context.cacheDir, "transfer/outbox").apply { mkdirs() }
    val out = java.io.File(dir, name.replace('/', '_').replace('\\', '_'))
    out.writeText(text, Charsets.UTF_8)
    out
}.getOrNull()

/** 同步变更类型的中文标签。 */
private fun changeLabel(kind: String): String = when (kind) {
    "added" -> "新增"
    "modified" -> "修改"
    "deleted" -> "对端多余"
    else -> kind
}


/** 设备类型 → 图标。 */
private fun deviceIcon(kind: com.ashcrest.omni.core.transfer.PeerDeviceKind): VariableSymbol =
    when (kind) {
        com.ashcrest.omni.core.transfer.PeerDeviceKind.PHONE -> MiuixIcons.Symbol.Phone
        com.ashcrest.omni.core.transfer.PeerDeviceKind.FLIP_PHONE -> MiuixIcons.Symbol.FlipPhone
        com.ashcrest.omni.core.transfer.PeerDeviceKind.IPHONE -> MiuixIcons.Symbol.Iphone
        com.ashcrest.omni.core.transfer.PeerDeviceKind.TABLET -> MiuixIcons.Symbol.PadMyDevice
        com.ashcrest.omni.core.transfer.PeerDeviceKind.COMPUTER -> MiuixIcons.Symbol.Computer
        com.ashcrest.omni.core.transfer.PeerDeviceKind.UNKNOWN -> MiuixIcons.Symbol.Phone
    }

package com.ashcrest.omni.feature.transfer

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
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
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassPopupItem
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.glass.GlassTransformPopup
import top.yukonga.miuix.kmp.glass.glassPopupAnchor
import top.yukonga.miuix.kmp.glass.glassPopupAnchorContent
import top.yukonga.miuix.kmp.glass.rememberGlassPopupAnchor
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Document
import top.yukonga.miuix.kmp.icon.symbol.File
import top.yukonga.miuix.kmp.icon.symbol.Folder
import top.yukonga.miuix.kmp.icon.symbol.Image
import top.yukonga.miuix.kmp.icon.symbol.More
import top.yukonga.miuix.kmp.icon.symbol.Scan
import top.yukonga.miuix.kmp.icon.symbol.ScreenCapture
import top.yukonga.miuix.kmp.symbol.SymbolWeights
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

/**
 * 文件传输页（一级 Tab「传输」）。
 *
 * ## 页面结构
 *
 * 1. **顶部选择卡片** —— 媒体 / 文件 / 应用 / 剪贴板 / 文本 / 文件夹
 * 2. **接收** —— 端口输入 + 开始/停止监听
 * 3. **附近设备** —— mDNS 发现与群发勾选
 * 4. **发送** —— 对端地址 / 端口 / 指纹 + 已选列表 + 发送
 * 5. **目录同步 / 传输记录**
 *
 * 顶栏：
 * - 左侧 QrCode → 二维码配对二级页（本机配对码 / 扫码 / 粘贴）
 * - 右侧 Scan → 相机扫码，配对后若已选文件则直接发送
 * - 右侧 More → GlassTransformPopup：传输设置 / 关于
 */
@Composable
fun TransferScreen(
    contentPadding: PaddingValues,
    blurEnabled: Boolean = true,
    onOpenTransferSettings: () -> Unit = {},
    onOpenTransferAbout: () -> Unit = {},
    onOpenQrPage: () -> Unit = {},
    viewModel: TransferViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val history by viewModel.history.collectAsStateWithLifecycle(initialValue = emptyList())
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val backdrop = rememberLayerBackdrop(backgroundColor = MiuixTheme.colorScheme.surface)
    val scrollBehavior = MiuixScrollBehavior()
    val listState = rememberLazyListState()
    val isContentScrolled = rememberIsContentScrolled(scrollBehavior, listState)
    val allowProgressiveBlur = rememberAllowProgressiveBlur()

    // More 菜单：GlassTransformPopup 的锚点与开关状态
    val moreAnchor = rememberGlassPopupAnchor()
    var moreMenuOpen by remember { mutableStateOf(false) }

    // ---- 局域网运行时权限（Android 17+）----
    var pendingLocalNetworkAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val localNetworkLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val action = pendingLocalNetworkAction
        pendingLocalNetworkAction = null
        if (granted) {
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
                    viewModel.onFilePicked(copied.name, copied.absolutePath, copied.length())
                }
            }
        }
    }

    // 媒体：图片 + 视频一起选（多选）
    val mediaPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(),
    ) { uris ->
        uris.forEach { uri ->
            val name = queryDisplayName(context, uri) ?: uri.lastPathSegment ?: "媒体文件"
            scope.launch {
                val copied = copyToCache(context, uri, name)
                if (copied != null) {
                    viewModel.onFilePicked(copied.name, copied.absolutePath, copied.length())
                }
            }
        }
    }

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
                        viewModel.onFilePicked(copied.name, copied.absolutePath, copied.length())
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
                viewModel.onFilePicked(file.name, file.absolutePath, file.length())
                Toast.makeText(context, "已加入剪贴板文本", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // 文本输入弹窗
    var showTextDialog by remember { mutableStateOf(false) }
    val textInputState = rememberTextFieldState()

    // 应用选择弹窗
    var showAppPicker by remember { mutableStateOf(false) }
    var appEntries by remember { mutableStateOf<List<AppEntry>>(emptyList()) }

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
                    GlassIconButton(onClick = onOpenQrPage) {
                        Icon(
                            imageVector = QrCodeIcon,
                            contentDescription = "二维码配对",
                            tint = MiuixTheme.colorScheme.onSurface,
                        )
                    }
                },
                actions = {
                    GlassIconButton(onClick = { startScan() }) {
                        Icon(
                            imageVector = remember { MiuixIcons.Symbol.Scan.toImageVector(defaultSize = 28.dp) },
                            contentDescription = "扫码配对",
                            tint = MiuixTheme.colorScheme.onSurface,
                        )
                    }
                    GlassIconButton(
                        onClick = { moreMenuOpen = true },
                        modifier = Modifier.glassPopupAnchor(moreAnchor, cornerRadius = 24.dp),
                    ) {
                        Icon(
                            imageVector = remember { MiuixIcons.Symbol.More.toImageVector(defaultSize = 28.dp) },
                            contentDescription = "更多",
                            tint = MiuixTheme.colorScheme.onSurface,
                            modifier = Modifier.glassPopupAnchorContent(moreAnchor),
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .layerBackdrop(backdrop)
                    .scrollEndHaptic()
                    .overScrollVertical(scrollBehavior)
                    .nestedScroll(scrollBehavior.nestedScrollConnection),
                contentPadding = PaddingValues(
                    top = innerPadding.calculateTopPadding(),
                    bottom = contentPadding.calculateBottomPadding(),
                ),
            ) {
                item(key = "sourceCard") {
                    TransferSourceCard(
                        pickedCount = state.pickedFiles.size,
                        totalSize = state.pickedFiles.sumOf { it.size },
                        onPickMedia = {
                            mediaPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo),
                            )
                        },
                        onPickFile = { filePicker.launch(arrayOf("*/*")) },
                        onPickApp = {
                            val apps = loadInstalledApps(context)
                            appEntries = apps
                            if (apps.isEmpty()) {
                                Toast.makeText(context, "没有可发送的应用", Toast.LENGTH_SHORT).show()
                            } else {
                                showAppPicker = true
                            }
                        },
                        onPickClipboard = pickClipboard,
                        onPickText = {
                            textInputState.setTextAndPlaceCursorAtEnd("")
                            showTextDialog = true
                        },
                        onPickFolder = { folderPicker.launch(null) },
                        onClear = viewModel::clearPickedFile,
                    )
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

                item(key = "nearby") {
                    SettingsGroup(title = "附近设备") {
                        BasicComponent(
                            title = if (state.discovering) "正在搜索…" else "局域网设备",
                            summary = if (state.peers.isEmpty()) {
                                "确保双方在同一 Wi-Fi；没搜到可手动填地址或用配对码"
                            } else {
                                "点击设备自动填入地址与端口，连接时自动核对指纹"
                            },
                            endActions = {
                                if (state.peers.isEmpty()) {
                                    TextButton(
                                        text = if (state.discovering) "停止" else "搜索",
                                        onClick = {
                                            if (state.discovering) viewModel.stopDiscovery() else
                                                withLocalNetwork { viewModel.startDiscovery() }
                                        },
                                    )
                                }
                            },
                        )
                        state.peers.forEach { peer ->
                            val selected = peer.instance in state.selectedPeers
                            BasicComponent(
                                title = peer.deviceName.ifBlank { peer.address },
                                summary = "${peer.address}:${peer.port} · 指纹 ${peer.claimedFingerprint.take(12)}…" +
                                    if (selected) " · 已勾选群发" else "",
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

                item(key = "history") {
                    SettingsGroup(title = "传输记录") {
                        BasicComponent(
                            title = if (history.isEmpty()) "暂无记录" else "最近 ${history.size} 条",
                            summary = "只记录已完成的传输；实时状态以当前会话为准",
                            endActions = {
                                if (history.isNotEmpty()) {
                                    TextButton(text = "清空", onClick = viewModel::clearHistory)
                                }
                            },
                        )
                        history.take(8).forEach { item ->
                            BasicComponent(
                                title = "${if (item.direction == "send") "发送" else "接收"} · ${item.fileName}",
                                summary = buildString {
                                    append(Formats.bytes(item.size))
                                    append(" · ")
                                    append(if (item.status == "done") "校验通过" else item.status)
                                    if (item.peerName.isNotBlank()) append(" · ${item.peerName}")
                                },
                            )
                        }
                    }
                }

                item(key = "bottom") { PageBottomSpacer() }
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
                            viewModel.onFilePicked(file.name, file.absolutePath, file.length())
                        }
                        showTextDialog = false
                    }
                },
                lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 1, maxHeightInLines = 6),
            )

            // 应用选择弹窗
            AppPickerDialog(
                show = showAppPicker,
                backdrop = if (blurEnabled) backdrop else null,
                apps = appEntries,
                onDismiss = { showAppPicker = false },
                onPick = { entry ->
                    showAppPicker = false
                    scope.launch {
                        val src = java.io.File(entry.sourceDir)
                        val safeName = entry.label.replace('/', '_').replace('\\', '_') + ".apk"
                        val dest = copyPathToCache(context, src, safeName)
                        if (dest != null) {
                            viewModel.onFilePicked(dest.name, dest.absolutePath, dest.length())
                        } else {
                            Toast.makeText(context, "读取应用安装包失败", Toast.LENGTH_SHORT).show()
                        }
                    }
                },
            )
        }
    }
}

// ---------------------------------------------------------------- 顶部选择卡片

/** 一个可选择的应用安装包。 */
private data class AppEntry(val label: String, val packageName: String, val sourceDir: String)

@Composable
private fun TransferSourceCard(
    pickedCount: Int,
    totalSize: Long,
    onPickMedia: () -> Unit,
    onPickFile: () -> Unit,
    onPickApp: () -> Unit,
    onPickClipboard: () -> Unit,
    onPickText: () -> Unit,
    onPickFolder: () -> Unit,
    onClear: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = GroupGutter)
            .padding(bottom = GroupGutter),
        cornerRadius = CardDefaults.CornerRadius,
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            if (pickedCount == 0) {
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
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "已选择 $pickedCount 个文件",
                            style = MiuixTheme.textStyles.body1,
                            color = MiuixTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "共 ${Formats.bytes(totalSize)}",
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                    TextButton(text = "清空", onClick = onClear)
                }
            }
            Spacer(Modifier.height(12.dp))

            // 第一行：媒体 / 文件 / 应用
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
                    icon = MiuixIcons.Symbol.Folder,
                    onClick = onPickApp,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(8.dp))

            // 第二行：剪贴板 / 文本 / 文件夹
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

/** 应用选择弹窗：列出可启动的应用，点一个把它的 base APK 加入发送列表。 */
@Composable
private fun AppPickerDialog(
    show: Boolean,
    backdrop: Backdrop?,
    apps: List<AppEntry>,
    onDismiss: () -> Unit,
    onPick: (AppEntry) -> Unit,
) {
    GlassDialog(
        show = show,
        onDismissRequest = onDismiss,
        backdrop = backdrop,
        title = "选择应用",
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 360.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            apps.forEach { app ->
                BasicComponent(
                    title = app.label,
                    summary = app.packageName,
                    onClick = { onPick(app) },
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        GlassDialogButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
            Text(text = "取消", style = MiuixTheme.textStyles.button)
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

/** 把任意本地文件（例如应用的 base.apk）复制到缓存。 */
private fun copyPathToCache(context: Context, src: java.io.File, name: String): java.io.File? = runCatching {
    if (!src.exists() || !src.isFile) return null
    val dir = java.io.File(context.cacheDir, "transfer/outbox").apply { mkdirs() }
    val out = java.io.File(dir, name.replace('/', '_').replace('\\', '_'))
    src.inputStream().use { input ->
        out.outputStream().use { output -> input.copyTo(output, 256 * 1024) }
    }
    out
}.getOrNull()

/** 列出可启动的应用（需要 manifest 的 MAIN/LAUNCHER `<queries>` 才能看到其它应用）。 */
private fun loadInstalledApps(context: Context): List<AppEntry> = runCatching {
    val pm = context.packageManager
    val intent = android.content.Intent(android.content.Intent.ACTION_MAIN)
        .addCategory(android.content.Intent.CATEGORY_LAUNCHER)
    pm.queryIntentActivities(intent, 0)
        .mapNotNull { ri ->
            val ai = ri.activityInfo?.applicationInfo ?: return@mapNotNull null
            AppEntry(
                label = ri.loadLabel(pm).toString(),
                packageName = ai.packageName,
                sourceDir = ai.sourceDir,
            )
        }
        .distinctBy { it.packageName }
        .sortedBy { it.label.lowercase() }
}.getOrDefault(emptyList())

/** 同步变更类型的中文标签。 */
private fun changeLabel(kind: String): String = when (kind) {
    "added" -> "新增"
    "modified" -> "修改"
    "deleted" -> "对端多余"
    else -> kind
}

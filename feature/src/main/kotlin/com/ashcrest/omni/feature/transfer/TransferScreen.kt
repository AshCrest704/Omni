package com.ashcrest.omni.feature.transfer

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.ContextCompat
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ashcrest.omni.core.common.text.Formats
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.input.nestedscroll.nestedScroll
import com.ashcrest.omni.core.ui.component.LocalTopAppBarCenterObstructionStart
import com.ashcrest.omni.core.ui.component.LocalTopAppBarTitleAlpha
import com.ashcrest.omni.core.ui.component.overScrollVertical
import com.ashcrest.omni.core.ui.component.rememberAllowProgressiveBlur
import com.ashcrest.omni.core.ui.component.rememberIsContentScrolled
import com.ashcrest.omni.core.ui.component.rememberTopAppBarExpandable
import com.ashcrest.omni.core.ui.component.topBarStartInset
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import com.ashcrest.omni.core.transfer.collectFolderFiles
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.ashcrest.omni.core.ui.component.GroupGutter
import com.ashcrest.omni.core.ui.component.PageBottomSpacer
import com.ashcrest.omni.core.ui.component.SettingsGroup
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Checkbox as MiuixCheckbox
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 文件传输页（一级 Tab「文件传输」）。
 *
 * ## 页面结构
 *
 * 1. **本机身份** —— 证书指纹（只读，点击复制），告知用户「对方要填这个」
 * 2. **接收** —— 端口输入 + 开始/停止监听；成功后显示文件名与大小
 * 3. **发送** —— 对端地址 / 端口 / 指纹 + 选择文件 + 发送
 * 4. **说明** —— 当前能力与限制（诚实标注未实现部分）
 *
 * ## 安全提示必须可见
 *
 * 指纹是防中间人的唯一凭据，页面必须让用户**看到并核对**，
 * 不能藏进「高级设置」（文档 18.7/18.8）。
 */
@Composable
fun TransferScreen(
    contentPadding: PaddingValues,
    blurEnabled: Boolean = true,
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

    // ---- 局域网运行时权限（Android 17+）----
    //
    // mDNS 发现与设备直连都受 ACCESS_LOCAL_NETWORK 管控；
    // 没有它系统会用自己的「选择设备」弹窗接管，应用拿不到连接。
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
     * 只在 Android 17+（API 37）申请：ACCESS_LOCAL_NETWORK 是 17 才引入的运行时权限，
     * 低版本没有这个权限，checkSelfPermission 永远 DENIED，不判版本会弹出无法授予的请求。
     * 低版本按系统约定局域网访问隐式放行，与 localsend 的做法一致（同样 SDK_INT >= 37 才检查）。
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

    // 文件选择器（系统 SAF），只允许单选
    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        uris.forEach { uri ->
            val name = queryDisplayName(context, uri) ?: uri.lastPathSegment ?: "未知文件"
            // SAF uri 不能直接给原生路径：复制到应用缓存后再发，保证 Rust 能按路径流式读取
            scope.launch {
                val copied = copyToCache(context, uri, name)
                if (copied != null) {
                    viewModel.onFilePicked(copied.name, copied.absolutePath, copied.length())
                }
            }
        }
    }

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
            )
        },
    ) { innerPadding ->
        // 文件夹选择器：递归收集目录内的普通文件（阶段 3）。
    //
    // 说明：暂不保留目录层级 —— 接收端只按文件名落盘。保留层级需要协议扩展
    // （相对路径字段 + 路径校验），是阶段 4 的工作。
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

    // 二维码：本机配对码渲染成图（缓存随配对码变化）；扫描用 ZXing 的 ScanContract。
    val qrBitmap = remember(state.pairingCode) {
        if (state.pairingCode.isBlank()) null else encodeQrCode(state.pairingCode)
    }
    val scanLauncher = rememberLauncherForActivityResult(
        contract = ScanContract(),
    ) { result ->
        val text = result?.contents
        if (!text.isNullOrBlank()) {
            viewModel.applyPairingCode(text)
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
        item(key = "identity") {
            SettingsGroup(title = "本机身份") {
                BasicComponent(
                    title = "设备指纹",
                    summary = "对方发送前需要填写这一串；请当面或通过可信渠道核对",
                    endActions = {
                        Text(
                            text = if (state.fingerprint.isBlank()) "生成中…" else state.fingerprint,
                            fontSize = MiuixTheme.textStyles.footnote1.fontSize,
                            color = MiuixTheme.colorScheme.onSurfaceVariantActions,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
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
                        "对端填写本机地址与端口、本机指纹后即可发送"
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
                        "点击设备自动填入地址与端口，指纹请与对方核对"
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

        item(key = "pairing") {
            SettingsGroup(title = "配对") {
                BasicComponent(
                    title = "本机配对码",
                    summary = if (state.localAddress.isBlank()) {
                        "未获取到局域网地址"
                    } else {
                        "对方扫描/粘贴即可；也可手动输入 ${state.localAddress}:${state.port}"
                    },
                    endActions = {
                        TextButton(
                            text = "复制",
                            onClick = {
                                val code = state.pairingCode
                                if (code.isNotBlank()) {
                                    val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                                        as android.content.ClipboardManager
                                    cm.setPrimaryClip(android.content.ClipData.newPlainText("Omni 配对码", code))
                                    Toast.makeText(context, "配对码已复制", Toast.LENGTH_SHORT).show()
                                }
                            },
                        )
                    },
                )
                if (qrBitmap != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Image(
                            bitmap = qrBitmap,
                            contentDescription = "本机配对二维码",
                            modifier = Modifier.size(200.dp),
                        )
                    }
                }
                BasicComponent(
                    title = "扫描对方二维码",
                    summary = "相机对准对方的配对二维码即可填入地址与指纹",
                    onClick = {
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
                    },
                )
                PairingCodeRow(
                    onApply = viewModel::applyPairingCode,
                )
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
                PortRow(
                    title = "对端指纹",
                    value = state.peerFingerprint,
                    placeholder = "64 位十六进制指纹",
                    numeric = false,
                    onValueChange = viewModel::setPeerFingerprint,
                )
                ArrowFileRow(
                    count = state.pickedFiles.size,
                    onClick = { filePicker.launch(arrayOf("*/*")) },
                    onClear = viewModel::clearPickedFile,
                )
                BasicComponent(
                    title = "添加文件夹",
                    summary = "递归加入目录内的文件（不含空目录与层级）",
                    onClick = { folderPicker.launch(null) },
                )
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

        item(key = "notice") {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = GroupGutter)
                    .padding(bottom = GroupGutter),
                cornerRadius = CardDefaults.CornerRadius,
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(text = "当前已支持", style = MiuixTheme.textStyles.subtitle)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "局域网内 Android ↔ Windows 单文件双向传输；" +
                            "TLS 1.3 加密 + 证书指纹钉扎；SHA-256 完整性校验；" +
                            "同名文件默认不覆盖。",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(text = "尚未支持", style = MiuixTheme.textStyles.subtitle)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "自动发现、二维码配对、互联网 NAT 穿透与中继、多文件与文件夹、" +
                            "断点续传、群发与目录同步。",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
        }

        item(key = "bottom") { PageBottomSpacer() }
        }
    }
}

/** 粘贴配对码一行：输入框 + 应用按钮。 */
@Composable
private fun PairingCodeRow(onApply: (String) -> Unit) {
    val textState = rememberTextFieldState()
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 8.dp),
        cornerRadius = CardDefaults.CornerRadius,
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(text = "粘贴对方配对码", style = MiuixTheme.textStyles.main)
            Spacer(Modifier.height(6.dp))
            TextField(
                state = textState,
                modifier = Modifier.fillMaxWidth(),
                label = "omni://pair?...",
                useLabelAsPlaceholder = true,
                lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 1, maxHeightInLines = 3),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            )
            Spacer(Modifier.height(8.dp))
            TextButton(
                text = "应用配对码",
                onClick = { onApply(textState.text.toString()) },
                enabled = textState.text.isNotBlank(),
            )
        }
    }
}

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

/** 文件选择行：未选时显示「选择文件」，已选显示文件名与大小，可清除。 */
@Composable
private fun ArrowFileRow(
    count: Int,
    onClick: () -> Unit,
    onClear: () -> Unit,
) {
    BasicComponent(
        title = if (count == 0) "选择文件" else "已选 $count 个文件",
        summary = "可多选；文件夹传输在后续阶段支持",
        onClick = onClick,
        endActions = {
            if (count > 0) {
                TextButton(text = "清空", onClick = onClear)
            }
        },
    )
}

// ---------------------------------------------------------------- SAF 工具

private fun queryDisplayName(context: android.content.Context, uri: android.net.Uri): String? =
    runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
        }
    }.getOrNull()

private fun querySize(context: android.content.Context, uri: android.net.Uri): Long =
    runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(android.provider.OpenableColumns.SIZE)
            if (idx >= 0 && c.moveToFirst()) c.getLong(idx) else 0L
        } ?: 0L
    }.getOrDefault(0L)

/**
 * 把 SAF 文档复制到应用缓存，返回缓存文件。
 *
 * 原生层按**文件路径**流式读取（不做一次性读入内存），SAF 的 `content://`
 * 路径无法直接交给 Rust，所以这里先落一份缓存；发送完成后由系统缓存策略清理。
 */
private fun copyToCache(
    context: android.content.Context,
    uri: android.net.Uri,
    name: String,
): java.io.File? = runCatching {
    val dir = java.io.File(context.cacheDir, "transfer/outbox").apply { mkdirs() }
    val out = java.io.File(dir, name.replace('/', '_').replace('\\', '_'))
    context.contentResolver.openInputStream(uri)?.use { input ->
        out.outputStream().use { output -> input.copyTo(output, 256 * 1024) }
    } ?: return null
    out
}.getOrNull()

/** 同步变更类型的中文标签。 */
private fun changeLabel(kind: String): String = when (kind) {
    "added" -> "新增"
    "modified" -> "修改"
    "deleted" -> "对端多余"
    else -> kind
}

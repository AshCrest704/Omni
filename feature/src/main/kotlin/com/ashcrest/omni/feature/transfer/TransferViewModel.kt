package com.ashcrest.omni.feature.transfer

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ashcrest.omni.core.datastore.SettingsRepository
import com.ashcrest.omni.core.transfer.DiscoveredPeer
import com.ashcrest.omni.core.transfer.ReceivedFile
import com.ashcrest.omni.core.transfer.TransferDiscovery
import com.ashcrest.omni.core.transfer.TransferSessionState
import com.ashcrest.omni.core.transfer.TransferRepository
import com.ashcrest.omni.core.transfer.service.TransferForegroundService
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber

/** 传输页的一次性提示（Toast / 由 UI 消费）。 */
sealed interface TransferEvent {
    data class Message(val text: String) : TransferEvent
}

/**
 * 「文件传输」页面的状态与动作。
 *
 * ## 阶段 1 的能力边界（诚实标注）
 *
 * 已实现：设备身份（自签证书 + 指纹）、TLS 1.3 指纹钉扎、单文件双向传输、
 * SHA-256 完整性校验、安全暂存与最终落盘。
 *
 * 尚未实现（后续阶段）：mDNS 自动发现、二维码、互联网 ICE/P2P 与中继、
 * 多文件/文件夹、断点续传 UI、目录同步、Windows 桌面 UI。
 */
@HiltViewModel
class TransferViewModel @Inject constructor(
    private val repository: TransferRepository,
    private val discovery: TransferDiscovery,
    private val settingsRepository: SettingsRepository,
    @ApplicationContext private val appContext: Context,
) : ViewModel() {

    /** 页面状态。 */
    data class UiState(
        val loading: Boolean = true,
        /** 本机指纹（hex）。 */
        val fingerprint: String = "",
        /** 错误提示（无错误为 null）。 */
        val error: String? = null,
        /** 接收中：true 表示已开始监听、等待/正在接收。 */
        val receiving: Boolean = false,
        /** 发送中。 */
        val sending: Boolean = false,
        /** 最近一次成功接收的文件。 */
        val lastReceived: ReceivedFile? = null,
        /** 监听端口。 */
        val port: String = DEFAULT_PORT.toString(),
        /** 目标地址（对端 IP）。 */
        val peerHost: String = "",
        /** 对端端口。 */
        val peerPort: String = DEFAULT_PORT.toString(),
        /** 对端指纹（发送前必填，用于钉扎校验）。 */
        val peerFingerprint: String = "",
        /** 待发送文件（绝对路径 + 显示名 + 大小）。 */
        val pickedFilePath: String? = null,
        val pickedFileName: String? = null,
        val pickedFileSize: Long = 0L,
        /** 局域网内发现的设备（阶段 2）。 */
        val peers: List<DiscoveredPeer> = emptyList(),
        /** 正在发现中。 */
        val discovering: Boolean = false,
        /** 本机 IPv4（用于生成二维码/告知对方）。 */
        val localAddress: String = "",
        /** 配对码（二维码内容）。 */
        val pairingCode: String = "",
        /** 当前传输进度（0..1）。 */
        val progress: Float = 0f,
        /** 当前进度阶段文案。 */
        val progressLabel: String = "",
        /** 待发送文件列表（阶段 3：多文件）。 */
        val pickedFiles: List<PickedFile> = emptyList(),
        /** 同名文件自动覆盖（来自设置，默认关闭）。 */
        val allowOverwrite: Boolean = false,
        /** 后台自动接收（来自设置，默认关闭）。 */
        val autoReceive: Boolean = false,
        /** 群发：已勾选的设备实例名（逐设备授权，必须用户显式选中）。 */
        val selectedPeers: Set<String> = emptySet(),
        /** 群发进行中。 */
        val groupSending: Boolean = false,
        /** 群发进度（每个目标一条）。 */
        val groupProgress: List<com.ashcrest.omni.core.transfer.TransferRepository.GroupProgress> = emptyList(),
        /** 目录同步：本地根目录（真实路径）。 */
        val syncRoot: String = "",
        /** 目录同步预览结果。 */
        val syncChanges: List<com.ashcrest.omni.core.transfer.TransferRepository.SyncChange> = emptyList(),
        /** 同步预览中。 */
        val syncPreviewing: Boolean = false,
        /** 同步执行中。 */
        val syncApplying: Boolean = false,
        /** 传输已暂停。 */
        val paused: Boolean = false,
        /** 是否核对设备指纹（来自设置，默认开启）。关闭时跳过证书指纹钉扎。 */
        val verifyFingerprint: Boolean = true,
        /** 附近设备自动发现开关（来自设置，默认开启）。 */
        val nearbyEnabled: Boolean = true,
    )

    /** 待发送文件的来源类别（决定列表里显示缩略图还是格式/应用图标）。 */
    enum class PickKind { MEDIA, FILE, APP, CLIPBOARD, TEXT, FOLDER }

    /**
     * 待发送文件。
     *
     * [kind] 记录来源入口：媒体显示缩略图、文档/文本显示格式图标、
     * 应用显示软件图标；[appPackage] 仅应用类有值（用于读取软件图标）。
     */
    data class PickedFile(
        val name: String,
        val path: String,
        val size: Long,
        val kind: PickKind = PickKind.FILE,
        val appPackage: String? = null,
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    /** 最近传输历史（阶段 3）。 */
    val history = repository.observeHistory(20)

    // 用 SharedFlow 而不是 Channel + receiveAsFlow：
    // 传输主页与二维码页现在共用同一个 ViewModel（Activity 作用域），
    // Channel 是**单消费者**语义，两个页面同时收集会互相抢事件、谁先收到谁弹 Toast。
    // SharedFlow 让每个收集者都收到同一份提示。
    private val _events = MutableSharedFlow<TransferEvent>(
        replay = 0,
        extraBufferCapacity = 16,
    )
    val events = _events.asSharedFlow()

    private var receiveJob: Job? = null
    private var discoveryJob: Job? = null
    private var registration: TransferDiscovery.Registration? = null

    init {
        // 安全策略来自设置：默认不覆盖、默认不后台自动接收
        viewModelScope.launch {
            settingsRepository.settings.collect { s ->
                _state.update {
                    it.copy(
                        allowOverwrite = s.transferAllowOverwrite,
                        autoReceive = s.transferAutoReceive,
                        verifyFingerprint = s.transferVerifyFingerprint,
                        nearbyEnabled = s.transferNearbyEnabled,
                    )
                }
            }
        }
        // 附近设备：开关打开就自动发现、关闭就停（无需用户再点「搜索」）
        viewModelScope.launch {
            settingsRepository.settings.collect { s ->
                if (s.transferNearbyEnabled) {
                    if (_state.value.nearbyEnabled && !_state.value.discovering &&
                        discoveryJob?.isActive != true
                    ) {
                        startDiscoveryInternal()
                    }
                } else {
                    stopDiscovery()
                    _state.update { it.copy(peers = emptyList(), selectedPeers = emptySet()) }
                }
            }
        }
        // 应用选择页首次打开要扫一遍已安装应用；这里先在后台热一遍缓存，
        // 用户真正点「应用」时直接命中进程内缓存（AppListCache），不再等待扫描。
        viewModelScope.launch {
            AppListCache.load(appContext)
        }
        // 应用选择二级页选中的应用经中继加入待发送列表
        viewModelScope.launch {
            TransferAppPickRelay.picked.filterNotNull().collect { apps ->
                TransferAppPickRelay.consume()
                // 单选（点击）与多选（长按后确认）都走同一条通道
                apps.forEach { app ->
                    onFilePicked(
                        name = app.label + ".apk",
                        path = app.apkPath,
                        size = app.size,
                        kind = PickKind.APP,
                        appPackage = app.packageName,
                    )
                }
            }
        }
        // 二维码二级页扫码 / 粘贴的配对码经中继送到这里
        viewModelScope.launch {
            TransferPairingRelay.code.filterNotNull().collect { code ->
                TransferPairingRelay.consume()
                applyPairingCode(code, autoSend = true)
            }
        }
        // 接收跑在前台服务里：这里订阅它的状态快照，页面不需要自己跑长任务
        viewModelScope.launch {
            TransferSessionState.state.collect { snap ->
                _state.update {
                    it.copy(
                        receiving = snap.running,
                        progress = snap.progress,
                        progressLabel = snap.phase,
                        lastReceived = snap.received.lastOrNull()?.let { r ->
                            ReceivedFile(r.fileName, r.size, r.sha256, null)
                        },
                        error = snap.error ?: it.error,
                    )
                }
            }
        }
        viewModelScope.launch {
            // 身份生成、枚举网卡拿本机 IP、生成配对码、建同步目录都是磁盘/网络操作，
            // 全部放到 IO 线程：之前在 init 里直接跑在主线程，进传输页（以及任何
            // 新建 TransferViewModel 的二级页）都会卡一下。
            val initialized = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val fp = repository.ensureIdentity()
                    val local = localIpv4()
                    val code = runCatching {
                        repository.pairingCode(local, DEFAULT_PORT, DEVICE_NAME)
                    }.getOrDefault("")
                    Triple(fp, local, code)
                }
            }
            initialized
                .onSuccess { (fp, local, code) ->
                    _state.update {
                        it.copy(
                            loading = false,
                            fingerprint = fp,
                            error = null,
                            localAddress = local,
                            pairingCode = code,
                        )
                    }
                    refreshSyncRoot()
                    // 不在进入页面时自动发现：那会在用户还没点「搜索」时
                    // 就弹出系统的本地网络权限对话框（Android 17+）。
                    // 发现改为由用户点击「搜索」触发，权限也在那一刻申请，意图更清楚。
                }
                .onFailure { t ->
                    Timber.e(t, "初始化传输身份失败")
                    _state.update {
                        it.copy(loading = false, error = t.message ?: "初始化传输身份失败")
                    }
                }
        }
    }

    fun setPort(value: String) = _state.update { it.copy(port = value.filter(Char::isDigit).take(5)) }

    fun setPeerHost(value: String) = _state.update { it.copy(peerHost = value.trim()) }

    fun setPeerPort(value: String) =
        _state.update { it.copy(peerPort = value.filter(Char::isDigit).take(5)) }

    fun setPeerFingerprint(value: String) =
        _state.update { it.copy(peerFingerprint = value.trim().lowercase()) }

    /** 追加一个待发送文件（多文件支持）。 */
    fun onFilePicked(
        name: String,
        path: String,
        size: Long,
        kind: PickKind = PickKind.FILE,
        appPackage: String? = null,
    ) {
        _state.update {
            val exists = it.pickedFiles.any { f -> f.path == path }
            if (exists) it else it.copy(
                pickedFiles = it.pickedFiles + PickedFile(name, path, size, kind, appPackage),
            )
        }
    }

    /** 移除一个待发送文件。 */
    fun removePickedFile(path: String) = _state.update {
        it.copy(pickedFiles = it.pickedFiles.filterNot { f -> f.path == path })
    }

    fun clearPickedFile() = _state.update { it.copy(pickedFiles = emptyList()) }

    /** 开始监听接收（一个会话）。 */
    fun startReceive() {
        if (receiveJob?.isActive == true) return
        val port = _state.value.port.toIntOrNull()
        if (port == null || port !in 1..65535) {
            emit("端口不合法")
            return
        }
        // 真正接收由前台服务托管（进程退到后台也不会被系统随手回收）
        viewModelScope.launch {
            runCatching { repository.ensureIdentity() }.onSuccess { fp -> startAdvertising(port, fp) }
        }
        TransferForegroundService.startReceive(
            context = appContext,
            port = port,
            allowOverwrite = _state.value.allowOverwrite,
        )
        emit("已开始监听 $port 端口")
    }

    /** 停止监听（取消协程；原生阻塞调用会在超时后返回）。 */
    fun stopReceive() {
        receiveJob?.cancel()
        receiveJob = null
        stopAdvertising()
        TransferForegroundService.stopReceive(appContext)
        _state.update { it.copy(receiving = false) }
    }

    /** 发送当前选中的文件（可多个）。 */
    fun sendPickedFile() {
        val s = _state.value
        if (s.pickedFiles.isEmpty()) {
            emit("请先选择文件")
            return
        }
        if (s.peerHost.isBlank()) {
            emit("请填写对端地址")
            return
        }
        val port = s.peerPort.toIntOrNull()
        if (port == null || port !in 1..65535) {
            emit("对端端口不合法")
            return
        }
        if (s.verifyFingerprint && s.peerFingerprint.length != 64) {
            emit("请填写对端 64 位证书指纹")
            return
        }
        if (s.sending) return

        // 关闭核对时传空指纹，原生层把空值当作「跳过钉扎」
        val effectiveFingerprint = if (s.verifyFingerprint) s.peerFingerprint else ""
        viewModelScope.launch {
            _state.update { it.copy(sending = true, error = null, progress = 0f) }
            val pollJob = launch { pollProgress() }
            runCatching {
                repository.sendMany(
                    host = s.peerHost,
                    port = port,
                    serverFingerprint = effectiveFingerprint,
                    files = s.pickedFiles.map { java.io.File(it.path) },
                    deviceName = DEVICE_NAME,
                )
            }.onSuccess {
                pollJob.cancel()
                s.pickedFiles.forEach { f ->
                    repository.recordHistory(
                        direction = "send",
                        peerFingerprint = effectiveFingerprint,
                        peerName = s.peerHost,
                        fileName = f.name,
                        size = f.size,
                        sha256 = "",
                        status = "done",
                    )
                }
                _state.update { it.copy(sending = false, progress = 1f, paused = false) }
                emit("发送完成（${s.pickedFiles.size} 个文件）")
            }.onFailure { t ->
                pollJob.cancel()
                Timber.e(t, "发送失败")
                _state.update { it.copy(sending = false, error = t.message, paused = false) }
                emit(t.message ?: "发送失败")
            }
        }
    }

    /** 轮询原生进度（阶段 3）。原生侧是全局原子量，200ms 轮询足够。 */
    private suspend fun pollProgress() {
        while (true) {
            val snap = repository.progressSnapshot()
            val parts = snap.split("|")
            if (parts.size >= 5) {
                val phase = parts[0]
                val bytes = parts[1].toLongOrNull() ?: 0L
                val total = parts[2].toLongOrNull() ?: 0L
                val idx = parts[3].toLongOrNull() ?: 0L
                val count = parts[4].toLongOrNull() ?: 0L
                val frac = if (total > 0) (bytes.toFloat() / total).coerceIn(0f, 1f) else 0f
                val label = when (phase) {
                    "connecting" -> "连接中…"
                    "waiting" -> "等待对方确认…"
                    "transferring" -> "传输中 ${idx + 1}/$count"
                    "verifying" -> "校验中…"
                    "done" -> "完成"
                    "cancelled" -> "已取消"
                    "failed" -> "失败"
                    else -> ""
                }
                _state.update { it.copy(progress = frac, progressLabel = label) }
            }
            delay(200)
        }
    }

    // ---------------------------------------------------------------- 群发（阶段 4）

    /** 勾选 / 取消勾选一个群发目标（逐设备授权）。 */
    fun togglePeerSelection(instance: String) = _state.update { st ->
        val next = if (st.selectedPeers.contains(instance)) {
            st.selectedPeers - instance
        } else {
            st.selectedPeers + instance
        }
        st.copy(selectedPeers = next)
    }

    /**
     * 群发：向所有勾选的设备并发发送当前文件列表。
     *
     * 安全要求（文档 18.6）：每个目标都用**发现时拿到、且经用户勾选确认**的指纹；
     * 用户勾选即视为对「该设备」的授权，未勾选的设备不会收到任何数据。
     */
    fun startGroupSend() {
        val st = _state.value
        if (st.groupSending) return
        if (st.pickedFiles.isEmpty()) {
            emit("请先选择文件")
            return
        }
        val targets = st.peers.filter { it.instance in st.selectedPeers }
            .map { "${it.address}:${it.port}" to if (st.verifyFingerprint) it.claimedFingerprint else "" }
        if (targets.isEmpty()) {
            emit("请先勾选要发送的设备")
            return
        }

        viewModelScope.launch {
            _state.update { it.copy(groupSending = true, error = null, groupProgress = emptyList()) }
            val pollJob = launch {
                while (true) {
                    val snap = repository.groupProgress()
                    if (snap.isNotEmpty()) {
                        _state.update { it.copy(groupProgress = snap) }
                    }
                    delay(250)
                }
            }
            runCatching {
                repository.sendGroup(
                    targets = targets,
                    files = st.pickedFiles.map { java.io.File(it.path) },
                    deviceName = DEVICE_NAME,
                )
            }.onSuccess { results ->
                pollJob.cancel()
                val ok = results.count { it.status == "done" }
                val failed = results.size - ok
                _state.update {
                    it.copy(
                        groupSending = false,
                        groupProgress = repository.groupProgress(),
                    )
                }
                emit(
                    if (failed == 0) "群发完成：$ok 台设备"
                    else "群发完成：成功 $ok 台，失败 $failed 台",
                )
            }.onFailure { t ->
                pollJob.cancel()
                Timber.e(t, "群发失败")
                _state.update { it.copy(groupSending = false, error = t.message) }
                emit(t.message ?: "群发失败")
            }
        }
    }

    // ---------------------------------------------------------------- 目录同步（阶段 5）

    /** 同步根目录（初始化时填好）。 */
    fun refreshSyncRoot() {
        _state.update { it.copy(syncRoot = repository.syncLocalRoot()) }
    }

    /**
     * 同步预览：拉对端清单 + 扫本地，**不写任何文件**。
     *
     * 这是文档 18.6.3 的硬性要求：冲突、删除、覆盖不得静默执行，
     * 所以必须先给出差异列表让用户确认。
     */
    fun previewSync() {
        val st = _state.value
        if (st.syncPreviewing) return
        if (st.peerHost.isBlank()) {
            emit("请先填写对端地址")
            return
        }
        val port = st.peerPort.toIntOrNull() ?: return
        if (st.verifyFingerprint && st.peerFingerprint.length != 64) {
            emit("请填写对端 64 位证书指纹")
            return
        }
        val effectiveFingerprint = if (st.verifyFingerprint) st.peerFingerprint else ""
        viewModelScope.launch {
            _state.update { it.copy(syncPreviewing = true, error = null, syncChanges = emptyList()) }
            runCatching {
                repository.syncPreview(
                    host = st.peerHost,
                    port = port,
                    serverFingerprint = effectiveFingerprint,
                    localRoot = st.syncRoot.ifBlank { repository.syncLocalRoot() },
                    deviceName = DEVICE_NAME,
                )
            }.onSuccess { changes ->
                _state.update { it.copy(syncPreviewing = false, syncChanges = changes) }
                emit(
                    if (changes.isEmpty()) "两边已一致，无需同步"
                    else "预览：${changes.count { it.kind != "deleted" }} 个需上传，" +
                        "${changes.count { it.kind == "deleted" }} 个对端多余",
                )
            }.onFailure { e ->
                Timber.e(e, "同步预览失败")
                _state.update { it.copy(syncPreviewing = false, error = e.message) }
                emit(e.message ?: "同步预览失败")
            }
        }
    }

    /** 执行同步：只上传 added/modified（不删除对端文件）。 */
    fun applySync() {
        val st = _state.value
        if (st.syncApplying) return
        val uploads = st.syncChanges.filter { it.kind != "deleted" }.map { it.path }
        if (uploads.isEmpty()) {
            emit("没有需要上传的文件")
            return
        }
        val port = st.peerPort.toIntOrNull() ?: return
        val effectiveFingerprint = if (st.verifyFingerprint) st.peerFingerprint else ""
        viewModelScope.launch {
            _state.update { it.copy(syncApplying = true) }
            runCatching {
                repository.syncApply(
                    host = st.peerHost,
                    port = port,
                    serverFingerprint = effectiveFingerprint,
                    localRoot = st.syncRoot.ifBlank { repository.syncLocalRoot() },
                    paths = uploads,
                    deviceName = DEVICE_NAME,
                )
            }.onSuccess {
                _state.update { it.copy(syncApplying = false, syncChanges = emptyList()) }
                emit("同步完成：上传 ${uploads.size} 个文件")
            }.onFailure { e ->
                Timber.e(e, "同步执行失败")
                _state.update { it.copy(syncApplying = false, error = e.message) }
                emit(e.message ?: "同步失败")
            }
        }
    }

    /** 清空传输历史。 */
    fun clearHistory() {
        viewModelScope.launch { repository.clearHistory() }
    }

    /** 取消当前传输。 */
    fun cancelTransfer() {
        repository.cancel()
        _state.update { it.copy(paused = false) }
        emit("已请求取消")
    }

    /** 暂停当前传输（挂起，不丢弃已传字节）。 */
    fun pauseTransfer() {
        repository.pause()
        _state.update { it.copy(paused = true) }
        emit("已暂停")
    }

    /** 继续传输。 */
    fun resumeTransfer() {
        repository.resume()
        _state.update { it.copy(paused = false) }
        emit("已继续")
    }

    /** 开始局域网发现（用户手动触发）。 */
    fun startDiscovery() {
        startDiscoveryInternal()
    }

    private fun startDiscoveryInternal() {
        if (discoveryJob?.isActive == true) return
        discoveryJob = viewModelScope.launch {
            _state.update { it.copy(discovering = true) }
            discovery.discover()
                .catch { t ->
                    Timber.w(t, "局域网发现失败")
                    _state.update { it.copy(discovering = false, error = t.message) }
                }
                .collect { peer ->
                    _state.update { st ->
                        // 按实例名去重，保留最新解析结果；只保留手机/平板/电脑
                        val kind = com.ashcrest.omni.core.transfer.classifyPeerDevice(
                            peer.deviceName, peer.declaredKind,
                        )
                        if (!kind.isListed) return@update st
                        val next = st.peers.filterNot { it.instance == peer.instance } + peer
                        st.copy(peers = next.sortedBy { it.deviceName })
                    }
                }
            _state.update { it.copy(discovering = false) }
        }
    }

    /** 停止发现。 */
    fun stopDiscovery() {
        discoveryJob?.cancel()
        discoveryJob = null
        _state.update { it.copy(discovering = false) }
    }

    /** 点击发现的设备：预填地址/端口/指纹（指纹仍需用户核对）。 */
    fun applyPeer(peer: DiscoveredPeer) {
        _state.update {
            it.copy(
                peerHost = peer.address,
                peerPort = peer.port.toString(),
                peerFingerprint = peer.claimedFingerprint,
            )
        }
        emit("已填入 ${peer.deviceName.ifBlank { peer.address }}，连接时将自动核对指纹")
    }

    /**
     * 解析并应用配对码（扫码 / 粘贴）。
     *
     * @param autoSend 配对成功后若已选好文件则直接发送（扫码即传）
     */
    fun applyPairingCode(code: String, autoSend: Boolean = false) {
        viewModelScope.launch {
            runCatching { repository.parsePairingCode(code) }
                .onSuccess { target ->
                    _state.update {
                        it.copy(
                            peerHost = target.host,
                            peerPort = target.port.toString(),
                            peerFingerprint = target.fingerprint,
                        )
                    }
                    emit("已配对 ${target.deviceName.ifBlank { target.host }}")
                    if (autoSend && _state.value.pickedFiles.isNotEmpty()) {
                        sendPickedFile()
                    }
                }
                .onFailure { t ->
                    _state.update { it.copy(error = t.message) }
                    emit(t.message ?: "配对码无效")
                }
        }
    }

    /** 开始广播本机（接收期间调用），停止时注销。 */
    private fun startAdvertising(port: Int, fingerprint: String) {
        registration?.stop()
        registration = runCatching {
            discovery.advertise(port, fingerprint, DEVICE_NAME)
        }.onFailure { Timber.w(it, "广播失败") }.getOrNull()
    }

    private fun stopAdvertising() {
        registration?.stop()
        registration = null
    }

    /** 本机局域网 IPv4（取不到时回退 127.0.0.1）。 */
    private fun localIpv4(): String {
        return runCatching {
            java.net.NetworkInterface.getNetworkInterfaces()
                .toList()
                .asSequence()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList().asSequence() }
                .filterIsInstance<java.net.Inet4Address>()
                .firstOrNull()
                ?.hostAddress
        }.getOrNull() ?: "127.0.0.1"
    }

    override fun onCleared() {
        stopDiscovery()
        stopAdvertising()
        super.onCleared()
    }

    /** 清空错误提示。 */
    fun dismissError() = _state.update { it.copy(error = null) }

    private fun emit(text: String) {
        _events.tryEmit(TransferEvent.Message(text))
    }

    companion object {
        /** 默认监听端口（避开常见服务端口）。 */
        const val DEFAULT_PORT = 47811

        /** 对外显示的本机名；正式版应读 `Build.MODEL`，这里保持稳定便于识别。 */
        private const val DEVICE_NAME = "Omni Android"
    }
}

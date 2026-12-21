package com.ashcrest.omni.feature.transfer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ashcrest.omni.core.transfer.DiscoveredPeer
import com.ashcrest.omni.core.transfer.ReceivedFile
import com.ashcrest.omni.core.transfer.TransferDiscovery
import com.ashcrest.omni.core.transfer.TransferRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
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
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val _events = Channel<TransferEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private var receiveJob: Job? = null
    private var discoveryJob: Job? = null
    private var registration: TransferDiscovery.Registration? = null

    init {
        viewModelScope.launch {
            runCatching { repository.ensureIdentity() }
                .onSuccess { fp ->
                    val local = localIpv4()
                    val code = runCatching {
                        repository.pairingCode(local, DEFAULT_PORT, DEVICE_NAME)
                    }.getOrDefault("")
                    _state.update {
                        it.copy(
                            loading = false,
                            fingerprint = fp,
                            error = null,
                            localAddress = local,
                            pairingCode = code,
                        )
                    }
                    startDiscovery()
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

    /** 选择待发送文件（由 UI 的文件选择器回调）。 */
    fun onFilePicked(name: String, path: String, size: Long) {
        _state.update {
            it.copy(pickedFileName = name, pickedFilePath = path, pickedFileSize = size)
        }
    }

    fun clearPickedFile() = _state.update {
        it.copy(pickedFilePath = null, pickedFileName = null, pickedFileSize = 0L)
    }

    /** 开始监听接收（一个会话）。 */
    fun startReceive() {
        if (receiveJob?.isActive == true) return
        val port = _state.value.port.toIntOrNull()
        if (port == null || port !in 1..65535) {
            emit("端口不合法")
            return
        }
        receiveJob = viewModelScope.launch {
            _state.update { it.copy(receiving = true, error = null) }
            // 广播本机服务，便于对端在局域网内直接发现
            runCatching { repository.ensureIdentity() }.onSuccess { fp -> startAdvertising(port, fp) }
            runCatching { repository.serveOne(port, deviceName = DEVICE_NAME) }
                .onSuccess { got ->
                    _state.update { it.copy(receiving = false, lastReceived = got) }
                    emit("已接收：${got.fileName}")
                }
                .onFailure { t ->
                    Timber.e(t, "接收失败")
                    _state.update { it.copy(receiving = false, error = t.message) }
                    emit(t.message ?: "接收失败")
                }
        }
    }

    /** 停止监听（取消协程；原生阻塞调用会在超时后返回）。 */
    fun stopReceive() {
        receiveJob?.cancel()
        receiveJob = null
        stopAdvertising()
        _state.update { it.copy(receiving = false) }
    }

    /** 发送当前选中的文件。 */
    fun sendPickedFile() {
        val s = _state.value
        val path = s.pickedFilePath
        if (path == null) {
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
        if (s.peerFingerprint.length != 64) {
            emit("请填写对端 64 位证书指纹")
            return
        }
        if (s.sending) return

        viewModelScope.launch {
            _state.update { it.copy(sending = true, error = null) }
            runCatching {
                repository.sendOne(
                    host = s.peerHost,
                    port = port,
                    serverFingerprint = s.peerFingerprint,
                    file = java.io.File(path),
                    deviceName = DEVICE_NAME,
                )
            }.onSuccess {
                _state.update { it.copy(sending = false) }
                emit("发送完成")
            }.onFailure { t ->
                Timber.e(t, "发送失败")
                _state.update { it.copy(sending = false, error = t.message) }
                emit(t.message ?: "发送失败")
            }
        }
    }

    /** 开始局域网发现（阶段 2）。 */
    fun startDiscovery() {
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
                        // 按实例名去重，保留最新解析结果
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
        emit("已填入 ${peer.deviceName.ifBlank { peer.address }}；请核对指纹后再发送")
    }

    /** 解析并应用配对码（扫码/粘贴）。 */
    fun applyPairingCode(code: String) {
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
                    emit("已填入 ${target.deviceName.ifBlank { target.host }}")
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
        _events.trySend(TransferEvent.Message(text))
    }

    companion object {
        /** 默认监听端口（避开常见服务端口）。 */
        const val DEFAULT_PORT = 47811

        /** 对外显示的本机名；正式版应读 `Build.MODEL`，这里保持稳定便于识别。 */
        private const val DEVICE_NAME = "Omni Android"
    }
}

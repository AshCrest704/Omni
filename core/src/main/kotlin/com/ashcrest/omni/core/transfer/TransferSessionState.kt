package com.ashcrest.omni.core.transfer

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 接收会话的**跨组件**状态。
 *
 * ## 为什么需要它
 *
 * 接收跑在 [com.ashcrest.omni.core.transfer.service.TransferForegroundService] 里
 * （前台服务持有长任务，进程退到后台也不会被随便杀掉）。
 * 而进度要显示在页面上 —— 页面与服务是两个组件，不能直接共享 ViewModel，
 * 因此用进程内单例做「服务写、页面读」的单向通道。
 *
 * ## 边界
 *
 * 只承载**接收**会话状态。发送是用户主动操作、通常在前台完成，
 * 直接走 ViewModel 的协程即可，不需要服务托管。
 */
object TransferSessionState {

    /** 一次接收会话的结果。 */
    data class Result(
        val fileName: String,
        val size: Long,
        val sha256: String,
        val uri: String?,
    )

    /** 会话快照。 */
    data class Snapshot(
        val running: Boolean = false,
        /** 监听端口。 */
        val port: Int = 0,
        /** 进度 0..1。 */
        val progress: Float = 0f,
        /** 阶段文案。 */
        val phase: String = "",
        /** 已接收文件。 */
        val received: List<Result> = emptyList(),
        /** 失败原因。 */
        val error: String? = null,
    )

    private val _state = MutableStateFlow(Snapshot())
    val state: StateFlow<Snapshot> = _state.asStateFlow()

    /** 由服务在会话开始时调用。 */
    fun start(port: Int) {
        _state.value = Snapshot(running = true, port = port, phase = "等待连接…")
    }

    /** 由服务在轮询进度时调用。 */
    fun updateProgress(progress: Float, phase: String) {
        _state.value = _state.value.copy(progress = progress, phase = phase)
    }

    /** 由服务在收到文件时追加。 */
    fun addReceived(result: Result) {
        _state.value = _state.value.copy(received = _state.value.received + result)
    }

    /** 会话结束（成功或失败）。 */
    fun finish(error: String? = null) {
        _state.value = _state.value.copy(running = false, error = error, phase = "")
    }

    /** 清空（用户主动停止或重新开始）。 */
    fun reset() {
        _state.value = Snapshot()
    }
}

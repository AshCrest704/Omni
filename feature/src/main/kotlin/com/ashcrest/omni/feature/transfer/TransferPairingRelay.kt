package com.ashcrest.omni.feature.transfer

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 配对码中继：把「二维码」二级页里扫码 / 粘贴到的配对码交给传输主页的 ViewModel。
 *
 * 二级页与主页各自是独立的 Nav 条目，`hiltViewModel()` 拿到的是不同实例，
 * 所以用这个进程内单例做单向通道；主页 ViewModel 收集并消费后置空。
 */
object TransferPairingRelay {
    private val _code = MutableStateFlow<String?>(null)
    val code: StateFlow<String?> = _code.asStateFlow()

    fun submit(value: String) {
        _code.value = value
    }

    fun consume() {
        _code.value = null
    }
}

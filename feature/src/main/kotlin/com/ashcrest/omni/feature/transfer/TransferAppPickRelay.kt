package com.ashcrest.omni.feature.transfer

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 应用选择二级页选中的应用中继。
 *
 * 二级页和主页各自是独立的 Nav 条目，`hiltViewModel()` 是不同实例；
 * 用这个进程内单向通道把选中的应用交给传输主页的 ViewModel。
 */
object TransferAppPickRelay {
    /** 已选应用的 (显示名, 包名, 缓存 APK 绝对路径, 大小)。 */
    data class PickedApp(
        val label: String,
        val packageName: String,
        val apkPath: String,
        val size: Long,
    )

    private val _picked = MutableStateFlow<PickedApp?>(null)
    val picked: StateFlow<PickedApp?> = _picked.asStateFlow()

    fun submit(value: PickedApp) {
        _picked.value = value
    }

    fun consume() {
        _picked.value = null
    }
}

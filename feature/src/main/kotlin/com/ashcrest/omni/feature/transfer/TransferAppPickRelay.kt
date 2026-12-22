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

    /**
     * 一次提交可以是**单个**（点击单选）也可以是**多个**（长按多选后确认）。
     * 用列表而不是逐条发：StateFlow 会合并快速发射，
     * 逐条 submit 会丢失中间的应用。
     */
    private val _picked = MutableStateFlow<List<PickedApp>?>(null)
    val picked: StateFlow<List<PickedApp>?> = _picked.asStateFlow()

    /** 单选：选中一个应用后直接返回。 */
    fun submit(value: PickedApp) {
        _picked.value = listOf(value)
    }

    /** 多选：一次交付多个应用。 */
    fun submitAll(values: List<PickedApp>) {
        if (values.isNotEmpty()) _picked.value = values
    }

    fun consume() {
        _picked.value = null
    }
}

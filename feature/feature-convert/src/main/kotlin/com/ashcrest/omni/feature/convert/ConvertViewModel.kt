package com.ashcrest.omni.feature.convert

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ashcrest.omni.core.converter.ConvertManager
import com.ashcrest.omni.core.converter.ConvertRequest
import com.ashcrest.omni.core.converter.FormatKind
import com.ashcrest.omni.core.converter.TargetFormat
import com.ashcrest.omni.core.database.ConvertTaskEntity
import com.ashcrest.omni.core.datastore.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

/**
 * 转格式 ViewModel。
 *
 * ## 交互流程
 *
 * 1. 用户选源文件（SAF 文件选择器）
 * 2. 读出 MIME / 大小 / 文件名，判定 [FormatKind]
 * 3. 只展示**当前引擎真正支持**的目标格式（[ConvertManager.availableTargets]）
 * 4. 提交转换 → 观察任务进度
 *
 * 第 3 步是关键：不要让用户选到一个注定失败的目标。
 */
@HiltViewModel
class ConvertViewModel @Inject constructor(
    private val convertManager: ConvertManager,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    /** 已选源文件 */
    data class SourceFile(
        val uri: String,
        val name: String,
        val mime: String,
        val size: Long,
    ) {
        val kind: FormatKind
            get() = FormatKind.fromMime(mime).takeIf { it != FormatKind.UNKNOWN }
                ?: FormatKind.fromExtension(name.substringAfterLast('.', ""))
    }

    /** 页面状态 */
    data class UiState(
        val source: SourceFile? = null,
        val availableTargets: List<TargetFormat> = emptyList(),
        val selectedTarget: TargetFormat? = null,
        val tasks: List<ConvertTaskEntity> = emptyList(),
        val message: String? = null,
        val keepSource: Boolean = true,
    )

    private val _local = MutableStateFlow(UiState())

    val state: StateFlow<UiState> = combine(
        _local,
        convertManager.observeAll(),
        settingsRepository.settings,
    ) { local, tasks, settings ->
        local.copy(tasks = tasks, keepSource = settings.convertKeepSource)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState())

    /**
     * 选择源文件后调用。
     *
     * 从 `contentResolver` 读元信息；读不到时用文件名兜底推断类型。
     */
    fun onSourcePicked(context: android.content.Context, uri: Uri) {
        viewModelScope.launch {
            val resolver = context.contentResolver
            val mime = resolver.getType(uri).orEmpty()

            var name = "未命名文件"
            var size = 0L
            runCatching {
                resolver.query(
                    uri,
                    arrayOf(
                        android.provider.OpenableColumns.DISPLAY_NAME,
                        android.provider.OpenableColumns.SIZE,
                    ),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIndex = cursor.getColumnIndex(
                            android.provider.OpenableColumns.DISPLAY_NAME,
                        )
                        val sizeIndex = cursor.getColumnIndex(
                            android.provider.OpenableColumns.SIZE,
                        )
                        if (nameIndex >= 0) name = cursor.getString(nameIndex) ?: name
                        if (sizeIndex >= 0) size = cursor.getLong(sizeIndex)
                    }
                }
            }.onFailure { Timber.w(it, "读取文件信息失败") }

            val source = SourceFile(
                uri = uri.toString(),
                name = name,
                mime = mime,
                size = size,
            )

            val targets = runCatching { convertManager.availableTargets(source.kind) }
                .getOrDefault(emptyList())
                // 过滤掉「源格式 == 目标格式」的项，避免无意义的自我转换
                .filter { it.extension != source.name.substringAfterLast('.', "").lowercase() }

            _local.value = _local.value.copy(
                source = source,
                availableTargets = targets,
                selectedTarget = targets.firstOrNull(),
                message = if (targets.isEmpty()) {
                    "该文件类型暂不支持转换"
                } else {
                    null
                },
            )
        }
    }

    fun selectTarget(target: TargetFormat) {
        _local.value = _local.value.copy(selectedTarget = target)
    }

    /** 提交转换 */
    fun startConvert() {
        val current = _local.value
        val source = current.source ?: return
        val target = current.selectedTarget ?: return

        viewModelScope.launch {
            val settings = settingsRepository.settings.first()
            val request = ConvertRequest(
                taskKey = "convert:${System.currentTimeMillis()}:${source.name}",
                sourceUri = source.uri,
                sourceName = source.name,
                sourceMime = source.mime,
                sourceSize = source.size,
                target = target,
                outputTreeUri = settings.convertOutputTreeUri,
            )
            convertManager.enqueue(request)
            _local.value = _local.value.copy(
                message = "已开始转换：${source.name} → ${target.label}",
            )
        }
    }

    fun cancel(taskKey: String) {
        viewModelScope.launch { convertManager.cancel(taskKey) }
    }

    fun delete(taskKey: String) {
        viewModelScope.launch { convertManager.delete(taskKey) }
    }

    fun clearFinished() {
        viewModelScope.launch { convertManager.clearFinished() }
    }

    fun consumeMessage() {
        _local.value = _local.value.copy(message = null)
    }
}

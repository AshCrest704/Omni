package com.ashcrest.omni.feature.convert

import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ashcrest.omni.core.common.media.ConvertPaths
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
        /** 源扩展名（小写、不含点）；用于排除自我转换 */
        val extension: String
            get() = name.substringAfterLast('.', "").lowercase()

        /**
         * 内容大类。
         *
         * **MIME 优先，扩展名兜底**：SAF 返回的 MIME 常常是
         * `application/octet-stream`（例如部分网盘 / 下载器写出的文件），
         * 此时只能靠扩展名判定，否则会误判成 [FormatKind.UNKNOWN] 而一个目标都不显示。
         */
        val kind: FormatKind
            get() = FormatKind.fromMime(mime).takeIf { it != FormatKind.UNKNOWN }
                ?: FormatKind.fromExtension(extension)
    }

    /** 页面状态 */
    data class UiState(
        val source: SourceFile? = null,
        val availableTargets: List<TargetFormat> = emptyList(),
        val selectedTarget: TargetFormat? = null,
        val tasks: List<ConvertTaskEntity> = emptyList(),
        val message: String? = null,
        val keepSource: Boolean = true,
        /** 输出位置展示文案（省略 /storage/emulated/0/ 前缀） */
        val outputPathLabel: String = DEFAULT_OUTPUT_LABEL,
    )

    private val _local = MutableStateFlow(UiState())

    val state: StateFlow<UiState> = combine(
        _local,
        convertManager.observeAll(),
        settingsRepository.settings,
    ) { local, tasks, settings ->
        local.copy(
            tasks = tasks,
            keepSource = settings.convertKeepSource,
            outputPathLabel = outputLabel(settings.convertOutputTreeUri),
        )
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
                    arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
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

            val targets = runCatching { targetsFor(source) }.getOrDefault(emptyList())

            _local.value = _local.value.copy(
                source = source,
                availableTargets = targets,
                selectedTarget = targets.firstOrNull(),
                message = when {
                    targets.isEmpty() -> "该文件类型暂不支持转换"
                    else -> null
                },
            )
        }
    }

    /**
     * 计算某个源文件可选的转换目标。
     *
     * ## 规则（三页重构的核心行为）
     *
     * 1. 以引擎真实能力为准（[ConvertManager.availableTargets]）——
     *    引擎已经按 `Engine.supports` 过滤过，不会有「注定失败」的项
     * 2. **大类必须匹配**：视频源只出视频目标，图片源只出图片目标，
     *    音频源只出音频目标。这条是硬约束，`TargetFormat.IMAGE_TO_PDF`
     *    的 `kind` 是 `IMAGE`，因此**绝不会**出现在视频/音频源上
     * 3. 视频源额外允许「提取音轨」——视频 → 音频目标（mp4 → mp3 等）
     * 4. 排除「源扩展名 == 目标扩展名」的自我转换（jpg → jpg 无意义）
     *
     * 于是：mp4 → MP4/MKV/MOV/WebM/TS/GIF/动态WebP + MP3/M4A/AAC/FLAC/WAV/OGG/OPUS；
     * jpg → JPG/PNG/WebP/PDF；mp3 → MP3/M4A/AAC/FLAC/WAV/OGG/OPUS。
     */
    fun targetsFor(source: SourceFile): List<TargetFormat> {
        val sourceKind = source.kind
        if (sourceKind == FormatKind.UNKNOWN) return emptyList()

        val sourceExt = source.extension
        return convertManager.availableTargets(sourceKind)
            .filter { target ->
                // 大类匹配；视频源额外放行音频目标（提取音轨）
                target.kind == sourceKind ||
                    (sourceKind == FormatKind.VIDEO && target.kind == FormatKind.AUDIO)
            }
            // 排除自我转换：jpg → jpg、mp4 → mp4 这类无意义的目标
            .filter { target -> target.extension != sourceExt }
            .distinctBy { it.key }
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

    companion object {
        /**
         * 默认输出位置（UI 展示用，省略 `/storage/emulated/0/` 前缀）。
         *
         * 路径常量与 SAF uri 的展示解析统一由 [ConvertPaths] 提供
         * （全应用唯一事实来源），这里只保留一个语义化别名，
         * 避免展示层出现第二套路径拼接逻辑。
         */
        const val DEFAULT_OUTPUT_LABEL: String = ConvertPaths.DEFAULT_DISPLAY_PATH

        /**
         * 把 SAF tree uri 或默认路径转成展示文案。
         *
         * 默认值由设置模块负责改成 `Omni/格式转换`；这里只做**展示兜底**：
         * 读不到或为空时统一显示 [DEFAULT_OUTPUT_LABEL]，
         * 并去掉 `/storage/emulated/0/` 前缀（用户不需要看到内部挂载点）。
         */
        fun outputLabel(treeUri: String): String = ConvertPaths.displayPath(treeUri)
    }
}

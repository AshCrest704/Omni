package com.ashcrest.omni.feature.convert

import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ashcrest.omni.core.converter.ConvertManager
import com.ashcrest.omni.core.converter.ConvertRequest
import com.ashcrest.omni.core.converter.FormatKind
import com.ashcrest.omni.core.converter.TargetFormat
import com.ashcrest.omni.core.converter.engine.OfficeText
import com.ashcrest.omni.core.database.ConvertTaskEntity
import com.ashcrest.omni.core.datastore.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import timber.log.Timber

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

    /**
     * 页面状态。
     *
     * ## 只保留 UI 真正读取的字段
     *
     * 早先这里还有 `message` / `keepSource` / `outputPathLabel` 三个字段，
     * 随功能调整已全部失效：
     * - `message`：UI 从不渲染（没有 Snackbar 宿主），写进去等于黑洞
     * - `outputPathLabel`：输出位置卡片已删除，改由设置页展示
     * - `keepSource`：`ConvertManager` 从不读 `convertKeepSource`，设置是断线的
     */
    data class UiState(
        /** 已选源文件（同一种数据类型，可多个，一起转换）。 */
        val sources: List<SourceFile> = emptyList(),
        val availableTargets: List<TargetFormat> = emptyList(),
        val selectedTarget: TargetFormat? = null,
        val tasks: List<ConvertTaskEntity> = emptyList(),
        /** 当前目标格式是否支持「多个文件合并成一个输出」（目前：图片 → PDF）。 */
        val supportsMerge: Boolean = false,
        /** 用户是否勾选了合并（仅在 [supportsMerge] 为 true 时有意义）。 */
        val mergeEnabled: Boolean = false,
        /** 一次性提示（例如「已忽略不同类型文件」），由 UI 用 Toast 展示后调 [clearNotice]。 */
        val notice: String? = null,
        /** 提示的版本号：变化时 UI 重新弹出一次（notice 为同一句话也能再提示）。 */
        val noticeToken: Long = 0L,
    )

    private val _local = MutableStateFlow(UiState())

    val state: StateFlow<UiState> = combine(
        _local,
        convertManager.observeAll(),
    ) { local, tasks ->
        local.copy(tasks = tasks)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState())

    /**
     * 多选源文件。
     *
     * ## 同种数据类型约束
     *
     * 只保留与第一个文件相同 [FormatKind] 的文件（比如选了 3 张图片 + 1 个视频，只留图片）；
     * 被丢弃的数量通过 [UiState.notice] 提示。所有文件共享同一个目标格式
     * （[commonTargets] 取每个文件可用目标的交集）。
     */
    fun onSourcesPicked(context: android.content.Context, uris: List<Uri>) {
        appendSources(context, uris, replace = true)
    }

    /** 在当前同类型源文件后继续追加选择，用于卡片右上角「添加」。 */
    fun onSourcesAppended(context: android.content.Context, uris: List<Uri>) {
        appendSources(context, uris, replace = false)
    }

    /** 移除一个源文件，并重新计算可选目标格式。 */
    fun removeSource(uri: String) {
        val prev = _local.value
        val remaining = prev.sources.filterNot { it.uri == uri }
        if (remaining.size == prev.sources.size) return
        val targets = commonTargets(remaining)
        val firstTarget = targets.firstOrNull()
        _local.value = prev.copy(
            sources = remaining,
            availableTargets = targets,
            selectedTarget = prev.selectedTarget?.takeIf { target ->
                targets.any { it.key == target.key }
            } ?: firstTarget,
            supportsMerge = remaining.size > 1 &&
                firstTarget != null && convertManager.canMerge(firstTarget),
            mergeEnabled = prev.mergeEnabled && remaining.size > 1 &&
                firstTarget != null && convertManager.canMerge(firstTarget),
        )
    }

    private fun appendSources(context: android.content.Context, uris: List<Uri>, replace: Boolean) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val resolver = context.contentResolver
            val files = uris.map { uri ->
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
                SourceFile(uri = uri.toString(), name = name, mime = mime, size = size)
            }

            // 同种数据类型：以第一个文件的 kind 为准（未知类型不限制）
            val prev = _local.value
            val existing = if (replace) emptyList() else prev.sources
            val firstKind = existing.firstOrNull()?.kind
                ?: files.firstOrNull()?.kind ?: FormatKind.UNKNOWN
            val sameKind = if (firstKind == FormatKind.UNKNOWN) {
                files
            } else {
                files.filter { it.kind == firstKind }
            }
            val dropped = files.size - sameKind.size
            val merged = (existing + sameKind).distinctBy { it.uri }
            val targets = commonTargets(merged)
            val firstTarget = targets.firstOrNull()
            _local.value = prev.copy(
                sources = merged,
                availableTargets = targets,
                selectedTarget = prev.selectedTarget?.takeIf { target ->
                    targets.any { it.key == target.key }
                } ?: firstTarget,
                // 多张同类型图片 → PDF 才允许合并
                supportsMerge = merged.size > 1 &&
                    firstTarget != null && convertManager.canMerge(firstTarget),
                mergeEnabled = !replace && prev.mergeEnabled &&
                    merged.size > 1 && firstTarget != null && convertManager.canMerge(firstTarget),
                notice = if (dropped > 0) {
                    "已忽略 $dropped 个不同类型的文件，仅保留同类型的 ${merged.size} 个"
                } else {
                    null
                },
                noticeToken = if (dropped > 0) prev.noticeToken + 1 else prev.noticeToken,
            )
        }
    }

    /** 多选时必须所有文件都支持同一目标：取交集（保证选出来的格式对每个文件都有效）。 */
    private fun commonTargets(sources: List<SourceFile>): List<TargetFormat> {
        if (sources.isEmpty()) return emptyList()
        return sources
            .map { targetsFor(it) }
            .reduce { acc, list ->
                val keys = list.map { it.key }.toSet()
                acc.filter { it.key in keys }
            }
            .distinctBy { it.key }
    }

    /** UI 已展示提示后清掉，避免重组时重复弹 Toast。 */
    fun clearNotice() {
        _local.value = _local.value.copy(notice = null)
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
     * ## 文档源（DOCUMENT）现在**支持**转换
     *
     * 之前这里返回空列表，理由是「引擎是 FFmpeg，只处理媒体格式」。
     * 现在补了 `Engine.DOC`（`DocConverter`），用 Android 自带的
     * `PdfDocument` / `PdfRenderer` 做排版与渲染，能力如下：
     *
     * | 源 | 可选目标 |
     * |---|---|
     * | pdf | → PNG / JPG（逐页渲染）、TXT |
     * | txt / md / html | → PDF、Markdown、HTML（排除自身） |
     * | docx / xlsx / pptx | 提取文字 → TXT / PDF |
     * | doc / xls / ppt 等旧格式 | 仅提示不支持（需 LibreOffice 级排版引擎）|
     *
     * 最后一条是刻意保留的边界：旧版 Office 二进制格式解析不是本项目的职责，
     * 硬做只会得到一堆乱码。UI 会给出「该文档类型暂不支持转换」的提示。
     *
     * 数据 / 字幕 / 压缩包 / 字体按各自引擎的可达性在同大类内互转。
     *
     * 于是：mp4 → MP4/MKV/MOV/WebM/TS/MTS/AVI/FLV/WMV/M4V/3GP/MPG/VOB/OGV/F4V/ASF/GIF/动态WebP
     * + MP3/M4A/AAC/FLAC/WAV/OGG/OPUS 等音频目标（提取音轨）；
     * jpg → PNG/WebP/BMP/TIFF/HEIF/HEIC/AVIF/ICO/TGA/PPM/DDS/PDF；
     * mp3 → M4A/AAC/FLAC/WAV/OGG/OPUS 等音频目标；
     * pdf → PNG/JPG/TXT；txt/md/html → PDF/MD/HTML。
     */
    fun targetsFor(source: SourceFile): List<TargetFormat> {
        val sourceKind = source.kind
        if (sourceKind == FormatKind.UNKNOWN) return emptyList()

        val sourceExt = source.extension

        // ---- 文档源：按扩展名决定可用的文档目标 ----
        if (sourceKind == FormatKind.DOCUMENT) {
            val isPdf = sourceExt == "pdf"
            // OOXML Office 格式（docx/xlsx/pptx）：zip+XML 解包提取文字 →
            // 可导出 TXT / PDF（只提文字，不还原排版样式，见 OfficeText）。
            val isOfficeOoxml = OfficeText.isOfficeOoxml(sourceExt)
            // 其余 Office 二进制格式（doc/xls/ppt/rtf/epub）暂不支持
            val unsupportedOffice = setOf("doc", "xls", "ppt", "rtf", "epub")
            if (sourceExt in unsupportedOffice) return emptyList()

            val candidates = when {
                isPdf -> listOf(
                    // PDF 源：只能转图片 / 文本（PDF→PDF 无意义）
                    TargetFormat.DOC_TO_PNG,
                    TargetFormat.DOC_TO_JPG,
                    TargetFormat.DOC_TO_TXT,
                )
                isOfficeOoxml -> listOf(
                    // Office 源：提取文字 → TXT / PDF
                    TargetFormat.DOC_TO_TXT,
                    TargetFormat.DOC_TO_PDF,
                )
                else -> listOf(
                    // 纯文本类源：→ PDF / Markdown / HTML
                    TargetFormat.DOC_TO_PDF,
                    TargetFormat.DOC_TO_MD,
                    TargetFormat.DOC_TO_HTML,
                )
            }
            return candidates
                .filter { convertManager.canConvert(sourceKind, it) }
                // 排除自我转换：md → md、html → html
                .filter { it.extension != sourceExt }
                .distinctBy { it.key }
        }

        // ---- 数据 / 字幕 / 压缩包 / 字体：同大类内互转 ----
        //
        // 这四类的可达性是「格式对格式」的（例如 TTF↔OTF 不可达、
        // ZIP→ZIP 无意义），由各自的引擎在 `canConvert` / `convert` 里
        // 给出准确判断。这里只按大类筛选，并把同扩展名的排除掉。
        if (sourceKind == FormatKind.DATA ||
            sourceKind == FormatKind.SUBTITLE ||
            sourceKind == FormatKind.ARCHIVE ||
            sourceKind == FormatKind.FONT
        ) {
            return convertManager.availableTargets(sourceKind)
                .filter { it.kind == sourceKind }
                .filter { it.extension != sourceExt }
                .distinctBy { it.key }
        }

        // ---- 媒体源：原有逻辑 ----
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
        val prev = _local.value
        val canMerge = prev.sources.size > 1 && convertManager.canMerge(target)
        _local.value = prev.copy(
            selectedTarget = target,
            supportsMerge = canMerge,
            // 换成不支持合并的目标后，之前的勾选失效
            mergeEnabled = prev.mergeEnabled && canMerge,
        )
    }

    /** 勾选 / 取消「合并为一个文件」。 */
    fun setMergeEnabled(enabled: Boolean) {
        _local.value = _local.value.copy(mergeEnabled = enabled && _local.value.supportsMerge)
    }

    /**
     * 提交转换。
     *
     * - 普通：每个已选源文件各入队一个任务，共用同一个目标格式；
     * - 勾选了「合并」（且目标支持，比如图片 → PDF）：只入队**一个**任务，
     *   第一个文件作为主源、其余放进 [ConvertRequest.extraSourceUris]，引擎写成一个多页 PDF。
     */
    fun startConvert() {
        val current = _local.value
        val sources = current.sources
        val target = current.selectedTarget ?: return
        if (sources.isEmpty()) return
        val merge = current.mergeEnabled && current.supportsMerge && sources.size > 1

        viewModelScope.launch {
            val settings = settingsRepository.settings.first()
            val baseKey = System.currentTimeMillis()
            if (merge) {
                val first = sources.first()
                val request = ConvertRequest(
                    taskKey = "convert:$baseKey:merge:${first.name}",
                    sourceUri = first.uri,
                    sourceName = first.name,
                    sourceMime = first.mime,
                    sourceSize = first.size,
                    target = target,
                    lossless = true,
                    extraSourceUris = sources.drop(1).map { it.uri },
                    outputTreeUri = settings.convertOutputTreeUri,
                )
                convertManager.enqueue(request)
            } else {
                sources.forEachIndexed { index, source ->
                    val request = ConvertRequest(
                        taskKey = "convert:$baseKey:$index:${source.name}",
                        sourceUri = source.uri,
                        sourceName = source.name,
                        sourceMime = source.mime,
                        sourceSize = source.size,
                        target = target,
                        lossless = true,
                        outputTreeUri = settings.convertOutputTreeUri,
                    )
                    convertManager.enqueue(request)
                }
            }
        }
    }

    fun cancel(taskKey: String) {
        viewModelScope.launch { convertManager.cancel(taskKey) }
    }

    fun delete(taskKey: String) {
        viewModelScope.launch { convertManager.delete(taskKey) }
    }

    /**
     * 批量删除转换记录。
     *
     * @param taskKeys 要删除的记录主键
     * @param deleteLocalFiles 是否同时删除已落盘的产物文件
     * @param onDone 回调实际删除数量
     */
    fun deleteTasks(
        taskKeys: Collection<String>,
        deleteLocalFiles: Boolean,
        onDone: (Int) -> Unit = {},
    ) {
        if (taskKeys.isEmpty()) {
            onDone(0)
            return
        }
        viewModelScope.launch {
            val count = convertManager.delete(taskKeys, deleteLocalFiles)
            onDone(count)
        }
    }

    fun clearFinished() {
        viewModelScope.launch { convertManager.clearFinished() }
    }

    /** 重命名一条已完成记录的产物文件；结果通过 [onDone] 回传 */
    fun rename(taskKey: String, newName: String, onDone: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val ok = convertManager.rename(taskKey, newName)
            onDone(ok)
        }
    }
}

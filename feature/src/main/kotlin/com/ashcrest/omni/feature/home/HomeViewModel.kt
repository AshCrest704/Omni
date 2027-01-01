package com.ashcrest.omni.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ashcrest.omni.core.common.media.MediaType
import com.ashcrest.omni.core.common.platform.Platform
import com.ashcrest.omni.core.common.result.ignoreFailure
import com.ashcrest.omni.core.common.url.Urls
import com.ashcrest.omni.core.datastore.OmniSettings
import com.ashcrest.omni.core.datastore.SettingsRepository
import com.ashcrest.omni.core.downloader.DownloadManager
import com.ashcrest.omni.core.downloader.DownloadPlanner
import com.ashcrest.omni.core.network.HttpFetcher
import com.ashcrest.omni.parser.core.MediaInfo
import com.ashcrest.omni.parser.core.MediaInfoJson
import com.ashcrest.omni.parser.core.ParseResult
import com.ashcrest.omni.parser.core.ParserRegistry
import com.ashcrest.omni.parser.core.TrackVariant
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * 首页 ViewModel。
 *
 * ## 职责
 *
 * 1. 输入链接、识别平台
 * 2. 解析、展示结果、勾选内容与清晰度
 * 3. 提交下载任务
 *
 * ## 状态设计
 *
 * 用单一的 [UiState] 而不是一堆散落的 `MutableStateFlow`：
 * 解析结果、勾选、清晰度、错误是**同一份业务状态的不同侧面**，
 * 拆开会导致「解析成功后旧错误还在」「换作品后勾选没重置」这类不一致。
 */
@HiltViewModel
class HomeViewModel @Inject constructor(
    private val registry: ParserRegistry,
    private val downloadManager: DownloadManager,
    private val settingsRepository: SettingsRepository,
    private val clipboardReader: ClipboardReader,
    private val httpFetcher: HttpFetcher,
    private val parseCacheDao: com.ashcrest.omni.core.database.ParseCacheDao,
) : ViewModel() {

    /** 一个解析结果 + 它的临时勾选状态 */
    data class ResultItem(
        val media: MediaInfo,
        val selectedVariantId: String?,
        val wantsVideo: Boolean,
        val wantsImage: Boolean,
        val wantsLive: Boolean,
        val wantsAudio: Boolean,
        /** 该作品可下载的内容类型 */
        val availableKinds: Set<MediaType>,
        /**
         * 当前选中的清晰度（[selectedVariant]）对应主产物的大小（字节）；
         * 由异步 HEAD 探测填充，0 表示尚未就绪。
         *
         * 为什么不在解析阶段同步探测：一次解析可能返回多个作品，每个都要发 HEAD，
         * 串行会把「解析」这一步从 1 秒拖到 5 秒以上。改成**先出结果、再逐个补大小**，
         * 用户能立刻看到标题与选项，大小徽标稍后出现。
         *
         * 切换清晰度时由 [selectVariant] 重新取值 / 重新探测（见 [sizeCache]）。
         */
        val sizeBytes: Long = 0,
        /**
         * 各清晰度已探测到的大小缓存：key 是 variant.id（无档位时为 ""）。
         *
         * 切回已探测过的清晰度时直接命中缓存，不必再发 HEAD，也不会闪一下空白。
         */
        val sizeCache: Map<String, Long> = emptyMap(),
    ) {
        val selectedVariant: TrackVariant?
            get() = media.variants.firstOrNull { it.id == selectedVariantId }
                ?: media.variants.firstOrNull()

        /**
         * 当前大小对应的缓存 key：有档位用解析后的 variant.id，无档位用空串
         * （大小对应 media.url 或首张图片）。
         */
        val sizeKey: String
            get() = selectedVariant?.id ?: selectedVariantId.orEmpty()

        val downloadCount: Int
            get() {
                var count = 0
                if (wantsImage) count += media.images.size
                if (wantsLive) count += media.liveVideos.count { it.isNotBlank() }
                if (wantsVideo && selectedVariant != null) count += 1
                if (wantsAudio && (media.musicUrl.isNotBlank() ||
                        media.extras.any { it.first == DownloadPlanner.AUDIO_TRACK_KEY })
                ) {
                    count += 1
                }
                return count
            }
    }

    /** 页面状态 */
    data class UiState(
        val input: String = "",
        val detectedPlatform: Platform = Platform.UNKNOWN,
        val isParsing: Boolean = false,
        val results: List<ResultItem> = emptyList(),
        val error: String? = null,
        val toast: String? = null,
        val settings: OmniSettings = OmniSettings(),
    ) {
        val canParse: Boolean get() = input.isNotBlank() && !isParsing
        val hasResults: Boolean get() = results.isNotEmpty()
    }

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var parseJob: Job? = null
    private val sizeProbeCache = java.util.concurrent.ConcurrentHashMap<String, Long>()

    init {
        viewModelScope.launch {
            settingsRepository.settings.collect { settings ->
                _state.value = _state.value.copy(settings = settings)
            }
        }
    }

    /**
     * 更新输入并识别平台。
     *
     * 识别是**纯本地**的（正则匹配 host），不发请求 ——
     * 用户粘贴后要立刻看到「识别到抖音」徽标，不能等网络。
     */
    fun onInputChange(text: String) {
        val extracted = Urls.extractFirst(text) ?: text.trim()
        val platform = if (extracted.isBlank()) {
            Platform.UNKNOWN
        } else {
            runCatching { registry.detect(extracted) }.getOrDefault(Platform.UNKNOWN)
        }
        _state.value = _state.value.copy(
            input = text,
            detectedPlatform = platform,
            // 输入变化时清掉旧错误，否则用户会看到与当前输入无关的报错
            error = null,
        )
    }

    /** 清空输入与结果 */
    fun clear() {
        parseJob?.cancel()
        _state.value = _state.value.copy(
            input = "",
            detectedPlatform = Platform.UNKNOWN,
            results = emptyList(),
            error = null,
            isParsing = false,
        )
    }

    /** 粘贴剪贴板内容 */
    fun paste(text: String) {
        if (text.isBlank()) return
        val raw = Urls.extractFirst(text) ?: text.trim()
        val current = _state.value
        val sameInput = current.input == text ||
            (Urls.extractFirst(current.input) ?: current.input.trim()) == raw
        if (sameInput && (current.results.isNotEmpty() || current.isParsing)) {
            if (current.input != text) onInputChange(text)
            return
        }
        onInputChange(text)
        parse()
    }

    /**
     * 自动填充剪贴板。
     *
     * 仅在设置开启且输入框为空时生效。**不自动解析** ——
     * 只把链接填进输入框，由用户确认后再发起网络请求。
     * 这样既不越权，也符合「用户知情、用户可控」的隐私原则。
     */
    fun autoFillFromClipboard() {
        viewModelScope.launch {
            if (_state.value.input.isNotBlank()) return@launch
            val result = clipboardReader.readLinkIfEnabled() ?: return@launch
            _state.value = _state.value.copy(
                input = result.url,
                detectedPlatform = runCatching { registry.detect(result.url) }
                    .getOrDefault(Platform.UNKNOWN),
                toast = "已从剪贴板填入链接",
            )
        }
    }

    /**
     * 解析。
     *
     * 结果里每个作品的初始勾选取「全局默认设置」，
     * 用户在本页的改动**不写回设置**（需求：解析页临时勾选不影响默认）。
     */
    fun parse() {
        val current = _state.value
        val raw = Urls.extractFirst(current.input) ?: current.input.trim()
        if (raw.isBlank()) {
            _state.value = current.copy(error = "请先粘贴作品链接")
            return
        }
        if (current.isParsing && current.results.isNotEmpty()) return

        parseJob?.cancel()
        // 已有结果时保留旧结果直到新结果就绪，避免点击解析时结果列表被清空后重新入场闪烁。
        _state.value = current.copy(isParsing = true, error = null)

        parseJob = viewModelScope.launch {
            val settings = settingsRepository.settings.first()
            // 先查解析缓存：同一链接 30 分钟内重复解析直接命中，省掉 2~4 个网络请求
            val cached = runCatching { readCache(raw) }.getOrNull()
            if (cached != null) {
                val items = cached.map { media -> toResultItem(media, settings) }
                _state.value = _state.value.copy(
                    isParsing = false,
                    results = items,
                    error = null,
                )
                probeSizes(items)
                return@launch
            }

            val result = runCatching { registry.parse(raw) }
                .onFailure { Timber.w(it, "解析异常") }
                .getOrNull()

            when (result) {
                is ParseResult.Success -> {
                    val items = result.items.map { media -> toResultItem(media, settings) }
                    _state.value = _state.value.copy(
                        isParsing = false,
                        results = items,
                        error = if (items.isEmpty()) "未解析到可下载的内容" else null,
                    )
                    // 写入解析缓存（30 分钟 TTL），下次同一链接秒出结果
                    ignoreFailure { writeCache(raw, result.items) }
                    // 结果先上屏，再回来补「文件大小」——不阻塞解析主流程
                    probeSizes(items)
                }

                is ParseResult.Failure -> {
                    _state.value = _state.value.copy(
                        isParsing = false,
                        error = result.message,
                    )
                }

                null -> {
                    _state.value = _state.value.copy(
                        isParsing = false,
                        error = "解析失败，请重试",
                    )
                }
            }
        }
    }

    /** 缓存有效期：30 分钟（平台直链通常几分钟到几十分钟就会过期） */
    private val cacheTtlMs = 30 * 60 * 1000L

    /**
     * 从缓存读取同一链接的解析结果；过期 / 未命中返回 null。
     *
     * 缓存 key 统一为「规范化链接的 SHA-256」：解析前还不知道 workId，
     * 所以必须用链接本身做 key，解析完成后按同一个 key 回写。
     * 一条缓存 payload 存的是整个 `List<MediaInfo>`（一次解析可能多个作品）。
     */
    private suspend fun readCache(url: String): List<MediaInfo>? {
        val key = cacheKeyOf(url)
        val entry = parseCacheDao.find(key) ?: return null
        if (System.currentTimeMillis() - entry.cachedAt > cacheTtlMs) {
            // 过期即清理：否则 parse_cache 只增不减，长期使用后表无限膨胀
            parseCacheDao.deleteOlderThan(System.currentTimeMillis() - cacheTtlMs)
            return null
        }
        // JSON 解析放到 Default 线程：此方法运行在 viewModelScope（Main）里，
        // 旧实现把整个 payload 的 JSON 解码放在主线程做
        return withContext(Dispatchers.Default) { MediaInfoJson.decodeList(entry.payload) }
    }

    /** 把解析结果写入缓存（key = 规范化链接的哈希） */
    private suspend fun writeCache(url: String, items: List<MediaInfo>) {
        if (items.isEmpty()) return
        // 编码同样移出主线程（旧实现在 viewModelScope 里同步做 JSON 编码）
        val payload = withContext(Dispatchers.Default) { MediaInfoJson.encodeList(items) }
        parseCacheDao.put(
            com.ashcrest.omni.core.database.ParseCacheEntity(
                workId = cacheKeyOf(url),
                platform = items.first().platform.key,
                payload = payload,
                cachedAt = System.currentTimeMillis(),
            ),
        )
    }

    /** 缓存 key：规范化链接的 SHA-256（避免超长 URL 当主键） */
    private fun cacheKeyOf(url: String): String = runCatching {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        md.digest(url.trim().toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }.getOrDefault(url.trim())

    /** 把一个作品转成可勾选的结果项 */
    /**
     * 解析完成后**预探测每个作品所有清晰度**的大小并写入缓存。
     *
     * ## 为什么预探测所有档位（而不是只探当前选中的）
     *
     * 只探当前档时，切换到未缓存的档位会让大小徽标「先消失、HEAD 回来再出现」——
     * 也就是用户看到的闪烁。提前把各档位按顺序 HEAD 一遍写入 [ResultItem.sizeCache]，
     * 切换时直接命中缓存 → 徽标数值即时替换，不闪。
     *
     * ## 为什么用 HEAD 而不是 GET
     *
     * 只要一个 `Content-Length`，把几十 MB 的视频完整下载一遍是不可接受的。
     * `HttpFetcher.head()` 走的是专用 `probe` 客户端（独立连接池、超时更短）。
     *
     * ## 为什么串行 + 失败静默
     *
     * 一次解析通常只有 1~3 个作品；每个作品内部按档位顺序 HEAD，不并发打一波请求。
     * 失败（CDN 不支持 HEAD、403 等）就跳过 —— 大小只是锦上添花，
     * 不能因为它报错或重试而影响用户查看解析结果。
     */
    private fun probeSizes(items: List<ResultItem>) {
        items.forEach { item -> probeAllSizes(item.media.workId) }
    }

    private fun probeAllSizes(workId: String) {
        val snapshot = _state.value.results.firstOrNull { it.media.workId == workId } ?: return
        // 每个档位一个 (key, url)；无档位作品用 "" + 主链/首图
        val targets = if (snapshot.media.variants.isNotEmpty()) {
            snapshot.media.variants.map { it.id to it.url }
        } else {
            val url = snapshot.media.url ?: snapshot.media.images.firstOrNull()
            if (url.isNullOrBlank()) emptyList() else listOf("" to url)
        }
        if (targets.isEmpty()) return
        viewModelScope.launch {
            for ((key, url) in targets) {
                if (url.isBlank()) continue
                if (hasSize(workId, key)) continue
                val size = fetchSize(url) ?: continue
                writeSize(workId, key, size)
            }
        }
    }

    /**
     * 探测某个作品**当前选中清晰度**的大小并回写（仅当该档位尚未缓存时）。
     *
     * 按探测时的 [ResultItem.sizeKey] 写回：HEAD 回来后写进该 key 的缓存，
     * **只有当前仍选中这个 key 时才更新 sizeBytes**；晚到的旧档位结果只进缓存，
     * 不会覆盖新档位的显示。
     *
     * 失败时如果仍停在这个档位，则清掉沿用自旧档位的显示值（[clearStaleSize]），
     * 避免长期显示一个不属于当前档位的数字。
     */
    private fun probeSize(workId: String) {
        val snapshot = _state.value.results.firstOrNull { it.media.workId == workId } ?: return
        val key = snapshot.sizeKey
        if (snapshot.sizeCache.containsKey(key)) return

        val url = snapshot.selectedVariant?.url
            ?: snapshot.media.url
            ?: snapshot.media.images.firstOrNull()
            ?: return
        if (url.isBlank()) return
        viewModelScope.launch {
            val size = fetchSize(url)
            if (size == null) {
                clearStaleSize(workId, key)
                return@launch
            }
            writeSize(workId, key, size)
        }
    }

    private fun hasSize(workId: String, key: String): Boolean =
        _state.value.results.firstOrNull { it.media.workId == workId }
            ?.sizeCache?.containsKey(key) == true

    private suspend fun fetchSize(url: String): Long? = runCatching {
        sizeProbeCache[url]?.let { return@runCatching it }
        val response = httpFetcher.head(url)
        // `HttpResponse` 没有 `contentLength` 便捷属性，
        // 且不同 CDN 的 header 大小写不一致，必须用 header() 做大小写不敏感读。
        response.header("Content-Length")?.toLongOrNull()
    }.getOrNull()?.takeIf { it > 0 }?.also { size ->
        if (sizeProbeCache.size > 256) sizeProbeCache.clear()
        sizeProbeCache[url] = size
    }

    /** 把探测到的大小写入缓存；只有当前仍选中该档位时才更新显示值 */
    private fun writeSize(workId: String, key: String, size: Long) {
        _state.value = _state.value.copy(
            results = _state.value.results.map { item ->
                if (item.media.workId != workId) {
                    item
                } else {
                    item.copy(
                        sizeCache = item.sizeCache + (key to size),
                        sizeBytes = if (item.sizeKey == key) size else item.sizeBytes,
                    )
                }
            },
        )
    }

    /** 探测失败且仍停在该档位：清掉从旧档位沿用过来的显示值 */
    private fun clearStaleSize(workId: String, key: String) {
        _state.value = _state.value.copy(
            results = _state.value.results.map { item ->
                if (item.media.workId == workId && item.sizeKey == key &&
                    !item.sizeCache.containsKey(key)
                ) {
                    item.copy(sizeBytes = 0)
                } else {
                    item
                }
            },
        )
    }
    private fun toResultItem(media: MediaInfo, settings: OmniSettings): ResultItem {
        val available = buildSet {
            val hasVideo = if (media.images.isNotEmpty()) {
                // 图文/实况图文顶层 video 常是背景音乐，不算视频作品；
                // 只有图文里确实带可下载视频流时才提供视频选项。
                media.variants.isNotEmpty()
            } else {
                media.variants.isNotEmpty() || media.url != null
            }
            if (hasVideo) add(MediaType.VIDEO)
            if (media.images.isNotEmpty()) add(MediaType.IMAGE)
            if (media.images.isNotEmpty() && media.hasLive) add(MediaType.LIVE)
            if (media.musicUrl.isNotBlank() ||
                media.extras.any { it.first == DownloadPlanner.AUDIO_TRACK_KEY }
            ) {
                add(MediaType.AUDIO)
            }
        }

        return ResultItem(
            media = media,
            selectedVariantId = media.variants.firstOrNull()?.id,
            // 全局默认 + 实际可用性求交：没有图集的作品不该显示「图片已勾选」
            wantsVideo = settings.defaultDownloadVideo && MediaType.VIDEO in available,
            wantsImage = settings.defaultDownloadImage && MediaType.IMAGE in available,
            wantsLive = settings.defaultDownloadLive && MediaType.LIVE in available,
            wantsAudio = settings.defaultDownloadAudio && MediaType.AUDIO in available,
            availableKinds = available,
        )
    }

    /**
     * 切换清晰度。
     *
     * 优先取该档位已缓存的大小（解析完成后已预探测全部档位，通常直接命中）—— 数值即时替换；
     * 未命中时**保留当前显示值**（不清零，避免大小徽标闪一下消失再出现），
     * 同时异步探测新档位（见 [probeSize]），结果回来后再替换。
     */
    fun selectVariant(workId: String, variantId: String) {
        _state.value = _state.value.copy(
            results = _state.value.results.map { item ->
                if (item.media.workId == workId) {
                    // 用解析后的 variant.id 取缓存，与 ResultItem.sizeKey 的取法保持一致
                    val resolvedId = item.media.variants.firstOrNull { it.id == variantId }?.id ?: variantId
                    item.copy(
                        selectedVariantId = variantId,
                        // 命中 → 该档位大小即时显示；未命中 → 先保留旧值（不闪），等 probeSize 回来再更新
                        sizeBytes = item.sizeCache[resolvedId] ?: item.sizeBytes,
                    )
                } else {
                    item
                }
            },
        )
        probeSize(workId)
    }

    /** 切换内容勾选 */
    fun toggleContent(workId: String, kind: MediaType) {
        _state.value = _state.value.copy(
            results = _state.value.results.map { item ->
                if (item.media.workId != workId) return@map item
                when (kind) {
                    MediaType.VIDEO -> item.copy(wantsVideo = !item.wantsVideo)
                    MediaType.IMAGE -> item.copy(wantsImage = !item.wantsImage)
                    MediaType.LIVE -> item.copy(wantsLive = !item.wantsLive)
                    MediaType.AUDIO -> item.copy(wantsAudio = !item.wantsAudio)
                    MediaType.UNKNOWN -> item
                }
            },
        )
    }

    /**
     * 下载全部解析结果。
     *
     * 若某个作品一个内容都没勾，跳过它并提示，而不是报错中断整批。
     */

    /** 下载单个作品 */
    fun downloadOne(workId: String) {
        val item = _state.value.results.firstOrNull { it.media.workId == workId } ?: return
        viewModelScope.launch {
            val settings = settingsRepository.settings.first()
            val jobs = DownloadPlanner.plan(
                media = item.media,
                contents = DownloadPlanner.Contents(
                    video = item.wantsVideo,
                    image = item.wantsImage,
                    live = item.wantsLive,
                    audio = item.wantsAudio,
                ),
                variantId = item.selectedVariantId,
                useTitleAsFileName = settings.useTitleAsFileName,
                groupByPlatformAuthor = settings.groupByPlatformAuthor,
            )
            if (jobs.isEmpty()) {
                _state.value = _state.value.copy(toast = "请先勾选要下载的内容")
                return@launch
            }
            downloadManager.enqueue(jobs)
            _state.value = _state.value.copy(toast = "已加入 ${jobs.size} 个下载任务")
        }
    }

    /** 消费一次性提示 */
    fun consumeToast() {
        _state.value = _state.value.copy(toast = null)
    }
}

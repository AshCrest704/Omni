package com.ashcrest.omni.parser.core

import com.ashcrest.omni.core.common.media.MediaType
import com.ashcrest.omni.core.common.platform.Platform

/**
 * 一个可下载的媒体档位（清晰度/码率）。
 *
 * [id] 必须是**稳定标识**，不能把会过期的直链塞进来 ——
 * 它会被写进数据库、用于恢复下载任务，直链几分钟后就 403 了。
 */
data class TrackVariant(
    val id: String,
    /** 展示标签，如 `1080P · 1920 × 1080 · 30 fps` */
    val label: String,
    /** 次要说明，如 `AVC · 5000 kbps`；可为空 */
    val detail: String,
    val url: String,
    /** 备用直链：主链 403 时按序重试 */
    val backups: List<String> = emptyList(),
    /** 是否自带音轨。DASH 分离的视频轨为 false */
    val hasAudio: Boolean = true,
    val width: Int = 0,
    val height: Int = 0,
    val bitrate: Long = 0,
    val mimeType: String? = null,
) {
    /** 按序尝试的完整直链列表 */
    val allUrls: List<String> get() = listOf(url) + backups
}

/**
 * 一次解析的完整结果。
 *
 * 字段全部为「已归一化」的形态：URL 带协议头、图片已去水印、
 * 实况的 [images] 与 [liveVideos] 按下标对齐。
 */
data class MediaInfo(
    val platform: Platform,
    val type: MediaType,
    /** 平台内唯一 ID，用于去重 */
    val workId: String,
    val title: String,
    val author: String = "",
    val avatar: String = "",
    val cover: String = "",
    /** 视频/音频主链；图集作品为 null */
    val url: String? = null,
    val images: List<String> = emptyList(),
    /**
     * 实况照片的视频轨，**必须与 [images] 按下标一一对应**。
     * 某张图不是实况时，对应位置应为空串而不是缺失 —— 缺失会让下标错位。
     */
    val liveVideos: List<String> = emptyList(),
    val musicUrl: String = "",
    val musicTitle: String = "",
    val durationMs: Long = 0,
    val publishTimeMs: Long = 0,
    val quality: String = "",
    val variants: List<TrackVariant> = emptyList(),
    /** 下载这些直链时必须带的 Referer / UA，由平台模块给出 */
    val referer: String = "",
    val userAgent: String = "",
    val extras: List<Pair<String, String>> = emptyList(),
    val note: String = "",
) {
    /** 该作品是否含实况内容 */
    val hasLive: Boolean get() = liveVideos.any { it.isNotBlank() }

    /** 该作品是否含图集 */
    val hasImages: Boolean get() = images.isNotEmpty()

    /** 图集里下标 [index] 对应的实况视频（无则 null） */
    fun liveVideoAt(index: Int): String? =
        liveVideos.getOrNull(index)?.takeIf { it.isNotBlank() }
}

/**
 * 解析结果。
 *
 * 用 sealed 而不是「返回 null + 抛异常」：
 * 错误码与中文文案能一路带到 UI，不会被中间层吞掉。
 */
sealed interface ParseResult {
    data class Success(val items: List<MediaInfo>) : ParseResult
    data class Failure(
        val code: Int,
        val message: String,
        val cause: Throwable? = null,
    ) : ParseResult
}

/**
 * 平台解析器契约。
 *
 * ## 职责边界（硬性）
 *
 * 平台模块**只做三件事**：识别链接 → 发请求 → 返回 [MediaInfo]。
 *
 * - **不做 IO 调度决策**：不创建自己的 `Dispatchers`，不管理线程池
 * - **不做下载**：不碰文件、不写 MediaStore
 * - **不缓存**：缓存由 `core:downloader` 与 Room 统一负责
 *
 * 这样才能保证换平台时下载引擎完全不用改。
 */
interface IParser {

    /** 该解析器负责的平台 */
    val platform: Platform

    /** 识别用的 host 列表（含短链 host） */
    val hosts: List<String>

    /**
     * 该链接是否归本解析器处理。
     *
     * 默认实现按 [hosts] 判定；有特殊路径规则（如抖音主页 `douyin.com/user/`）
     * 的平台可以覆写。
     */
    fun matches(url: String): Boolean {
        val host = com.ashcrest.omni.core.common.url.Urls.host(url) ?: return false
        return com.ashcrest.omni.core.common.url.Urls.hostMatchesAny(host, hosts)
    }

    /**
     * 解析链接。
     *
     * 实现必须：
     * 1. 先展开短链（用 `HttpFetcher.followManual`，注意终止域只对落点生效）
     * 2. 多重策略回退：官方接口 → 网页内嵌 state → 正则兜底
     * 3. 失败时返回**中文**的 [ParseResult.Failure]，code 取自 `AppError` 常量
     */
    suspend fun parse(url: String): ParseResult
}

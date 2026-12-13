package com.ashcrest.omni.parser.core

import com.ashcrest.omni.core.common.media.MediaType
import com.ashcrest.omni.core.common.media.QualityLabel
import com.ashcrest.omni.core.common.platform.Platform
import com.ashcrest.omni.core.common.url.Urls
import com.ashcrest.omni.core.network.HttpFetcher
import com.ashcrest.omni.core.network.HttpResponse
import timber.log.Timber

/**
 * 各平台解析器的公共基类。
 *
 * 提供三件事，避免 15 个模块各抄一份：
 * 1. 短链展开的**正确姿势**（终止域只对落点生效）
 * 2. 带容错的请求封装（异常转成 null，不穿透）
 * 3. [TrackVariant] 排序与 [MediaInfo] 构造的默认实现
 */
abstract class BaseParser(
    protected val fetcher: HttpFetcher,
) : IParser {

    /** 短链展开的终止域；为空表示不按域名停 */
    protected open val stopHosts: Set<String> = emptySet()

    /** 短链展开最大跳数 */
    protected open val maxRedirects: Int = 6

    /**
     * 展开短链。
     *
     * 直接转调 [HttpFetcher.followManual]，那里实现了「终止域只对落点生效」。
     * 各平台**不要自己写跟跳循环** —— 抖音的 400 故障就是这么来的。
     */
    protected suspend fun expand(url: String): String = runCatching {
        fetcher.followManual(
            url = url,
            userAgent = userAgent,
            maxRedirects = maxRedirects,
            stopHosts = stopHosts,
        )
    }.onFailure { Timber.w(it, "%s 短链展开失败", platform.label) }.getOrDefault(url)

    /** 该平台解析请求用的 UA */
    protected open val userAgent: String
        get() = com.ashcrest.omni.core.network.PlatformHeaders.userAgent(platform.key)

    /** 该平台请求所需的 Referer */
    protected open val referer: String
        get() = com.ashcrest.omni.core.network.PlatformHeaders.referer(platform.key)

    /** 带容错的 GET，失败返回 null 而不是抛异常 */
    protected suspend fun safeGet(
        url: String,
        headers: Map<String, String> = emptyMap(),
        asPage: Boolean = false,
    ): HttpResponse? = runCatching {
        if (asPage) {
            fetcher.getPage(url, userAgent, referer, headers)
        } else {
            fetcher.get(url, userAgent, referer, headers)
        }
    }.onFailure { Timber.w(it, "%s GET 失败: %s", platform.label, url.take(120)) }.getOrNull()

    /** 带容错的 POST form */
    protected suspend fun safePostForm(
        url: String,
        form: Map<String, String>,
        headers: Map<String, String> = emptyMap(),
    ): HttpResponse? = runCatching {
        fetcher.postForm(url, form, userAgent, referer, headers)
    }.onFailure { Timber.w(it, "%s POST 失败", platform.label) }.getOrNull()

    /** 从 URL 提取第一个匹配组 */
    protected fun firstGroup(patterns: List<Regex>, text: String): String? {
        for (pattern in patterns) {
            val value = pattern.find(text)?.groupValues?.getOrNull(1) ?: continue
            if (value.isNotBlank()) return value
        }
        return null
    }

    /**
     * 按分辨率与码率排序档位。
     *
     * 面积优先（`width * height`），再按码率。这样同为 1080P 时，
     * 1920×1080 会排在 1440×1080 之前。
     */
    protected fun sortVariants(variants: List<TrackVariant>): List<TrackVariant> =
        variants.distinctBy { it.url }.sortedWith(
            compareByDescending<TrackVariant> { it.width.toLong() * it.height }
                .thenByDescending { it.bitrate },
        )

    /** 用分辨率构造档位标签 */
    protected fun labelOf(width: Int, height: Int, fps: Int = 0): String {
        val res = QualityLabel.fromResolution(width, height)
        return if (fps > 0) "$res · $fps fps" else res
    }

    /** 构造一个最小可用的视频 [MediaInfo] */
    protected fun videoInfo(
        workId: String,
        title: String,
        url: String,
        variants: List<TrackVariant> = emptyList(),
        author: String = "",
        cover: String = "",
        durationMs: Long = 0,
        type: MediaType = MediaType.VIDEO,
    ): MediaInfo = MediaInfo(
        platform = platform,
        type = type,
        workId = workId,
        title = title,
        author = author,
        cover = cover,
        url = url,
        durationMs = durationMs,
        quality = variants.firstOrNull()?.label.orEmpty(),
        variants = variants.ifEmpty {
            listOf(TrackVariant(id = "$workId-default", label = "默认画质", detail = "", url = url))
        },
        referer = referer,
        userAgent = userAgent,
    )

    /** 构造一个图集 [MediaInfo] */
    protected fun albumInfo(
        workId: String,
        title: String,
        images: List<String>,
        liveVideos: List<String> = emptyList(),
        author: String = "",
        cover: String = "",
        musicUrl: String = "",
    ): MediaInfo = MediaInfo(
        platform = platform,
        type = if (liveVideos.any { it.isNotBlank() }) MediaType.LIVE else MediaType.IMAGE,
        workId = workId,
        title = title,
        author = author,
        cover = cover.ifBlank { images.firstOrNull().orEmpty() },
        images = images,
        liveVideos = liveVideos,
        musicUrl = musicUrl,
        quality = "${images.size} 张图片",
        referer = referer,
        userAgent = userAgent,
    )

    /** 统一转 https 并补协议 */
    protected fun https(url: String): String = Urls.withScheme(url)

    /** 判断 host 是否属于本平台 */
    protected fun hostIs(url: String, vararg domains: String): Boolean =
        Urls.hostMatchesAny(Urls.host(url), domains.toList())
}

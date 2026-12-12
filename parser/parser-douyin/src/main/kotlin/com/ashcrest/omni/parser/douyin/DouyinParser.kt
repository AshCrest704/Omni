package com.ashcrest.omni.parser.douyin

import com.ashcrest.omni.core.common.platform.Platform
import com.ashcrest.omni.core.common.result.AppError
import com.ashcrest.omni.core.network.HttpFetcher
import com.ashcrest.omni.parser.core.IParser
import com.ashcrest.omni.parser.core.MediaInfo
import com.ashcrest.omni.parser.core.ParseResult
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 抖音解析器。
 *
 * 策略链见 [DouyinUrlResolver.locateItem]。
 */
@Singleton
class DouyinParser @Inject constructor(
    private val fetcher: HttpFetcher,
) : IParser {

    override val platform: Platform = Platform.DOUYIN

    /**
     * 能识别的域名。
     *
     * **必须包含抖音自家的 CDN 直链域名**，否则会出现这条真实故障：
     * 用户在下载页「复制下载链接」得到 `https://v26-luna.douyinvod.com/...`，
     * 粘回首页解析被判定为「暂不支持这个平台的链接」——
     * 明明是我们自己产出的链接却认不出来，用户完全无法理解。
     */
    override val hosts: List<String> = DouyinConstants.HOSTS

    private val resolver: DouyinUrlResolver = DouyinUrlResolver(fetcher)

    override suspend fun parse(url: String): ParseResult {
        // 直链模式：用户粘贴的是媒体 CDN 地址
        parseDirectMediaUrl(url)?.let { return it }

        val target = runCatching { resolver.resolve(url) }
            .onFailure { Timber.w(it, "抖音 URL 解析失败") }
            .getOrNull()
            ?: return ParseResult.Failure(
                AppError.INVALID_INPUT,
                "无法从链接中提取作品 ID，请使用抖音 App 的分享链接",
            )

        val item = runCatching { resolver.locateItem(target) }
            .onFailure { Timber.w(it, "抖音作品定位失败") }
            .getOrNull()
            ?: return ParseResult.Failure(
                AppError.PARSE_NOT_FOUND,
                "未能获取到作品数据，可能是私密作品、已删除，或平台接口已变更",
            )

        val media = runCatching { DouyinMapper.toMedia(item) }
            .onFailure { Timber.w(it, "抖音媒体映射失败") }
            .getOrNull()
            ?: return ParseResult.Failure(
                AppError.PARSE_NO_MEDIA,
                "该作品没有可下载的资源（可能仅限部分可见）",
            )

        return ParseResult.Success(listOf(media))
    }

    /**
     * 处理媒体 CDN 直链。
     *
     * 这类地址形如 `https://v26-luna.douyinvod.com/xxx/video/tos/cn/...`
     * 或 `https://p3-sign.douyinpic.com/...jpeg`。它不是作品页，
     * 无法反查 aweme_id，但**本身就是可直接下载的媒体地址**，
     * 因此直接构造一个最小可用的 [MediaInfo]。
     *
     * @return 命中直链时返回成功结果；否则 null（继续走正常作品解析）
     */
    private fun parseDirectMediaUrl(url: String): ParseResult.Success? {
        val host = com.ashcrest.omni.core.common.url.Urls.host(url)?.lowercase() ?: return null
        val isMediaHost = MEDIA_HOSTS.any { mediaHost ->
            host == mediaHost || host.endsWith(".$mediaHost")
        }
        if (!isMediaHost) return null

        val path = com.ashcrest.omni.core.common.url.Urls.path(url).lowercase()
        val full = url.lowercase()

        val isVideo = VIDEO_HINTS.any { full.contains(it) } ||
            path.endsWith(".mp4") || full.contains("mime_type=video")
        val isAudio = !isVideo && (
            path.endsWith(".mp3") || path.endsWith(".m4a") ||
                full.contains("ies-music") || full.contains("mime_type=audio")
            )
        val isImage = !isVideo && !isAudio && (
            path.endsWith(".jpeg") || path.endsWith(".jpg") ||
                path.endsWith(".webp") || path.endsWith(".png") ||
                host.contains("douyinpic")
            )

        if (!isVideo && !isAudio && !isImage) return null

        val fileName = url.substringBefore('?').substringAfterLast('/')
            .ifBlank { "抖音直链媒体" }
        val trackId = "dy-direct-" + Integer.toHexString(url.hashCode())

        val media = when {
            isVideo -> MediaInfo(
                platform = Platform.DOUYIN,
                type = com.ashcrest.omni.core.common.media.MediaType.VIDEO,
                workId = trackId,
                title = fileName,
                url = url,
                quality = "原始清晰度",
                variants = listOf(
                    com.ashcrest.omni.parser.core.TrackVariant(
                        id = trackId,
                        label = "原始清晰度",
                        detail = "直链",
                        url = url,
                        hasAudio = true,
                    ),
                ),
                referer = DouyinConstants.REFERER,
                userAgent = DouyinConstants.UA_MOBILE_ANDROID,
                note = "直链下载：地址自带签名，过期后需重新复制",
            )

            isAudio -> MediaInfo(
                platform = Platform.DOUYIN,
                type = com.ashcrest.omni.core.common.media.MediaType.AUDIO,
                workId = trackId,
                title = fileName,
                musicUrl = url,
                musicTitle = fileName,
                referer = DouyinConstants.REFERER,
                userAgent = DouyinConstants.UA_MOBILE_ANDROID,
                note = "直链下载：地址自带签名，过期后需重新复制",
            )

            else -> MediaInfo(
                platform = Platform.DOUYIN,
                type = com.ashcrest.omni.core.common.media.MediaType.IMAGE,
                workId = trackId,
                title = fileName,
                images = listOf(url),
                referer = DouyinConstants.REFERER,
                userAgent = DouyinConstants.UA_MOBILE_ANDROID,
                note = "直链下载：地址自带签名，过期后需重新复制",
            )
        }

        return ParseResult.Success(listOf(media))
    }

    private companion object {
        /** 媒体 CDN 直链域名 */
        val MEDIA_HOSTS = listOf(
            "douyinvod.com",
            "douyinpic.com",
            "douyinstatic.com",
            "snssdk.com",
            "byteimg.com",
        )

        /** 视频直链的路径特征 */
        val VIDEO_HINTS = listOf("/video/tos/", "/aweme/v1/play/", "mime_type=video_mp4")
    }
}

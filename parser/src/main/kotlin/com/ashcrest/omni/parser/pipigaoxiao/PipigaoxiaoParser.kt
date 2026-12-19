package com.ashcrest.omni.parser.pipigaoxiao

import com.ashcrest.omni.core.common.platform.Platform
import com.ashcrest.omni.core.common.result.AppError
import com.ashcrest.omni.core.network.HttpFetcher
import com.ashcrest.omni.parser.core.BaseParser
import com.ashcrest.omni.parser.core.MediaInfo
import com.ashcrest.omni.parser.core.ParseResult
import com.ashcrest.omni.parser.common.PipixFamilyConfig
import com.ashcrest.omni.parser.common.mapPipixFamily
import com.ashcrest.omni.parser.core.ParseSupport
import com.ashcrest.omni.parser.core.ParseSupport.arr
import com.ashcrest.omni.parser.core.ParseSupport.at
import com.ashcrest.omni.parser.core.ParseSupport.obj
import com.ashcrest.omni.parser.core.ParseSupport.str
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.JsonObject
import timber.log.Timber

/**
 * 皮皮搞笑解析器。
 *
 * 与皮皮虾同属一个技术栈（`ippzone` 系），但域名与数据结构略有差异：
 * 视频走 `video_list` 对象，图集走 `image_list` 数组。
 */
@Singleton
class PipigaoxiaoParser @Inject constructor(
    fetcher: HttpFetcher,
) : BaseParser(fetcher) {

    override val platform: Platform = Platform.PIPIGAOXIAO

    override val hosts: List<String> = listOf(
        "ippzone.com",
        "pipigx.com",
        "pipigaoxiao.com",
    )

    override val stopHosts: Set<String> = setOf(
        "www.ippzone.com",
        "ippzone.com",
        "h5.ippzone.com",
    )

    override suspend fun parse(url: String): ParseResult {
        val expanded = expand(url)

        val itemId = firstGroup(ID_PATTERNS, expanded)
            ?: return ParseResult.Failure(
                AppError.INVALID_INPUT,
                "无法从链接中提取皮皮搞笑作品 ID，请使用 App 的分享链接",
            )

        val html = safeGet(expanded, asPage = true)?.body
            ?: return ParseResult.Failure(AppError.NETWORK_UNAVAILABLE, "皮皮搞笑页面获取失败，请稍后重试")

        if (html.isBlank()) {
            return ParseResult.Failure(AppError.EMPTY_RESPONSE, "皮皮搞笑页面返回为空")
        }

        val node = runCatching { extractItem(html, itemId) }
            .onFailure { Timber.w(it, "皮皮搞笑页面解析失败") }
            .getOrNull()
            ?: return ParseResult.Failure(
                AppError.PARSE_NOT_FOUND,
                "未找到有效内容（可能接口已改版）",
            )

        val media = runCatching { toMedia(node, itemId) }
            .onFailure { Timber.w(it, "皮皮搞笑媒体映射失败") }
            .getOrNull()
            ?: return ParseResult.Failure(AppError.PARSE_NO_MEDIA, ParseSupport.noMediaMessage("作品"))

        return ParseResult.Success(listOf(media))
    }

    private fun extractItem(html: String, itemId: String): JsonObject? =
        ParseSupport.findFirstWithMedia(
            html,
            MARKERS,
            { obj ->
                obj.str("post_id", "item_id", "group_id", "id") == itemId &&
                    (obj.at("video").obj() != null || obj.at("image_list").arr().isNotEmpty())
            },
            { obj ->
                obj.at("video").obj() != null || obj.at("image_list").arr().isNotEmpty()
            },
        )
    private fun toMedia(node: JsonObject, itemId: String): MediaInfo? = mapPipixFamily(
        node = node,
        itemId = itemId,
        config = PipixFamilyConfig(
            platform = platform,
            referer = referer,
            userAgent = userAgent,
            idPrefix = "ppgx",
            titlePrefix = "皮皮搞笑作品",
            coverFallbackKeys = listOf("cover_url", "thumb_url"),
            https = ::https,
        ),
    )
    private companion object {
        val MARKERS = ParseSupport.SSR_HYDRATED_MARKERS

        val ID_PATTERNS = listOf(
            Regex("""/(?:post|item|video|detail)/([a-zA-Z0-9]{8,})"""),
            Regex("""[?&](?:post_id|item_id|group_id|id)=([a-zA-Z0-9]{8,})"""),
            ParseSupport.SHORT_SLUG_REGEX,
        )
    }
}

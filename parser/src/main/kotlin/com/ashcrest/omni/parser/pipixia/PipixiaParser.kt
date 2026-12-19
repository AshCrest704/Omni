package com.ashcrest.omni.parser.pipixia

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
 * 皮皮虾解析器。
 *
 * ## 策略
 *
 * 皮皮虾的分享页会内嵌 `window._SSR_HYDRATED_DATA`（Next.js 风格），
 * 里面 `content` / `video` / `image_list` 是结构化的。
 * 图文作品用 `image_list`，视频作品用 `video.video_list`。
 *
 * 短链 `h5.pipix.com/s/xxx` 必须先展开，否则拿不到作品 ID。
 */
@Singleton
class PipixiaParser @Inject constructor(
    fetcher: HttpFetcher,
) : BaseParser(fetcher) {

    override val platform: Platform = Platform.PIPIXIA

    override val hosts: List<String> = listOf(
        "pipix.com",
        "pipixia.com",
        "ippzone.com",
    )

    override val stopHosts: Set<String> = setOf(
        "h5.pipix.com",
        "www.pipix.com",
        "pipix.com",
    )

    override suspend fun parse(url: String): ParseResult {
        val expanded = expand(url)

        val itemId = firstGroup(ID_PATTERNS, expanded)
            ?: return ParseResult.Failure(
                AppError.INVALID_INPUT,
                "无法从链接中提取皮皮虾作品 ID，请使用皮皮虾 App 的分享链接",
            )

        val html = safeGet(expanded, asPage = true)?.body
            ?: return ParseResult.Failure(AppError.NETWORK_UNAVAILABLE, "皮皮虾页面获取失败，请稍后重试")

        if (html.isBlank()) {
            return ParseResult.Failure(AppError.EMPTY_RESPONSE, "皮皮虾页面返回为空")
        }

        val node = runCatching { extractItem(html, itemId) }
            .onFailure { Timber.w(it, "皮皮虾页面解析失败") }
            .getOrNull()
            ?: return ParseResult.Failure(
                AppError.PARSE_NOT_FOUND,
                "未找到有效内容（可能接口已改版）",
            )

        val media = runCatching { toMedia(node, itemId) }
            .onFailure { Timber.w(it, "皮皮虾媒体映射失败") }
            .getOrNull()
            ?: return ParseResult.Failure(AppError.PARSE_NO_MEDIA, ParseSupport.noMediaMessage("作品"))

        return ParseResult.Success(listOf(media))
    }

    private fun extractItem(html: String, itemId: String): JsonObject? =
        ParseSupport.findFirstWithMedia(
            html,
            MARKERS,
            { obj ->
                obj.str("cell_id", "item_id", "group_id") == itemId &&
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
            idPrefix = "ppx",
            titlePrefix = "皮皮虾作品",
            coverFallbackKeys = listOf("cover_url"),
            https = ::https,
        ),
    )
    private companion object {
        val MARKERS = ParseSupport.SSR_HYDRATED_MARKERS

        val ID_PATTERNS = listOf(
            Regex("""/(?:item|video|detail)/([a-zA-Z0-9]{10,})"""),
            Regex("""[?&](?:cell_id|item_id|group_id)=([a-zA-Z0-9]{10,})"""),
            ParseSupport.SHORT_SLUG_REGEX,
        )
    }
}

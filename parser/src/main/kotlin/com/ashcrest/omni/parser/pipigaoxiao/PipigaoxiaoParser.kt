package com.ashcrest.omni.parser.pipigaoxiao

import com.ashcrest.omni.core.common.media.MediaType
import com.ashcrest.omni.core.common.platform.Platform
import com.ashcrest.omni.core.common.result.AppError
import com.ashcrest.omni.core.network.HttpFetcher
import com.ashcrest.omni.parser.core.BaseParser
import com.ashcrest.omni.parser.core.MediaInfo
import com.ashcrest.omni.parser.core.ParseResult
import com.ashcrest.omni.parser.core.ParseSupport
import com.ashcrest.omni.parser.core.ParseSupport.arr
import com.ashcrest.omni.parser.core.ParseSupport.at
import com.ashcrest.omni.parser.core.ParseSupport.int
import com.ashcrest.omni.parser.core.ParseSupport.obj
import com.ashcrest.omni.parser.core.ParseSupport.str
import com.ashcrest.omni.parser.core.ParseSupport.strings
import com.ashcrest.omni.parser.core.TrackVariant
import kotlinx.serialization.json.JsonObject
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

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
            ?: return ParseResult.Failure(AppError.PARSE_NO_MEDIA, "该作品没有可下载的内容")

        return ParseResult.Success(listOf(media))
    }

    private fun extractItem(html: String, itemId: String): JsonObject? {
        for (marker in MARKERS) {
            val json = ParseSupport.extractJsonAssignment(html, marker) ?: continue
            val root = runCatching {
                ParseSupport.lenientJson.parseToJsonElement(ParseSupport.sanitizeJson(json)).obj()
            }.getOrNull() ?: continue

            ParseSupport.findFirst(root) { obj ->
                obj.str("post_id", "item_id", "group_id", "id") == itemId &&
                    (obj.at("video").obj() != null || obj.at("image_list").arr().isNotEmpty())
            }?.let { return it }

            ParseSupport.findFirst(root) { obj ->
                obj.at("video").obj() != null || obj.at("image_list").arr().isNotEmpty()
            }?.let { return it }
        }
        return null
    }

    private fun toMedia(node: JsonObject, itemId: String): MediaInfo? {
        val content = node.str("content", "title", "text")
        val author = node.at("author").obj()?.str("name", "nickname").orEmpty()
        val cover = node.at("video").obj()?.at("cover_image").obj()?.str("url").orEmpty()
            .ifBlank { node.str("cover_url", "thumb_url") }
        val durationMs = node.int("duration").toLong() * 1000

        val images = node.at("image_list").arr()
            .mapNotNull { it.obj()?.at("url_list").strings()?.firstOrNull() }
            .map { https(it) }
            .filter { it.isNotBlank() }

        if (images.isNotEmpty()) {
            return MediaInfo(
                platform = platform,
                type = MediaType.IMAGE,
                workId = itemId,
                title = content.ifBlank { "皮皮搞笑作品 $itemId" },
                author = author,
                cover = cover.ifBlank { images.first() },
                images = images,
                quality = "${images.size} 张图片",
                referer = referer,
                userAgent = userAgent,
                extras = listOf("图片数" to images.size.toString()),
            )
        }

        val videoNode = node.at("video").obj() ?: return null
        val variants = videoNode.at("video_list").obj()?.entries
            ?.mapNotNull { (key, value) ->
                val obj = value.obj() ?: return@mapNotNull null
                val url = obj.at("url_list").strings().firstOrNull() ?: return@mapNotNull null
                val width = obj.int("width")
                val height = obj.int("height")
                TrackVariant(
                    id = "ppgx:$key",
                    label = obj.str("definition").ifBlank { labelOf(width, height) },
                    detail = key,
                    url = https(url),
                    hasAudio = true,
                    width = width,
                    height = height,
                )
            }
            ?.let(::sortVariants)
            .orEmpty()

        val primary = variants.firstOrNull() ?: run {
            val direct = videoNode.at("url_list").strings().firstOrNull() ?: return null
            TrackVariant(id = "ppgx:direct", label = "默认画质", detail = "", url = https(direct))
        }

        return MediaInfo(
            platform = platform,
            type = MediaType.VIDEO,
            workId = itemId,
            title = content.ifBlank { "皮皮搞笑作品 $itemId" },
            author = author,
            cover = https(cover),
            url = primary.url,
            durationMs = durationMs,
            quality = primary.label,
            variants = variants.ifEmpty { listOf(primary) },
            referer = referer,
            userAgent = userAgent,
        )
    }

    private companion object {
        val MARKERS = listOf(
            "window._SSR_HYDRATED_DATA",
            "window.__INITIAL_STATE__",
            "window._ROUTER_DATA",
            "RENDER_DATA",
        )

        val ID_PATTERNS = listOf(
            Regex("""/(?:post|item|video|detail)/([a-zA-Z0-9]{8,})"""),
            Regex("""[?&](?:post_id|item_id|group_id|id)=([a-zA-Z0-9]{8,})"""),
            Regex("""/s/([a-zA-Z0-9]{6,})"""),
        )
    }
}

package com.ashcrest.omni.parser.pipixia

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
            ?: return ParseResult.Failure(AppError.PARSE_NO_MEDIA, "该作品没有可下载的内容")

        return ParseResult.Success(listOf(media))
    }

    private fun extractItem(html: String, itemId: String): JsonObject? {
        for (marker in MARKERS) {
            val json = ParseSupport.extractJsonAssignment(html, marker) ?: continue
            val root = runCatching {
                ParseSupport.lenientJson.parseToJsonElement(ParseSupport.sanitizeJson(json)).obj()
            }.getOrNull() ?: continue

            // 精确匹配 cell_id / item_id
            ParseSupport.findFirst(root) { obj ->
                obj.str("cell_id", "item_id", "group_id") == itemId &&
                    (obj.at("video").obj() != null || obj.at("image_list").arr().isNotEmpty())
            }?.let { return it }

            // 退一步：任何带视频或图集的节点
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
            .ifBlank { node.str("cover_url") }
        val durationMs = node.int("duration").toLong() * 1000

        // 图集
        val images = node.at("image_list").arr()
            .mapNotNull { it.obj()?.at("url_list").strings()?.firstOrNull() }
            .map { https(it) }
            .filter { it.isNotBlank() }

        if (images.isNotEmpty()) {
            return MediaInfo(
                platform = platform,
                type = MediaType.IMAGE,
                workId = itemId,
                title = content.ifBlank { "皮皮虾作品 $itemId" },
                author = author,
                cover = cover.ifBlank { images.first() },
                images = images,
                quality = "${images.size} 张图片",
                referer = referer,
                userAgent = userAgent,
                extras = listOf("图片数" to images.size.toString()),
            )
        }

        // 视频
        val videoNode = node.at("video").obj() ?: return null
        val variants = videoNode.at("video_list").obj()?.entries
            ?.mapNotNull { (key, value) ->
                val obj = value.obj() ?: return@mapNotNull null
                val url = obj.at("url_list").strings().firstOrNull() ?: return@mapNotNull null
                val width = obj.int("width")
                val height = obj.int("height")
                TrackVariant(
                    id = "ppx:$key",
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
            TrackVariant(id = "ppx:direct", label = "默认画质", detail = "", url = https(direct))
        }

        return MediaInfo(
            platform = platform,
            type = MediaType.VIDEO,
            workId = itemId,
            title = content.ifBlank { "皮皮虾作品 $itemId" },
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
            Regex("""/(?:item|video|detail)/([a-zA-Z0-9]{10,})"""),
            Regex("""[?&](?:cell_id|item_id|group_id)=([a-zA-Z0-9]{10,})"""),
            Regex("""/s/([a-zA-Z0-9]{6,})"""),
        )
    }
}

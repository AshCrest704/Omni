package com.ashcrest.omni.parser.jimeng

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
 * 即梦 AI（剪映）解析器。
 *
 * 即梦的作品页是 Next.js 风格，数据在 `__NEXT_DATA__` 或 `_ROUTER_DATA` 里。
 * AI 生成内容同时可能有视频与图集两种形态，按节点里实际有什么决定。
 */
@Singleton
class JimengParser @Inject constructor(
    fetcher: HttpFetcher,
) : BaseParser(fetcher) {

    override val platform: Platform = Platform.JIMENG

    override val hosts: List<String> = listOf(
        "jimeng.jianying.com",
        "jimeng.com",
        "jianying.com",
    )

    override val stopHosts: Set<String> = setOf(
        "jimeng.jianying.com",
        "jimeng.com",
    )

    override suspend fun parse(url: String): ParseResult {
        val expanded = expand(url)

        val html = safeGet(expanded, asPage = true)?.body
            ?: return ParseResult.Failure(AppError.NETWORK_UNAVAILABLE, "即梦页面获取失败，请稍后重试")

        if (html.isBlank()) {
            return ParseResult.Failure(AppError.EMPTY_RESPONSE, "即梦页面返回为空")
        }

        val itemId = firstGroup(ID_PATTERNS, expanded)
            ?: "jimeng-" + Integer.toHexString(expanded.hashCode())

        val node = runCatching { extractItem(html, itemId) }
            .onFailure { Timber.w(it, "即梦页面解析失败") }
            .getOrNull()
            ?: return ParseResult.Failure(
                AppError.PARSE_NOT_FOUND,
                "未找到有效内容（即梦页面结构可能已变更）",
            )

        val media = runCatching { toMedia(node, itemId) }
            .onFailure { Timber.w(it, "即梦媒体映射失败") }
            .getOrNull()
            ?: return ParseResult.Failure(AppError.PARSE_NO_MEDIA, "该作品没有可下载的内容")

        return ParseResult.Success(listOf(media))
    }

    private fun extractItem(html: String, itemId: String): JsonObject? {
        // Next.js 的 __NEXT_DATA__ 是标准 JSON，优先用它
        Regex("""<script[^>]+id=["']__NEXT_DATA__["'][^>]*>(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)
            .find(html)?.groupValues?.getOrNull(1)?.let { raw ->
                runCatching {
                    ParseSupport.lenientJson.parseToJsonElement(raw).obj()
                }.getOrNull()?.let { root ->
                    ParseSupport.findFirst(root) { obj ->
                        obj.at("video").obj() != null ||
                            obj.at("videoUrl").str().orEmpty().isNotBlank() ||
                            obj.at("imageList").arr().isNotEmpty()
                    }?.let { return it }
                }
            }

        for (marker in MARKERS) {
            val json = ParseSupport.extractJsonAssignment(html, marker) ?: continue
            val root = runCatching {
                ParseSupport.lenientJson.parseToJsonElement(ParseSupport.sanitizeJson(json)).obj()
            }.getOrNull() ?: continue

            ParseSupport.findFirst(root) { obj ->
                obj.at("video").obj() != null ||
                    obj.at("videoUrl").str().orEmpty().isNotBlank() ||
                    obj.at("imageList").arr().isNotEmpty()
            }?.let { return it }
        }
        return null
    }

    private fun toMedia(node: JsonObject, itemId: String): MediaInfo? {
        val title = node.str("title", "name", "prompt", "desc")
        val cover = node.str("coverUrl", "cover", "cover_url")

        // 视频
        val videoNode = node.at("video").obj()
        val directVideo = node.str("videoUrl", "video_url").ifBlank {
            videoNode?.str("url", "playUrl", "mainUrl").orEmpty()
        }

        if (directVideo.isNotBlank()) {
            val width = videoNode?.int("width") ?: node.int("width")
            val height = videoNode?.int("height") ?: node.int("height")
            val durationMs = (videoNode?.int("duration") ?: node.int("duration")).toLong() * 1000

            val variant = TrackVariant(
                id = "jm:main",
                label = labelOf(width, height),
                detail = "",
                url = https(directVideo),
                hasAudio = true,
                width = width,
                height = height,
            )

            return MediaInfo(
                platform = platform,
                type = MediaType.VIDEO,
                workId = itemId,
                title = title.ifBlank { "即梦作品 $itemId" },
                cover = https(cover),
                url = variant.url,
                durationMs = durationMs,
                quality = variant.label,
                variants = listOf(variant),
                referer = referer,
                userAgent = userAgent,
                note = "AI 生成内容",
            )
        }

        // 图集
        val images = node.at("imageList", "images").arr()
            .mapNotNull { item ->
                val url = item.obj()?.str("url", "imageUrl", "src").orEmpty()
                    .ifBlank { item.str().orEmpty() }
                url.takeIf { it.isNotBlank() }
            }
            .map { https(it) }

        if (images.isEmpty()) return null

        return MediaInfo(
            platform = platform,
            type = MediaType.IMAGE,
            workId = itemId,
            title = title.ifBlank { "即梦作品 $itemId" },
            cover = cover.ifBlank { images.first() },
            images = images,
            quality = "${images.size} 张图片",
            referer = referer,
            userAgent = userAgent,
            note = "AI 生成内容",
        )
    }

    private companion object {
        val MARKERS = listOf(
            "window._ROUTER_DATA",
            "window.__INITIAL_STATE__",
            "window._SSR_DATA",
            "RENDER_DATA",
        )

        val ID_PATTERNS = listOf(
            Regex("""/(?:ai-tool|work|share|detail)/([a-zA-Z0-9_-]{8,})"""),
            Regex("""[?&](?:item_id|work_id|id)=([a-zA-Z0-9_-]{8,})"""),
        )
    }
}

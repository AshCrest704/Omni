package com.ashcrest.omni.parser.zuiyou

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
 * 最右解析器。
 *
 * 最右的分享页是纯前端渲染，作品数据在 `window.__NUXT__`（Nuxt 2 序列化格式）
 * 或 `window.__INITIAL_STATE__` 里。Nuxt 的序列化不是标准 JSON
 * （含 `undefined`、函数表达式），必须先清洗。
 */
@Singleton
class ZuiyouParser @Inject constructor(
    fetcher: HttpFetcher,
) : BaseParser(fetcher) {

    override val platform: Platform = Platform.ZUIYOU

    override val hosts: List<String> = listOf(
        "izuiyou.com",
        "zuiyou.com",
        "xiaochuankeji.cn",
    )

    override val stopHosts: Set<String> = setOf(
        "www.izuiyou.com",
        "izuiyou.com",
    )

    override suspend fun parse(url: String): ParseResult {
        val expanded = expand(url)

        val itemId = firstGroup(ID_PATTERNS, expanded)
            ?: return ParseResult.Failure(
                AppError.INVALID_INPUT,
                "无法从链接中提取最右作品 ID，请使用最右 App 的分享链接",
            )

        val html = safeGet(expanded, asPage = true)?.body
            ?: return ParseResult.Failure(AppError.NETWORK_UNAVAILABLE, "最右页面获取失败，请稍后重试")

        if (html.isBlank()) {
            return ParseResult.Failure(AppError.EMPTY_RESPONSE, "最右页面返回为空")
        }

        val node = runCatching { extractItem(html, itemId) }
            .onFailure { Timber.w(it, "最右页面解析失败") }
            .getOrNull()
            ?: return ParseResult.Failure(
                AppError.PARSE_NOT_FOUND,
                "未找到有效内容（可能接口已改版）",
            )

        val media = runCatching { toMedia(node, itemId) }
            .onFailure { Timber.w(it, "最右媒体映射失败") }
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
                obj.str("id", "post_id", "pid") == itemId &&
                    (obj.at("video").obj() != null ||
                        obj.at("imgs").arr().isNotEmpty() ||
                        obj.at("videos").obj() != null)
            }?.let { return it }

            ParseSupport.findFirst(root) { obj ->
                obj.at("video").obj() != null ||
                    obj.at("imgs").arr().isNotEmpty() ||
                    obj.at("videos").obj() != null
            }?.let { return it }
        }
        return null
    }

    private fun toMedia(node: JsonObject, itemId: String): MediaInfo? {
        val content = node.str("content", "text", "title")
        val author = node.at("member").obj()?.str("name", "nickname").orEmpty()
        val cover = node.at("video").obj()?.str("cover", "thumb").orEmpty()
            .ifBlank { node.str("cover", "thumb") }
        val durationMs = node.int("duration").toLong() * 1000

        // 图集：imgs 是对象数组，每项含 urls
        val images = node.at("imgs").arr()
            .mapNotNull { item ->
                val obj = item.obj() ?: return@mapNotNull null
                val url = obj.str("url").ifBlank {
                    obj.at("urls").obj()?.at("origin").obj()?.str("urls").orEmpty()
                        .ifBlank { obj.at("urls").arr().strings().firstOrNull().orEmpty() }
                }
                url.takeIf { it.isNotBlank() }
            }
            .map { https(it) }

        if (images.isNotEmpty()) {
            return MediaInfo(
                platform = platform,
                type = MediaType.IMAGE,
                workId = itemId,
                title = content.ifBlank { "最右作品 $itemId" },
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
        val videoNode = node.at("video", "videos").obj() ?: return null
        val variants = buildList {
            videoNode.at("play_addr").obj()?.at("url_list").strings()
                ?.firstOrNull()
                ?.let { url ->
                    add(
                        TrackVariant(
                            id = "zy:main",
                            label = labelOf(
                                videoNode.int("width"),
                                videoNode.int("height"),
                            ),
                            detail = "",
                            url = https(url),
                            hasAudio = true,
                            width = videoNode.int("width"),
                            height = videoNode.int("height"),
                        ),
                    )
                }
            videoNode.at("url_list").strings().firstOrNull()?.let { url ->
                add(
                    TrackVariant(
                        id = "zy:direct",
                        label = "默认画质",
                        detail = "",
                        url = https(url),
                        hasAudio = true,
                    ),
                )
            }
        }

        val primary = variants.firstOrNull() ?: return null

        return MediaInfo(
            platform = platform,
            type = MediaType.VIDEO,
            workId = itemId,
            title = content.ifBlank { "最右作品 $itemId" },
            author = author,
            cover = https(cover),
            url = primary.url,
            durationMs = durationMs,
            quality = primary.label,
            variants = variants,
            referer = referer,
            userAgent = userAgent,
        )
    }

    private companion object {
        val MARKERS = listOf(
            "window.__NUXT__",
            "window.__INITIAL_STATE__",
            "window._ROUTER_DATA",
            "RENDER_DATA",
        )

        val ID_PATTERNS = listOf(
            Regex("""/(?:detail|post|video)/([a-zA-Z0-9]{6,})"""),
            Regex("""[?&](?:pid|post_id|id)=([a-zA-Z0-9]{6,})"""),
        )
    }
}

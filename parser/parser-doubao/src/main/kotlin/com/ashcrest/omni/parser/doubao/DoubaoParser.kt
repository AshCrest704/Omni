package com.ashcrest.omni.parser.doubao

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
 * 豆包（AI）解析器。
 *
 * ## 两类内容
 *
 * 1. **AI 生成视频**（`doubao.com/video-sharing?...`）→ 单个视频
 * 2. **对话图文**（其余 `doubao.com` 链接）→ 对话里的图片集合
 *
 * 两者的数据结构完全不同，靠路径与 query 里的 `video-sharing` 区分。
 *
 * ## 注意
 *
 * 豆包是登录墙较重的产品。未登录时多数链接只返回引导页，
 * 此时应明确告知用户「需要登录」，而不是报「解析失败」。
 */
@Singleton
class DoubaoParser @Inject constructor(
    fetcher: HttpFetcher,
) : BaseParser(fetcher) {

    override val platform: Platform = Platform.DOUBAO

    override val hosts: List<String> = listOf(
        "doubao.com",
        "www.doubao.com",
    )

    override val stopHosts: Set<String> = setOf("www.doubao.com", "doubao.com")

    override suspend fun parse(url: String): ParseResult {
        val expanded = expand(url)

        val html = safeGet(expanded, asPage = true)?.body
            ?: return ParseResult.Failure(AppError.NETWORK_UNAVAILABLE, "豆包页面获取失败，请稍后重试")

        if (html.isBlank()) {
            return ParseResult.Failure(AppError.EMPTY_RESPONSE, "豆包页面返回为空")
        }

        // 登录墙检测：豆包未登录时页面只有引导文案
        if (LOGIN_MARKERS.any { html.contains(it) } && !html.contains("video_info")) {
            return ParseResult.Failure(
                AppError.PARSE_NEED_LOGIN,
                "该内容需要登录豆包后才能访问",
            )
        }

        val itemId = firstGroup(ID_PATTERNS, expanded)
            ?: "doubao-" + Integer.toHexString(expanded.hashCode())

        val node = runCatching { extractItem(html, itemId) }
            .onFailure { Timber.w(it, "豆包页面解析失败") }
            .getOrNull()
            ?: return ParseResult.Failure(
                AppError.PARSE_NOT_FOUND,
                "未找到有效内容（豆包页面结构可能已变更）",
            )

        val media = runCatching { toMedia(node, itemId) }
            .onFailure { Timber.w(it, "豆包媒体映射失败") }
            .getOrNull()
            ?: return ParseResult.Failure(AppError.PARSE_NO_MEDIA, "该页面没有可下载的内容")

        return ParseResult.Success(listOf(media))
    }

    private fun extractItem(html: String, itemId: String): JsonObject? {
        for (marker in MARKERS) {
            val json = ParseSupport.extractJsonAssignment(html, marker) ?: continue
            val root = runCatching {
                ParseSupport.lenientJson.parseToJsonElement(ParseSupport.sanitizeJson(json)).obj()
            }.getOrNull() ?: continue

            ParseSupport.findFirst(root) { obj ->
                obj.at("video_info").obj() != null ||
                    obj.at("video_url").str().orEmpty().isNotBlank() ||
                    obj.at("image_list").arr().isNotEmpty()
            }?.let { return it }
        }
        return null
    }

    private fun toMedia(node: JsonObject, itemId: String): MediaInfo? {
        val title = node.str("title", "name", "desc")

        // ---- AI 视频 ----
        val videoInfo = node.at("video_info").obj()
        val directVideo = node.str("video_url").ifBlank {
            videoInfo?.str("main_url", "url").orEmpty()
        }

        if (directVideo.isNotBlank()) {
            val cover = videoInfo?.str("cover_url", "cover").orEmpty()
                .ifBlank { node.str("cover_url", "cover") }
            val width = videoInfo?.int("width") ?: 0
            val height = videoInfo?.int("height") ?: 0
            val durationMs = (videoInfo?.int("duration") ?: 0).toLong() * 1000

            val variant = TrackVariant(
                id = "db:main",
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
                title = title.ifBlank { "豆包视频 $itemId" },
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

        // ---- 对话图文 ----
        val images = node.at("image_list", "images").arr()
            .mapNotNull { item ->
                // 图片可能是对象（含 url）也可能是裸字符串
                val url = item.obj()?.str("url", "image_url").orEmpty()
                    .ifBlank { item.str().orEmpty() }
                url.takeIf { it.isNotBlank() }
            }
            .map { https(it) }

        if (images.isEmpty()) return null

        return MediaInfo(
            platform = platform,
            type = MediaType.IMAGE,
            workId = itemId,
            title = title.ifBlank { "豆包对话图片 $itemId" },
            cover = images.first(),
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

        /** 登录墙特征文案 */
        val LOGIN_MARKERS = listOf(
            "登录后查看",
            "请先登录",
            "login_required",
            "need_login",
        )

        val ID_PATTERNS = listOf(
            Regex("""/(?:video|share|chat)/([a-zA-Z0-9_-]{8,})"""),
            Regex("""[?&](?:video_id|id|share_id)=([a-zA-Z0-9_-]{8,})"""),
        )
    }
}

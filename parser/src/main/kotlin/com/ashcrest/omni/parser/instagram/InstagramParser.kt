package com.ashcrest.omni.parser.instagram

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
import com.ashcrest.omni.parser.core.TrackVariant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.JsonObject
import timber.log.Timber

/**
 * Instagram 解析器。
 *
 * ## 路线
 *
 * 1. 短链 `instagram.com/share/...` / `instagr.am` 先展开
 * 2. 抓页面，找 `window._sharedData` 或 `<script type="application/json">` 里的
 *    `xdt_shortcode_media` / `shortcode_media` 节点
 *
 * ## 已登录内容与匿名内容的差异
 *
 * 匿名访问通常能拿到**公开帖子**的媒体，但会返回「登录后可查看更多」。
 * 受保护账号直接返回空节点，此时应报「需要登录」而不是「解析失败」。
 */
@Singleton
class InstagramParser @Inject constructor(
    fetcher: HttpFetcher,
) : BaseParser(fetcher) {

    override val platform: Platform = Platform.INSTAGRAM

    override val hosts: List<String> = listOf(
        "instagram.com",
        "instagr.am",
        "cdninstagram.com",
    )

    override val stopHosts: Set<String> = setOf(
        "www.instagram.com",
        "instagram.com",
    )

    override suspend fun parse(url: String): ParseResult {
        val expanded = expand(url)

        val shortcode = extractShortcode(expanded)
            ?: return ParseResult.Failure(
                AppError.INVALID_INPUT,
                "无法从链接中提取 Instagram 帖子 ID，请使用 App 的分享链接",
            )

        val html = safeGet(expanded, asPage = true)?.body
            ?: return ParseResult.Failure(AppError.NETWORK_UNAVAILABLE, "Instagram 页面获取失败，请稍后重试")

        if (html.isBlank()) {
            return ParseResult.Failure(AppError.EMPTY_RESPONSE, "Instagram 页面返回为空")
        }

        // 登录墙检测
        if (LOGIN_MARKERS.any { html.contains(it) } && !html.contains("shortcode_media")) {
            return ParseResult.Failure(
                AppError.PARSE_NEED_LOGIN,
                "该内容需要登录 Instagram 后才能访问",
            )
        }

        val node = runCatching { extractMedia(html) }
            .onFailure { Timber.w(it, "Instagram 页面解析失败") }
            .getOrNull()
            ?: return ParseResult.Failure(
                AppError.PARSE_NOT_FOUND,
                "未找到有效媒体（可能是私密账号或接口已改版）",
            )

        val media = runCatching { toMedia(node, shortcode) }
            .onFailure { Timber.w(it, "Instagram 媒体映射失败") }
            .getOrNull()
            ?: return ParseResult.Failure(AppError.PARSE_NO_MEDIA, ParseSupport.noMediaMessage("帖子"))

        return ParseResult.Success(listOf(media))
    }

    /** shortcode：`/p/{code}` `/reel/{code}` `/tv/{code}` */
    private fun extractShortcode(url: String): String? {
        for (pattern in ID_PATTERNS) {
            pattern.find(url)?.groupValues?.getOrNull(1)?.let { return it }
        }
        val bare = url.trim()
        return bare.takeIf { BARE_CODE.matches(it) }
    }

    /**
     * 提取媒体节点。
     *
     * Instagram 的页面数据藏在两种位置：
     * 1. `<script type="application/json" data-sjs>` 里的 `xdt_shortcode_media`
     * 2. 老版本的 `window._sharedData`
     */
    private fun extractMedia(html: String): JsonObject? {
        // 先试所有 application/json script 块
        val scriptRegex = Regex(
            """<script[^>]+type=["']application/json["'][^>]*>(.*?)</script>""",
            RegexOption.DOT_MATCHES_ALL,
        )
        for (match in scriptRegex.findAll(html)) {
            val raw = match.groupValues.getOrNull(1) ?: continue
            if (raw.length < 100) continue
            val root = runCatching {
                ParseSupport.lenientJson.parseToJsonElement(raw).obj()
            }.getOrNull() ?: continue

            ParseSupport.findFirst(root) { obj ->
                obj.at("xdt_shortcode_media", "shortcode_media").obj() != null
            }?.let { hit ->
                hit.at("xdt_shortcode_media", "shortcode_media").obj()?.let { return it }
            }
        }

        // 老版本 _sharedData
        val shared = ParseSupport.extractJsonAssignment(html, "window._sharedData")
        if (shared != null) {
            val root = runCatching {
                ParseSupport.lenientJson.parseToJsonElement(ParseSupport.sanitizeJson(shared)).obj()
            }.getOrNull()
            if (root != null) {
                ParseSupport.findFirst(root) { obj ->
                    obj.at("shortcode_media").obj() != null
                }?.at("shortcode_media").obj()?.let { return it }
            }
        }

        return null
    }

    private fun toMedia(node: JsonObject, shortcode: String): MediaInfo? {
        val isVideo = node.str("__typename").contains("Video") ||
            node.at("is_video").str() == "true" ||
            node.at("video_url").str().orEmpty().isNotBlank()

        val owner = node.at("owner").obj()
        val author = owner?.str("username").orEmpty()
        val avatar = owner?.str("profile_pic_url").orEmpty()

        val caption = node.at("edge_media_to_caption").obj()
            ?.at("edges").arr()
            .firstOrNull()?.obj()
            ?.at("node").obj()
            ?.str("text").orEmpty()

        val cover = node.str("display_url", "thumbnail_src")

        // 视频
        if (isVideo) {
            val direct = node.str("video_url")
            if (direct.isNotBlank()) {
                val width = node.int("dimensions").takeIf { it > 0 } ?: 0
                val variant = TrackVariant(
                    id = "ig:$shortcode",
                    label = if (width > 0) labelOf(width, width * 16 / 9) else "原始画质",
                    detail = "",
                    url = https(direct),
                    hasAudio = true,
                )
                return MediaInfo(
                    platform = platform,
                    type = MediaType.VIDEO,
                    workId = shortcode,
                    title = caption.take(100).ifBlank { "Instagram 帖子 $shortcode" },
                    author = author,
                    avatar = avatar,
                    cover = https(cover),
                    url = variant.url,
                    quality = variant.label,
                    variants = listOf(variant),
                    referer = "https://www.instagram.com/",
                    userAgent = com.ashcrest.omni.core.network.PlatformHeaders.DESKTOP_UA,
                )
            }
        }

        // 图集：edge_sidecar_to_children.edges[].node
        val sidecar = node.at("edge_sidecar_to_children").obj()?.at("edges").arr()
            .mapNotNull { it.obj()?.at("node").obj() }
        val images = if (sidecar.isNotEmpty()) {
            sidecar.mapNotNull { child ->
                child.str("display_url", "thumbnail_src").ifBlank { null }?.let { https(it) }
            }
        } else {
            listOfNotNull(cover.ifBlank { null }?.let { https(it) })
        }

        if (images.isEmpty()) return null

        return MediaInfo(
            platform = platform,
            type = MediaType.IMAGE,
            workId = shortcode,
            title = caption.take(100).ifBlank { "Instagram 帖子 $shortcode" },
            author = author,
            avatar = avatar,
            cover = images.first(),
            images = images,
            quality = "${images.size} 张图片",
            referer = "https://www.instagram.com/",
            userAgent = com.ashcrest.omni.core.network.PlatformHeaders.DESKTOP_UA,
            extras = listOf("图片数" to images.size.toString()),
        )
    }

    private companion object {
        val LOGIN_MARKERS = listOf(
            "LoginAndSignupPage",
            "loginForm",
            "pleaseLogIn",
        )

        val ID_PATTERNS = listOf(
            Regex("""/(?:p|reel|tv|share)/([A-Za-z0-9_-]{5,})"""),
            Regex("""[?&]shortcode=([A-Za-z0-9_-]{5,})"""),
        )

        val BARE_CODE = Regex("""^[A-Za-z0-9_-]{5,20}$""")
    }
}

package com.ashcrest.omni.parser.x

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
import com.ashcrest.omni.parser.core.ParseSupport.long
import com.ashcrest.omni.parser.core.ParseSupport.obj
import com.ashcrest.omni.parser.core.ParseSupport.str
import com.ashcrest.omni.parser.core.TrackVariant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.JsonObject
import timber.log.Timber

/**
 * X（Twitter）解析器。
 *
 * ## 路线：公开 syndication 端点（免登录）
 *
 * `https://cdn.syndication.twimg.com/tweet-result?id={id}&token={token}`
 *
 * 注意：
 * - `token` 是**必填**的，由 tweet id 算出的固定变换（见 [computeToken]）
 * - 返回的是 JSON，结构稳定，无需解析 HTML
 * - 只覆盖公开推文；受保护/敏感内容会返回 404 或空
 *
 * ## 媒体类型
 *
 * `mediaDetails[]` 里：
 * - `type == "video"` → `video_info.variants[]`，取 `application/x-mpegURL` 之外的
 *   最高码率 mp4
 * - `type == "photo"` → `media_url_https`，改 `?name=orig` 拿原图
 */
@Singleton
class XParser @Inject constructor(
    fetcher: HttpFetcher,
) : BaseParser(fetcher) {

    override val platform: Platform = Platform.X

    override val hosts: List<String> = listOf(
        "x.com",
        "twitter.com",
        "t.co",
        "twimg.com",
    )

    override val stopHosts: Set<String> = setOf("x.com", "twitter.com")

    override suspend fun parse(url: String): ParseResult {
        val expanded = expand(url)

        val tweetId = firstGroup(ID_PATTERNS, expanded)
            ?: return ParseResult.Failure(
                AppError.INVALID_INPUT,
                "无法从链接中提取推文 ID，请使用 X 的分享链接",
            )

        val result = fetchTweet(tweetId)
            ?: return ParseResult.Failure(
                AppError.PARSE_NOT_FOUND,
                "未能获取推文内容（可能是受保护账号、已删除或包含敏感内容）",
            )

        val media = runCatching { toMedia(result, tweetId) }
            .onFailure { Timber.w(it, "X 媒体映射失败") }
            .getOrNull()
            ?: return ParseResult.Failure(AppError.PARSE_NO_MEDIA, ParseSupport.noMediaMessage("推文"))

        return ParseResult.Success(listOf(media))
    }

    /**
     * 拉取推文。
     *
     * 请求 syndication 端点，需要带 `token` 参数。
     */
    private suspend fun fetchTweet(tweetId: String): JsonObject? {
        val token = computeToken(tweetId)
        val url = "$SYNDICATION_API?id=$tweetId&token=$token"

        val response = runCatching {
            fetcher.get(
                url = url,
                userAgent = com.ashcrest.omni.core.network.PlatformHeaders.DESKTOP_UA,
                referer = "https://x.com/",
            )
        }.getOrNull() ?: return null

        if (!response.isSuccessful) {
            Timber.w("X syndication 返回 %d", response.code)
            return null
        }
        if (response.body.isBlank()) return null

        return runCatching {
            ParseSupport.lenientJson.parseToJsonElement(response.body).obj()
        }.getOrNull()
    }

    private fun toMedia(tweet: JsonObject, tweetId: String): MediaInfo? {
        val text = tweet.str("text", "full_text")
        val author = tweet.at("user").obj()
        val authorName = author?.str("name", "screen_name").orEmpty()
        val avatar = author?.str("profile_image_url_https").orEmpty()

        val mediaDetails = tweet.at("mediaDetails").arr()
            .mapNotNull { it.obj() }
        if (mediaDetails.isEmpty()) return null

        // 视频优先
        val videoDetail = mediaDetails.firstOrNull { it.str("type") == "video" }
        if (videoDetail != null) {
            val variants = videoDetail.at("video_info").obj()
                ?.at("variants").arr()
                .mapNotNull { node -> node.obj()?.let(::videoVariant) }
                .let(::sortVariants)
                .orEmpty()

            val primary = variants.firstOrNull() ?: return null

            return MediaInfo(
                platform = platform,
                type = MediaType.VIDEO,
                workId = tweetId,
                title = text.take(100).ifBlank { "X 视频 $tweetId" },
                author = authorName,
                avatar = avatar,
                cover = videoDetail.str("media_url_https").orEmpty(),
                url = primary.url,
                quality = primary.label,
                variants = variants,
                referer = "https://x.com/",
                userAgent = com.ashcrest.omni.core.network.PlatformHeaders.DESKTOP_UA,
                extras = listOf("推文ID" to tweetId),
            )
        }

        // 图片：`?name=orig` 拿原图（不带则是最多 1200px 的压缩版）
        val images = mediaDetails
            .filter { it.str("type") == "photo" }
            .mapNotNull { detail ->
                detail.str("media_url_https").takeIf { it.isNotBlank() }?.let { "$it?name=orig" }
            }

        if (images.isEmpty()) return null

        return MediaInfo(
            platform = platform,
            type = MediaType.IMAGE,
            workId = tweetId,
            title = text.take(100).ifBlank { "X 图片 $tweetId" },
            author = authorName,
            avatar = avatar,
            cover = images.first(),
            images = images,
            quality = "${images.size} 张图片",
            referer = "https://x.com/",
            userAgent = com.ashcrest.omni.core.network.PlatformHeaders.DESKTOP_UA,
            extras = listOf("图片数" to images.size.toString()),
        )
    }

    /** 一个视频变体 */
    private fun videoVariant(node: JsonObject): TrackVariant? {
        val url = node.str("url")
        val contentType = node.str("content_type")

        // HLS 清单不直接下载（需要切片合并），跳过
        if (contentType.contains("mpegURL")) return null
        if (url.isBlank()) return null

        val bitrate = node.long("bitrate")
        // 从 URL 里推断分辨率：形如 /vid/avc1/1280x720/xxx.mp4
        val sizeMatch = DIMENSION_IN_PATH.find(url)
        val width = sizeMatch?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        val height = sizeMatch?.groupValues?.getOrNull(2)?.toIntOrNull() ?: 0

        return TrackVariant(
            id = "x:$bitrate:$width:$height",
            label = labelOf(width, height),
            detail = if (bitrate > 0) "${bitrate / 1000} kbps" else "",
            url = url,
            hasAudio = true,
            width = width,
            height = height,
            bitrate = bitrate,
            mimeType = contentType,
        )
    }

    /**
     * 计算 syndication token。
     *
     * X 的公开端点要求一个由 tweet id 派生的固定 token：
     * 把 id 按位做 `(c - '0' + 1) % 10` 的位移变换，再拼成字符串。
     * 这不是加密，只是防直连的轻量校验。
     */
    private fun computeToken(tweetId: String): String {
        val sb = StringBuilder()
        for (ch in tweetId) {
            if (ch.isDigit()) {
                val digit = ch - '0'
                sb.append(((digit + 1) % 10).toString())
            } else {
                sb.append(ch)
            }
        }
        return sb.toString()
    }

    private companion object {
        const val SYNDICATION_API = "https://cdn.syndication.twimg.com/tweet-result"

        /**
         * 从 CDN 路径里提取分辨率，形如 `/vid/avc1/1280x720/xxx.mp4`。
         *
         * 提到 companion 而非常量在调用点构造：每条 track 都会走这里，
         * 每次 `Regex(...)` 都要重新编译模式，属于纯浪费。
         */
        val DIMENSION_IN_PATH = Regex("""/(\d{2,4})x(\d{2,4})/""")

        val ID_PATTERNS = listOf(
            Regex("""/status(?:es)?/(\d{10,25})"""),
            Regex("""[?&](?:id|tweet_id)=(\d{10,25})"""),
        )
    }
}

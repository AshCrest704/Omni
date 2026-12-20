package com.ashcrest.omni.parser.jimeng

import com.ashcrest.omni.core.common.platform.Platform
import com.ashcrest.omni.core.common.result.AppError
import com.ashcrest.omni.core.network.HttpFetcher
import com.ashcrest.omni.parser.core.BaseParser
import com.ashcrest.omni.parser.core.MediaInfo
import com.ashcrest.omni.parser.core.ParseResult
import com.ashcrest.omni.parser.common.AiMediaConfig
import com.ashcrest.omni.parser.common.AiVideoFields
import com.ashcrest.omni.parser.common.mapAiMedia
import com.ashcrest.omni.parser.core.ParseSupport
import com.ashcrest.omni.parser.core.ParseSupport.arr
import com.ashcrest.omni.parser.core.ParseSupport.at
import com.ashcrest.omni.parser.core.ParseSupport.int
import com.ashcrest.omni.parser.core.ParseSupport.obj
import com.ashcrest.omni.parser.core.ParseSupport.str
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.JsonObject
import timber.log.Timber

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
            ?: return ParseResult.Failure(AppError.PARSE_NO_MEDIA, ParseSupport.noMediaMessage("作品"))

        return ParseResult.Success(listOf(media))
    }


    private fun extractItem(html: String, itemId: String): JsonObject? {
        // Next.js 的 __NEXT_DATA__ 是标准 JSON，优先用它
        NEXT_DATA_SCRIPT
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

        return ParseSupport.findFirstWithMedia(
            html,
            MARKERS,
            { obj ->
                obj.at("video").obj() != null ||
                    obj.at("videoUrl").str().orEmpty().isNotBlank() ||
                    obj.at("imageList").arr().isNotEmpty()
            },
        )
    }
    private fun toMedia(node: JsonObject, itemId: String): MediaInfo? = mapAiMedia(
        node = node,
        itemId = itemId,
        config = AiMediaConfig(
            platform = platform,
            referer = referer,
            userAgent = userAgent,
            idPrefix = "jm",
            videoTitlePrefix = "即梦作品",
            imageTitlePrefix = "即梦作品",
            note = "AI 生成内容",
            https = ::https,
            titleOf = { n -> n.str("title", "name", "prompt", "desc") },
            coverOf = { n -> n.str("coverUrl", "cover", "cover_url") },
            videoFields = { n ->
                val videoNode = n.at("video").obj()
                val direct = n.str("videoUrl", "video_url").ifBlank {
                    videoNode?.str("url", "playUrl", "mainUrl").orEmpty()
                }
                if (direct.isBlank()) {
                    null
                } else {
                    AiVideoFields(
                        directUrl = direct,
                        cover = n.str("coverUrl", "cover", "cover_url"),
                        width = videoNode?.int("width") ?: n.int("width"),
                        height = videoNode?.int("height") ?: n.int("height"),
                        durationMs = (videoNode?.int("duration") ?: n.int("duration")).toLong() * 1000,
                    )
                }
            },
            imageUrls = { n ->
                n.at("imageList", "images").arr().mapNotNull { item ->
                    val url = item.obj()?.str("url", "imageUrl", "src").orEmpty()
                        .ifBlank { item.str().orEmpty() }
                    url.takeIf { it.isNotBlank() }
                }
            },
        ),
    )
    private companion object {
        val MARKERS = ParseSupport.ROUTER_MARKERS

        /** Next.js 内嵌数据脚本。每次解析都会用到，必须只编译一次。 */
        val NEXT_DATA_SCRIPT = Regex(
            """<script[^>]+id=["']__NEXT_DATA__["'][^>]*>(.*?)</script>""",
            RegexOption.DOT_MATCHES_ALL,
        )

        val ID_PATTERNS = listOf(
            Regex("""/(?:ai-tool|work|share|detail)/([a-zA-Z0-9_-]{8,})"""),
            Regex("""[?&](?:item_id|work_id|id)=([a-zA-Z0-9_-]{8,})"""),
        )
    }
}

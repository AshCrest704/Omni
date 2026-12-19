package com.ashcrest.omni.parser.toutiao

import com.ashcrest.omni.core.common.media.MediaType
import com.ashcrest.omni.core.common.platform.Platform
import com.ashcrest.omni.core.common.result.AppError
import com.ashcrest.omni.core.network.HttpFetcher
import com.ashcrest.omni.parser.core.BaseParser
import com.ashcrest.omni.parser.core.MediaInfo
import com.ashcrest.omni.parser.core.ParseResult
import com.ashcrest.omni.parser.core.ParseSupport
import com.ashcrest.omni.parser.core.ParseSupport.at
import com.ashcrest.omni.parser.core.ParseSupport.int
import com.ashcrest.omni.parser.core.ParseSupport.long
import com.ashcrest.omni.parser.core.ParseSupport.obj
import com.ashcrest.omni.parser.core.ParseSupport.str
import com.ashcrest.omni.parser.core.TrackVariant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.JsonObject
import timber.log.Timber

/**
 * 今日头条解析器。
 *
 * ## 策略链
 *
 * 1. 展开短链（`m.toutiao.com` / `toutiao.com` 分享页）
 * 2. 抓 HTML，找 `window._ROUTER_DATA` / `RENDER_DATA`
 * 3. 深度搜索视频节点（`video_list` / `videoResource`）
 *
 * ## 视频地址的特殊性
 *
 * 头条的 `video_list` 是**多档位对象**（`video_1` / `video_2` / `video_3`），
 * 不是数组。key 的数字越大画质越高，但**不能只看 key** ——
 * 必须读 `definition` 与 `vwidth`/`vheight` 判断。
 */
@Singleton
class ToutiaoParser @Inject constructor(
    fetcher: HttpFetcher,
) : BaseParser(fetcher) {

    override val platform: Platform = Platform.TOUTIAO

    override val hosts: List<String> = listOf(
        "toutiao.com",
        "toutiaoimg.com",
        "toutiaovod.com",
        "ixigua.com",
    )

    override val stopHosts: Set<String> = setOf(
        "www.toutiao.com",
        "m.toutiao.com",
        "toutiao.com",
    )

    override suspend fun parse(url: String): ParseResult {
        val expanded = expand(url)

        val itemId = firstGroup(ID_PATTERNS, expanded)
            ?: return ParseResult.Failure(
                AppError.INVALID_INPUT,
                "无法从链接中提取头条内容 ID，请使用今日头条 App 的分享链接",
            )

        val html = safeGet(expanded, asPage = true)?.body
            ?: return ParseResult.Failure(AppError.NETWORK_UNAVAILABLE, "头条页面获取失败，请稍后重试")

        if (html.isBlank()) {
            return ParseResult.Failure(AppError.EMPTY_RESPONSE, "头条页面返回为空")
        }

        val node = runCatching { extractItem(html, itemId) }
            .onFailure { Timber.w(it, "头条页面解析失败") }
            .getOrNull()
            ?: return ParseResult.Failure(
                AppError.PARSE_NOT_FOUND,
                "未找到有效内容（可能是图文而非视频，或接口已改版）",
            )

        val media = runCatching { toMedia(node, itemId) }
            .onFailure { Timber.w(it, "头条媒体映射失败") }
            .getOrNull()
            ?: return ParseResult.Failure(AppError.PARSE_NO_MEDIA, "该内容没有可下载的视频")

        return ParseResult.Success(listOf(media))
    }

    /** 从页面里定位作品节点 */
    private fun extractItem(html: String, itemId: String): JsonObject? {
        // 依次尝试多个 SSR 标记
        for (marker in MARKERS) {
            val json = ParseSupport.extractJsonAssignment(html, marker) ?: continue
            val root = runCatching {
                ParseSupport.lenientJson.parseToJsonElement(ParseSupport.sanitizeJson(json)).obj()
            }.getOrNull() ?: continue

            // 优先精确匹配 group_id / item_id
            ParseSupport.findFirst(root) { obj ->
                val id = obj.str("group_id", "item_id", "groupId")
                id == itemId && obj.at("video_list", "videoResource").obj() != null
            }?.let { return it }

            // 退一步：任何带 video_list 的节点
            ParseSupport.findFirst(root) { obj ->
                obj.at("video_list").obj() != null
            }?.let { return it }
        }
        return null
    }

    private fun toMedia(node: JsonObject, itemId: String): MediaInfo? {
        val title = node.str("title", "display_title", "abstract")
        val author = node.at("source").str().orEmpty().ifBlank {
            node.at("user_info").obj()?.str("name", "screen_name").orEmpty()
        }
        val cover = node.at("video_detail_info").obj()
            ?.at("detail_video_large_image").obj()
            ?.str("url").orEmpty()
            .ifBlank { node.str("image_url", "cover_url") }

        val durationMs = node.int("video_duration").toLong() * 1000

        val variants = buildVariants(node)

        val primary = variants.firstOrNull() ?: run {
            // 兜底：直接取 video_url / main_url
            val direct = node.str("video_url", "main_url", "url")
            if (direct.isBlank()) return null
            TrackVariant(id = "tt:direct", label = "默认画质", detail = "", url = https(direct))
        }

        return MediaInfo(
            platform = platform,
            type = MediaType.VIDEO,
            workId = itemId,
            title = title.ifBlank { "头条视频 $itemId" },
            author = author,
            cover = https(cover),
            url = primary.url,
            durationMs = durationMs,
            quality = primary.label,
            variants = variants.ifEmpty { listOf(primary) },
            referer = referer,
            userAgent = userAgent,
            extras = listOf("内容ID" to itemId),
        )
    }

    /**
     * 构造档位。
     *
     * `video_list` 是**对象**（key 形如 `video_1`），不是数组。
     * 每档读 `definition` / `vwidth` / `vheight` / `size`。
     */
    private fun buildVariants(node: JsonObject): List<TrackVariant> {
        val videoList = node.at("video_list").obj() ?: return emptyList()

        val out = ArrayList<TrackVariant>(4)
        for ((key, value) in videoList) {
            val obj = value.obj() ?: continue

            // 地址可能叫 main_url / backup_url_1 / url
            val url = obj.str("main_url", "url", "backup_url_1").ifBlank { continue }

            val width = obj.int("vwidth", "width")
            val height = obj.int("vheight", "height")
            val definition = obj.str("definition") // 如 720p / 480p
            // 码率：SSR 里放在 `video_meta.bitrate`，缺失时退回 0（`sortVariants` 会按
            // 分辨率兜底排序，不会因此乱序）。
            //
            // 注意：这里原本写成 `.let { 0L }` —— 那个 lambda 无条件返回 0，
            // 左侧取值被直接丢弃，等价于「码率永远是 0」，档位排序里的码率维度完全失效。
            val bitrate = obj.at("video_meta").obj()?.at("bitrate").long()

            out += TrackVariant(
                id = "tt:$key",
                label = definition.ifBlank { labelOf(width, height) },
                detail = key,
                url = https(url),
                backups = listOf("backup_url_1", "backup_url_2")
                    .mapNotNull { obj.str(it).ifBlank { null } }
                    .map { https(it) },
                hasAudio = true,
                width = width,
                height = height,
                bitrate = bitrate,
            )
        }
        return sortVariants(out)
    }

    private companion object {
        /** SSR 数据标记，按命中率排序 */
        val MARKERS = listOf(
            "window._ROUTER_DATA",
            "window.__INITIAL_STATE__",
            "RENDER_DATA",
            "window._SSR_DATA",
        )

        /** 内容 ID 提取，顺序敏感 */
        val ID_PATTERNS = listOf(
            Regex("""/(?:article|video|item|group)/(\d{15,20})"""),
            Regex("""[?&](?:group_id|item_id|id)=(\d{15,20})"""),
            Regex("""\b(\d{18,20})\b"""),
        )
    }
}

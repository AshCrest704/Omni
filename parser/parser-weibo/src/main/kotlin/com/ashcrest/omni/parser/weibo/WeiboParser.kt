package com.ashcrest.omni.parser.weibo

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
import kotlinx.serialization.json.JsonObject
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 微博解析器。
 *
 * ## 接口
 *
 * `POST https://weibo.com/tv/api/component?page=%2Ftv%2Fshow%2F{oid}`
 * body 是 **form 字段 `data`**（不是 JSON 请求体）：
 * `data={"Component_Play_Playinfo":{"oid":"{oid}"}}`
 *
 * ## 最容易踩的坑：成功码是 `code == 100000`，不是 0
 *
 * 判断 `code == 0` 会把所有成功响应当成失败。
 *
 * ## `urls{}` 的 key 是清晰度标签，值是协议相对 URL
 *
 * 形如 `//f.video.weibocdn.com/...`，必须补 `https:`，
 * 否则 OkHttp 直接抛 `IllegalArgumentException`。
 */
@Singleton
class WeiboParser @Inject constructor(
    fetcher: HttpFetcher,
) : BaseParser(fetcher) {

    override val platform: Platform = Platform.WEIBO

    override val hosts: List<String> = listOf(
        "weibo.com",
        "weibo.cn",
        "t.cn",
        "video.weibo.com",
        "m.weibo.cn",
        "weibocdn.com",
    )

    override val stopHosts: Set<String> = setOf("weibo.com", "www.weibo.com", "m.weibo.cn")

    override suspend fun parse(url: String): ParseResult {
        val expanded = expand(url)

        // oid 形如 `1034:4912345678901234`
        val oid = firstGroup(listOf(OID_PATTERN), expanded)
            ?: extractOidFromPath(expanded)
            ?: return ParseResult.Failure(
                AppError.INVALID_INPUT,
                "无法从链接中提取微博视频 ID，请使用微博 App 的分享链接",
            )

        val playInfo = fetchPlayInfo(oid)
            ?: return ParseResult.Failure(
                AppError.PARSE_NOT_FOUND,
                "未能获取视频信息（可能是非视频微博或需要登录）",
            )

        val media = runCatching { toMedia(playInfo, oid) }
            .onFailure { Timber.w(it, "微博媒体映射失败") }
            .getOrNull()
            ?: return ParseResult.Failure(AppError.PARSE_NO_MEDIA, "该微博没有可下载的视频")

        return ParseResult.Success(listOf(media))
    }

    /** 从 `/tv/show/{oid}` / `/tv/v/{id}` / `fid=` 里取 oid */
    private fun extractOidFromPath(url: String): String? {
        // /tv/show/{oid} 里的 oid 本身含冒号，需要整体取
        Regex("""/tv/show/([^/?#]+)""").find(url)?.groupValues?.getOrNull(1)
            ?.let { if (it.contains(':')) return it }

        Regex("""[?&]fid=([^&#]+)""").find(url)?.groupValues?.getOrNull(1)?.let { return it }

        return null
    }

    /**
     * 拉取播放信息。
     *
     * 注意 `page` 参数是 `/tv/show/{oid}` 的 **URL 编码**结果。
     */
    private suspend fun fetchPlayInfo(oid: String): JsonObject? {
        val page = java.net.URLEncoder.encode("/tv/show/$oid", "UTF-8")
        val form = mapOf(
            "data" to """{"Component_Play_Playinfo":{"oid":"$oid"}}""",
        )

        val response = safePostForm("$COMPONENT_API$page", form) ?: return null

        if (LOGIN_WALL_MARKERS.any { response.body.contains(it) }) {
            Timber.w("微博返回访客系统/登录墙")
            return null
        }

        val root = runCatching {
            ParseSupport.lenientJson.parseToJsonElement(response.body).obj()
        }.getOrNull() ?: return null

        // **成功码是 100000，不是 0**
        if (root.long("code") != SUCCESS_CODE) {
            Timber.w("微博 component 接口 code=%d", root.long("code"))
            return null
        }

        return root.at("data").obj()?.at(PLAY_INFO_KEY).obj()
    }

    private fun toMedia(playInfo: JsonObject, oid: String): MediaInfo? {
        val title = playInfo.str("title").ifBlank { playInfo.str("text").take(80) }
        val author = playInfo.at("author").obj()?.str("name", "screen_name").orEmpty()
        val cover = playInfo.str("cover_image", "coverImage").let { https(it) }
        val durationMs = playInfo.long("duration_time") * 1000

        // urls{} 的 key 是清晰度标签
        val urlsNode = playInfo.at("urls").obj()
        val entries = urlsNode?.entries
            ?.mapNotNull { (label, value) ->
                val url = value.str().orEmpty()
                if (url.isBlank()) null else label to https(url)
            }
            ?.let { WeiboQuality.sortByRank(it) }
            .orEmpty()

        val variants = if (entries.isNotEmpty()) {
            entries.mapIndexed { index, (label, url) ->
                TrackVariant(
                    id = "wb:$label:$index",
                    label = label,
                    detail = "",
                    url = url,
                    hasAudio = true,
                )
            }
        } else {
            // 兜底：stream_url_hd 等字段
            FALLBACK_URL_KEYS.mapNotNull { key ->
                playInfo.str(key).takeIf { it.isNotBlank() }?.let { https(it) }
            }.distinct().mapIndexed { index, url ->
                TrackVariant(
                    id = "wb:fallback:$index",
                    label = if (index == 0) "高清" else "标清 $index",
                    detail = "",
                    url = url,
                    hasAudio = true,
                )
            }
        }

        val primary = variants.firstOrNull() ?: return null

        return MediaInfo(
            platform = platform,
            type = MediaType.VIDEO,
            workId = oid,
            title = title.ifBlank { "微博视频 $oid" },
            author = author,
            cover = cover,
            url = primary.url,
            durationMs = durationMs,
            quality = primary.label,
            variants = variants,
            referer = referer,
            userAgent = userAgent,
            extras = buildList {
                add("oid" to oid)
                if (variants.size > 1) add("清晰度档位" to variants.size.toString())
            },
        )
    }

    private companion object {
        /**
         * 播放信息接口。
         *
         * `page` 参数是 `/tv/show/{oid}` 的 URL 编码结果；
         * body 是 form 字段 `data`，不是 JSON 请求体。
         */
        const val COMPONENT_API = "https://weibo.com/tv/api/component?page="

        /** **成功码是 100000，不是 0** */
        const val SUCCESS_CODE = 100_000L

        const val PLAY_INFO_KEY = "Component_Play_Playinfo"

        val LOGIN_WALL_MARKERS = listOf(
            "Sina Visitor System",
            "visitor/genvisitor",
            "passport.weibo",
        )

        /** oid 形如 `1034:4912345678901234` */
        val OID_PATTERN = Regex("""[0-9]{2,8}:(?:[0-9a-fA-F]{32}|[0-9]{16,22})""")

        /** 找不到 urls 时的兜底字段 */
        val FALLBACK_URL_KEYS = listOf(
            "stream_url_hd",
            "stream_url",
            "playback_url",
        )
    }
}

/**
 * 微博清晰度判定与排序。
 *
 * `urls{}` 是 JSON 对象，键顺序即平台给的下发顺序，
 * 但**不可依赖**（不同客户端拿到的顺序不同），必须按标签显式排序。
 */
internal object WeiboQuality {

    private val RANK = mapOf(
        "2K" to 4,
        "1080P" to 3,
        "720P" to 2,
        "480P" to 1,
    )

    fun rank(label: String): Int {
        val normalized = label.trim().uppercase()
        RANK[normalized]?.let { return it }
        // 形如 "1080P60" 的变体取前缀匹配
        return RANK.entries
            .filter { normalized.startsWith(it.key) }
            .maxByOrNull { it.value }
            ?.value
            ?: 0
    }

    /** 按优先级降序排序；同优先级保持原顺序 */
    fun sortByRank(entries: List<Pair<String, String>>): List<Pair<String, String>> =
        entries.sortedByDescending { rank(it.first) }
}

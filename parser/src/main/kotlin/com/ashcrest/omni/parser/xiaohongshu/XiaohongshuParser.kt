package com.ashcrest.omni.parser.xiaohongshu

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
import com.ashcrest.omni.parser.core.ParseSupport.long
import com.ashcrest.omni.parser.core.ParseSupport.obj
import com.ashcrest.omni.parser.core.ParseSupport.str
import com.ashcrest.omni.parser.core.ParseSupport.strings
import com.ashcrest.omni.parser.core.TrackVariant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.JsonObject
import timber.log.Timber

/**
 * 小红书解析器。
 *
 * ## 关键：`undefined` 必须先替换成 `null`
 *
 * 页面里的 `window.__INITIAL_STATE__` **不是合法 JSON** ——
 * 它直接嵌了裸 `undefined`。不替换就 `JSON.parse`，必崩：
 * `Unexpected token u in JSON at position ...`。
 *
 * ## 关键：`xsec_token` 必须原样带上
 *
 * 它来自用户分享的链接。缺了大概率只返回登录墙。
 *
 * ## 图片 URL 必须过归一化
 *
 * 小红书给的是 `{id}!` 形式的相对 token，不是完整 URL。
 * 必须按 6 条规则拼成 `sns-img-hw.xhscdn.com` 下的完整地址，
 * 否则下载得到 404。
 */
@Singleton
class XiaohongshuParser @Inject constructor(
    fetcher: HttpFetcher,
) : BaseParser(fetcher) {

    override val platform: Platform = Platform.XIAOHONGSHU

    override val hosts: List<String> = listOf(
        "xiaohongshu.com",
        "xhslink.com",
        "xhs.cn",
        "xhs.com",
    )

    override val stopHosts: Set<String> = setOf("www.xiaohongshu.com", "xiaohongshu.com")

    override suspend fun parse(url: String): ParseResult {
        val expanded = expand(url)

        val noteId = firstGroup(ID_PATTERNS, expanded)
            ?: return ParseResult.Failure(
                AppError.INVALID_INPUT,
                "无法从链接中提取小红书笔记 ID，请使用小红书 App 的分享链接",
            )

        // xsec_token 必须原样带上
        val xsecToken = runCatching {
            java.net.URI(expanded).query
                ?.split('&')
                ?.firstOrNull { it.startsWith("xsec_token=") }
                ?.substringAfter('=')
                .orEmpty()
        }.getOrDefault("")

        val pageUrl = NOTE_PAGE.format(noteId, xsecToken)
        val html = safeGet(pageUrl, asPage = true)?.body
            ?: return ParseResult.Failure(AppError.NETWORK_UNAVAILABLE, "小红书页面获取失败，请稍后重试")

        if (html.isBlank()) {
            return ParseResult.Failure(AppError.EMPTY_RESPONSE, "小红书页面返回为空")
        }

        val node = runCatching { extractNote(html, noteId) }
            .onFailure { Timber.w(it, "小红书页面解析失败") }
            .getOrNull()
            ?: return ParseResult.Failure(
                AppError.PARSE_NOT_FOUND,
                "解析失败，未找到有效内容（可能需要登录或 xsec_token 已过期）",
            )

        val media = runCatching { toMedia(node, noteId) }
            .onFailure { Timber.w(it, "小红书媒体映射失败") }
            .getOrNull()
            ?: return ParseResult.Failure(AppError.PARSE_NO_MEDIA, "该笔记没有可下载的内容")

        return ParseResult.Success(listOf(media))
    }

    /**
     * 从页面提取笔记节点。
     *
     * ## `undefined` 清洗是硬性前提
     *
     * 直接 `parseToJsonElement` 会抛异常。必须先做字符串替换。
     */

    private fun extractNote(html: String, noteId: String): JsonObject? {
        val raw = ParseSupport.extractJsonAssignment(html, INITIAL_STATE_MARKER) ?: return null

        // 裸 undefined → null（这是必踩的一步）
        val sanitized = ParseSupport.sanitizeJson(raw)
            .replace(UNDEFINED_VALUE, ":null")
            .replace(UNDEFINED_ARRAY, "[null")

        val root = ParseSupport.lenientJson.parseToJsonElement(sanitized).obj() ?: return null

        // 结构：note.noteDetailMap[noteId].note
        val detailMap = root.at("note").obj()?.at("noteDetailMap").obj()
        if (detailMap != null) {
            detailMap[noteId]?.obj()?.at("note").obj()?.let { return it }
            // noteId 可能被改写，取第一个有内容的
            for ((_, value) in detailMap) {
                value.obj()?.at("note").obj()?.let { if (it.str("title", "desc").isNotBlank()) return it }
            }
        }

        // 兜底：深度搜索
        return ParseSupport.findFirst(root) { obj ->
            obj.at("imageList").arr().isNotEmpty() || obj.at("video").obj() != null
        }
    }

    private fun toMedia(note: JsonObject, noteId: String): MediaInfo? {
        val title = note.str("title").ifBlank { note.str("desc").take(80) }
        val author = note.at("user").obj()?.str("nickname", "nickName").orEmpty()
        val avatar = note.at("user").obj()?.str("avatar").orEmpty()
        val desc = note.str("desc")

        // 图片
        val images = note.at("imageList", "images").arr()
            .mapNotNull { item -> item.obj()?.let { normalizeImage(it) } }
            .filter { it.isNotBlank() }

        // 实况图：imageList[i].stream.h264[0].masterUrl
        val liveVideos = note.at("imageList").arr().map { item ->
            item.obj()?.at("stream").obj()
                ?.at("h264").arr()
                .firstOrNull()?.obj()
                ?.str("masterUrl").orEmpty()
        }

        // 视频
        val video = note.at("video").obj()
        if (video != null) {
            val variants = buildVideoVariants(video)
            val primary = variants.firstOrNull()
            if (primary != null) {
                return MediaInfo(
                    platform = platform,
                    type = if (images.isNotEmpty()) MediaType.LIVE else MediaType.VIDEO,
                    workId = noteId,
                    title = title.ifBlank { "小红书笔记 $noteId" },
                    author = author,
                    avatar = avatar,
                    cover = images.firstOrNull().orEmpty(),
                    url = primary.url,
                    images = images,
                    liveVideos = liveVideos,
                    // 小红书接口不给时长，只能置 0（UI 会显示 --:--）
                    durationMs = 0L,
                    quality = primary.label,
                    variants = variants,
                    referer = referer,
                    userAgent = userAgent,
                    extras = buildList {
                        if (images.isNotEmpty()) add("图片数" to images.size.toString())
                        if (desc.isNotBlank()) add("描述" to desc.take(120))
                    },
                )
            }
        }

        if (images.isEmpty()) return null

        return MediaInfo(
            platform = platform,
            type = if (liveVideos.any { it.isNotBlank() }) MediaType.LIVE else MediaType.IMAGE,
            workId = noteId,
            title = title.ifBlank { "小红书笔记 $noteId" },
            author = author,
            avatar = avatar,
            cover = images.first(),
            images = images,
            liveVideos = liveVideos,
            quality = "${images.size} 张图片",
            referer = referer,
            userAgent = userAgent,
            extras = buildList {
                add("图片数" to images.size.toString())
                if (desc.isNotBlank()) add("描述" to desc.take(120))
            },
        )
    }

    /** 视频档位：h264 / h265 各自的 masterUrl */
    private fun buildVideoVariants(video: JsonObject): List<TrackVariant> {
        val out = ArrayList<TrackVariant>(4)

        for (codecKey in listOf("h264", "h265", "av1")) {
            val streams = video.at("media").obj()
                ?.at("stream").obj()
                ?.at(codecKey).arr()
                .orEmpty()

            for (stream in streams) {
                val obj = stream.obj() ?: continue
                val url = obj.str("masterUrl").ifBlank { null } ?: continue
                val width = obj.int("width")
                val height = obj.int("height")
                val bitrate = obj.long("avgBitrate", "videoBitrate")
                out += TrackVariant(
                    id = "xhs:$codecKey:${width}x$height:$bitrate",
                    label = labelOf(width, height),
                    detail = codecKey.uppercase(),
                    url = https(url),
                    backups = obj.at("backupUrls").strings(),
                    hasAudio = true,
                    width = width,
                    height = height,
                    bitrate = bitrate,
                )
            }
        }
        return sortVariants(out)
    }

    /**
     * 图片 URL 归一化。
     *
     * 小红书给的常是 `{id}!` 形式的相对 token，必须按规则拼成完整地址。
     * 6 条规则按顺序尝试，第一条命中即返回。
     */
    private fun normalizeImage(image: JsonObject): String {
        // 已经有完整 URL 就直接用
        image.str("urlDefault", "url", "urlPre").takeIf { it.startsWith("http") }?.let { return it }

        val token = image.str("urlDefault", "url", "urlPre", "traceId", "fileId")
            .ifBlank { image.at("infoList").arr().firstOrNull()?.obj()?.str("url").orEmpty() }
        if (token.isBlank()) return ""
        if (token.startsWith("http")) return token

        val clean = token.trimEnd('!').trimStart('/')

        // 规则 1：32 位小写 hex / 纯数字 → 直接拼主站
        if (HEX_32.matches(clean) || DIGITS.matches(clean)) {
            return "$IMG_HOST/$clean$IMG_SUFFIX"
        }

        // 规则 2：oss-sg/{bucket}/{id}!
        OSS_SG_REGEX.find(token)?.let { m ->
            return "$IMG_HOST/${m.groupValues[1]}/${m.groupValues[2]}$IMG_SUFFIX"
        }

        // 规则 3：通用 {dir}/{id}!
        GENERIC_PAIR_REGEX.find(token)?.let { m ->
            return "$IMG_HOST/${m.groupValues[1]}/${m.groupValues[2]}$IMG_SUFFIX"
        }

        // 规则 4：命名目录 notes_pre_post / spectrum / notes_uhdr
        NAMED_DIR_REGEX.find(token)?.let { m ->
            return "$IMG_HOST/${m.groupValues[1]}/${m.groupValues[2]}$IMG_SUFFIX"
        }

        // 规则 5：单段 {id}!
        SINGLE_SEGMENT_REGEX.find(token)?.let { m ->
            return "$IMG_HOST/${m.groupValues[1]}$IMG_SUFFIX"
        }

        // 规则 6：兜底，直接把清理后的 token 拼上去
        return "$IMG_HOST/$clean$IMG_SUFFIX"
    }

    private companion object {
        const val INITIAL_STATE_MARKER = "window.__INITIAL_STATE__"

        /** 裸 `undefined` → `null` 的清洗规则。每条笔记都会用到，只编译一次。 */
        val UNDEFINED_VALUE = Regex(""":\s*undefined\b""")
        val UNDEFINED_ARRAY = Regex("""\[\s*undefined\b""")

        /** 图片 CDN 主机 */
        const val IMG_HOST = "https://sns-img-hw.xhscdn.com"

        /** 统一图片处理参数：取原图宽度、转 jpg */
        const val IMG_SUFFIX = "?imageView2/2/w/0/format/jpg"

        /**
         * 笔记详情页模板。
         *
         * `xsec_token` 必须原样带上；其余参数是 App 分享页的真实参数，
         * 能被服务端识别为「App 内浏览」从而放宽风控。
         */
        const val NOTE_PAGE =
            "https://www.xiaohongshu.com/discovery/item/%s" +
                "?app_platform=android&ignoreEngage=true&app_version=8.69.5" +
                "&share_from_user_hidden=true&xsec_source=app_share&type=video&xsec_token=%s"

        val HEX_32 = Regex("^[a-f0-9]{32}$")
        val DIGITS = Regex("^\\d+$")
        val OSS_SG_REGEX = Regex("""/oss-sg/([a-zA-Z0-9_]+)/([a-zA-Z0-9]+)!""")
        val GENERIC_PAIR_REGEX = Regex("""/([a-zA-Z0-9_]+)/([a-zA-Z0-9]+)!""")
        val NAMED_DIR_REGEX = Regex("""(notes_pre_post|spectrum|notes_uhdr)/([a-zA-Z0-9]+)""")
        val SINGLE_SEGMENT_REGEX = Regex("""/([a-zA-Z0-9]+)!""")

        /**
         * 笔记 ID 提取，**顺序敏感**（越具体越靠前）。
         * 最后一条是「裸 24~32 位 hex」兜底。
         */
        val ID_PATTERNS = listOf(
            Regex("""discovery/item/([a-zA-Z0-9]+)"""),
            Regex("""explore/([a-zA-Z0-9]+)"""),
            Regex("""item/([a-zA-Z0-9]+)"""),
            Regex("""note/([a-zA-Z0-9]+)"""),
            Regex("""\b([0-9a-fA-F]{24,32})\b"""),
        )
    }
}

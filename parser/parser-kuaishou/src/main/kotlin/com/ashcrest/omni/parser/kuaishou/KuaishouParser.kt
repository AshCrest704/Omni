package com.ashcrest.omni.parser.kuaishou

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
import kotlinx.serialization.json.JsonObject
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 快手解析器。
 *
 * ## 策略链
 *
 * 1. 展开短链（`v.kuaishou.com` → 作品页）
 * 2. 抓页面 HTML
 * 3. `window.INIT_STATE` 优先（合法 JSON）
 * 4. `window.__APOLLO_STATE__` 兜底（**非法 JSON**，需三步清洗）
 *
 * ## INIT_STATE 的 key 规则
 *
 * 快手把 photo 数据放在以 `tusjoh` 开头的顶层 key 里
 * （这是 `photo` 做过位移混淆的结果）。只认这个前缀，
 * 其他 key 是广告位与配置，取到会解析出空数据。
 *
 * ## APOLLO_STATE 的三步清洗
 *
 * 它不是合法 JSON：含函数体、含 `;(:());` 残渣、含尾逗号。
 * 少洗任何一步 `JSON.parse` 必崩。
 */
@Singleton
class KuaishouParser @Inject constructor(
    fetcher: HttpFetcher,
) : BaseParser(fetcher) {

    override val platform: Platform = Platform.KUAISHOU

    override val hosts: List<String> = listOf(
        "kuaishou.com",
        "v.kuaishou.com",
        "chenzhongtech.com",
        "kuaishouapp.com",
        "gifshow.com",
    )

    override val stopHosts: Set<String> = setOf(
        "kuaishou.com",
        "www.kuaishou.com",
        "v.m.chenzhongtech.com",
        "m.chenzhongtech.com",
    )

    override suspend fun parse(url: String): ParseResult {
        val expanded = expand(url)

        val photoId = firstGroup(ID_PATTERNS, expanded)
            ?: return ParseResult.Failure(
                AppError.INVALID_INPUT,
                "无法从链接中提取快手作品 ID，请使用快手 App 的分享链接",
            )

        val html = safeGet(expanded, asPage = true)?.body
            ?: return ParseResult.Failure(AppError.NETWORK_UNAVAILABLE, "快手页面获取失败，请稍后重试")

        if (html.isBlank()) {
            return ParseResult.Failure(AppError.EMPTY_RESPONSE, "快手页面返回为空，可能触发了风控")
        }

        // 策略 1：INIT_STATE（合法 JSON）
        val fromInit = runCatching { parseInitState(html, photoId) }
            .onFailure { Timber.w(it, "快手 INIT_STATE 解析失败") }
            .getOrNull()

        // 策略 2：APOLLO_STATE（非法 JSON，需清洗）
        val node = fromInit ?: runCatching { parseApolloState(html, photoId) }
            .onFailure { Timber.w(it, "快手 APOLLO_STATE 解析失败") }
            .getOrNull()

        if (node == null) {
            return ParseResult.Failure(
                AppError.PARSE_STRUCTURE_CHANGED,
                "未找到有效媒体信息（接口可能已改版）",
            )
        }

        val media = runCatching { toMedia(node, photoId) }
            .onFailure { Timber.w(it, "快手媒体映射失败") }
            .getOrNull()
            ?: return ParseResult.Failure(AppError.PARSE_NO_MEDIA, "该作品没有可下载的内容")

        return ParseResult.Success(listOf(media))
    }

    // ------------------------------------------------------------ INIT_STATE

    /**
     * 从 `window.INIT_STATE` 取作品节点。
     *
     * 顶层 key 形如 `tusjoh_xxx`，值里含 `photo` 数据。
     */
    private fun parseInitState(html: String, photoId: String): JsonObject? {
        val json = ParseSupport.extractJsonAssignment(html, INIT_STATE_MARKER) ?: return null
        val root = ParseSupport.lenientJson.parseToJsonElement(json).obj() ?: return null

        for ((key, value) in root) {
            if (!key.startsWith(INIT_STATE_KEY_PREFIX)) continue
            val photo = findPhotoNode(value, photoId) ?: continue
            return photo
        }
        return null
    }

    /** 在任意深度找带 `photoId` 或 `caption` 的作品节点 */
    private fun findPhotoNode(root: kotlinx.serialization.json.JsonElement, photoId: String): JsonObject? =
        ParseSupport.findFirst(root) { obj ->
            obj.str("photoId", "photo_id").let { it.isNotEmpty() && it == photoId } ||
                (obj.at("mainMvUrls").arr().isNotEmpty() && obj.str("caption").isNotEmpty())
        }

    // ------------------------------------------------------------ APOLLO_STATE

    /**
     * 从 `window.__APOLLO_STATE__` 取作品节点。
     *
     * ## 三步清洗（少一步必崩）
     *
     * 1. 函数体 `function(){...}` → `null`
     * 2. `;(:());` 残渣删除
     * 3. 尾逗号删除
     *
     * 这些都封装在 [ParseSupport.sanitizeJson] 里。
     */
    private fun parseApolloState(html: String, photoId: String): JsonObject? {
        val raw = ParseSupport.extractJsonAssignment(html, APOLLO_STATE_MARKER) ?: return null
        val sanitized = ParseSupport.sanitizeJson(raw)
        val root = ParseSupport.lenientJson.parseToJsonElement(sanitized).obj() ?: return null

        // APOLLO 的 key 形如 `VisionVideoDetailPhoto:xxx`
        for ((key, value) in root) {
            if (!key.startsWith(APOLLO_PHOTO_PREFIX)) continue
            val obj = value.obj() ?: continue
            val id = obj.str("photoId", "id")
            if (id.isBlank() || id == photoId || photoId.isBlank()) return obj
        }
        // 兜底：深度搜索
        return findPhotoNode(root, photoId)
    }

    // ------------------------------------------------------------ 映射

    private fun toMedia(node: JsonObject, photoId: String): MediaInfo? {
        val caption = node.str("caption", "title", "desc")
        val author = node.at("author").obj()
        val authorName = author?.str("name", "userName").orEmpty()
        val cover = node.str("coverUrl", "cover_url", "coverUrls").let {
            if (it.startsWith("http")) it else node.at("coverUrls").arr().firstOrNull()?.str().orEmpty()
        }
        val durationMs = node.long("duration") // 快手给的是毫秒

        // 图集优先：ext_params.atlas.list 是相对路径
        val atlasList = node.at("ext_params").obj()
            ?.at("atlas").obj()
            ?.at("list").strings()
            ?.map { ATLAS_BASE + it.trimStart('/') }
            .orEmpty()

        val isSinglePicture = node.str("photoType") == "SINGLE_PICTURE"

        if (atlasList.isNotEmpty()) {
            return albumInfo(
                workId = photoId,
                title = caption.ifBlank { "快手作品 $photoId" },
                images = atlasList.map(::https),
                author = authorName,
                cover = cover,
            )
        }

        if (isSinglePicture) {
            val single = node.at("mainMvUrls").arr().firstOrNull()?.obj()?.str("url").orEmpty()
            if (single.isNotBlank()) {
                return albumInfo(
                    workId = photoId,
                    title = caption.ifBlank { "快手作品 $photoId" },
                    images = listOf(https(single)),
                    author = authorName,
                    cover = cover,
                )
            }
        }

        // 视频：mainMvUrls[0].url
        val variants = node.at("mainMvUrls").arr()
            .mapNotNull { item ->
                val obj = item.obj() ?: return@mapNotNull null
                val url = obj.str("url").ifBlank { null } ?: return@mapNotNull null
                val width = obj.int("width")
                val height = obj.int("height")
                TrackVariant(
                    id = "ks:${width}x$height:${obj.str("cdn")}",
                    label = labelOf(width, height),
                    detail = obj.str("cdn"),
                    url = https(url),
                    hasAudio = true,
                    width = width,
                    height = height,
                )
            }

        // long-video 页面走 H265 manifest
        val manifest = node.str("manifest").ifBlank {
            node.at("manifestH265").obj()?.str("json").orEmpty()
        }

        val sorted = sortVariants(variants)
        val primaryUrl = sorted.firstOrNull()?.url
            ?: node.str("photoUrl").takeIf { it.isNotBlank() }?.let(::https)
            ?: return null

        return videoInfo(
            workId = photoId,
            title = caption.ifBlank { "快手作品 $photoId" },
            url = primaryUrl,
            variants = sorted,
            author = authorName,
            cover = cover,
            durationMs = durationMs,
        ).copy(
            note = if (manifest.isNotBlank()) "该作品为长视频，已按最高可用码率提供" else "",
        )
    }

    private companion object {
        /** 图集相对路径的 CDN 前缀 */
        const val ATLAS_BASE = "http://tx2.a.yximgs.com/"

        const val INIT_STATE_MARKER = "window.INIT_STATE"
        const val APOLLO_STATE_MARKER = "window.__APOLLO_STATE__"
        const val INIT_STATE_KEY_PREFIX = "tusjoh"
        const val APOLLO_PHOTO_PREFIX = "VisionVideoDetailPhoto"

        /**
         * 作品 ID 提取，**顺序敏感**：
         * 1. 标准页面路径
         * 2. query 参数
         * 3. 兜底：末段长 token
         */
        val ID_PATTERNS = listOf(
            Regex("""/(?:short-video|long-video|photo|fw/photo)/([A-Za-z0-9_-]{6,})"""),
            Regex("""[?&](?:photoId|photo_id|fid|shareObjectId)=([A-Za-z0-9_-]{6,})"""),
            Regex("""/([A-Za-z0-9_-]{16,})(?:[/?#]|$)"""),
        )
    }
}
